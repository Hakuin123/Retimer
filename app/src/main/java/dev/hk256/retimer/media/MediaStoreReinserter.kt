// SPDX-FileCopyrightText: 2026 白隐Hakuin
//
// SPDX-License-Identifier: GPL-3.0-only

package dev.hk256.retimer.media

import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import dev.hk256.retimer.core.MediaItem
import dev.hk256.retimer.core.MediaKind
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.nio.channels.FileChannel
import java.time.Instant
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive

/**
 * 通过 MediaStore 安全重插修正相册按入库时间（`DATE_ADDED`）排序的问题。
 *
 * `DATE_ADDED` 由 MediaProvider 在插入条目时自动分配，应用无法直接改写。
 * 本工具将所选媒体按拍摄时间从旧到新依次以 `IS_PENDING = 1` 临时名插入 MediaStore，
 * 完成流式拷贝、刷盘、字节数校验并确认发布（`IS_PENDING = 0`）生效后，再删除原文件
 * 并改回原文件名，使新条目的 `DATE_ADDED` 与实际拍摄时间顺序一致。
 */
internal class MediaStoreReinserter(
    private val context: Context,
    private val repository: MediaStoreRepository,
    private val mediaStoreUris: MediaStoreUris,
    private val metadataReader: MediaMetadataReader,
) {
    private val resolver: ContentResolver = context.contentResolver

    data class BatchReport(
        val total: Int,
        val succeeded: Int,
        val skipped: Int,
        val failed: Int,
        val failureReasons: List<String>,
    ) {
        fun summarize(): String =
            buildString {
                append("成功 $succeeded，跳过 $skipped，失败 $failed")
                if (failureReasons.isNotEmpty()) {
                    append("\n\n")
                    append(failureReasons.distinct().take(3).joinToString("；"))
                }
            }
    }

    private data class PlannedItem(
        val item: MediaItem,
        val rawUri: Uri,
        val mediaUri: Uri?,
        val targetTime: Instant,
    )

    private data class SourceMetadata(
        val volumeName: String,
        val relativePath: String,
        val displayName: String,
        val size: Long,
        /** 仅记录从 `mediaUri` 直接查出的 `_data`，绝不混入 `fallbackFilePath`，防止删除阶段误删副本或无关路径。 */
        val mediaDataPath: String?,
    )

    suspend fun reinsert(
        items: List<MediaItem>,
        enforceSecondSpacing: Boolean = false,
        syncFileModifiedTime: Boolean = false,
        onProgress: (completed: Int, total: Int, label: String) -> Unit,
    ): BatchReport {
        if (items.isEmpty()) {
            return BatchReport(total = 0, succeeded = 0, skipped = 0, failed = 0, failureReasons = emptyList())
        }

        // 开始重插前清理短期负缓存，确保刚入库或刚在系统设置授完权的条目能被重新反查。
        mediaStoreUris.clearNegativeCache()
        // 并发读取所有项目的目标时间与媒体库 URI，再按从旧到新排序；后续重插仍需严格串行以保证 DATE_ADDED 递增。
        val totalItems = items.size
        val scannedCount = AtomicInteger(0)
        val lastScanProgressAt = AtomicLong(0L)
        val scanResults =
            items.mapConcurrent { _, item ->
                currentCoroutineContext().ensureActive()
                val rawUri = repository.uriFor(item)
                val mediaUri = mediaStoreUris.resolve(rawUri, item.filePath)
                val readableUri = mediaUri ?: rawUri
                val imageTime = if (item.kind == MediaKind.IMAGE) metadataReader.readImageTime(readableUri) else null
                val targetTime = imageTime ?: item.metadataTime ?: item.fileModifiedTime
                val done = scannedCount.incrementAndGet()
                val now = System.currentTimeMillis()
                val prev = lastScanProgressAt.get()
                if (done == totalItems || (now - prev >= 32L && lastScanProgressAt.compareAndSet(prev, now))) {
                    onProgress(done, totalItems, "正在读取时间：${item.displayName}")
                }
                if (targetTime == null) null else PlannedItem(item, rawUri, mediaUri, targetTime)
            }
        val skipped = scanResults.count { it == null }
        val planned = scanResults.filterNotNull().toMutableList()

        planned.sortWith(compareBy<PlannedItem> { it.targetTime }.thenBy { it.item.displayName })

        var succeeded = 0
        var failed = 0
        val failureReasons = mutableListOf<String>()
        var lastInsertEpochSecond = Long.MIN_VALUE

        planned.forEachIndexed { index, entry ->
            currentCoroutineContext().ensureActive()
            onProgress(index, planned.size, entry.item.displayName)
            if (enforceSecondSpacing) {
                val currentSecond = System.currentTimeMillis() / 1000L
                if (currentSecond <= lastInsertEpochSecond) {
                    val waitMs = 1000L - (System.currentTimeMillis() % 1000L) + 20L
                    delay(waitMs)
                }
            }

            val error = reinsertSingle(entry, syncFileModifiedTime)
            if (error == null) {
                succeeded++
                lastInsertEpochSecond = System.currentTimeMillis() / 1000L
            } else {
                failed++
                failureReasons += "${entry.item.displayName}：$error"
            }
            onProgress(index + 1, planned.size, entry.item.displayName)
        }

        return BatchReport(
            total = items.size,
            succeeded = succeeded,
            skipped = skipped,
            failed = failed,
            failureReasons = failureReasons,
        )
    }

    private suspend fun reinsertSingle(
        entry: PlannedItem,
        syncModifiedTime: Boolean,
    ): String? {
        val item = entry.item
        // 必须能唯一定位到 MediaStore 条目，避免无法确认原卷/原目录或误操作 picker 内部副本。
        val mediaUri = entry.mediaUri ?: return "无法定位媒体库条目，已跳过以避免迁移或重复文件"
        val sourceMeta =
            readSourceMetadata(mediaUri, item.filePath)
                ?: return "无法确认所在存储卷、原目录或原文件名，已跳过以避免迁移或改名"

        val collectionUri =
            when (item.kind) {
                MediaKind.IMAGE -> MediaStore.Images.Media.getContentUri(sourceMeta.volumeName)
                MediaKind.VIDEO -> MediaStore.Video.Media.getContentUri(sourceMeta.volumeName)
            }

        val tempName = "retimer_tmp_${UUID.randomUUID().toString().take(8)}_${sourceMeta.displayName}"
        val insertValues =
            ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, tempName)
                put(MediaStore.MediaColumns.MIME_TYPE, item.mimeType)
                put(MediaStore.MediaColumns.RELATIVE_PATH, sourceMeta.relativePath)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
                put(MediaStore.MediaColumns.DATE_TAKEN, entry.targetTime.toEpochMilli())
                put(MediaStore.MediaColumns.DATE_MODIFIED, entry.targetTime.epochSecond)
            }

        val insertedUri =
            runCatching { resolver.insert(collectionUri, insertValues) }.getOrNull()
                ?: return "无法在媒体库创建新条目"

        val expectedSize = resolveSize(mediaUri, sourceMeta.mediaDataPath, sourceMeta.size)
        var originalDeleted = false
        try {
            val copiedBytes = copyContent(mediaUri, insertedUri)
            if (expectedSize > 0L && copiedBytes != expectedSize) {
                throw IOException("文件拷贝不完整（预期 $expectedSize 字节，实际 $copiedBytes 字节）")
            }

            // 必须先确认新条目成功发布（IS_PENDING = 0）且回读生效，才允许删除原文件，
            // 否则原文件被删后若新条目仍停留在 pending 状态，会被系统清理导致不可恢复丢失。
            val publishValues =
                ContentValues().apply {
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                }
            val publishedRows = resolver.update(insertedUri, publishValues, null, null)
            if (publishedRows <= 0 || queryInt(insertedUri, MediaStore.MediaColumns.IS_PENDING) != 0) {
                throw IOException("无法发布新媒体条目，已保留原文件")
            }

            if (!deleteOriginal(entry, mediaUri, sourceMeta.mediaDataPath)) {
                // 无法删掉原文件时清理新插入的副本，避免相册中出现重复文件。
                runCatching { resolver.delete(insertedUri, null, null) }
                return "无法删除原文件（请授予「所有文件访问权限」或通过「选择文件夹」选择媒体）"
            }
            originalDeleted = true
            mediaStoreUris.invalidate(entry.rawUri)

            // 原文件已删除，此时将临时名改回原文件名，避免同目录同名冲突导致系统追加 (1) 后缀。
            val renameValues =
                ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, sourceMeta.displayName)
                }
            val renamedRows = resolver.update(insertedUri, renameValues, null, null)
            val actualName = queryString(insertedUri, MediaStore.MediaColumns.DISPLAY_NAME)
            resolver.notifyChange(insertedUri, null)
            if (renamedRows <= 0 || actualName != sourceMeta.displayName) {
                return "新条目已保存但恢复原文件名失败（当前文件名：${actualName ?: tempName}）"
            }

            if (syncModifiedTime && Environment.isExternalStorageManager()) {
                queryDataPath(insertedUri)?.let { path ->
                    runCatching { File(path).setLastModified(entry.targetTime.toEpochMilli()) }
                }
            }
            return null
        } catch (cancel: CancellationException) {
            if (!originalDeleted) {
                runCatching { resolver.delete(insertedUri, null, null) }
            }
            throw cancel
        } catch (error: Exception) {
            if (!originalDeleted) {
                runCatching { resolver.delete(insertedUri, null, null) }
            }
            return error.message ?: "重插失败"
        }
    }

    private suspend fun copyContent(sourceUri: Uri, targetUri: Uri): Long {
        val sourceFd =
            resolver.openFileDescriptor(sourceUri, "r")
                ?: throw IOException("无法打开源文件进行读取")
        val targetFd =
            resolver.openFileDescriptor(targetUri, "w")
                ?: run {
                    sourceFd.close()
                    throw IOException("无法打开目标文件进行写入")
                }

        return sourceFd.use { src ->
            targetFd.use { dst ->
                var total = 0L
                FileInputStream(src.fileDescriptor).use { input ->
                    FileOutputStream(dst.fileDescriptor).use { output ->
                        val srcChannel = input.channel
                        val dstChannel = output.channel
                        val channelSize = runCatching { srcChannel.size() }.getOrDefault(-1L)
                        var transferFailed = false
                        // 优先尝试 FileChannel.transferTo 走内核 sendfile/零拷贝路径；
                        // 部分 Android FUSE/SAF 描述符不支持时回退到 256KB 大缓冲拷贝。
                        if (channelSize > 0L) {
                            while (total < channelSize) {
                                currentCoroutineContext().ensureActive()
                                val transferred =
                                    runCatching {
                                        srcChannel.transferTo(
                                            total,
                                            minOf(TRANSFER_CHUNK_BYTES, channelSize - total),
                                            dstChannel,
                                        )
                                    }.getOrElse {
                                        transferFailed = true
                                        0L
                                    }
                                if (transferred <= 0L) {
                                    transferFailed = true
                                    break
                                }
                                total += transferred
                            }
                        } else {
                            transferFailed = true
                        }
                        if (transferFailed && total < channelSize.coerceAtLeast(0L) || (channelSize <= 0L && transferFailed)) {
                            // 回退前把输入位置对齐到已写入偏移（通常为 0），确保续传不丢不重。
                            runCatching { srcChannel.position(total) }
                            val buffer = ByteArray(COPY_BUFFER_BYTES)
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val read = input.read(buffer)
                                if (read <= 0) break
                                output.write(buffer, 0, read)
                                total += read
                            }
                        }
                        output.flush()
                    }
                }
                runCatching { dst.fileDescriptor.sync() }
                total
            }
        }
    }

    /**
     * 删除原文件并确认原条目/原磁盘文件确实已消失。
     *
     * 仅信任从 `mediaUri` 查出的 `_data` 路径，且不把 `!file.exists()` 视为删除成功，
     * 防止误删无关路径或 picker 副本后留下重复原文件；若磁盘原文件确实已由本步骤删除，
     * 则通知媒体扫描器清理残留索引并返回 true，避免上层误删已发布的新副本。
     */
    private fun deleteOriginal(entry: PlannedItem, mediaUri: Uri, mediaDataPath: String?): Boolean {
        val pathBeforeDelete = mediaDataPath ?: queryDataPath(mediaUri)
        runCatching { resolver.delete(mediaUri, null, null) }
        if (!mediaEntryExists(mediaUri)) return true

        if (DocumentsContract.isDocumentUri(context, entry.rawUri)) {
            runCatching { DocumentsContract.deleteDocument(resolver, entry.rawUri) }
            if (!mediaEntryExists(mediaUri)) return true
        }

        if (!pathBeforeDelete.isNullOrBlank()) {
            val file = File(pathBeforeDelete)
            if (file.exists() && runCatching { file.delete() }.getOrDefault(false) && !file.exists()) {
                runCatching { resolver.delete(mediaUri, null, null) }
                runCatching { MediaScannerConnection.scanFile(context, arrayOf(pathBeforeDelete), null, null) }
                return true
            }
        }
        return false
    }

    private fun mediaEntryExists(mediaUri: Uri): Boolean =
        runCatching {
            resolver.query(mediaUri, arrayOf(MediaStore.MediaColumns._ID), null, null, null)?.use { cursor ->
                cursor.moveToFirst()
            } ?: false
        }.getOrDefault(false)

    /**
     * 从原 MediaStore 条目精确读取所在卷、相对目录与文件名。
     *
     * 绝不把聚合卷 `"external"` 静默塌缩为 `external_primary`，也不回落到 `Pictures/`/`Movies/`，
     * 避免把 SD 卡或自定义相册里的媒体悄悄搬移到其他位置。
     */
    private fun readSourceMetadata(mediaUri: Uri, fallbackFilePath: String?): SourceMetadata? {
        val projection =
            arrayOf(
                MediaStore.MediaColumns.VOLUME_NAME,
                MediaStore.MediaColumns.RELATIVE_PATH,
                MediaStore.MediaColumns.DISPLAY_NAME,
                MediaStore.MediaColumns.DATA,
                OpenableColumns.SIZE,
            )
        var volumeName: String? = null
        var relativePath: String? = null
        var displayName: String? = null
        var mediaDataPath: String? = null
        var fallbackDataPath: String? = fallbackFilePath
        var size = -1L

        runCatching {
            resolver.query(mediaUri, projection, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    volumeName = cursor.stringOrNull(0)
                    relativePath = cursor.stringOrNull(1)
                    displayName = cursor.stringOrNull(2)
                    cursor.stringOrNull(3)?.takeIf { it.isNotBlank() }?.let {
                        mediaDataPath = it
                        fallbackDataPath = it
                    }
                    if (!cursor.isNull(4)) size = cursor.getLong(4)
                }
            }
        }

        val resolvedVolume =
            volumeName?.takeIf { it.isNotBlank() && it != MediaStore.VOLUME_EXTERNAL }
                ?: mediaUri.pathSegments.firstOrNull()?.takeIf { it.isNotBlank() && it != MediaStore.VOLUME_EXTERNAL }
                ?: return null

        val resolvedRelativePath =
            relativePath?.takeIf { it.isNotBlank() }
                ?: derivePrimaryRelativePath(resolvedVolume, fallbackDataPath)
                ?: return null

        val resolvedDisplayName = displayName?.takeIf { it.isNotBlank() } ?: return null

        return SourceMetadata(
            volumeName = resolvedVolume,
            relativePath = resolvedRelativePath,
            displayName = resolvedDisplayName,
            size = size,
            mediaDataPath = mediaDataPath,
        )
    }

    private fun derivePrimaryRelativePath(volumeName: String, dataPath: String?): String? {
        if (volumeName != MediaStore.VOLUME_EXTERNAL_PRIMARY || dataPath.isNullOrBlank()) return null
        val root = Environment.getExternalStorageDirectory().absolutePath.trimEnd('/') + "/"
        if (!dataPath.startsWith(root)) return null
        val parent = File(dataPath.removePrefix(root)).parent
        return parent?.takeIf { it.isNotBlank() }?.trimEnd('/')?.plus("/")
    }

    private fun resolveSize(uri: Uri, filePath: String?, cachedSize: Long): Long {
        if (cachedSize > 0L) return cachedSize
        if (!filePath.isNullOrBlank()) {
            val len = runCatching { File(filePath).length() }.getOrDefault(-1L)
            if (len > 0L) return len
        }
        val queried =
            runCatching {
                resolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getLong(0) else -1L
                }
            }.getOrNull() ?: -1L
        if (queried > 0L) return queried
        return runCatching {
            resolver.openFileDescriptor(uri, "r")?.use { it.statSize } ?: -1L
        }.getOrDefault(-1L)
    }

    private fun queryString(uri: Uri, column: String): String? =
        runCatching {
            resolver.query(uri, arrayOf(column), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getString(0) else null
            }
        }.getOrNull()

    private fun queryInt(uri: Uri, column: String): Int? =
        runCatching {
            resolver.query(uri, arrayOf(column), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getInt(0) else null
            }
        }.getOrNull()

    private fun queryDataPath(uri: Uri): String? = queryString(uri, MediaStore.MediaColumns.DATA)

    private fun android.database.Cursor.stringOrNull(index: Int): String? =
        if (isNull(index)) null else getString(index)

    private companion object {
        const val TRANSFER_CHUNK_BYTES = 4L * 1024L * 1024L
        const val COPY_BUFFER_BYTES = 256 * 1024
    }
}

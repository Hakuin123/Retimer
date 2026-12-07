// SPDX-FileCopyrightText: 2026 白隐Hakuin
//
// SPDX-License-Identifier: GPL-3.0-only

package dev.hk256.retimer.media

import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.net.Uri
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import dev.hk256.retimer.core.EditTargets
import dev.hk256.retimer.core.ExifDateField
import dev.hk256.retimer.core.ExifTime
import dev.hk256.retimer.core.MediaDateWriter
import dev.hk256.retimer.core.MediaItem
import dev.hk256.retimer.core.MediaKind
import dev.hk256.retimer.core.ProcessingResult
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.delay

class ExifImageDateWriter(
    private val contentResolver: ContentResolver,
    private val uriProvider: (MediaItem) -> android.net.Uri,
    private val zoneId: ZoneId = ZoneId.systemDefault(),
) : MediaDateWriter {
    private val exifFormatter = DateTimeFormatter.ofPattern("yyyy:MM:dd HH:mm:ss", Locale.US)
    // 小写 x：零偏移写成 "+00:00" 而不是 "Z"——EXIF 规范写作 ±HH:MM，有的第三方读取器不认 "Z"。
    private val offsetFormatter = DateTimeFormatter.ofPattern("xxx", Locale.US)

    internal data class WriteRequest(
        val item: MediaItem,
        val target: Instant,
    )

    private sealed interface FileWriteOutcome {
        data class Done(val result: ProcessingResult) : FileWriteOutcome

        data class Written(
            val mediaUri: Uri?,
            val target: Instant,
            val reasons: MutableList<String>,
        ) : FileWriteOutcome
    }

    private data class PendingGalleryCheck(
        val index: Int,
        val uri: Uri,
        val targetMillis: Long,
    )

    override suspend fun write(
        item: MediaItem,
        target: Instant,
        targets: EditTargets,
    ): ProcessingResult = writeBatch(listOf(WriteRequest(item, target)), targets) { _, _, _ -> }.first()

    /**
     * 批量写入 EXIF 与可选的文件时间戳，并将 MediaStore 图库日期校验合并为分块 `IN` 查询：
     * 所有文件并发写入后，整个批次共享一次图库轮询上限，避免逐项串行等待 1.5s。
     */
    internal suspend fun writeBatch(
        requests: List<WriteRequest>,
        targets: EditTargets,
        onItemCompleted: (completed: Int, total: Int, displayName: String) -> Unit,
    ): List<ProcessingResult> {
        if (requests.isEmpty()) return emptyList()
        val total = requests.size
        val completedCount = AtomicInteger(0)

        val outcomes =
            requests.mapConcurrent { _, request ->
                val outcome = writeFileAndRequestMediaUpdate(request.item, request.target, targets)
                onItemCompleted(completedCount.incrementAndGet(), total, request.item.displayName)
                outcome
            }

        val pendingGallery =
            outcomes.mapIndexedNotNull { index, outcome ->
                val written = outcome as? FileWriteOutcome.Written ?: return@mapIndexedNotNull null
                val uri = written.mediaUri ?: return@mapIndexedNotNull null
                PendingGalleryCheck(index = index, uri = uri, targetMillis = written.target.toEpochMilli())
            }.toMutableList()

        if (pendingGallery.isNotEmpty()) {
            val matched = batchCheckGalleryDates(pendingGallery)
            pendingGallery.removeAll { it.index in matched }
            var waited = 0L
            while (pendingGallery.isNotEmpty() && waited < GALLERY_UPDATE_TIMEOUT_MS) {
                delay(GALLERY_UPDATE_POLL_MS)
                waited += GALLERY_UPDATE_POLL_MS
                val newlyMatched = batchCheckGalleryDates(pendingGallery)
                pendingGallery.removeAll { it.index in newlyMatched }
            }
            for (unmatched in pendingGallery) {
                val written = outcomes[unmatched.index] as FileWriteOutcome.Written
                written.reasons += "图库中的拍摄日期未能更新"
            }
        }

        return outcomes.map { outcome ->
            when (outcome) {
                is FileWriteOutcome.Done -> outcome.result
                is FileWriteOutcome.Written ->
                    if (outcome.reasons.isEmpty()) {
                        ProcessingResult.Success
                    } else {
                        ProcessingResult.Partial(outcome.reasons.joinToString("，"))
                    }
            }
        }
    }

    private fun writeFileAndRequestMediaUpdate(
        item: MediaItem,
        target: Instant,
        targets: EditTargets,
    ): FileWriteOutcome {
        if (item.kind != MediaKind.IMAGE) {
            return FileWriteOutcome.Done(ProcessingResult.Skipped("仅支持图片 EXIF 写入"))
        }

        val uri = uriProvider(item)
        return try {
            val localTarget = target.atZone(zoneId)
            val date = exifFormatter.format(localTarget)
            // 偏移跟着解释时区一起写：之后（包括本应用自己）再读时按它还原真实时刻，
            // 不再依赖读取设备的时区。
            val offset = offsetFormatter.format(localTarget)
            val fields = targets.exifDateFields.ifEmpty { EditTargets.DefaultExifDateFields }
            var syncGpsTimestamps = false
            var gpsDate: String? = null
            var gpsTime: String? = null
            contentResolver.openFileDescriptor(uri, "rw")?.use { descriptor ->
                val exif = ExifInterface(descriptor.fileDescriptor)
                // 只改选中的时间标签及各自成对的偏移标签，避免未选中的时间与新偏移错配。
                fields.forEach { field ->
                    exif.setAttribute(field.dateTag(), date)
                    exif.setAttribute(field.offsetTag(), offset)
                }
                // 仅当原图已存在 GPS 时间戳时同步更新为 UTC，避免无 GPS 信息的照片被凭空写入 GPS 标签。
                val hasGpsTimestamp =
                    !exif.getAttribute(ExifInterface.TAG_GPS_DATESTAMP).isNullOrBlank() ||
                        !exif.getAttribute(ExifInterface.TAG_GPS_TIMESTAMP).isNullOrBlank()
                if (hasGpsTimestamp) {
                    val (formattedGpsDate, formattedGpsTime) = ExifTime.formatGpsUtc(target)
                    exif.setAttribute(ExifInterface.TAG_GPS_DATESTAMP, formattedGpsDate)
                    exif.setAttribute(ExifInterface.TAG_GPS_TIMESTAMP, formattedGpsTime)
                    syncGpsTimestamps = true
                    gpsDate = formattedGpsDate
                    gpsTime = formattedGpsTime
                }
                exif.saveAttributes()
            } ?: return FileWriteOutcome.Done(ProcessingResult.Failed("无法打开媒体写入描述符"))

            val verified = contentResolver.openFileDescriptor(uri, "r")?.use { descriptor ->
                val exif = ExifInterface(descriptor.fileDescriptor)
                val datesMatched = fields.all { field -> exif.getAttribute(field.dateTag()) == date }
                val gpsMatched =
                    !syncGpsTimestamps ||
                        (exif.getAttribute(ExifInterface.TAG_GPS_DATESTAMP) == gpsDate &&
                            exif.getAttribute(ExifInterface.TAG_GPS_TIMESTAMP) == gpsTime)
                datesMatched && gpsMatched
            } == true
            if (!verified) return FileWriteOutcome.Done(ProcessingResult.Failed("写入后校验失败"))

            val reasons = mutableListOf<String>()
            val isMedia = isMediaItemUri(uri)
            if (isMedia) {
                // 先尝试直接改媒体库里的拍摄日期（有的设备接受），改不动也不代表图库没更新：
                // Android 14 起这个值由 MediaProvider 按文件元数据推导，后续在批处理阶段统一回读校验。
                runCatching {
                    contentResolver.update(
                        uri,
                        ContentValues().apply {
                            put(MediaStore.MediaColumns.DATE_TAKEN, target.toEpochMilli())
                        },
                        null,
                        null,
                    )
                }
            }
            if (targets.fileModifiedTime) {
                // 优先用媒体库里的真实路径：相册选择器给的路径是系统内部副本，改了也没意义。
                val path = mediaFilePath(uri) ?: item.filePath
                if (path.isNullOrBlank()) {
                    reasons += "存储位置不支持同步文件修改时间"
                } else {
                    val file = File(path)
                    val updated = file.setLastModified(target.toEpochMilli())
                    if (!updated || kotlin.math.abs(file.lastModified() - target.toEpochMilli()) > 1000L) {
                        reasons += "文件修改时间未能同步"
                    }
                }
            }
            FileWriteOutcome.Written(
                mediaUri = if (isMedia) uri else null,
                target = target,
                reasons = reasons,
            )
        } catch (error: Exception) {
            FileWriteOutcome.Done(ProcessingResult.Failed(error.message ?: "EXIF 写入失败"))
        }
    }

    /**
     * 按集合分块批量查询 `DATE_TAKEN`，返回已确认匹配（或字段不可读/为空，不误报）的条目索引集合。
     */
    private fun batchCheckGalleryDates(pending: List<PendingGalleryCheck>): Set<Int> {
        val matched = HashSet<Int>(pending.size)
        val byCollection = LinkedHashMap<Uri, MutableList<Pair<PendingGalleryCheck, Long>>>()

        for (entry in pending) {
            val id = runCatching { ContentUris.parseId(entry.uri) }.getOrNull()
            val segments = entry.uri.pathSegments
            if (id == null || segments.size < 4) {
                matched += entry.index
                continue
            }
            val collectionUri =
                Uri.Builder()
                    .scheme(ContentResolver.SCHEME_CONTENT)
                    .authority(MediaStore.AUTHORITY)
                    .appendPath(segments[0])
                    .appendPath(segments[1])
                    .appendPath(segments[2])
                    .build()
            byCollection.getOrPut(collectionUri) { mutableListOf() }.add(entry to id)
        }

        for ((collectionUri, group) in byCollection) {
            // SQLite 绑定参数上限为 999，分块控制在 200 以内兼顾效率与兼容性。
            for (chunk in group.chunked(GALLERY_BATCH_QUERY_CHUNK_SIZE)) {
                val idToEntries = chunk.groupBy({ it.second }, { it.first })
                val placeholders = chunk.joinToString(",") { "?" }
                val args = chunk.map { it.second.toString() }.toTypedArray()
                val queriedTakenById = HashMap<Long, Long?>(chunk.size)
                val querySucceeded =
                    runCatching {
                        contentResolver.query(
                            collectionUri,
                            arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DATE_TAKEN),
                            "${MediaStore.MediaColumns._ID} IN ($placeholders)",
                            args,
                            null,
                        )?.use { cursor ->
                            while (cursor.moveToNext()) {
                                val rowId = cursor.getLong(0)
                                val taken = if (cursor.isNull(1)) null else cursor.getLong(1)
                                queriedTakenById[rowId] = taken
                            }
                        } != null
                    }.getOrDefault(false)

                if (!querySucceeded) {
                    // 读不到（无权或提供方不支持批量查）时不判定为失败，保持与原单条语义一致。
                    chunk.forEach { matched += it.first.index }
                    continue
                }

                for ((id, entries) in idToEntries) {
                    if (id !in queriedTakenById) {
                        entries.forEach { matched += it.index }
                        continue
                    }
                    val taken = queriedTakenById[id]
                    if (taken == null) {
                        entries.forEach { matched += it.index }
                        continue
                    }
                    for (entry in entries) {
                        // EXIF 只精确到秒，容一秒再比较，避免因为毫秒位不同而误报。
                        if (kotlin.math.abs(taken - entry.targetMillis) <= 1000L) {
                            matched += entry.index
                        }
                    }
                }
            }
        }
        return matched
    }

    /** 媒体库记录的真实文件路径；相册选择器的条目也能靠它绕开内部副本路径。 */
    private fun mediaFilePath(uri: android.net.Uri): String? {
        if (!isMediaItemUri(uri)) return null
        return runCatching {
            contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.DATA), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getString(0)?.takeIf { it.isNotBlank() } else null
            }
        }.getOrNull()
    }
    private fun ExifDateField.dateTag(): String =
        when (this) {
            ExifDateField.DATETIME_ORIGINAL -> ExifInterface.TAG_DATETIME_ORIGINAL
            ExifDateField.DATETIME_DIGITIZED -> ExifInterface.TAG_DATETIME_DIGITIZED
            ExifDateField.DATETIME -> ExifInterface.TAG_DATETIME
        }

    private fun ExifDateField.offsetTag(): String =
        when (this) {
            ExifDateField.DATETIME_ORIGINAL -> ExifInterface.TAG_OFFSET_TIME_ORIGINAL
            ExifDateField.DATETIME_DIGITIZED -> ExifInterface.TAG_OFFSET_TIME_DIGITIZED
            ExifDateField.DATETIME -> ExifInterface.TAG_OFFSET_TIME
        }
}

/** 等媒体库跟上文件改动的轮询间隔与等待上限。 */
private const val GALLERY_UPDATE_POLL_MS = 300L
private const val GALLERY_UPDATE_TIMEOUT_MS = 1500L
private const val GALLERY_BATCH_QUERY_CHUNK_SIZE = 200

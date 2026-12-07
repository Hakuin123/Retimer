// SPDX-FileCopyrightText: 2026 白隐Hakuin
//
// SPDX-License-Identifier: GPL-3.0-only

package dev.hk256.retimer.media

import android.content.ContentResolver
import android.content.ContentUris
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.core.net.toUri
import dev.hk256.retimer.core.MediaItem
import dev.hk256.retimer.core.MediaKind
import java.time.Instant
import java.util.Collections
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

class MediaStoreRepository(
    private val contentResolver: ContentResolver,
) {
    /** 媒体条目地址：优先用条目自带的地址，否则按类型和 id 拼出来。 */
    fun uriFor(item: MediaItem): android.net.Uri {
        item.sourceUri?.let { return it.toUri() }
        val collection = when (item.kind) {
            MediaKind.IMAGE -> MediaStore.Images.Media.getContentUri("external")
            MediaKind.VIDEO -> MediaStore.Video.Media.getContentUri("external")
        }
        return ContentUris.withAppendedId(collection, item.id.toLong())
    }

    /**
     * 从任意 content:// URI 读出一个媒体条目。
     *
     * 整个读取不允许抛异常：相册选择器（picker）的 URI 只授予一组受限列的读取，
     * 各设备对越权列的处理不一致（返回 null 或直接抛异常），任何一个查询失败
     * 都不应该让选择媒体这一步整个崩掉。
     */
    fun mediaFromUri(uri: Uri): MediaItem? = runCatching {
        // 对 MediaStore URI 先合并成单次查询，减少跨进程 Binder 往返；
        // 若遇到只读受限列被拒（如 picker URI），再回退到受限列 + getType 分步读取。
        if (uri.authority == MediaStore.AUTHORITY) {
            queryMediaStoreItem(uri)?.let { return it }
        }
        val name = contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (index >= 0 && cursor.moveToFirst()) cursor.getString(index) else null
        } ?: uri.lastPathSegment ?: return null
        val mime = runCatching { contentResolver.getType(uri) }.getOrNull() ?: return null
        val kind = kindForMime(mime) ?: return null
        // 时间查询失败（例如 picker URI 上查受限列被拒）只丢时间，不丢这个条目本身。
        val mediaStoreTimes = if (uri.authority == MediaStore.AUTHORITY) {
            runCatching {
                contentResolver.query(
                    uri,
                    arrayOf(MediaStore.MediaColumns.DATE_TAKEN, MediaStore.MediaColumns.DATE_MODIFIED, MediaStore.MediaColumns.DATA),
                    null,
                    null,
                    null,
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        Triple(
                            cursor.getLong(0).takeIf { it > 0L }?.let(Instant::ofEpochMilli),
                            cursor.getLong(1).takeIf { it > 0L }?.let(Instant::ofEpochSecond),
                            cursor.getString(2),
                        )
                    } else null
                }
            }.getOrNull()
        } else null
        MediaItem(uri.toString(), name, kind, mime, mediaStoreTimes?.first, mediaStoreTimes?.second, uri.toString(), mediaStoreTimes?.third)
    }.getOrNull()

    private fun queryMediaStoreItem(uri: Uri): MediaItem? =
        runCatching {
            contentResolver.query(
                uri,
                arrayOf(
                    OpenableColumns.DISPLAY_NAME,
                    MediaStore.MediaColumns.MIME_TYPE,
                    MediaStore.MediaColumns.DATE_TAKEN,
                    MediaStore.MediaColumns.DATE_MODIFIED,
                    MediaStore.MediaColumns.DATA,
                ),
                null,
                null,
                null,
            )?.use { cursor ->
                if (!cursor.moveToFirst()) return@use null
                val name = cursor.getString(0)?.takeIf { it.isNotBlank() } ?: uri.lastPathSegment ?: return@use null
                val mime = cursor.getString(1)?.takeIf { it.isNotBlank() } ?: return@use null
                val kind = kindForMime(mime) ?: return@use null
                val taken = if (cursor.isNull(2)) null else cursor.getLong(2).takeIf { it > 0L }?.let(Instant::ofEpochMilli)
                val modified = if (cursor.isNull(3)) null else cursor.getLong(3).takeIf { it > 0L }?.let(Instant::ofEpochSecond)
                val dataPath = if (cursor.isNull(4)) null else cursor.getString(4)
                MediaItem(uri.toString(), name, kind, mime, taken, modified, uri.toString(), dataPath)
            }
        }.getOrNull()

    private fun kindForMime(mime: String): MediaKind? =
        when {
            mime.startsWith("image/", ignoreCase = true) -> MediaKind.IMAGE
            mime.startsWith("video/", ignoreCase = true) -> MediaKind.VIDEO
            else -> null
        }

    suspend fun mediaFromTree(treeUri: Uri): List<MediaItem> {
        val result = Collections.synchronizedList(mutableListOf<MediaItem>())
        val rootDocumentId = DocumentsContract.getTreeDocumentId(treeUri)
        val semaphore = Semaphore(IO_PARALLELISM)

        fun CoroutineScope.visit(parentDocumentId: String) {
            launch {
                val subDirs = mutableListOf<String>()
                val localItems = mutableListOf<MediaItem>()
                semaphore.withPermit {
                    val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocumentId)
                    // 个别文档提供方查询会抛异常：跳过这个目录，不让整次读取崩掉。
                    val cursor = runCatching {
                        contentResolver.query(
                            childrenUri,
                            arrayOf(
                                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                                DocumentsContract.Document.COLUMN_MIME_TYPE,
                                DocumentsContract.Document.COLUMN_LAST_MODIFIED,
                            ),
                            null,
                            null,
                            null,
                        )
                    }.getOrNull() ?: return@withPermit
                    cursor.use {
                        runCatching {
                            val idIndex = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                            val nameIndex = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                            val mimeIndex = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE)
                            val modifiedIndex = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                            while (cursor.moveToNext()) {
                                val documentId = cursor.getString(idIndex) ?: continue
                                val name = cursor.getString(nameIndex) ?: continue
                                val mime = cursor.getString(mimeIndex) ?: continue
                                if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                                    subDirs += documentId
                                    continue
                                }
                                val kind = kindForMime(mime) ?: continue
                                val uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, documentId)
                                val modified = cursor.getLong(modifiedIndex).takeIf { it > 0L }?.let(Instant::ofEpochMilli)
                                localItems += MediaItem(uri.toString(), name, kind, mime, null, modified, uri.toString())
                            }
                        }
                    }
                }
                if (localItems.isNotEmpty()) {
                    result.addAll(localItems)
                }
                subDirs.forEach { childId -> visit(childId) }
            }
        }

        coroutineScope {
            visit(rootDocumentId)
        }
        return result
    }
}

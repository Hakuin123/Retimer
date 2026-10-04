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
     * 从任意 content:// URI 读出一个媒体条目（只有文件名、类型这些 URI 自己就能给出的信息）。
     *
     * 元数据列（拍摄日期、真实路径）一律交给 [enrichFromMediaItem] 反查媒体库：
     * 两边都查会重复，而且只能读到「URI 恰好愿意给的」那一部分——相册选择器的地址能给出拍摄日期、
     * SAF 的文档地址一概读不到，同一个应用里两条入口就会得出不一样的结果。
     *
     * 整个读取不允许抛异常：相册选择器（picker）的 URI 只授予一组受限列的读取，
     * 各设备对越权列的处理不一致（返回 null 或直接抛异常），任何一个查询失败
     * 都不应该让选择媒体这一步整个崩掉。
     */
    fun mediaFromUri(uri: Uri): MediaItem? = runCatching {
        val name = contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (index >= 0 && cursor.moveToFirst()) cursor.getString(index) else null
        } ?: uri.lastPathSegment ?: return null
        val mime = runCatching { contentResolver.getType(uri) }.getOrNull() ?: return null
        val kind = when {
            mime.startsWith("image/", ignoreCase = true) -> MediaKind.IMAGE
            mime.startsWith("video/", ignoreCase = true) -> MediaKind.VIDEO
            else -> return null
        }
        MediaItem(uri.toString(), name, kind, mime, null, null, uri.toString())
    }.getOrNull()

    /**
     * 用媒体库条目补全信息：文件名、拍摄日期、真实路径。
     *
     * 三条入口拿到的列差别很大——相册选择器只给受限列（文件名还是系统合成的
     * `<媒体id>.<扩展名>`），SAF 的文档 URI 上媒体库的列一概查不到（拍摄日期直接是空的）。
     * 所以选入之后统一反查一次媒体库：界面上的「当前」时间、按元数据取候选值、以及同步文件
     * 修改时间要用的真实路径，全都依赖它。候选地址由 [MediaStoreUris.gallerySources] 按可靠
     * 程度排好，逐个试到能读出为止。
     *
     * 查不到（文件不在媒体库里、没有读取权限、字段为空）时保留原值，不影响选入。
     */
    fun enrichFromMediaItem(item: MediaItem, sources: List<GalleryColumnSource>): MediaItem {
        var result = item
        for (source in sources) {
            val values = queryGalleryColumns(source.uri) ?: continue
            result =
                result.copy(
                    displayName =
                        values.displayName?.takeIf { source.nameTrusted } ?: result.displayName,
                    metadataTime = result.metadataTime ?: values.dateTaken,
                    fileModifiedTime = result.fileModifiedTime ?: values.dateModified,
                    filePath = result.filePath ?: values.filePath,
                )
        }
        return result
    }

    /** 读一条媒体库记录里能补全的列；读不到返回 null（换下一条地址再试）。 */
    private fun queryGalleryColumns(uri: Uri): GalleryColumns? =
        runCatching {
            contentResolver.query(
                uri,
                arrayOf(
                    MediaStore.MediaColumns.DISPLAY_NAME,
                    MediaStore.MediaColumns.DATE_TAKEN,
                    MediaStore.MediaColumns.DATE_MODIFIED,
                    MediaStore.MediaColumns.DATA,
                ),
                null,
                null,
                null,
            )?.use { cursor ->
                if (!cursor.moveToFirst()) {
                    null
                } else {
                    // 列为 NULL 时 getLong 会给出 0，用 > 0 一并挡掉。
                    GalleryColumns(
                        displayName = cursor.getString(0)?.takeIf { it.isNotBlank() },
                        dateTaken = cursor.getLong(1).takeIf { it > 0L }?.let(Instant::ofEpochMilli),
                        dateModified = cursor.getLong(2).takeIf { it > 0L }?.let(Instant::ofEpochSecond),
                        filePath = cursor.getString(3)?.takeIf { it.isNotBlank() },
                    )
                }
            }
        }.getOrNull()

    /** 媒体库里一条记录能补全的列。 */
    private data class GalleryColumns(
        val displayName: String?,
        val dateTaken: Instant?,
        val dateModified: Instant?,
        val filePath: String?,
    )

    fun mediaFromTree(treeUri: Uri): List<MediaItem> {
        val result = mutableListOf<MediaItem>()
        val rootDocumentId = DocumentsContract.getTreeDocumentId(treeUri)

        fun visit(parentDocumentId: String) {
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
            }.getOrNull() ?: return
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
                            visit(documentId)
                            continue
                        }
                        val kind = when {
                            mime.startsWith("image/", ignoreCase = true) -> MediaKind.IMAGE
                            mime.startsWith("video/", ignoreCase = true) -> MediaKind.VIDEO
                            else -> continue
                        }
                        val uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, documentId)
                        val modified = cursor.getLong(modifiedIndex).takeIf { it > 0L }?.let(Instant::ofEpochMilli)
                        result += MediaItem(uri.toString(), name, kind, mime, null, modified, uri.toString())
                    }
                }
            }
        }

        visit(rootDocumentId)
        return result
    }
}

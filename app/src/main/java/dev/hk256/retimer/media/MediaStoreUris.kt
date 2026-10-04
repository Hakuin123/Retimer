// SPDX-FileCopyrightText: 2026 白隐Hakuin
//
// SPDX-License-Identifier: GPL-3.0-only

package dev.hk256.retimer.media

import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.provider.MediaStore

/**
 * 把各种来源的媒体 URI 统一转换成 MediaStore 的“媒体条目 URI”。
 *
 * [MediaStore.createWriteRequest] 只接受形如
 * `content://media/<volume>/{images|video|audio}/media/<id>` 的 URI，也就是按 _ID
 * 指向具体媒体条目的地址；MediaProvider 侧（MediaProvider#createRequest）会逐个校验，
 * 不满足时报 `IllegalArgumentException: All requested items must be Media items`。
 *
 * 而界面上三个选媒体入口拿到的 URI 都不是这个形式：
 * - 系统相册选择器（photo picker）：`content://media/picker/<user>/<authority>/media/<id>`，
 *   authority 同样是 `media`，所以只靠 authority 判断会误以为是合法 URI，实际它是只读 URI；
 * - 文件选择器 / 文件夹选择器（SAF）：`content://<documents-provider>/...`。
 *
 * 所以请求写入授权之前必须先在这里做转换。
 */
class MediaStoreUris(context: Context) {

    private val context = context.applicationContext
    private val resolver: ContentResolver = this.context.contentResolver

    /**
     * 把原始 URI 转换成 MediaStore 的媒体条目 URI；无法转换时返回 null，
     * 调用方应改为直接写文件（SAF 授权）或提示用户。
     *
     * @param filePath 已知的文件绝对路径，作为最后的兜底查询依据。
     */
    fun resolve(raw: Uri?, filePath: String? = null): Uri? {
        if (raw != null) {
            if (isMediaItemUri(raw)) return raw
            if (isPickerUri(raw)) {
                pickerUriToMediaItemUri(raw)?.let { return it }
            } else {
                documentUriToMediaItemUri(raw)?.let { return it }
            }
        }
        return filePath?.takeIf { it.isNotBlank() }?.let(::mediaItemUriForPath)
    }

    /** photo picker 的 URI：`content://media/picker/<user>/<authority>/media/<id>`。 */
    fun isPickerUri(uri: Uri?): Boolean =
        uri != null &&
            uri.authority == MediaStore.AUTHORITY &&
            uri.pathSegments.firstOrNull() == PICKER_SEGMENT

    /**
     * 读拍摄日期、真实文件名这类元数据时要查的地址，按可靠程度排好。
     *
     * 为什么不复用 [resolve]：那条路要把地址换成 images/video 集合的媒体条目地址（写入授权
     * 只认这种形式），途中用到「按大小 + 拍摄时间 + 宽高」的启发式匹配；读元数据不需要这么强的
     * 地址，直接查这一行更好——不然一次启发式失败会把日期也一起丢掉。
     *
     * 三种地址各有所长：
     * 1. [MediaStore.getMediaUri] 的等价地址（SAF 文档地址）：它会把应用对该文档地址已有的
     *    访问权限一并带过来（见其说明），所以即使没有「照片和视频」权限也能读这一行；
     * 2. [resolve] 的结果：唯一能给出媒体条目地址的；
     * 3. 原始地址：相册选择器的地址本身就能读出拍摄日期（picker 的列白名单里有 DATE_TAKEN）。
     *
     * [GalleryColumnSource.nameTrusted] 说明这个地址给出的文件名能不能信：相册选择器的文件名是
     * `PickerDbFacade#getDisplayNameSql` 合成的 `<媒体id>.<扩展名>`，拿它当文件名等于把 `41.mp4`
     * 显示给用户，所以只能从它那里取日期，不能取名字。
     */
    fun gallerySources(raw: Uri?): List<GalleryColumnSource> {
        val uri = raw ?: return emptyList()
        val picker = isPickerUri(uri)
        val resolved = resolve(uri)
        val sources = mutableListOf<GalleryColumnSource>()
        if (!picker) {
            runCatching { MediaStore.getMediaUri(context, uri) }.getOrNull()
                ?.let { sources += GalleryColumnSource(it, nameTrusted = true) }
        }
        resolved?.let { sources += GalleryColumnSource(it, nameTrusted = true) }
        if (picker) {
            resolved?.let { sources += GalleryColumnSource(it, nameTrusted = false) }
            sources += GalleryColumnSource(uri, nameTrusted = false)
        } else {
            sources += GalleryColumnSource(uri, nameTrusted = true)
        }
        return sources.distinctBy { it.uri }
    }

    /**
     * photo picker 的 URI 只授予读取权限，系统也没有提供它到媒体库条目的转换
     * （[MediaStore.getMediaUri] 只支持 SAF 的文档 URI），所以它根本不能用于请求写入授权。
     *
     * 三条线索按可靠程度依次试：
     * 1. `_data`：本地媒体上它指向真实路径（部分设备会脱敏，就跳过）；
     * 2. 文件名里的媒体 id：picker 给的文件名是合成的 `<媒体id>.<扩展名>`
     *    （`PickerDbFacade#getDisplayNameSql` 用 `IFNULL(cloud_id, local_id)` 拼出来），
     *    本地媒体上这个 id 就是媒体库行号——**这是最稳的一条**，因为它不依赖任何易变的列；
     * 3. 按「大小 + 拍摄时间 + 类型 + 宽高」反查唯一匹配的条目（需要 picker 缓存与媒体库一致，
     *    文件被改过之后不一定还对得上）。
     *
     * 三条线索都要再回媒体库核对一遍（大小、类型、行号存在），宁可放弃也不改错文件。
     * `_data` 与文件名哪条先成功就用哪条，不用大小判断，免得把两条独立线索纠缠在一起。
     */
    private fun pickerUriToMediaItemUri(uri: Uri): Uri? {
        queryString(uri, MediaStore.MediaColumns.DATA)
            ?.takeIf { it.isNotBlank() }
            ?.let { path -> mediaItemUriForPath(path)?.let { return it } }
        pickerMediaId(uri)?.let { return it }
        return mediaItemUriForPickerColumns(uri)
    }

    /**
     * 用 picker 文件名里的媒体 id 找回媒体库条目。
     *
     * 媒体 id 可能是云媒体提供方给的 id（非数字），那种情况的文件不走媒体库，放弃。
     * 找回来的条目必须与 picker 报的大小、类型一致：名字里的数字恰好是别的媒体时不能认。
     */
    private fun pickerMediaId(uri: Uri): Uri? {
        val id = queryString(uri, MediaStore.MediaColumns.DISPLAY_NAME)?.substringBefore('.')?.toLongOrNull()
            ?: return null
        val mime = queryString(uri, MediaStore.MediaColumns.MIME_TYPE) ?: return null
        val size = queryLong(uri, MediaStore.MediaColumns.SIZE) ?: return null
        return mediaItemUriForId(id, mime, size)
    }

    /** 按行号取媒体条目地址，并核对类型与大小确实对得上。 */
    private fun mediaItemUriForId(id: Long, mime: String, size: Long): Uri? =
        runCatching {
            val collection =
                when {
                    mime.startsWith("image/", ignoreCase = true) -> IMAGES_SEGMENT
                    mime.startsWith("video/", ignoreCase = true) -> VIDEO_SEGMENT
                    mime.startsWith("audio/", ignoreCase = true) -> AUDIO_SEGMENT
                    else -> return@runCatching null
                }
            resolver.query(
                MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL),
                arrayOf(MediaStore.Files.FileColumns._ID, MediaStore.Files.FileColumns.MEDIA_TYPE),
                "${MediaStore.Files.FileColumns._ID} = ? AND ${MediaStore.MediaColumns.SIZE} = ?",
                arrayOf(id.toString(), size.toString()),
                null,
            )?.use { cursor ->
                if (!cursor.moveToFirst()) return@use null
                if (mediaCollectionFor(cursor.getInt(1)) != collection) return@use null
                mediaItemUri(MediaStore.VOLUME_EXTERNAL, collection, cursor.getLong(0))
            }
        }.getOrNull()

    private fun mediaItemUriForPickerColumns(uri: Uri): Uri? {
        val info = pickerItemInfo(uri) ?: return null
        val size = info.size ?: return null

        val conditions = mutableListOf(
            "${MediaStore.Files.FileColumns.MEDIA_TYPE} IN (?, ?)",
            "${MediaStore.MediaColumns.SIZE} = ?",
        )
        val arguments = mutableListOf(
            MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE.toString(),
            MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO.toString(),
            size.toString(),
        )
        info.dateTaken?.let {
            conditions += "${MediaStore.MediaColumns.DATE_TAKEN} = ?"
            arguments += it.toString()
        }
        info.mimeType?.let {
            conditions += "${MediaStore.MediaColumns.MIME_TYPE} = ?"
            arguments += it
        }
        info.width?.let {
            conditions += "${MediaStore.MediaColumns.WIDTH} = ?"
            arguments += it.toString()
        }
        info.height?.let {
            conditions += "${MediaStore.MediaColumns.HEIGHT} = ?"
            arguments += it.toString()
        }

        return runCatching {
            resolver.query(
                MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL),
                arrayOf(MediaStore.Files.FileColumns._ID, MediaStore.Files.FileColumns.MEDIA_TYPE),
                conditions.joinToString(" AND "),
                arguments.toTypedArray(),
                null,
            )?.use { cursor ->
                // 只有唯一匹配才敢用：宁可报错，也不能改到别的媒体上。
                if (cursor.count != 1) return@use null
                cursor.moveToFirst()
                val collection = mediaCollectionFor(cursor.getInt(1)) ?: return@use null
                mediaItemUri(MediaStore.VOLUME_EXTERNAL, collection, cursor.getLong(0))
            }
        }.getOrNull()
    }

    private fun pickerItemInfo(uri: Uri): PickerItemInfo? =
        runCatching {
            resolver.query(uri, PICKER_COLUMNS, null, null, null)?.use { cursor ->
                if (!cursor.moveToFirst()) return@use null
                PickerItemInfo(
                    size = cursor.longOrNull(0),
                    dateTaken = cursor.longOrNull(1),
                    mimeType = cursor.stringOrNull(2),
                    width = cursor.intOrNull(3),
                    height = cursor.intOrNull(4),
                )
            }
        }.getOrNull()

    /**
     * SAF 的文档 URI 交给 [MediaStore.getMediaUri] 转换。它返回的是 files 集合
     * （`content://media/<volume>/file/<id>`），仍然不是媒体条目，需要再按 media_type
     * 换成对应的媒体集合。files / images / video 共用同一张表的 _ID，可以直接改写路径。
     */
    private fun documentUriToMediaItemUri(uri: Uri): Uri? {
        val converted = runCatching { MediaStore.getMediaUri(context, uri) }.getOrNull() ?: return null
        if (isMediaItemUri(converted)) return converted
        val mediaType = queryInt(converted, MediaStore.Files.FileColumns.MEDIA_TYPE) ?: return null
        val collection = mediaCollectionFor(mediaType) ?: return null
        val id = runCatching { ContentUris.parseId(converted) }.getOrNull() ?: return null
        return mediaItemUri(volumeOf(converted), collection, id)
    }

    /** 用文件绝对路径在媒体库中查回 _ID。 */
    private fun mediaItemUriForPath(path: String): Uri? =
        runCatching {
            resolver.query(
                MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL),
                arrayOf(MediaStore.Files.FileColumns._ID, MediaStore.Files.FileColumns.MEDIA_TYPE),
                "${MediaStore.Files.FileColumns.DATA} = ?",
                arrayOf(path),
                null,
            )?.use { cursor ->
                while (cursor.moveToNext()) {
                    val collection = mediaCollectionFor(cursor.getInt(1)) ?: continue
                    return@use mediaItemUri(MediaStore.VOLUME_EXTERNAL, collection, cursor.getLong(0))
                }
                null
            }
        }.getOrNull()

    private fun mediaCollectionFor(mediaType: Int): String? =
        when (mediaType) {
            MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE -> IMAGES_SEGMENT
            MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO -> VIDEO_SEGMENT
            MediaStore.Files.FileColumns.MEDIA_TYPE_AUDIO -> AUDIO_SEGMENT
            else -> null
        }

    private fun volumeOf(uri: Uri): String =
        uri.pathSegments.firstOrNull()?.takeIf { it.isNotBlank() } ?: MediaStore.VOLUME_EXTERNAL

    private fun mediaItemUri(volume: String, collection: String, id: Long): Uri =
        Uri.Builder()
            .scheme(ContentResolver.SCHEME_CONTENT)
            .authority(MediaStore.AUTHORITY)
            .appendPath(volume)
            .appendPath(collection)
            .appendPath(MEDIA_SEGMENT)
            .appendPath(id.toString())
            .build()

    private fun queryString(uri: Uri, column: String): String? = queryValue(uri, column) { it.getString(0) }

    private fun queryLong(uri: Uri, column: String): Long? =
        queryValue(uri, column) { if (it.isNull(0)) null else it.getLong(0) }

    private fun queryInt(uri: Uri, column: String): Int? =
        queryValue(uri, column) { if (it.isNull(0)) null else it.getInt(0) }

    private fun <T> queryValue(uri: Uri, column: String, read: (Cursor) -> T?): T? =
        runCatching {
            resolver.query(uri, arrayOf(column), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) read(cursor) else null
            }
        }.getOrNull()

    private fun Cursor.longOrNull(index: Int): Long? = if (isNull(index)) null else getLong(index)

    private fun Cursor.intOrNull(index: Int): Int? = if (isNull(index)) null else getInt(index)

    private fun Cursor.stringOrNull(index: Int): String? = if (isNull(index)) null else getString(index)

    /** photo picker 允许查询的列（`PickerMediaColumns`），与 [PICKER_COLUMNS] 顺序一致。 */
    private data class PickerItemInfo(
        val size: Long?,
        val dateTaken: Long?,
        val mimeType: String?,
        val width: Int?,
        val height: Int?,
    )

    private companion object {
        const val PICKER_SEGMENT = "picker"
        const val IMAGES_SEGMENT = "images"
        const val VIDEO_SEGMENT = "video"
        const val AUDIO_SEGMENT = "audio"

        val PICKER_COLUMNS = arrayOf(
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.DATE_TAKEN,
            MediaStore.MediaColumns.MIME_TYPE,
            MediaStore.MediaColumns.WIDTH,
            MediaStore.MediaColumns.HEIGHT,
        )
    }
}

/** `content://media/<volume>/<collection>/media/<id>` 共 4 段。 */
private const val MEDIA_ITEM_SEGMENT_COUNT = 4
private const val MEDIA_SEGMENT = "media"
private val MEDIA_COLLECTIONS = setOf("images", "video", "audio")

/**
 * 一个可以查媒体库列的地址。
 *
 * [nameTrusted] 为 false 时只能从它取日期等列，不能取文件名：相册选择器给的文件名是合成的
 * `<媒体id>.<扩展名>`，不是真实文件名。
 */
data class GalleryColumnSource(val uri: Uri, val nameTrusted: Boolean)

/**
 * 是否是可以直接交给 [MediaStore.createWriteRequest] 的媒体条目 URI，
 * 也就是 `content://media/<volume>/<collection>/media/<id>`。
 *
 * 卷名不做限制：同一个媒体在相册选择器那条路线上是 `external`，
 * 在 [MediaStore.getMediaUri]（SAF 选中的文件）那条路线上是 `external_primary`。
 */
internal fun isMediaItemUri(uri: Uri?): Boolean {
    if (uri == null || uri.scheme != ContentResolver.SCHEME_CONTENT) return false
    if (uri.authority != MediaStore.AUTHORITY) return false
    val segments = uri.pathSegments
    if (segments.size != MEDIA_ITEM_SEGMENT_COUNT) return false
    if (segments[1] !in MEDIA_COLLECTIONS) return false
    if (segments[2] != MEDIA_SEGMENT) return false
    return segments[3].toLongOrNull() != null
}

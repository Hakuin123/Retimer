// SPDX-FileCopyrightText: 2026 白隐Hakuin
//
// SPDX-License-Identifier: GPL-3.0-only

package dev.hk256.retimer.media

import android.content.ContentResolver
import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import dev.hk256.retimer.core.ExifTime
import dev.hk256.retimer.core.IsoBmffDate
import dev.hk256.retimer.core.MediaItem
import dev.hk256.retimer.core.MediaKind
import java.time.Instant
import java.time.ZoneId

/**
 * 从文件元数据里读拍摄时间。
 *
 * EXIF 的日期时间按「裸时间 + OFFSET_TIME」成对还原（见 [ExifTime]）：带偏移时得到
 * 拍摄地的真实时刻，与设备时区无关；没写偏移的旧文件才按 [zoneId]（一般是设备时区）解释。
 *
 * 视频没有 EXIF，读的是容器里的日期（`mvhd` 的 creation_time）——与扫描器算 `DATE_TAKEN`
 * 用的是同一个字段（见 [IsoBmffDate]）。
 *
 * @param zoneId 无偏移信息时解释裸时间用的时区。
 */
class MediaMetadataReader(
    context: Context,
    private val zoneId: ZoneId = ZoneId.systemDefault(),
) {
    private val context = context.applicationContext
    private val contentResolver: ContentResolver = this.context.contentResolver

    /** 按媒体类型读取文件里的拍摄时间；读不到返回 null。 */
    fun readTime(item: MediaItem, uri: Uri): Instant? =
        when (item.kind) {
            MediaKind.IMAGE -> readImageTime(uri)
            MediaKind.VIDEO -> readVideoTime(uri)
        }

    private fun readImageTime(uri: Uri): Instant? = runCatching {
        contentResolver.openFileDescriptor(uri, "r")?.use { descriptor ->
            val exif = ExifInterface(descriptor.fileDescriptor)
            // 裸时间与其偏移按标签成对取：ORIGINAL 对 ORIGINAL，DIGITIZED 对 DIGITIZED，
            // 免得「DATETIME + ORIGINAL 的偏移」这种跨标签错配把时间对错。
            sequenceOf(
                ExifInterface.TAG_DATETIME_ORIGINAL to ExifInterface.TAG_OFFSET_TIME_ORIGINAL,
                ExifInterface.TAG_DATETIME_DIGITIZED to ExifInterface.TAG_OFFSET_TIME_DIGITIZED,
                ExifInterface.TAG_DATETIME to ExifInterface.TAG_OFFSET_TIME,
            ).mapNotNull { (dateTag, offsetTag) ->
                exif.getAttribute(dateTag)?.let { date ->
                    ExifTime.parse(date, zoneId, exif.getAttribute(offsetTag))
                }
            }.firstOrNull()
        }
    }.getOrNull()

    /**
     * 视频容器的拍摄时间（METADATA_KEY_DATE）。
     *
     * `MediaMetadataRetriever` 正是扫描器算 `DATE_TAKEN` 用的那条路径，所以这里读到的值与
     * 图库显示的日期一致；字符串格式与取舍交给 [IsoBmffDate]（与 MediaProvider 同一套）。
     */
    private fun readVideoTime(uri: Uri): Instant? {
        // 优先把地址交给 MediaMetadataRetriever 自己解析：它认得各种 content:// 地址
        // （SAF 的文档 URI、云盘提供方等），会自己处理打开方式与不可寻址的管道。
        val resolved =
            runCatching {
                MediaMetadataRetriever().use { retriever ->
                    retriever.setDataSource(context, uri)
                    IsoBmffDate.parse(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DATE))
                }
            }.getOrNull()
        return resolved ?: readVideoTimeFromDescriptor(uri)
    }

    /** 兜底：直接把文件描述符交给 MediaMetadataRetriever（要求描述符可寻址）。 */
    private fun readVideoTimeFromDescriptor(uri: Uri): Instant? = runCatching {
        contentResolver.openFileDescriptor(uri, "r")?.use { descriptor ->
            MediaMetadataRetriever().use { retriever ->
                retriever.setDataSource(descriptor.fileDescriptor)
                IsoBmffDate.parse(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DATE))
            }
        }
    }.getOrNull()
}

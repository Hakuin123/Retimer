// SPDX-FileCopyrightText: 2026 白隐Hakuin
//
// SPDX-License-Identifier: GPL-3.0-only

package dev.hk256.retimer.media

import android.content.ContentResolver
import androidx.exifinterface.media.ExifInterface
import dev.hk256.retimer.core.EditTargets
import dev.hk256.retimer.core.MediaDateWriter
import dev.hk256.retimer.core.MediaItem
import dev.hk256.retimer.core.MediaKind
import dev.hk256.retimer.core.ProcessingResult
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

class ExifImageDateWriter(
    private val contentResolver: ContentResolver,
    private val uriProvider: (MediaItem) -> android.net.Uri,
    private val zoneId: ZoneId = ZoneId.systemDefault(),
) : MediaDateWriter {
    private val exifFormatter = DateTimeFormatter.ofPattern("yyyy:MM:dd HH:mm:ss", Locale.US)
    // 小写 x：零偏移写成 "+00:00" 而不是 "Z"——EXIF 规范写作 ±HH:MM，有的第三方读取器不认 "Z"。
    private val offsetFormatter = DateTimeFormatter.ofPattern("xxx", Locale.US)

    override suspend fun write(
        item: MediaItem,
        target: Instant,
        targets: EditTargets,
    ): ProcessingResult {
        if (item.kind != MediaKind.IMAGE) return ProcessingResult.Skipped("仅支持图片 EXIF 写入")

        val uri = uriProvider(item)
        return try {
            val localTarget = target.atZone(zoneId)
            val date = exifFormatter.format(localTarget)
            // 偏移跟着解释时区一起写：之后（包括本应用自己）再读时按它还原真实时刻，
            // 不再依赖读取设备的时区。
            val offset = offsetFormatter.format(localTarget)
            contentResolver.openFileDescriptor(uri, "rw")?.use { descriptor ->
                val exif = ExifInterface(descriptor.fileDescriptor)
                exif.setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, date)
                exif.setAttribute(ExifInterface.TAG_DATETIME_DIGITIZED, date)
                exif.setAttribute(ExifInterface.TAG_DATETIME, date)
                exif.setAttribute(ExifInterface.TAG_OFFSET_TIME_ORIGINAL, offset)
                exif.setAttribute(ExifInterface.TAG_OFFSET_TIME_DIGITIZED, offset)
                exif.setAttribute(ExifInterface.TAG_OFFSET_TIME, offset)
                exif.saveAttributes()
            } ?: return ProcessingResult.Failed("无法打开媒体写入描述符")

            val verified = contentResolver.openFileDescriptor(uri, "r")?.use { descriptor ->
                val exif = ExifInterface(descriptor.fileDescriptor)
                exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL) == date
            } == true
            if (!verified) return ProcessingResult.Failed("写入后校验失败")

            val reasons = mutableListOf<String>()
            contentResolver.awaitGalleryDate(uri, target)?.let(reasons::add)
            if (targets.fileModifiedTime) {
                contentResolver.syncFileModifiedTime(item, uri, target)?.let(reasons::add)
            }
            if (reasons.isEmpty()) ProcessingResult.Success else ProcessingResult.Partial(reasons.joinToString("，"))
        } catch (error: Exception) {
            ProcessingResult.Failed(error.message ?: "EXIF 写入失败")
        }
    }
}

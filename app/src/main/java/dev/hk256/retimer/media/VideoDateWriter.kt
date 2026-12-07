// SPDX-FileCopyrightText: 2026 白隐Hakuin
//
// SPDX-License-Identifier: GPL-3.0-only

package dev.hk256.retimer.media

import android.content.ContentResolver
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.system.Os
import dev.hk256.retimer.core.EditTargets
import dev.hk256.retimer.core.IsoBmffDate
import dev.hk256.retimer.core.MediaDateWriter
import dev.hk256.retimer.core.MediaItem
import dev.hk256.retimer.core.MediaKind
import dev.hk256.retimer.core.Mp4ByteReader
import dev.hk256.retimer.core.Mp4HeaderLocator
import dev.hk256.retimer.core.Mp4MovieHeader
import dev.hk256.retimer.core.ProcessingResult
import java.io.IOException
import java.nio.ByteBuffer
import java.time.Instant
import java.time.temporal.ChronoUnit

/**
 * 视频的日期写入：改写 ISO-BMFF（MP4/MOV/3GP 系）容器 `moov/mvhd` 里的拍摄时间。
 *
 * 只改数据库没用——`DATE_TAKEN` 不在 MediaProvider 的 `sMutableColumns` 里，应用写入会被
 * 丢弃并触发重扫（见 `MediaProvider#updateInternal` 的 "Column values controlled by media
 * scanner aren't writable by apps..."）；而重扫时扫描器又从 `MediaMetadataRetriever` 的
 * METADATA_KEY_DATE 取日期，那个值来自 Stagefright 解析的 `mvhd` creation_time。所以和图片
 * 写 EXIF 一样，只有改成文件本身才作数。
 *
 * 其他容器（MKV/WebM/AVI/TS…）没有可靠且可改写的对等字段，暂时什么都不动：直接跳过并说明原因。
 */
class VideoDateWriter(
    private val contentResolver: ContentResolver,
    private val uriProvider: (MediaItem) -> android.net.Uri,
) : MediaDateWriter {
    override suspend fun write(
        item: MediaItem,
        target: Instant,
        targets: EditTargets,
    ): ProcessingResult {
        if (item.kind != MediaKind.VIDEO) return ProcessingResult.Skipped("仅支持视频")

        val uri = uriProvider(item)
        if (!isIsoBmff(item)) return ProcessingResult.Skipped("该视频格式暂不支持修改拍摄日期")

        return try {
            patchMovieHeaderTime(uri, target)
            val reasons = mutableListOf<String>()
            // 容器里的日期读回来才算数：要跟扫描器看的是同一个字段。
            if (readMovieHeaderTime(uri)?.truncatedTo(ChronoUnit.SECONDS) !=
                target.truncatedTo(ChronoUnit.SECONDS)
            ) {
                reasons += "视频容器中的拍摄日期未能确认"
            }
            // 文件已经变了，MediaProvider 会重新扫描；等它把 DATE_TAKEN 算成新值。
            contentResolver.awaitGalleryDate(uri, target)?.let(reasons::add)
            if (targets.fileModifiedTime) {
                contentResolver.syncFileModifiedTime(item, uri, target)?.let(reasons::add)
            }
            if (reasons.isEmpty()) ProcessingResult.Success else ProcessingResult.Partial(reasons.joinToString("，"))
        } catch (error: Exception) {
            ProcessingResult.Failed(error.message ?: "视频日期写入失败")
        }
    }

    /** 原地覆盖 `mvhd` 以及各条轨道 `tkhd`/`mdia/mdhd` 的 creation_time 与 modification_time，文件长度不变。 */
    private fun patchMovieHeaderTime(uri: Uri, target: Instant) {
        val descriptor = contentResolver.openFileDescriptor(uri, "rw")
            ?: throw IllegalStateException("无法打开媒体写入描述符")
        descriptor.use {
            val header = locateMovieHeader(it) ?: throw IllegalStateException("视频里没有可写入的拍摄时间字段")
            val encoded = header.encodeTime(target)
                ?: throw IllegalArgumentException("目标时间超出该视频能表示的范围")
            // 预编码各轨道/媒体头字段，确保写盘前完成校验；同一文件内不同 box 版本可能不同，各自按自身宽度编码。
            val extraPatches = header.extraTimeFields.mapNotNull { field ->
                field.encode(target)?.let { bytes -> field.offset to bytes }
            }
            it.write(header.creationTime.offset, encoded)
            it.write(header.modificationTime.offset, encoded)
            for ((offset, bytes) in extraPatches) {
                it.write(offset, bytes)
            }
        }
    }

    /**
     * 读容器里的 creation_time。
     *
     * 直接读字节，不走 MediaMetadataRetriever：校验的是「刚写进去的字节在不在」，
     * 不经过任何解码器缓存，失败时给出的「未能确认」才有意义。
     */
    private fun readMovieHeaderTime(uri: Uri): Instant? = runCatching {
        contentResolver.openFileDescriptor(uri, "r")?.use { descriptor ->
            val header = locateMovieHeader(descriptor) ?: return@use null
            val seconds = header.creationTime.read(Mp4ByteReader { offset, length -> descriptor.read(offset, length) })
                ?: return@use null
            Instant.ofEpochSecond(seconds - IsoBmffDate.EPOCH_OFFSET_SECONDS)
        }
    }.getOrNull()

    private fun locateMovieHeader(descriptor: ParcelFileDescriptor): Mp4MovieHeader? {
        val size = descriptor.size() ?: return null
        return Mp4HeaderLocator.locate(Mp4ByteReader { offset, length -> descriptor.read(offset, length) }, size)
    }

    /** 容器格式只看类型，类型缺失才退到扩展名：改错格式会写坏文件。 */
    private fun isIsoBmff(item: MediaItem): Boolean {
        val mime = item.mimeType.lowercase()
        if (mime in ISO_BMFF_MIME_TYPES) return true
        if (mime.startsWith("video/")) return false
        return item.displayName.substringAfterLast('.', "").lowercase() in ISO_BMFF_EXTENSIONS
    }
}

/**
 * 用带位置的 `pread`/`pwrite` 读写同一个文件描述符。
 *
 * 不用 `FileInputStream`/`FileOutputStream` 包一层：它们各自持有描述符并在对象回收时关闭它，
 * 与 [ParcelFileDescriptor] 的生命周期叠在一起容易变成双重关闭。带位置读写也不依赖共享的
 * 文件偏移，读写可以随便交错。
 */
private fun ParcelFileDescriptor.size(): Long? =
    runCatching { Os.fstat(fileDescriptor).st_size.takeIf { it > 0L } }.getOrNull()

private fun ParcelFileDescriptor.read(offset: Long, length: Int): ByteArray? =
    runCatching {
        val buffer = ByteBuffer.allocate(length)
        var total = 0
        while (buffer.hasRemaining()) {
            val count = Os.pread(fileDescriptor, buffer, offset + total)
            if (count <= 0) return@runCatching null
            total += count
        }
        buffer.array()
    }.getOrNull()

private fun ParcelFileDescriptor.write(offset: Long, bytes: ByteArray) {
    val buffer = ByteBuffer.wrap(bytes)
    var total = 0
    while (buffer.hasRemaining()) {
        val count = Os.pwrite(fileDescriptor, buffer, offset + total)
        if (count <= 0) throw IOException("写入视频日期失败")
        total += count
    }
}

/** 能改写 `mvhd` 的容器：ISO-BMFF 家族。 */
private val ISO_BMFF_MIME_TYPES =
    setOf("video/mp4", "video/quicktime", "video/x-m4v", "video/3gpp", "video/3gpp2")

private val ISO_BMFF_EXTENSIONS = setOf("mp4", "m4v", "mov", "3gp", "3g2")

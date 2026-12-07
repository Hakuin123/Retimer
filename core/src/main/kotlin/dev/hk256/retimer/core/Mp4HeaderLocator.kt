// SPDX-FileCopyrightText: 2026 白隐Hakuin
//
// SPDX-License-Identifier: GPL-3.0-only

package dev.hk256.retimer.core

import java.time.Instant

/**
 * 按绝对偏移读取字节；调用方适配文件通道或内存数组。
 *
 * 越界、读不满 [size] 个字节、底层 IO 失败都返回 null，由调用方当作「这里没有可用的数据」。
 */
fun interface Mp4ByteReader {
    fun read(offset: Long, size: Int): ByteArray?
}

/** MP4 时间头（`mvhd` / `tkhd` / `mdhd`）里一个时间字段的位置与宽度（v0 是 4 字节，v1 是 8 字节）。 */
data class Mp4TimeField(val offset: Long, val width: Int) {
    /** 读出这个字段此刻的值（1904 纪元秒）；读不到返回 null。 */
    fun read(reader: Mp4ByteReader): Long? {
        val bytes = reader.read(offset, width) ?: return null
        var value = 0L
        for (byte in bytes) {
            val next = byte.toLong() and 0xFF
            if (value > (Long.MAX_VALUE - next) shr 8) return null
            value = (value shl 8) or next
        }
        return value
    }

    /**
     * 把 [instant] 编码成 [width] 字节的「1904 纪元秒」。
     *
     * 超出这个版本能表示的范围（v0 只有 32 位）时返回 null，让调用方报错或跳过而不是写坏文件。
     */
    fun encode(instant: Instant): ByteArray? {
        val seconds =
            runCatching { Math.addExact(instant.epochSecond, IsoBmffDate.EPOCH_OFFSET_SECONDS) }.getOrNull()
                ?: return null
        if (seconds < 0L) return null
        return when (width) {
            4 -> if (seconds <= U32_MAX) bytesOf(seconds, 4) else null
            8 -> bytesOf(seconds, 8)
            else -> null
        }
    }
}

/**
 * `moov` 中需要同步改写的时间字段集合。
 *
 * [creationTime]/[modificationTime] 对应 `moov/mvhd`（Android 扫描器与 MediaMetadataRetriever
 * 读取的基准）；[extraTimeFields] 收集每条 `trak` 下的 `tkhd` 与 `mdia/mdhd` 时间字段，
 * 一并原地覆写可避免导入桌面端、macOS 相册或专业剪辑软件后轨道时间与主头不一致。
 */
data class Mp4MovieHeader(
    val creationTime: Mp4TimeField,
    val modificationTime: Mp4TimeField,
    val extraTimeFields: List<Mp4TimeField> = emptyList(),
) {
    /** `mvhd` 两个字段同宽：都由 mvhd 的版本决定。 */
    val fieldWidth: Int get() = creationTime.width

    /** 所有要覆写的时间字段（先 `mvhd`，再各轨道的 `tkhd`/`mdhd`）。 */
    val allTimeFields: List<Mp4TimeField>
        get() = listOf(creationTime, modificationTime) + extraTimeFields

    /**
     * 把 [instant] 编码成 [fieldWidth] 字节的「1904 纪元秒」。
     *
     * 超出这个版本能表示的范围（v0 只有 32 位）时返回 null，让调用方报错而不是写坏文件。
     */
    fun encodeTime(instant: Instant): ByteArray? = creationTime.encode(instant)
}

/**
 * 在 ISO-BMFF 文件里定位 `moov/mvhd` 以及各条 `trak` 下 `tkhd`/`mdia/mdhd` 的时间字段。
 *
 * 只读出 box 头与各时间头的前几字节，不改动文件；偏移交给调用方去原地覆盖，文件长度不变。
 */
object Mp4HeaderLocator {
    private const val BOX_HEADER_SIZE = 8L
    private const val EXTENDED_BOX_HEADER_SIZE = 16L

    /** 一个 box 至少要 8 字节的头。 */
    private const val MIN_FILE_SIZE = BOX_HEADER_SIZE

    /** 畸形文件可能让 box 链无限走下去，给每个容器层一个上限。 */
    private const val MAX_BOXES = 64

    /**
     * 找到 `moov` 下的 `mvhd` 与各条 `trak` 的 `tkhd`/`mdia/mdhd` 时间字段；
     * 找不到 `mvhd`（不是 ISO-BMFF、文件损坏、只有 `moof`）返回 null。
     *
     * [fileSize] 是文件的真实长度，用来判断 box 是否越界。
     */
    fun locate(reader: Mp4ByteReader, fileSize: Long): Mp4MovieHeader? {
        if (fileSize < MIN_FILE_SIZE) return null
        var offset = 0L
        var scanned = 0
        while (offset + BOX_HEADER_SIZE <= fileSize && scanned < MAX_BOXES) {
            val box = readBox(reader, offset, fileSize) ?: return null
            scanned++
            if (box.type == MOOV) return findMovieHeader(reader, box)
            offset = box.end
        }
        return null
    }

    private fun findMovieHeader(reader: Mp4ByteReader, moov: Box): Mp4MovieHeader? {
        var movieTimes: Pair<Mp4TimeField, Mp4TimeField>? = null
        val extraFields = mutableListOf<Mp4TimeField>()
        forEachChildBox(reader, moov) { box ->
            when (box.type) {
                MVHD -> if (movieTimes == null) {
                    movieTimes = parseTimeHeader(reader, box)
                }
                TRAK -> collectTrackTimeFields(reader, box, extraFields)
            }
        }
        val (creation, modification) = movieTimes ?: return null
        return Mp4MovieHeader(creation, modification, extraFields)
    }

    /** 收集单条 `trak` 内的 `tkhd` 与 `mdia/mdhd` 时间字段；异常或缺失的子 box 静默跳过，不影响主头写入。 */
    private fun collectTrackTimeFields(
        reader: Mp4ByteReader,
        trak: Box,
        out: MutableList<Mp4TimeField>,
    ) {
        var tkhdFound = false
        var mdhdFound = false
        forEachChildBox(reader, trak) { box ->
            when (box.type) {
                TKHD -> if (!tkhdFound) {
                    parseTimeHeader(reader, box)?.let { (creation, modification) ->
                        out += creation
                        out += modification
                        tkhdFound = true
                    }
                }
                MDIA -> if (!mdhdFound) {
                    findMediaHeader(reader, box)?.let { (creation, modification) ->
                        out += creation
                        out += modification
                        mdhdFound = true
                    }
                }
            }
            if (tkhdFound && mdhdFound) return
        }
    }

    private fun findMediaHeader(reader: Mp4ByteReader, mdia: Box): Pair<Mp4TimeField, Mp4TimeField>? {
        forEachChildBox(reader, mdia) { box ->
            if (box.type == MDHD) return parseTimeHeader(reader, box)
        }
        return null
    }

    private inline fun forEachChildBox(
        reader: Mp4ByteReader,
        container: Box,
        action: (Box) -> Unit,
    ) {
        var offset = container.payloadStart
        var scanned = 0
        while (offset + BOX_HEADER_SIZE <= container.end && scanned < MAX_BOXES) {
            val box = readBox(reader, offset, container.end) ?: return
            scanned++
            action(box)
            offset = box.end
        }
    }

    /**
     * `mvhd` / `tkhd` / `mdhd` 均为 FullBox，开头布局完全一致：1 字节版本 + 3 字节标志，
     * 其后紧跟 creation_time 与 modification_time（v0 各宽 4 字节，v1 各宽 8 字节）。
     */
    private fun parseTimeHeader(reader: Mp4ByteReader, box: Box): Pair<Mp4TimeField, Mp4TimeField>? {
        val head = reader.read(box.payloadStart, 4) ?: return null
        val width =
            when (head[0].toInt()) {
                0 -> 4
                1 -> 8
                else -> return null
            }
        val creation = box.payloadStart + 4
        val modification = creation + width
        if (modification + width > box.end) return null
        return Mp4TimeField(creation, width) to Mp4TimeField(modification, width)
    }

    /** box 头：4 字节大小 + 4 字节类型；大小为 1 时后接 8 字节扩展大小，为 0 时延伸到 [limit]。 */
    private fun readBox(reader: Mp4ByteReader, offset: Long, limit: Long): Box? {
        if (offset + BOX_HEADER_SIZE > limit) return null
        val header = reader.read(offset, BOX_HEADER_SIZE.toInt()) ?: return null
        val type = String(header, 4, 4, Charsets.US_ASCII)
        val declared = u32(header, 0)
        val size: Long
        val headerSize: Long
        when {
            declared == 1L -> {
                if (offset + EXTENDED_BOX_HEADER_SIZE > limit) return null
                val extended = reader.read(offset + BOX_HEADER_SIZE, 8) ?: return null
                val large = u64(extended, 0) ?: return null
                size = large
                headerSize = EXTENDED_BOX_HEADER_SIZE
            }
            declared == 0L -> {
                size = limit - offset
                headerSize = BOX_HEADER_SIZE
            }
            else -> {
                size = declared
                headerSize = BOX_HEADER_SIZE
            }
        }
        if (size < headerSize) return null
        val end = runCatching { Math.addExact(offset, size) }.getOrNull() ?: return null
        if (end > limit) return null
        return Box(type, payloadStart = offset + headerSize, end = end)
    }

    private data class Box(val type: String, val payloadStart: Long, val end: Long)

    private fun u32(bytes: ByteArray, offset: Int): Long =
        ((bytes[offset].toLong() and 0xFF) shl 24) or
            ((bytes[offset + 1].toLong() and 0xFF) shl 16) or
            ((bytes[offset + 2].toLong() and 0xFF) shl 8) or
            (bytes[offset + 3].toLong() and 0xFF)

    /** 64 位无符号数超出 Long 能表示的范围（不会出现在真实文件里）时返回 null。 */
    private fun u64(bytes: ByteArray, offset: Int): Long? {
        var value = 0L
        for (index in 0 until 8) {
            val byte = bytes[offset + index].toLong() and 0xFF
            if (value > (Long.MAX_VALUE - byte) shr 8) return null
            value = (value shl 8) or byte
        }
        return value
    }

    private const val MOOV = "moov"
    private const val MVHD = "mvhd"
    private const val TRAK = "trak"
    private const val TKHD = "tkhd"
    private const val MDIA = "mdia"
    private const val MDHD = "mdhd"
}

private const val U32_MAX = 0xFFFF_FFFFL

private fun bytesOf(value: Long, width: Int): ByteArray =
    ByteArray(width) { index -> ((value shr (8 * (width - 1 - index))) and 0xFF).toByte() }

// SPDX-FileCopyrightText: 2026 白隐Hakuin
//
// SPDX-License-Identifier: GPL-3.0-only

package dev.hk256.retimer.core

import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

private const val BOX_HEADER = 8
private const val EXTENDED_BOX_HEADER = 16

/** mvhd 里 version + flags 占 4 字节，其后才是两个时间字段。 */
private const val VERSION_FLAGS = 4

private const val FTYP_SIZE = 20
private const val MDAT_SIZE = 40

private fun u32Bytes(value: Long): ByteArray =
    ByteArray(4) { index -> ((value shr (8 * (3 - index))) and 0xFF).toByte() }

private fun u64Bytes(value: Long): ByteArray =
    ByteArray(8) { index -> ((value shr (8 * (7 - index))) and 0xFF).toByte() }

private fun u32At(bytes: ByteArray, offset: Int): Long =
    ((bytes[offset].toLong() and 0xFF) shl 24) or
        ((bytes[offset + 1].toLong() and 0xFF) shl 16) or
        ((bytes[offset + 2].toLong() and 0xFF) shl 8) or
        (bytes[offset + 3].toLong() and 0xFF)

private fun box(type: String, payload: ByteArray): ByteArray =
    u32Bytes((BOX_HEADER + payload.size).toLong()) + type.toByteArray(Charsets.US_ASCII) + payload

private fun bigSizeBox(type: String, payload: ByteArray): ByteArray =
    u32Bytes(1L) +
        type.toByteArray(Charsets.US_ASCII) +
        u64Bytes((EXTENDED_BOX_HEADER + payload.size).toLong()) +
        payload

private fun ftyp(): ByteArray = box("ftyp", "isom".toByteArray(Charsets.US_ASCII) + ByteArray(8))

private fun mdat(): ByteArray = box("mdat", ByteArray(MDAT_SIZE - BOX_HEADER))

private fun mvhdPayload(version: Int): ByteArray =
    ByteArray(4).also { it[0] = version.toByte() } +
        (if (version == 0) ByteArray(8) else ByteArray(16)) +
        ByteArray(8)

/** tkhd 与 mdhd 同为 FullBox，flags 在 tkhd 中通常非零（如 0x000003），用于验证覆写不会破坏标志位。 */
private fun tkhdPayload(version: Int, flags: Int = 0x000003): ByteArray =
    byteArrayOf(
        version.toByte(),
        ((flags shr 16) and 0xFF).toByte(),
        ((flags shr 8) and 0xFF).toByte(),
        (flags and 0xFF).toByte(),
    ) +
        (if (version == 0) ByteArray(8) else ByteArray(16)) +
        ByteArray(12)

private fun mdhdPayload(version: Int): ByteArray =
    ByteArray(4).also { it[0] = version.toByte() } +
        (if (version == 0) ByteArray(8) else ByteArray(16)) +
        ByteArray(8)

private fun trakBox(tkhdVersion: Int, mdhdVersion: Int): ByteArray =
    box(
        "trak",
        box("tkhd", tkhdPayload(tkhdVersion)) +
            box("edts", ByteArray(8)) +
            box("mdia", box("mdhd", mdhdPayload(mdhdVersion)) + box("hdlr", ByteArray(12))),
    )

private fun arrayReader(bytes: ByteArray): Mp4ByteReader =
    Mp4ByteReader { offset, size ->
        if (offset < 0 || size < 0 || offset + size > bytes.size) {
            null
        } else {
            bytes.copyOfRange(offset.toInt(), offset.toInt() + size)
        }
    }

class Mp4HeaderLocatorTest {
    @Test
    fun locatesMovieHeaderInFaststartFile() {
        // 常见 faststart 布局：ftyp 后紧跟 moov，mvhd 是 moov 的第一个子 box。
        val file = faststartFile(version = 0)

        val header = assertNotNull(Mp4HeaderLocator.locate(arrayReader(file), file.size.toLong()))

        val mvhdPayloadStart = FTYP_SIZE + BOX_HEADER + BOX_HEADER + VERSION_FLAGS
        assertEquals(4, header.fieldWidth)
        assertEquals(mvhdPayloadStart.toLong(), header.creationTime.offset)
        assertEquals((mvhdPayloadStart + 4).toLong(), header.modificationTime.offset)
    }

    @Test
    fun locatesMovieHeaderAtEndOfFile() {
        // 未做 faststart 的文件把 moov 放在 mdat 之后。
        val file = ftyp() + mdat() + box("moov", box("mvhd", mvhdPayload(0)))

        val header = assertNotNull(Mp4HeaderLocator.locate(arrayReader(file), file.size.toLong()))

        val mvhdPayloadStart = FTYP_SIZE + MDAT_SIZE + BOX_HEADER + BOX_HEADER + VERSION_FLAGS
        assertEquals(mvhdPayloadStart.toLong(), header.creationTime.offset)
    }

    @Test
    fun versionOneFieldsAreEightBytesWide() {
        val file = faststartFile(version = 1)

        val header = assertNotNull(Mp4HeaderLocator.locate(arrayReader(file), file.size.toLong()))

        assertEquals(8, header.fieldWidth)
        assertEquals(header.creationTime.offset + 8, header.modificationTime.offset)
    }

    @Test
    fun extendedSizeMovieBoxIsFollowed() {
        // 顶层 box 用 64 位 largesize（size == 1）声明大小时也要能跳过它。
        val file = ftyp() + bigSizeBox("moov", box("mvhd", mvhdPayload(0)))

        val header = assertNotNull(Mp4HeaderLocator.locate(arrayReader(file), file.size.toLong()))

        val mvhdPayloadStart = FTYP_SIZE + EXTENDED_BOX_HEADER + BOX_HEADER + VERSION_FLAGS
        assertEquals(mvhdPayloadStart.toLong(), header.creationTime.offset)
    }

    @Test
    fun movieHeaderIsFoundAfterSiblingBoxes() {
        val udta = box("udta", ByteArray(12))
        val file = ftyp() + box("moov", udta + box("mvhd", mvhdPayload(0)))

        val header = assertNotNull(Mp4HeaderLocator.locate(arrayReader(file), file.size.toLong()))

        val mvhdPayloadStart = FTYP_SIZE + BOX_HEADER + udta.size + BOX_HEADER + VERSION_FLAGS
        assertEquals(mvhdPayloadStart.toLong(), header.creationTime.offset)
    }

    @Test
    fun boxExtendingToEndOfFileIsAccepted() {
        // size == 0 表示这个 box 一直延伸到文件结尾。
        val file =
            ftyp() +
                ByteArray(4) +
                "moov".toByteArray(Charsets.US_ASCII) +
                box("mvhd", mvhdPayload(0))

        val header = assertNotNull(Mp4HeaderLocator.locate(arrayReader(file), file.size.toLong()))

        val mvhdPayloadStart = FTYP_SIZE + BOX_HEADER + BOX_HEADER + VERSION_FLAGS
        assertEquals(mvhdPayloadStart.toLong(), header.creationTime.offset)
    }

    @Test
    fun filesWithoutMovieHeaderReturnNull() {
        val noMovieHeader = ftyp() + box("moov", box("trak", ByteArray(8)))
        assertNull(Mp4HeaderLocator.locate(arrayReader(noMovieHeader), noMovieHeader.size.toLong()))

        val ftypOnly = ftyp()
        assertNull(Mp4HeaderLocator.locate(arrayReader(ftypOnly), ftypOnly.size.toLong()))

        assertNull(Mp4HeaderLocator.locate(arrayReader(ByteArray(0)), 0L))
    }

    @Test
    fun truncatedFileReturnsNull() {
        val file = faststartFile(version = 0)
        // 把 moov 声明的大小截掉一半：box 越界，不能凭残缺数据下结论。
        val truncated = file.copyOfRange(0, FTYP_SIZE + BOX_HEADER + BOX_HEADER + VERSION_FLAGS + 4)
        assertNull(Mp4HeaderLocator.locate(arrayReader(truncated), truncated.size.toLong()))
    }

    @Test
    fun readerFailureReturnsNull() {
        assertNull(Mp4HeaderLocator.locate(Mp4ByteReader { _, _ -> null }, 1024L))
    }

    @Test
    fun encodedTimePatchesBackIntoTheFile() {
        val file = faststartFile(version = 0)
        val header = assertNotNull(Mp4HeaderLocator.locate(arrayReader(file), file.size.toLong()))
        val target = Instant.parse("2024-01-31T13:45:59Z")

        val encoded = assertNotNull(header.encodeTime(target))
        assertEquals(4, encoded.size)
        encoded.copyInto(file, header.creationTime.offset.toInt())
        encoded.copyInto(file, header.modificationTime.offset.toInt())

        // 容器里存的是 1904 纪元秒；写入端就是原地覆盖这两个字段。
        val expected = target.epochSecond + IsoBmffDate.EPOCH_OFFSET_SECONDS
        assertEquals(expected, u32At(file, header.creationTime.offset.toInt()))
        assertEquals(expected, u32At(file, header.modificationTime.offset.toInt()))
        assertContentEquals(
            encoded,
            file.copyOfRange(header.creationTime.offset.toInt(), header.creationTime.offset.toInt() + 4),
        )
    }

    @Test
    fun versionOneEncodesEightBytes() {
        val file = faststartFile(version = 1)
        val header = assertNotNull(Mp4HeaderLocator.locate(arrayReader(file), file.size.toLong()))

        val encoded = assertNotNull(header.encodeTime(Instant.parse("2024-01-31T13:45:59Z")))

        assertEquals(8, encoded.size)
        assertEquals(0, encoded[0])
        assertEquals(0, encoded[3])
    }

    @Test
    fun versionZeroRejectsTimesBeyondThirtyTwoBits() {
        val file = faststartFile(version = 0)
        val header = assertNotNull(Mp4HeaderLocator.locate(arrayReader(file), file.size.toLong()))

        // 32 位字段装不下 2100 年（2040 年前后就会溢出）。
        assertNull(header.encodeTime(Instant.parse("2100-01-01T00:00:00Z")))
        assertNotNull(header.encodeTime(Instant.parse("2038-01-01T00:00:00Z")))
    }

    @Test
    fun versionOneAcceptsFarFutureTimes() {
        val file = faststartFile(version = 1)
        val header = assertNotNull(Mp4HeaderLocator.locate(arrayReader(file), file.size.toLong()))

        assertNotNull(header.encodeTime(Instant.parse("2100-01-01T00:00:00Z")))
    }

    @Test
    fun fieldValueCanBeReadBack() {
        val file = faststartFile(version = 0)
        val header = assertNotNull(Mp4HeaderLocator.locate(arrayReader(file), file.size.toLong()))
        val target = Instant.parse("2024-01-31T13:45:59Z")
        val expected = target.epochSecond + IsoBmffDate.EPOCH_OFFSET_SECONDS

        assertNotNull(header.encodeTime(target)).copyInto(file, header.creationTime.offset.toInt())

        assertEquals(expected, header.creationTime.read(arrayReader(file)))
        assertEquals(0L, header.modificationTime.read(arrayReader(file)))
    }

    @Test
    fun versionOneFieldValueCanBeReadBack() {
        val file = faststartFile(version = 1)
        val header = assertNotNull(Mp4HeaderLocator.locate(arrayReader(file), file.size.toLong()))
        val target = Instant.parse("2024-01-31T13:45:59Z")

        val encoded = assertNotNull(header.encodeTime(target))
        encoded.copyInto(file, header.modificationTime.offset.toInt())

        assertEquals(
            target.epochSecond + IsoBmffDate.EPOCH_OFFSET_SECONDS,
            header.modificationTime.read(arrayReader(file)),
        )
    }

    @Test
    fun fieldReadFailureReturnsNull() {
        val header = Mp4TimeField(offset = 1024L, width = 4)
        assertNull(header.read(arrayReader(ByteArray(8))))
    }

    @Test
    fun locatesAndPatchesTrackAndMediaHeadersAcrossMultipleTracks() {
        val mvhd = box("mvhd", mvhdPayload(0))
        val videoTrak = trakBox(tkhdVersion = 0, mdhdVersion = 0)
        val audioTrak = trakBox(tkhdVersion = 0, mdhdVersion = 0)
        val file = ftyp() + box("moov", mvhd + videoTrak + audioTrak) + mdat()
        val originalSize = file.size

        val header = assertNotNull(Mp4HeaderLocator.locate(arrayReader(file), file.size.toLong()))

        // 2 条轨道 × (tkhd 2 个字段 + mdhd 2 个字段) = 8 个附加字段，加上 mvhd 共 10 个字段。
        assertEquals(8, header.extraTimeFields.size)
        assertEquals(10, header.allTimeFields.size)

        val target = Instant.parse("2024-01-31T13:45:59Z")
        val expected = target.epochSecond + IsoBmffDate.EPOCH_OFFSET_SECONDS
        for (field in header.allTimeFields) {
            assertNotNull(field.encode(target)).copyInto(file, field.offset.toInt())
        }

        assertEquals(originalSize, file.size)
        for (field in header.allTimeFields) {
            assertEquals(expected, field.read(arrayReader(file)))
        }
        // 验证第一条轨道 tkhd 的 3 字节 flags（0x000003）未被覆写破坏。
        val firstTkhdFlagsOffset = header.extraTimeFields[0].offset.toInt() - 3
        assertContentEquals(byteArrayOf(0, 0, 3), file.copyOfRange(firstTkhdFlagsOffset, firstTkhdFlagsOffset + 3))
    }

    @Test
    fun mixedVersionTrackHeadersUseTheirOwnWidths() {
        val file =
            ftyp() +
                box(
                    "moov",
                    box("mvhd", mvhdPayload(1)) +
                        trakBox(tkhdVersion = 0, mdhdVersion = 1),
                ) +
                mdat()

        val header = assertNotNull(Mp4HeaderLocator.locate(arrayReader(file), file.size.toLong()))

        assertEquals(8, header.fieldWidth)
        assertEquals(listOf(4, 4, 8, 8), header.extraTimeFields.map { it.width })

        // 2100 年超出 32 位上限：v1 字段可正常编码，v0 字段返回 null 不写坏数据。
        val farFuture = Instant.parse("2100-01-01T00:00:00Z")
        assertNotNull(header.encodeTime(farFuture))
        assertNull(header.extraTimeFields[0].encode(farFuture))
        assertNull(header.extraTimeFields[1].encode(farFuture))
        assertNotNull(header.extraTimeFields[2].encode(farFuture))
        assertNotNull(header.extraTimeFields[3].encode(farFuture))
    }

    @Test
    fun locatesTracksAppearingBeforeMovieHeader() {
        val file =
            ftyp() +
                box(
                    "moov",
                    trakBox(tkhdVersion = 0, mdhdVersion = 0) +
                        box("mvhd", mvhdPayload(0)),
                )

        val header = assertNotNull(Mp4HeaderLocator.locate(arrayReader(file), file.size.toLong()))

        assertEquals(4, header.extraTimeFields.size)
        assertEquals(6, header.allTimeFields.size)
    }

    @Test
    fun skipsInvalidTrackHeaderWithoutFailingMovieHeader() {
        val badTrak = box("trak", box("tkhd", tkhdPayload(version = 2)) + box("udta", ByteArray(8)))
        val goodTrak = trakBox(tkhdVersion = 0, mdhdVersion = 0)
        val file = ftyp() + box("moov", box("mvhd", mvhdPayload(0)) + badTrak + goodTrak)

        val header = assertNotNull(Mp4HeaderLocator.locate(arrayReader(file), file.size.toLong()))

        // 畸形轨道被跳过，主头与后续正常轨道仍完整定位。
        assertEquals(4, header.extraTimeFields.size)
    }

    @Test
    fun locatesTrackHeadersInsideExtendedSizeBoxes() {
        val extendedMdia = bigSizeBox("mdia", box("mdhd", mdhdPayload(1)))
        val extendedTrak = bigSizeBox("trak", box("tkhd", tkhdPayload(1)) + extendedMdia)
        val file = ftyp() + box("moov", box("mvhd", mvhdPayload(0)) + extendedTrak)

        val header = assertNotNull(Mp4HeaderLocator.locate(arrayReader(file), file.size.toLong()))

        assertEquals(4, header.fieldWidth)
        assertEquals(listOf(8, 8, 8, 8), header.extraTimeFields.map { it.width })
    }

    private fun faststartFile(version: Int): ByteArray =
        ftyp() + box("moov", box("mvhd", mvhdPayload(version))) + mdat()
}

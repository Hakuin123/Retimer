// SPDX-FileCopyrightText: 2026 白隐Hakuin
//
// SPDX-License-Identifier: GPL-3.0-only

package dev.hk256.retimer.core

import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset

/**
 * ISO-BMFF（MP4/MOV/3GP 系）容器里的时间换算。
 *
 * 容器的 `mvhd` 把 creation_time/modification_time 记成「1904-01-01 00:00:00 UTC 起的秒数」，
 * Android 侧由 Stagefright 的 `MPEG4Extractor#convertTimeToDate` 换成
 * `yyyyMMdd'T'HHmmss[.SSS]Z` 交给 `MediaMetadataRetriever` 的 METADATA_KEY_DATE；
 * MediaProvider 扫描视频时正是读它来算 MediaStore 的 DATE_TAKEN。
 */
object IsoBmffDate {
    /** 1904-01-01 00:00:00 UTC 与 1970-01-01 00:00:00 UTC 之间的秒数。 */
    const val EPOCH_OFFSET_SECONDS: Long = 2_082_844_800L

    /** 容器时间字符串：秒之前的部分固定，毫秒可有可无，之后的多余字符（如 `Z`）忽略。 */
    private val compact =
        Regex("""^(\d{4})(\d{2})(\d{2})T(\d{2})(\d{2})(\d{2})(?:\.(\d+))?""")

    /**
     * 把 METADATA_KEY_DATE 那样的字符串换算成 [Instant]；认不出来时返回 null。
     *
     * 1970 年之前的结果一律当作「没有日期」——`mvhd` 里 creation_time 为 0 是「未设置」的
     * 哨兵，换算出来正是 1904 年；MediaProvider 也做同样的丢弃（`parseOptionalDate` 只接受
     * 正值），不丢的话图库和界面对同一个文件会给出不一样的结论。
     */
    fun parse(value: String?): Instant? {
        val text = value?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val instant = parseCompact(text) ?: parseIso(text) ?: return null
        return instant.takeIf { it.toEpochMilli() > 0L }
    }

    private fun parseCompact(text: String): Instant? {
        val match = compact.find(text) ?: return null
        val values = match.groupValues
        return runCatching {
            val fraction = values[7]
            val nanos = if (fraction.isEmpty()) 0 else fraction.take(9).padEnd(9, '0').toInt()
            LocalDateTime
                .of(
                    values[1].toInt(),
                    values[2].toInt(),
                    values[3].toInt(),
                    values[4].toInt(),
                    values[5].toInt(),
                    values[6].toInt(),
                )
                .withNano(nanos)
                .toInstant(ZoneOffset.UTC)
        }.getOrNull()
    }

    /** 兜底：别的解码器可能给出标准 ISO-8601 时间串。 */
    private fun parseIso(text: String): Instant? = runCatching { Instant.parse(text) }.getOrNull()
}

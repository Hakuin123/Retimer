// SPDX-FileCopyrightText: 2026 白隐Hakuin
//
// SPDX-License-Identifier: GPL-3.0-only

package dev.hk256.retimer.core

import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class IsoBmffDateTest {
    @Test
    fun millisFormatIsParsedAsUtc() {
        // Stagefright 固定输出这个形式：mvhd 的时间按 UTC 记，末尾的 Z 只是标记。
        assertEquals(
            Instant.parse("2024-01-31T13:45:59.000Z"),
            IsoBmffDate.parse("20240131T134559.000Z"),
        )
    }

    @Test
    fun trailingZerosInFractionBecomeMilliseconds() {
        assertEquals(
            Instant.parse("2024-01-31T13:45:59.100Z"),
            IsoBmffDate.parse("20240131T134559.100Z"),
        )
    }

    @Test
    fun formatWithoutMillisIsAccepted() {
        assertEquals(Instant.parse("2024-01-31T13:45:59Z"), IsoBmffDate.parse("20240131T134559"))
    }

    @Test
    fun iso8601FallbackIsAccepted() {
        assertEquals(Instant.parse("2024-01-31T13:45:59Z"), IsoBmffDate.parse("2024-01-31T13:45:59Z"))
    }

    @Test
    fun zeroCreationTimeIsTreatedAsMissing() {
        // mvhd 里 creation_time = 0 是「未设置」的哨兵，换算出来是 1904-01-01；
        // MediaProvider 也会把它丢掉，界面上不该出现 1904 年。
        assertNull(IsoBmffDate.parse("19040101T000000.000Z"))
    }

    @Test
    fun preEpochDatesAreTreatedAsMissing() {
        assertNull(IsoBmffDate.parse("19691231T235959.000Z"))
    }

    @Test
    fun invalidValuesReturnNull() {
        assertNull(IsoBmffDate.parse(null))
        assertNull(IsoBmffDate.parse(""))
        assertNull(IsoBmffDate.parse("   "))
        assertNull(IsoBmffDate.parse("2024-01-31 13:45:59"))
        assertNull(IsoBmffDate.parse("20241331T134559"))
        assertNull(IsoBmffDate.parse("not a date"))
    }

    @Test
    fun epochOffsetMatchesTheKnown1904To1970Delta() {
        // (66 * 365 + 17) * 24 * 3600，与 Stagefright 的 convertTimeToDate 一致。
        assertEquals(2_082_844_800L, IsoBmffDate.EPOCH_OFFSET_SECONDS)
    }
}

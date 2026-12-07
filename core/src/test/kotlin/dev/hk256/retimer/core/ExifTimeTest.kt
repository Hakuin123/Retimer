// SPDX-FileCopyrightText: 2026 白隐Hakuin
//
// SPDX-License-Identifier: GPL-3.0-only

package dev.hk256.retimer.core

import java.time.Instant
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ExifTimeTest {
    private val fallback = ZoneId.of("Asia/Shanghai")

    @Test
    fun offsetTagsPinTheExactInstant() {
        // 东京拍的 13:45:59（UTC+9）应该是 04:45:59Z，与解释用的时区无关。
        assertEquals(
            Instant.parse("2024-01-31T04:45:59Z"),
            ExifTime.parse("2024:01:31 13:45:59", ZoneId.of("UTC"), "+09:00"),
        )
    }

    @Test
    fun utcOffsetWrittenAsZIsAccepted() {
        // 旧版本写入端会用 "Z" 表示 UTC，读回来必须还是同一时刻。
        assertEquals(
            Instant.parse("2024-01-31T13:45:59Z"),
            ExifTime.parse("2024:01:31 13:45:59", fallback, "Z"),
        )
    }

    @Test
    fun utcOffsetWrittenAsPlusZeroIsAccepted() {
        // 写入端现在用 "+00:00" 表示 UTC（EXIF 规范的 ±HH:MM 写法）。
        assertEquals(
            Instant.parse("2024-01-31T13:45:59Z"),
            ExifTime.parse("2024:01:31 13:45:59", fallback, "+00:00"),
        )
    }

    @Test
    fun missingOffsetFallsBackToGivenZone() {
        assertEquals(
            Instant.parse("2024-01-31T05:45:59Z"),
            ExifTime.parse("2024:01:31 13:45:59", fallback),
        )
    }

    @Test
    fun blankOffsetFallsBackToGivenZone() {
        assertEquals(
            Instant.parse("2024-01-31T05:45:59Z"),
            ExifTime.parse("2024:01:31 13:45:59", fallback, "  "),
        )
    }

    @Test
    fun unparsableOffsetFallsBackToGivenZone() {
        assertEquals(
            Instant.parse("2024-01-31T05:45:59Z"),
            ExifTime.parse("2024:01:31 13:45:59", fallback, "+99:00"),
        )
    }

    @Test
    fun resultDoesNotDependOnFallbackWhenOffsetIsPresent() {
        val value = "2024:01:31 13:45:59"
        assertEquals(
            ExifTime.parse(value, ZoneId.of("UTC"), "+09:00"),
            ExifTime.parse(value, fallback, "+09:00"),
        )
    }

    @Test
    fun rejectsInvalidDatesAndTimes() {
        listOf(
            "2024:02:31 13:45:59",
            "2024:04:31 13:45:59",
            "2023:02:29 13:45:59",
            "1900:02:29 13:45:59",
            "2024:01:00 13:45:59",
            "2024:01:31 24:00:00",
            "2024:01:31 13:60:00",
            "2024:01:31 13:45:60",
        ).forEach { value ->
            assertNull(ExifTime.parse(value, fallback), value)
            assertNull(ExifTime.parse(value, fallback, "Z", "123"), value)
        }
    }

    @Test
    fun acceptsLeapDays() {
        listOf("2024", "2000").forEach { year ->
            assertEquals(
                Instant.parse("$year-02-29T13:45:59Z"),
                ExifTime.parse("$year:02:29 13:45:59", fallback, "Z"),
            )
        }
    }

    @Test
    fun parsesSubsecondsWithExplicitOffset() {
        listOf(
            "1" to 100_000_000,
            "123" to 123_000_000,
            "000001" to 1_000,
            "123456789" to 123_456_789,
            "1234567899" to 123_456_789,
            " 042 " to 42_000_000,
            "0" to 0,
        ).forEach { (subseconds, nanos) ->
            assertEquals(
                Instant.parse("2024-01-31T04:45:59Z").plusNanos(nanos.toLong()),
                ExifTime.parse("2024:01:31 13:45:59", fallback, "+09:00", subseconds),
                subseconds,
            )
        }
    }

    @Test
    fun parsesSubsecondsWithFallbackZone() {
        assertEquals(
            Instant.parse("2024-01-31T05:45:59.123Z"),
            ExifTime.parse("2024:01:31 13:45:59", fallback, subseconds = "123"),
        )
        assertEquals(
            Instant.parse("2024-01-31T05:45:59.123Z"),
            ExifTime.parse("2024:01:31 13:45:59", fallback, "+99:00", "123"),
        )
    }

    @Test
    fun missingOrInvalidSubsecondsPreserveWholeSeconds() {
        listOf(null, "", "  ", "abc", ".123", "-1", "+1", "1 2", "123456789x").forEach { subseconds ->
            assertEquals(
                Instant.parse("2024-01-31T13:45:59Z"),
                ExifTime.parse("2024:01:31 13:45:59", fallback, "Z", subseconds),
                subseconds,
            )
        }
    }

    @Test
    fun unparsableValueReturnsNull() {
        assertNull(ExifTime.parse("2024-01-31 13:45:59", fallback))
        assertNull(ExifTime.parse("not a date", fallback))
        assertNull(ExifTime.parse("2024:13:31 13:45:59", fallback))
    }

    @Test
    fun formatsGpsUtcDateAndTimeStamps() {
        val instant = Instant.parse("2024-01-31T16:05:09.789Z")
        assertEquals("2024:01:31" to "16:05:09", ExifTime.formatGpsUtc(instant))
    }
}

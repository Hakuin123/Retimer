// SPDX-FileCopyrightText: 2026 白隐Hakuin
//
// SPDX-License-Identifier: GPL-3.0-only

package dev.hk256.retimer.core

interface MediaDateWriter {
    suspend fun write(item: MediaItem, target: java.time.Instant, targets: EditTargets): ProcessingResult
}

/** 写入图片 EXIF 时可选择的日期时间字段（写入时会同步更新各自对应的 OffsetTime 偏移标签）。 */
enum class ExifDateField {
    DATETIME_ORIGINAL,
    DATETIME_DIGITIZED,
    DATETIME,
}

data class EditTargets(
    val fileModifiedTime: Boolean = true,
    val exifDateFields: Set<ExifDateField> = DefaultExifDateFields,
) {
    companion object {
        /** 默认同时修改全部三个 EXIF 时间字段。 */
        val DefaultExifDateFields: Set<ExifDateField> = ExifDateField.entries.toSet()
    }
}

sealed interface ProcessingResult {
    data object Success : ProcessingResult
    data class Partial(val reason: String) : ProcessingResult
    data class Skipped(val reason: String) : ProcessingResult
    data class Failed(val reason: String) : ProcessingResult
}

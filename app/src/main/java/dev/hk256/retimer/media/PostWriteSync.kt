// SPDX-FileCopyrightText: 2026 白隐Hakuin
//
// SPDX-License-Identifier: GPL-3.0-only

package dev.hk256.retimer.media

import android.content.ContentResolver
import android.content.ContentValues
import android.net.Uri
import android.provider.MediaStore
import dev.hk256.retimer.core.MediaItem
import java.io.File
import java.time.Instant
import kotlin.math.abs
import kotlinx.coroutines.delay

/**
 * 图片写 EXIF、视频改容器 `mvhd` 之后共用的收尾：等媒体库跟上，并把文件在存储里的时间戳
 * 同步成目标时间。两个写入器走同一套判断，用户看到的原因文案才不会因媒体类型而分叉。
 */

/** 等媒体库跟上文件改动的轮询间隔与等待上限。 */
private const val GALLERY_UPDATE_POLL_MS = 300L
private const val GALLERY_UPDATE_TIMEOUT_MS = 1500L

/** 日期字段只精确到秒，比较时容一秒，避免因为毫秒位不同而误报。 */
private const val DATE_MATCH_TOLERANCE_MS = 1000L

/**
 * 文件写完后等媒体库跟上：请求把 [target] 写进 `DATE_TAKEN`，再轮询读回确认。
 *
 * 返回还没跟上的原因；已经一致（或本来就不该管）返回 null。
 *
 * 只对媒体库条目做：SAF 选中的文件不在媒体库里，读回恒为「读不到」，不拦住的话每项都会
 * 白等完整个轮询超时，最后还要误报一条「图库中的拍摄日期未能更新」。
 */
internal suspend fun ContentResolver.awaitGalleryDate(uri: Uri, target: Instant): String? {
    if (!isMediaItemUri(uri)) return null
    // 先试着直接改媒体库里的拍摄日期，有的设备接受。Android 10 起这一列由 MediaProvider 按
    // 文件元数据推导（MediaProvider#updateInternal 会丢弃非 sMutableColumns 的列并触发重扫），
    // 改不动很正常——所以永远以读回来的结果为准，不拿这次 update 的返回值下结论。
    runCatching {
        update(
            uri,
            ContentValues().apply { put(MediaStore.MediaColumns.DATE_TAKEN, target.toEpochMilli()) },
            null,
            null,
        )
    }
    var matched = galleryDateMatches(uri, target)
    var waited = 0L
    while (!matched && waited < GALLERY_UPDATE_TIMEOUT_MS) {
        delay(GALLERY_UPDATE_POLL_MS)
        waited += GALLERY_UPDATE_POLL_MS
        matched = galleryDateMatches(uri, target)
    }
    return if (matched) null else "图库中的拍摄日期未能更新"
}

/**
 * 文件在存储里的时间戳是否已经是 [target]。
 *
 * 读不到（不是媒体条目、没有读取权限、字段为空）时不判定为失败：数据库那格由 MediaProvider
 * 维护，我们改的始终是文件里的元数据，不能凭一次读取下结论。
 */
private fun ContentResolver.galleryDateMatches(uri: Uri, target: Instant): Boolean {
    val taken =
        runCatching {
            query(uri, arrayOf(MediaStore.MediaColumns.DATE_TAKEN), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getLong(0) else null
            }
        }.getOrNull() ?: return true
    return abs(taken - target.toEpochMilli()) <= DATE_MATCH_TOLERANCE_MS
}

/**
 * 把文件在存储里的时间戳改成 [target]；没做到时返回原因，成功返回 null。
 *
 * 需要「所有文件访问权限」，调用方负责先确认用户已经开启。
 */
internal fun ContentResolver.syncFileModifiedTime(item: MediaItem, uri: Uri, target: Instant): String? {
    // 优先用媒体库里的真实路径：相册选择器给的路径是系统内部副本，改了也没意义。
    val path = mediaFilePath(uri) ?: item.filePath
    if (path.isNullOrBlank()) return "存储位置不支持同步文件修改时间"
    val file = File(path)
    val updated = file.setLastModified(target.toEpochMilli())
    if (!updated || abs(file.lastModified() - target.toEpochMilli()) > DATE_MATCH_TOLERANCE_MS) {
        return "文件修改时间未能同步"
    }
    return null
}

/** 媒体库记录的真实文件路径；相册选择器的条目也能靠它绕开内部副本路径。 */
private fun ContentResolver.mediaFilePath(uri: Uri): String? {
    if (!isMediaItemUri(uri)) return null
    return runCatching {
        query(uri, arrayOf(MediaStore.MediaColumns.DATA), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getString(0)?.takeIf { it.isNotBlank() } else null
        }
    }.getOrNull()
}

// SPDX-FileCopyrightText: 2026 白隐Hakuin
//
// SPDX-License-Identifier: GPL-3.0-only

package dev.hk256.retimer.media

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/**
 * 适配 Android 闪存 I/O 与 Binder 线程池的并发上限，避免同时打开过多文件描述符或打满 Binder。
 */
internal const val IO_PARALLELISM = 8

/**
 * 以有界并发执行列表映射并严格保留原始顺序。
 */
internal suspend fun <T, R> List<T>.mapConcurrent(
    parallelism: Int = IO_PARALLELISM,
    transform: suspend (index: Int, item: T) -> R,
): List<R> {
    if (isEmpty()) return emptyList()
    if (size == 1) return listOf(transform(0, this[0]))
    val semaphore = Semaphore(parallelism)
    return coroutineScope {
        mapIndexed { index, item ->
            async {
                semaphore.withPermit {
                    transform(index, item)
                }
            }
        }.awaitAll()
    }
}

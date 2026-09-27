// SPDX-FileCopyrightText: 2026 白隐Hakuin
//
// SPDX-License-Identifier: GPL-3.0-only
package dev.hk256.retimer.ui

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * 许可清单的完整性测试。
 *
 * 清单是手写的静态表，实际依赖有一百三十多个坐标且多为传递依赖，漏列不会有任何
 * 编译期报错。这里把它和真实依赖树对一遍，让「忘登记」变成一次失败的构建。
 */
class ThirdPartyLicensesTest {
    @Test
    fun `每个运行时依赖 group 都有对应的许可条目`() {
        val groups = readExportedGroups()
        val uncovered = groups.filter { group -> groups.coveredBy(group).isEmpty() }

        if (uncovered.isNotEmpty()) {
            fail(
                "以下依赖 group 没有登记进 BundledThirdPartyEntries，" +
                    "新增依赖后请补一条 ThirdPartyEntry：\n" +
                    uncovered.joinToString("\n") { "  - $it" } +
                    "\n\n若该依赖不进入 release 包（如仅 debug 使用），" +
                    "请改用 releaseRuntimeClasspath 重新核对。",
            )
        }
    }

    @Test
    fun `每条目的坐标都能在运行时依赖里找到对应 group`() {
        val groups = readExportedGroups().toSet()
        val stale =
            BundledThirdPartyEntries
                .filter { it.coordinates !in groups }
                // 清单按 group 前缀覆盖，一个 group 只看首段即可。
                .filter { entry -> groups.none { it == entry.coordinates || it.startsWith("${entry.coordinates}.") } }
        if (stale.isNotEmpty()) {
            fail(
                "以下条目对应的依赖已不在 release 运行时类路径上，应从清单移除：\n" +
                    stale.joinToString("\n") { "  - ${it.name}（${it.coordinates}）" },
            )
        }
    }

    @Test
    fun `清单用到的许可证都有随包分发的正文`() {
        val missingText =
            BundledThirdPartyEntries.map { it.license }
                .plus(ProjectLicenseSpdxId)
                .distinct()
                .filterNot { spdxId -> LicenseTexts[spdxId]?.let { licenseAsset(it).isFile } == true }
        if (missingText.isNotEmpty()) {
            fail(
                "以下 SPDX 标识在 LicenseTexts 里查不到正文，或 assetPath 指向的文件不存在：\n" +
                    missingText.joinToString("\n") { "  - $it" },
            )
        }
    }

    @Test
    fun `正文文件非空`() {
        LicenseTexts.forEach { (spdxId, text) ->
            val file = licenseAsset(text)
            assertTrue(file.isFile, "许可证正文缺失：$spdxId -> ${text.assetPath}")
            assertTrue(file.length() > 0L, "许可证正文为空：$spdxId -> ${text.assetPath}")
        }
    }

    /** 读 `exportLicenseGroups` 导出的 group 列表。 */
    private fun readExportedGroups(): List<String> {
        val file = File("build/generated/license-groups/runtime-groups.txt")
        assertTrue(
            file.isFile,
            "找不到依赖组导出文件 ${file.absolutePath}，" +
                "测试任务应已 dependsOn exportLicenseGroups，请检查构建配置",
        )
        return file.readLines().map { it.trim() }.filter { it.isNotEmpty() }
    }

    /**
     * [LicenseText.assetPath] 是相对 assets 根目录的路径（`licenses/apache-2.0.txt`），
     * 打包时由 AGP 复制进 APK。这里换算成源码里的实际位置，否则读不到。
     */
    private fun licenseAsset(text: LicenseText) = File("src/main/assets/${text.assetPath}")

    /** 一个 group 被哪些条目覆盖。`androidx.core:core` 与 `core-ktx` 同属一条。 */
    private fun List<String>.coveredBy(group: String): List<String> =
        filter { group == it || group.startsWith("$it.") }
}

// SPDX-FileCopyrightText: 2026 白隐Hakuin
//
// SPDX-License-Identifier: GPL-3.0-only
package dev.hk256.retimer.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Balance
import androidx.compose.material.icons.rounded.Gavel
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.hk256.retimer.ui.components.ExpressiveListItem
import dev.hk256.retimer.ui.components.FilledInfoCard
import dev.hk256.retimer.ui.components.ScreenHeadline
import dev.hk256.retimer.ui.components.SectionCardCorner
import dev.hk256.retimer.ui.theme.AppTypeScale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 第三方开源许可子页面。
 *
 * 页面只做一件事：把应用用到的第三方组件、它们的坐标与许可证摊开给用户看，并附上
 * 许可证全文。排版沿用设置页那一套（页头、介绍卡片、分组标题、分组列表），不另起样式。
 *
 * 列表较长，组件按「谁做的」分成三段：Google 的 AndroidX 与 Jetpack、JetBrains、
 * 其余社区项目；构建工具单列一段，因为它们不进入安装包。每一条的副标题是该组件的
 * 许可证标识。分组靠 `index`/`count` 决定首尾圆角，与设置页的分组列表是同一套机制。
 *
 * 底部「许可证全文」一组的内容不是写死的，而是从 [BundledThirdPartyEntries] 里
 * 实际用到的许可证去 [LicenseTexts] 查出来的——引入新许可证的组件时只改数据表就够了，
 * 页面会自动多出一行，不必再回来改这里。
 *
 * 整页是只读的，没有需要保存的改动，所以返回就是结束，不设「完成」按钮。
 *
 * @param onBack 返回上一层。顶栏和系统返回键都走这个回调。
 * @param onShowMessage 无法打开链接时的提示文案出口。
 */
@Composable
internal fun LicensesPage(
    onBack: () -> Unit,
    onShowMessage: (String) -> Unit,
) {
    val context = LocalContext.current
    var reading by remember { mutableStateOf<LicenseText?>(null) }
    // 本项目的许可证。理论上表里一定有它（[ProjectLicenseSpdxId] 就是 [LicenseTexts] 的键），
    // 但取不到时不能整个页面崩掉，所以给一个没有正文、只作占位的兜底条目。
    val projectLicense =
        LicenseTexts[ProjectLicenseSpdxId]
            ?: LicenseText(
                name = "GNU General Public License v3.0",
                spdxId = ProjectLicenseSpdxId,
                assetPath = "",
            )

    // 系统返回手势/返回键与顶栏的返回按钮是同一条路径。
    BackHandler { onBack() }

    val androidx = BundledThirdPartyEntries.filter { it.coordinates.startsWith("androidx") }
    val jetbrains = BundledThirdPartyEntries.filter { it.coordinates.startsWith("org.jetbrains") }
    val community = BundledThirdPartyEntries.filter { it !in androidx && it !in jetbrains }
    // 「许可证全文」这一组由组件表里实际用到的许可证推出来，不另外维护一份清单：
    // 新引入一个许可证的组件，只要在 [ThirdPartyEntry.license] 里填上表里已有的键，
    // 对应的正文就会自动出现在这里。查不到的键会被忽略并由单元测试兜住（见 LicensesPage 的 KDoc）。
    val usedLicenseTexts =
        BundledThirdPartyEntries.map { it.license }
            .distinct()
            .sorted()
            .mapNotNull { LicenseTexts[it] }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
    ) {
        item {
            // 返回入口只有顶栏那一个：进入子页面时外壳把抽屉按钮换成了返回箭头，
            // 页头再放一个就是两处指向同一件事。
            ScreenHeadline(icon = Icons.Rounded.Balance, title = "第三方开源许可")
            Spacer(Modifier.height(20.dp))
        }
        item {
            FilledInfoCard(
                icon = Icons.Rounded.Verified,
                title = "Retimer 采用 ${projectLicense.name} 许可证发布",
                description =
                    "本项目的源代码可在 GitHub 上找到：\nhttps://github.com/Hakuin123/Retimer\n" +
                    "下列第三方组件各自适用不同的开源许可证。\n\n" +
                    "许可证正文已随应用一起打包，可在下方「许可证全文」中查看。",
            )
            Spacer(Modifier.height(24.dp))
        }

        // —— Google：AndroidX 与 Jetpack ——
        item { LicensesSectionTitle("AndroidX 与 Jetpack") }
        item {
            LicenseEntryGroup(
                entries = androidx,
                onOpen = { context.openLicenseEntryUrl(it, onShowMessage) },
            )
        }
        item { Spacer(Modifier.height(24.dp)) }

        item { LicensesSectionTitle("JetBrains") }
        item {
            LicenseEntryGroup(
                entries = jetbrains,
                onOpen = { context.openLicenseEntryUrl(it, onShowMessage) },
            )
        }
        item { Spacer(Modifier.height(24.dp)) }

        item { LicensesSectionTitle("其它开源项目") }
        item {
            LicenseEntryGroup(
                entries = community,
                onOpen = { context.openLicenseEntryUrl(it, onShowMessage) },
            )
        }
        item { Spacer(Modifier.height(24.dp)) }

        item { LicensesSectionTitle("构建时使用") }
        item {
            LicenseEntryGroup(
                entries = BuildToolEntries,
                onOpen = { context.openLicenseEntryUrl(it, onShowMessage) },
            )
        }
        item { Spacer(Modifier.height(24.dp)) }

        item { LicensesSectionTitle("许可证全文") }
        item {
            // 本项目自身的许可证排在第三方之后：读者多半是冲着第三方组件来的，
            // 但 GPL 的义务同样要履行，所以正文一样能在这里看到。
            val rows = usedLicenseTexts + projectLicense
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                rows.forEachIndexed { index, license ->
                    ExpressiveListItem(
                        index = index,
                        count = rows.size,
                        icon =
                            if (license.spdxId == ProjectLicenseSpdxId) {
                                Icons.Rounded.Gavel
                            } else {
                                Icons.AutoMirrored.Rounded.MenuBook
                            },
                        headline = license.name,
                        supporting = "SPDX 标识 ${license.spdxId}，点击查看完整文本",
                        onClick = { reading = license },
                    )
                }
            }
        }
        item { Spacer(Modifier.height(16.dp)) }
        item { LicensesFooterNote() }
    }

    reading?.let { license ->
        LicenseTextDialog(license = license, onDismiss = { reading = null })
    }
}

/** 组件分组列表：一组共用一套首尾圆角，成员之间 3dp 与卡片底板同心。 */
@Composable
private fun LicenseEntryGroup(
    entries: List<ThirdPartyEntry>,
    onOpen: (ThirdPartyEntry) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        entries.forEachIndexed { index, entry ->
            ExpressiveListItem(
                index = index,
                count = entries.size,
                icon = entry.icon,
                headline = entry.name,
                // 副标题就是许可证标识：这才是这份清单存在的理由。不写「这个库干什么」
                // ——那是 README 的内容；也不写版本号——它是清单里唯一会随每次升级而变动的
                // 字段，记下来必然过期。坐标只用于页面分组，不占副标题的位置。
                supporting = entry.license,
                onClick = { onOpen(entry) },
                trailing = {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                },
            )
        }
    }
}

@Composable
private fun LicensesSectionTitle(title: String) {
    Text(
        text = title,
        style = AppTypeScale.sectionTitle,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.padding(start = SectionCardCorner, bottom = 8.dp),
    )
}

/**
 * 页尾说明。
 *
 * 清单里不写版本号，所以这里要讲清楚这份清单对应的是哪一版构建、依据是什么——
 * 否则读者无从判断它是否还准。
 */
@Composable
private fun LicensesFooterNote() {
    Row(
        verticalAlignment = Alignment.Top,
        modifier = Modifier.fillMaxWidth().padding(horizontal = SectionCardCorner),
    ) {
        Icon(
            imageVector = Icons.Rounded.Info,
            contentDescription = null,
            modifier = Modifier.padding(top = 2.dp).size(16.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = "本清单对应当前打包的这一版构建，依据项目源码中的依赖声明整理。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * 许可证全文对话框。
 *
 * 正文从 assets 读，读完再打开对话框；解压与大文本布局放到后台线程，打开时已经是
 * 可以直接滚动的状态。对话框限高 420dp 再内部滚动——不限高的话这段正文会顶掉整屏。
 */
@Composable
private fun LicenseTextDialog(
    license: LicenseText,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var body by remember(license) { mutableStateOf<String?>(null) }
    var failed by remember(license) { mutableStateOf(false) }

    LaunchedEffect(license) {
        if (license.assetPath.isEmpty()) {
            failed = true
            return@LaunchedEffect
        }
        val loaded =
            withContext(Dispatchers.IO) {
                runCatching {
                    context.assets.open(license.assetPath).bufferedReader().use { it.readText() }
                }
            }
        body = loaded.getOrNull()
        failed = loaded.isFailure
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = license.name,
                style = AppTypeScale.dialogTitle,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        },
        text = {
            when {
                failed ->
                    Text(
                        text = "许可证正文读取失败，请到项目仓库查看。",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                body == null ->
                    Text(text = "正在读取…", style = MaterialTheme.typography.bodyMedium)
                else ->
                    Box(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .heightIn(max = 420.dp)
                                .verticalScroll(rememberScrollState()),
                    ) {
                        Text(
                            text = body.orEmpty(),
                            // 英文法律文本用等宽排版，按行对齐更好读，也更容易逐条核对。
                            style =
                                MaterialTheme.typography.bodySmall.copy(
                                    fontFamily = FontFamily.Monospace,
                                    lineHeight = 18.sp,
                                ),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("关闭", style = MaterialTheme.typography.labelLarge)
            }
        },
    )
}

private fun Context.openLicenseEntryUrl(entry: ThirdPartyEntry, onShowMessage: (String) -> Unit) {
    openExternalUrl(entry.homepage, onShowMessage)
}

private fun Context.openExternalUrl(url: String, onShowMessage: (String) -> Unit) {
    val opened =
        runCatching {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        }.isSuccess
    if (!opened) {
        onShowMessage("无法打开链接")
    }
}

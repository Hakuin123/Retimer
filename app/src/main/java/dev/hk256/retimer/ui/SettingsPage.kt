// SPDX-FileCopyrightText: 2026 白隐Hakuin
//
// SPDX-License-Identifier: GPL-3.0-only

package dev.hk256.retimer.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.Label
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Balance
import androidx.compose.material.icons.rounded.CalendarToday
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Contrast
import androidx.compose.material.icons.rounded.Feedback
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.hk256.retimer.BuildConfig
import dev.hk256.retimer.core.ExifDateField
import dev.hk256.retimer.data.AppLanguage
import dev.hk256.retimer.data.AppSettingsState
import dev.hk256.retimer.data.AppThemeColorMode
import dev.hk256.retimer.data.AppThemeMode
import dev.hk256.retimer.ui.components.ExpressiveListItem
import dev.hk256.retimer.ui.components.ExpressiveSwitchItem
import dev.hk256.retimer.ui.components.ScreenHeadline
import dev.hk256.retimer.ui.components.SectionCardCorner
import dev.hk256.retimer.ui.theme.AppDarkColorScheme
import dev.hk256.retimer.ui.theme.AppLightColorScheme
import dev.hk256.retimer.ui.theme.AppTypeScale
import kotlin.math.abs

private const val GITHUB_PROJECT_URL = "https://github.com/Hakuin123/Retimer"
private const val GITHUB_PROFILE_URL = "https://github.com/Hakuin123"
private const val FEEDBACK_URL = "https://github.com/Hakuin123/Retimer/issues"
private const val RELEASES_URL = "https://github.com/Hakuin123/Retimer/releases"

/** 设置页的两个阶段：设置列表本身，以及从「关于」进入的子页面。 */
private enum class SettingsStage {
    OVERVIEW,
    LICENSES,
}

/**
 * 设置页外壳。
 *
 * 设置页原本只有一张列表，现在有了一个二级页面（第三方开源许可），所以外壳负责：
 * 阶段切换与过渡动画、系统返回键、以及把「是否处在整屏流程里」上报给顶栏
 * ——处在子页面时顶栏的抽屉入口要换成返回按钮，底部导航也要让位。
 *
 * 具体的列表与子页面各自是一个 stage，阶段之间的切换规则集中在这里，不散落到
 * 各个入口的点击回调里。
 */
@Composable
internal fun SettingsPage(
    settings: AppSettingsState,
    onShowMessage: (String) -> Unit,
    onFlowActiveChange: (Boolean) -> Unit,
    onTopBarScrollReset: () -> Unit,
) {
    var stage by remember { mutableStateOf(SettingsStage.OVERVIEW) }

    // 返回手势/返回键与子页面里的返回按钮一致，反向播放进入时的过渡动画。
    BackHandler(enabled = stage != SettingsStage.OVERVIEW) { stage = SettingsStage.OVERVIEW }

    SideEffect { onFlowActiveChange(stage != SettingsStage.OVERVIEW) }
    LaunchedEffect(stage) { onTopBarScrollReset() }

    Box(modifier = Modifier.fillMaxSize()) {
        AnimatedContent(
            targetState = stage,
            modifier = Modifier.fillMaxSize(),
            // 与编辑页、更正页的阶段切换用同一套过渡，两个页面之间不会有风格差异。
            transitionSpec = { mediaStageTransition(targetState.ordinal > initialState.ordinal) },
            label = "settingsStage",
        ) { current ->
            when (current) {
                SettingsStage.OVERVIEW ->
                    SettingsOverviewStage(
                        settings = settings,
                        onShowMessage = onShowMessage,
                        onOpenLicenses = { stage = SettingsStage.LICENSES },
                    )
                SettingsStage.LICENSES ->
                    LicensesPage(
                        onBack = { stage = SettingsStage.OVERVIEW },
                        onShowMessage = onShowMessage,
                    )
            }
        }
    }
}

/** 设置列表：外观、时间、关于三组。 */
@Composable
private fun SettingsOverviewStage(
    settings: AppSettingsState,
    onShowMessage: (String) -> Unit,
    onOpenLicenses: () -> Unit,
) {
    val context = LocalContext.current
    val appearanceItemCount = 4
    val aboutItemCount = 7
    val systemDarkTheme =
        when (settings.themeMode) {
            AppThemeMode.SYSTEM -> isSystemInDarkTheme()
            AppThemeMode.LIGHT -> false
            AppThemeMode.DARK -> true
        }
    val systemThemePrimary =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (systemDarkTheme) {
                dynamicDarkColorScheme(context).primary
            } else {
                dynamicLightColorScheme(context).primary
            }
        } else {
            if (systemDarkTheme) AppDarkColorScheme.primary else AppLightColorScheme.primary
        }
    val defaultThemePrimary =
        if (systemDarkTheme) AppDarkColorScheme.primary else AppLightColorScheme.primary

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
    ) {
        item {
            ScreenHeadline(icon = Icons.Rounded.Settings, title = "设置")
            Spacer(Modifier.height(20.dp))
        }
        item { SettingsSectionTitle("外观") }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                DropdownSettingItem(
                    index = 0,
                    count = appearanceItemCount,
                    icon = Icons.Rounded.Language,
                    headline = "语言",
                    options = AppLanguage.entries,
                    selected = settings.language,
                    optionLabel = AppLanguage::displayName,
                    onSelect = settings::updateLanguage,
                )
                DropdownSettingItem(
                    index = 1,
                    count = appearanceItemCount,
                    icon = Icons.Rounded.Contrast,
                    headline = "主题",
                    options = AppThemeMode.entries,
                    selected = settings.themeMode,
                    optionLabel = { mode ->
                        when (mode) {
                            AppThemeMode.SYSTEM -> "跟随系统设置"
                            AppThemeMode.LIGHT -> "亮色模式"
                            AppThemeMode.DARK -> "暗色模式"
                        }
                    },
                    onSelect = settings::updateThemeMode,
                )
                DropdownSettingItem(
                    index = 2,
                    count = appearanceItemCount,
                    icon = Icons.Rounded.Palette,
                    headline = "主题颜色",
                    options = AppThemeColorMode.entries,
                    selected = settings.themeColorMode,
                    optionLabel = { mode ->
                        when (mode) {
                            AppThemeColorMode.SYSTEM -> "跟随系统设置"
                            AppThemeColorMode.DEFAULT -> "绿色"
                        }
                    },
                    optionLeadingColor = { mode ->
                        when (mode) {
                            AppThemeColorMode.SYSTEM -> systemThemePrimary
                            AppThemeColorMode.DEFAULT -> defaultThemePrimary
                        }
                    },
                    onSelect = settings::updateThemeColorMode,
                )
                ExpressiveSwitchItem(
                    index = 3,
                    count = appearanceItemCount,
                    icon = Icons.AutoMirrored.Rounded.Label,
                    headline = "隐藏导航按钮标签",
                    supporting = "开启后仅显示选中项的标签",
                    checked = settings.hideUnselectedNavLabels,
                    onCheckedChange = settings::updateHideUnselectedNavLabels,
                )
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
        item { SettingsSectionTitle("时间") }
        item {
            val timeItemCount = 2
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                EditZoneSettingItem(
                    index = 0,
                    count = timeItemCount,
                    selected = settings.editZoneOffsetSeconds,
                    onSelect = settings::updateEditZoneOffsetSeconds,
                )
                ExifDateFieldsSettingItem(
                    index = 1,
                    count = timeItemCount,
                    selected = settings.exifDateFields,
                    onSelect = settings::updateExifDateFields,
                )
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
        item { SettingsSectionTitle("关于") }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                ExpressiveListItem(
                    index = 0,
                    count = aboutItemCount,
                    icon = Icons.Rounded.Info,
                    headline = "版本",
                    supporting = BuildConfig.VERSION_NAME,
                    onClick = {},
                )
                ExpressiveListItem(
                    index = 1,
                    count = aboutItemCount,
                    icon = Icons.Rounded.CalendarToday,
                    headline = "构建日期",
                    supporting = BuildConfig.BUILD_DATE,
                    onClick = {},
                )
                ExternalLinkItem(
                    index = 2,
                    count = aboutItemCount,
                    icon = Icons.Rounded.Code,
                    headline = "GitHub 项目",
                    supporting = "可从此仓库获取项目源代码",
                    onClick = { context.openExternalUrl(GITHUB_PROJECT_URL, onShowMessage) },
                )
                ExternalLinkItem(
                    index = 3,
                    count = aboutItemCount,
                    icon = Icons.Rounded.Person,
                    headline = "开发者",
                    supporting = "白隐Hakuin",
                    onClick = { context.openExternalUrl(GITHUB_PROFILE_URL, onShowMessage) },
                )
                ExpressiveListItem(
                    index = 4,
                    count = aboutItemCount,
                    icon = Icons.Rounded.Balance,
                    headline = "第三方开源许可",
                    // 只报数量：这一项的价值是「点进去能看清单」，数量让人知道值不值得点。
                    // 具体是哪些组件、各自什么许可证，子页面里逐条列清楚，这里再重复一遍
                    // 只会把一行撑长。数量由清单长度算出，不写死，不会和实际依赖脱节。
                    supporting = "${BundledThirdPartyEntries.size} 个组件",
                    onClick = onOpenLicenses,
                    trailing = {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    },
                )
                ExternalLinkItem(
                    index = 5,
                    count = aboutItemCount,
                    icon = Icons.Rounded.Feedback,
                    headline = "反馈和建议",
                    onClick = { context.openExternalUrl(FEEDBACK_URL, onShowMessage) },
                )
                ExternalLinkItem(
                    index = 6,
                    count = aboutItemCount,
                    icon = Icons.Rounded.SystemUpdate,
                    headline = "检查更新",
                    onClick = { context.openExternalUrl(RELEASES_URL, onShowMessage) },
                )
            }
        }
    }
}

@Composable
private fun SettingsSectionTitle(title: String) {
    Text(
        text = title,
        style = AppTypeScale.sectionTitle,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.padding(start = SectionCardCorner, bottom = 8.dp),
    )
}

/** 「编辑时间使用的时区」设置项：点开对话框选择，避免在设置列表里展开四十几个偏移选项。 */
@Composable
private fun EditZoneSettingItem(
    index: Int,
    count: Int,
    selected: Int?,
    onSelect: (Int?) -> Unit,
) {
    var dialogOpen by remember { mutableStateOf(false) }
    ExpressiveListItem(
        index = index,
        count = count,
        icon = Icons.Rounded.Public,
        headline = "编辑时间使用的时区",
        supporting = editZoneOptionLabel(selected),
        onClick = { dialogOpen = true },
    )
    if (dialogOpen) {
        EditZoneDialog(
            selected = selected,
            onDismiss = { dialogOpen = false },
            onSelect = {
                dialogOpen = false
                onSelect(it)
            },
        )
    }
}

/**
 * 选「编辑时间使用的时区」的对话框。
 *
 * 现实在用的 UTC 偏移有四十多个（整点之外还有 +05:30、+05:45、-03:30 这些），全列出来太难翻，
 * 这里改成直接填：符号 + 小时 + 分钟。分钟只收 15 的倍数（现实与近代历史时区都按 15 分钟取整），
 * 范围 -12:00…+14:00。固定偏移不带夏令时规则——相机时钟也没有，它只是被调到某个偏移；
 * 夏令时期间拍的照片，填夏令时用的那个偏移即可。
 */
@Composable
private fun EditZoneDialog(
    selected: Int?,
    onDismiss: () -> Unit,
    onSelect: (Int?) -> Unit,
) {
    var followDevice by remember { mutableStateOf(selected == null) }
    var negative by remember { mutableStateOf((selected ?: 0) < 0) }
    var hourText by remember {
        mutableStateOf((abs(selected ?: 0) / 3600).toString().padStart(2, '0'))
    }
    var minuteText by remember {
        mutableStateOf((abs(selected ?: 0) / 60 % 60).toString().padStart(2, '0'))
    }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("编辑时间使用的时区", style = AppTypeScale.dialogTitle) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ZoneChoiceRow(
                    text = "跟随设备时区",
                    selected = followDevice,
                    onClick = {
                        followDevice = true
                        error = null
                    },
                )
                ZoneChoiceRow(
                    text = "固定偏移",
                    selected = !followDevice,
                    onClick = { followDevice = false },
                )
                if (!followDevice) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedButton(onClick = { negative = !negative }) {
                            Text(if (negative) "UTC-" else "UTC+")
                        }
                        OutlinedTextField(
                            value = hourText,
                            onValueChange = {
                                hourText = it.filter(Char::isDigit).take(2)
                                error = null
                            },
                            label = { Text("时") },
                            singleLine = true,
                            textStyle = dialogInputTextStyle(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(1f),
                        )
                        Text(":", style = MaterialTheme.typography.titleLarge)
                        OutlinedTextField(
                            value = minuteText,
                            onValueChange = {
                                minuteText = it.filter(Char::isDigit).take(2)
                                error = null
                            },
                            label = { Text("分") },
                            singleLine = true,
                            textStyle = dialogInputTextStyle(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                error?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (followDevice) {
                        onSelect(null)
                        return@TextButton
                    }
                    val hour = hourText.toIntOrNull()
                    val minute = minuteText.toIntOrNull()
                    when {
                        hour == null || hour !in 0..14 -> error = "小时需在 0~14 之间"
                        minute == null || minute !in 0..59 || minute % 15 != 0 ->
                            error = "分钟需为 00、15、30 或 45"
                        !negative && hour * 60 + minute > 14 * 60 -> error = "最晚为 UTC+14:00"
                        negative && hour * 60 + minute > 12 * 60 -> error = "最早为 UTC-12:00"
                        else -> {
                            val totalSeconds = hour * 3600 + minute * 60
                            onSelect(if (negative) -totalSeconds else totalSeconds)
                        }
                    }
                },
            ) {
                Text("确定", style = MaterialTheme.typography.labelLarge)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消", style = MaterialTheme.typography.labelLarge) }
        },
    )
}

/** 对话框里的一个单选行：整行可点，前面一个单选钮。 */
@Composable
private fun ZoneChoiceRow(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(MaterialTheme.shapes.small)
                .clickable(onClick = onClick),
    ) {
        RadioButton(selected = selected, onClick = onClick)
        Text(text, style = MaterialTheme.typography.bodyLarge)
    }
}

/** 时区选项的显示文字：跟随设备，或写成 `UTC+09:00` 这样的固定偏移。 */
private fun editZoneOptionLabel(offsetSeconds: Int?): String =
    when (offsetSeconds) {
        null -> "跟随设备时区"
        0 -> "UTC"
        else -> {
            val sign = if (offsetSeconds > 0) "+" else "-"
            val minutes = abs(offsetSeconds) / 60
            val hours = minutes / 60
            val restMinutes = minutes % 60
            "UTC$sign${hours.toString().padStart(2, '0')}:${restMinutes.toString().padStart(2, '0')}"
        }
    }

/** 「修改的 EXIF 时间字段」设置项：点开对话框多选要写入图片的 EXIF 日期字段。 */
@Composable
private fun ExifDateFieldsSettingItem(
    index: Int,
    count: Int,
    selected: Set<ExifDateField>,
    onSelect: (Set<ExifDateField>) -> Unit,
) {
    var dialogOpen by remember { mutableStateOf(false) }
    ExpressiveListItem(
        index = index,
        count = count,
        icon = Icons.Rounded.Tune,
        headline = "修改的 EXIF 时间字段",
        supporting = exifDateFieldsLabel(selected),
        onClick = { dialogOpen = true },
    )
    if (dialogOpen) {
        ExifDateFieldsDialog(
            selected = selected,
            onDismiss = { dialogOpen = false },
            onSelect = {
                dialogOpen = false
                onSelect(it)
            },
        )
    }
}

/** 多选图片 EXIF 写入字段的对话框；要求至少保留一个字段，避免写入变成空操作。 */
@Composable
private fun ExifDateFieldsDialog(
    selected: Set<ExifDateField>,
    onDismiss: () -> Unit,
    onSelect: (Set<ExifDateField>) -> Unit,
) {
    var draft by remember { mutableStateOf(selected) }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("修改的 EXIF 时间字段", style = AppTypeScale.dialogTitle) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                ExifDateField.entries.forEach { field ->
                    val checked = field in draft
                    ExifFieldChoiceRow(
                        title = field.exifTagName(),
                        description = field.description(),
                        checked = checked,
                        onToggle = {
                            draft = if (checked) draft - field else draft + field
                            error = null
                        },
                    )
                }
                error?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (draft.isEmpty()) {
                        error = "至少选择一个 EXIF 时间字段"
                    } else {
                        onSelect(draft)
                    }
                },
            ) {
                Text("确定", style = MaterialTheme.typography.labelLarge)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消", style = MaterialTheme.typography.labelLarge) }
        },
    )
}

/** 对话框里的一个多选行：整行可点，前面一个复选框，右侧展示字段名与用途说明。 */
@Composable
private fun ExifFieldChoiceRow(
    title: String,
    description: String,
    checked: Boolean,
    onToggle: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(MaterialTheme.shapes.small)
                .clickable(onClick = onToggle)
                .padding(vertical = 4.dp),
    ) {
        Checkbox(checked = checked, onCheckedChange = { onToggle() })
        Column(modifier = Modifier.padding(end = 8.dp)) {
            Text(text = title, style = MaterialTheme.typography.bodyLarge)
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** 按固定顺序拼接当前选中的 EXIF 字段名，避免 Set 遍历顺序导致文案跳动。 */
private fun exifDateFieldsLabel(fields: Set<ExifDateField>): String =
    ExifDateField.entries
        .filter { it in fields }
        .joinToString("、") { it.exifTagName() }

private fun ExifDateField.exifTagName(): String =
    when (this) {
        ExifDateField.DATETIME_ORIGINAL -> "DateTimeOriginal"
        ExifDateField.DATETIME_DIGITIZED -> "DateTimeDigitized"
        ExifDateField.DATETIME -> "DateTime"
    }

private fun ExifDateField.description(): String =
    when (this) {
        ExifDateField.DATETIME_ORIGINAL -> "拍摄时间（多数图库优先读取）"
        ExifDateField.DATETIME_DIGITIZED -> "数字化时间"
        ExifDateField.DATETIME -> "文件修改时间"
    }

@Composable
private fun <T> DropdownSettingItem(
    index: Int,
    count: Int,
    icon: ImageVector,
    headline: String,
    options: List<T>,
    selected: T,
    optionLabel: (T) -> String,
    optionLeadingColor: ((T) -> Color)? = null,
    onSelect: (T) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }

    Box {
        ExpressiveListItem(
            index = index,
            count = count,
            icon = icon,
            headline = headline,
            supporting = optionLabel(selected),
            onClick = { expanded = true },
            trailing = {
                Icon(
                    imageVector = Icons.Rounded.KeyboardArrowDown,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
        )
        // DropdownMenu 默认会先尝试左对齐；把 1dp 锚点放在条目右下角后，
        // 原生弹出的右对齐回退位置就会把菜单右边缘与条目右边缘对齐。
        Box(
            modifier =
                Modifier
                    .align(Alignment.BottomEnd)
                    .size(1.dp),
        ) {
            DropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false },
            ) {
                options.forEach { option ->
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = optionLabel(option),
                                style = MaterialTheme.typography.bodyLarge,
                            )
                        },
                        onClick = {
                            expanded = false
                            onSelect(option)
                        },
                        leadingIcon =
                            optionLeadingColor?.let { colorFor ->
                                { ThemeColorIndicator(color = colorFor(option)) }
                            },
                        trailingIcon = {
                            if (option == selected) {
                                Icon(
                                    imageVector = Icons.Rounded.Check,
                                    contentDescription = "当前选项",
                                )
                            }
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun ThemeColorIndicator(color: Color) {
    Box(
        modifier =
            Modifier
                .size(24.dp)
                .clip(CircleShape)
                .background(color),
    )
}

@Composable
private fun ExternalLinkItem(
    index: Int,
    count: Int,
    icon: ImageVector,
    headline: String,
    supporting: String? = null,
    onClick: () -> Unit,
) {
    ExpressiveListItem(
        index = index,
        count = count,
        icon = icon,
        headline = headline,
        supporting = supporting,
        onClick = onClick,
        trailing = {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
    )
}

private fun Context.openExternalUrl(
    url: String,
    onShowMessage: (String) -> Unit,
) {
    val opened =
        runCatching {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        }.isSuccess
    if (!opened) {
        onShowMessage("无法打开链接")
    }
}

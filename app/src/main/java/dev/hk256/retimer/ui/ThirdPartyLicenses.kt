// SPDX-FileCopyrightText: 2026 白隐Hakuin
//
// SPDX-License-Identifier: GPL-3.0-only

package dev.hk256.retimer.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.CompareArrows
import androidx.compose.material.icons.automirrored.rounded.Label
import androidx.compose.material.icons.automirrored.rounded.List
import androidx.compose.material.icons.automirrored.rounded.StickyNote2
import androidx.compose.material.icons.rounded.AccountTree
import androidx.compose.material.icons.rounded.AllInclusive
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.Animation
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.Brush
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Campaign
import androidx.compose.material.icons.rounded.Category
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.DesktopWindows
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.EmojiEmotions
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.Loop
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Print
import androidx.compose.material.icons.rounded.RocketLaunch
import androidx.compose.material.icons.rounded.School
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Sell
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Style
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.Timeline
import androidx.compose.material.icons.rounded.ViewModule
import androidx.compose.material.icons.rounded.Waves
import androidx.compose.material.icons.rounded.Widgets
import androidx.compose.ui.graphics.vector.ImageVector

/**
 * 第三方组件在许可页里的一行：显示名、坐标、许可证、主页。
 *
 * [coordinates] 是 Maven 坐标（如 `androidx.core`），两个用途：分组靠它的前缀，
 * 同一项目的多个制品也共用一行——`core` 与 `core-ktx` 拆成两行对读者没有额外信息量。
 *
 * [license] 是 **SPDX 标识**，同时是 [LicenseTexts] 的键。它必须是表里已有的键：
 * 「许可证全文」那一组直接按这里的取值去查表，查不到就会漏掉某个许可证的正文。
 * 引入非 Apache-2.0 的依赖时，要先往 [LicenseTexts] 里加对应条目、把正文放进
 * `app/src/main/assets/licenses/`，再改这里。
 *
 * **这里刻意不记版本号，也不记「这个库在本项目里干什么」**。版本号是清单里唯一
 * 会随每次升级依赖而变动的字段，既不是任何许可证的合规要求，对读者判断「用的是
 * 哪个库」也没什么帮助（坐标已经足以定位），记下来就意味着每次改依赖都要回来改
 * 一遍，迟早漏掉；用途说明则属于 README 的内容，放在许可清单里只会让人以为这是
 * 组件的官方描述。用户要确认具体版本，看仓库的 `app/build.gradle.kts` 即可。
 */
internal data class ThirdPartyEntry(
    val name: String,
    val coordinates: String,
    val license: String,
    val homepage: String,
    val icon: ImageVector,
)

/**
 * 许可证全文条目。
 *
 * [spdxId] 是键，也是页面上的显示文字（SPDX 标识足够短且无歧义，够用了），
 * [name] 是全称，放在对话框标题上。正文放在 [assetPath] 指向的 assets 文件里。
 *
 * 正文随应用一起打包，不依赖网络：Apache-2.0 §4(a) 与 GPL-3.0 §1 都要求
 * 「随作品附带许可证副本」，而应用一旦装到用户机器上，指向某个网址就不再算附带。
 */
internal data class LicenseText(
    val name: String,
    val spdxId: String,
    val assetPath: String,
)

/**
 * 随应用分发的第三方组件。
 *
 * 列表按「谁做的」分组：Google（AndroidX / Jetpack）、JetBrains、其余社区项目。
 * 顺序即渲染顺序，与小工具页的做法一致。
 *
 * **覆盖范围是运行时类路径上的全部制品，包含传递依赖**，不只是
 * `app/build.gradle.kts` 里直接声明的那几行。传递依赖同样被打进 APK，
 * Apache-2.0 §4(a) 的副本义务对它们一样成立——漏列的代价是清单不完整，
 * 而不完整正好是这类页面最容易被质疑的地方。AndroidX 那段里有一批
 * `androidx.window`、`androidx.print` 之类的库不是直接声明的，是
 * `activity-compose` 等拉进来的，但同样在包里。
 *
 * **什么时候需要改这里**：只有依赖的**归属、名称或许可证**变了才改（换库、删库、
 * 引入非 Apache-2.0 的依赖之类），升版本不用动。核对清单的方法是
 * `./gradlew :app:dependencies --configuration releaseRuntimeClasspath`——
 * 对着输出里的 group 逐个看有没有对应条目。Gradle 会用 `(*)` 折叠重复的子树，
 * 同一 group 只看第一处即可。
 */
internal val BundledThirdPartyEntries: List<ThirdPartyEntry> =
    listOf(
        // —— Google：AndroidX 与 Jetpack ——
        ThirdPartyEntry(
            name = "AndroidX Core",
            coordinates = "androidx.core",
            license = "Apache-2.0",
            homepage = "https://developer.android.com/jetpack/androidx/releases/core",
            icon = Icons.Rounded.Build,
        ),
        ThirdPartyEntry(
            name = "AndroidX Activity",
            coordinates = "androidx.activity",
            license = "Apache-2.0",
            homepage = "https://developer.android.com/jetpack/androidx/releases/activity",
            icon = Icons.Rounded.PhoneAndroid,
        ),
        ThirdPartyEntry(
            name = "AndroidX Lifecycle",
            coordinates = "androidx.lifecycle",
            license = "Apache-2.0",
            homepage = "https://developer.android.com/jetpack/androidx/releases/lifecycle",
            icon = Icons.Rounded.Loop,
        ),
        ThirdPartyEntry(
            name = "AndroidX ExifInterface",
            coordinates = "androidx.exifinterface",
            license = "Apache-2.0",
            homepage = "https://developer.android.com/jetpack/androidx/releases/exifinterface",
            icon = Icons.Rounded.Image,
        ),
        ThirdPartyEntry(
            name = "AndroidX AppCompat Resources",
            coordinates = "androidx.appcompat",
            license = "Apache-2.0",
            homepage = "https://developer.android.com/jetpack/androidx/releases/appcompat",
            icon = Icons.Rounded.Style,
        ),
        ThirdPartyEntry(
            name = "AndroidX Emoji2",
            coordinates = "androidx.emoji2",
            license = "Apache-2.0",
            homepage = "https://developer.android.com/jetpack/androidx/releases/emoji2",
            icon = Icons.Rounded.EmojiEmotions,
        ),
        ThirdPartyEntry(
            name = "AndroidX SavedState",
            coordinates = "androidx.savedstate",
            license = "Apache-2.0",
            homepage = "https://developer.android.com/jetpack/androidx/releases/savedstate",
            icon = Icons.Rounded.Bookmark,
        ),
        ThirdPartyEntry(
            name = "AndroidX Annotation",
            coordinates = "androidx.annotation",
            license = "Apache-2.0",
            homepage = "https://developer.android.com/jetpack/androidx/releases/annotation",
            icon = Icons.Rounded.Sell,
        ),
        ThirdPartyEntry(
            name = "AndroidX Collection",
            coordinates = "androidx.collection",
            license = "Apache-2.0",
            homepage = "https://developer.android.com/jetpack/androidx/releases/collection",
            icon = Icons.AutoMirrored.Rounded.List,
        ),
        ThirdPartyEntry(
            name = "AndroidX VectorDrawable",
            coordinates = "androidx.vectordrawable",
            license = "Apache-2.0",
            homepage = "https://developer.android.com/jetpack/androidx/releases/vectordrawable",
            icon = Icons.Rounded.Category,
        ),
        ThirdPartyEntry(
            name = "AndroidX Interpolator",
            coordinates = "androidx.interpolator",
            license = "Apache-2.0",
            homepage = "https://developer.android.com/jetpack/androidx/releases/interpolator",
            icon = Icons.Rounded.Timeline,
        ),
        ThirdPartyEntry(
            name = "AndroidX ProfileInstaller",
            coordinates = "androidx.profileinstaller",
            license = "Apache-2.0",
            homepage = "https://developer.android.com/jetpack/androidx/releases/profileinstaller",
            icon = Icons.Rounded.Bolt,
        ),
        ThirdPartyEntry(
            name = "AndroidX Tracing",
            coordinates = "androidx.tracing",
            license = "Apache-2.0",
            homepage = "https://developer.android.com/jetpack/androidx/releases/tracing",
            icon = Icons.Rounded.Speed,
        ),
        // —— 以下为上面那些库的传递依赖 ——
        // 都不是本项目直接声明的，是 activity-compose、appcompat、emoji2 等拉进来的。
        // 但它们同样被打进了 APK，Apache-2.0 §4(a) 的副本义务对它们一样成立，所以照列。
        ThirdPartyEntry(
            name = "AndroidX Architecture Core",
            coordinates = "androidx.arch.core",
            license = "Apache-2.0",
            homepage = "https://developer.android.com/jetpack/androidx/releases/arch-core",
            icon = Icons.Rounded.Hub,
        ),
        ThirdPartyEntry(
            name = "AndroidX Autofill",
            coordinates = "androidx.autofill",
            license = "Apache-2.0",
            homepage = "https://developer.android.com/jetpack/androidx/releases/autofill",
            icon = Icons.Rounded.EditNote,
        ),
        ThirdPartyEntry(
            name = "AndroidX Concurrent",
            coordinates = "androidx.concurrent",
            license = "Apache-2.0",
            homepage = "https://developer.android.com/jetpack/androidx/releases/concurrent",
            icon = Icons.Rounded.Sync,
        ),
        ThirdPartyEntry(
            name = "AndroidX CustomView",
            coordinates = "androidx.customview",
            license = "Apache-2.0",
            homepage = "https://developer.android.com/jetpack/androidx/releases/customview",
            icon = Icons.Rounded.ViewModule,
        ),
        ThirdPartyEntry(
            name = "AndroidX DocumentFile",
            coordinates = "androidx.documentfile",
            license = "Apache-2.0",
            homepage = "https://developer.android.com/jetpack/androidx/releases/documentfile",
            icon = Icons.Rounded.Folder,
        ),
        ThirdPartyEntry(
            name = "AndroidX DynamicAnimation",
            coordinates = "androidx.dynamicanimation",
            license = "Apache-2.0",
            homepage = "https://developer.android.com/jetpack/androidx/releases/dynamicanimation",
            icon = Icons.Rounded.Animation,
        ),
        ThirdPartyEntry(
            name = "AndroidX Graphics",
            coordinates = "androidx.graphics",
            license = "Apache-2.0",
            homepage = "https://developer.android.com/jetpack/androidx/releases/graphics",
            icon = Icons.Rounded.Brush,
        ),
        ThirdPartyEntry(
            name = "AndroidX Legacy Support",
            coordinates = "androidx.legacy",
            license = "Apache-2.0",
            homepage = "https://developer.android.com/jetpack/androidx/releases/legacy",
            icon = Icons.Rounded.History,
        ),
        ThirdPartyEntry(
            name = "AndroidX Loader",
            coordinates = "androidx.loader",
            license = "Apache-2.0",
            homepage = "https://developer.android.com/jetpack/androidx/releases/loader",
            icon = Icons.Rounded.Download,
        ),
        ThirdPartyEntry(
            name = "AndroidX LocalBroadcastManager",
            coordinates = "androidx.localbroadcastmanager",
            license = "Apache-2.0",
            homepage = "https://developer.android.com/jetpack/androidx/releases/localbroadcastmanager",
            icon = Icons.Rounded.Campaign,
        ),
        ThirdPartyEntry(
            name = "AndroidX Print",
            coordinates = "androidx.print",
            license = "Apache-2.0",
            homepage = "https://developer.android.com/jetpack/androidx/releases/print",
            icon = Icons.Rounded.Print,
        ),
        ThirdPartyEntry(
            name = "AndroidX Startup Runtime",
            coordinates = "androidx.startup",
            license = "Apache-2.0",
            homepage = "https://developer.android.com/jetpack/androidx/releases/startup",
            icon = Icons.Rounded.RocketLaunch,
        ),
        ThirdPartyEntry(
            name = "AndroidX Transition",
            coordinates = "androidx.transition",
            license = "Apache-2.0",
            homepage = "https://developer.android.com/jetpack/androidx/releases/transition",
            icon = Icons.AutoMirrored.Rounded.CompareArrows,
        ),
        ThirdPartyEntry(
            name = "AndroidX VersionedParcelable",
            coordinates = "androidx.versionedparcelable",
            license = "Apache-2.0",
            homepage = "https://developer.android.com/jetpack/androidx/releases/versionedparcelable",
            icon = Icons.Rounded.Inventory2,
        ),
        ThirdPartyEntry(
            name = "AndroidX Window",
            coordinates = "androidx.window",
            license = "Apache-2.0",
            homepage = "https://developer.android.com/jetpack/androidx/releases/window",
            icon = Icons.Rounded.DesktopWindows,
        ),
        // —— Google：Jetpack Compose ——
        ThirdPartyEntry(
            name = "Jetpack Compose",
            coordinates = "androidx.compose",
            license = "Apache-2.0",
            homepage = "https://developer.android.com/jetpack/compose",
            icon = Icons.Rounded.Palette,
        ),
        // —— JetBrains ——
        ThirdPartyEntry(
            name = "Kotlin 标准库",
            coordinates = "org.jetbrains.kotlin",
            license = "Apache-2.0",
            homepage = "https://github.com/JetBrains/kotlin",
            icon = Icons.Rounded.Code,
        ),
        ThirdPartyEntry(
            name = "Kotlinx 协程",
            coordinates = "org.jetbrains.kotlinx",
            license = "Apache-2.0",
            homepage = "https://github.com/Kotlin/kotlinx.coroutines",
            icon = Icons.Rounded.AllInclusive,
        ),
        ThirdPartyEntry(
            name = "Compose Multiplatform 兼容层",
            coordinates = "org.jetbrains.compose",
            license = "Apache-2.0",
            homepage = "https://github.com/JetBrains/compose-multiplatform",
            icon = Icons.Rounded.Widgets,
        ),
        ThirdPartyEntry(
            name = "KotlinX AndroidX Lifecycle",
            coordinates = "org.jetbrains.androidx.lifecycle",
            license = "Apache-2.0",
            homepage = "https://github.com/JetBrains/androidx-lifecycle",
            icon = Icons.Rounded.Loop,
        ),
        ThirdPartyEntry(
            name = "KotlinX AndroidX SavedState",
            coordinates = "org.jetbrains.androidx.savedstate",
            license = "Apache-2.0",
            homepage = "https://github.com/JetBrains/androidx-savedstate",
            icon = Icons.Rounded.Bookmark,
        ),
        ThirdPartyEntry(
            name = "JetBrains Annotations",
            coordinates = "org.jetbrains",
            license = "Apache-2.0",
            homepage = "https://github.com/JetBrains/annotations",
            icon = Icons.AutoMirrored.Rounded.StickyNote2,
        ),
        // —— 其余社区项目 ——
        ThirdPartyEntry(
            name = "Coil",
            coordinates = "io.coil-kt.coil3",
            license = "Apache-2.0",
            homepage = "https://github.com/coil-kt/coil",
            icon = Icons.Rounded.Image,
        ),
        ThirdPartyEntry(
            name = "Okio",
            coordinates = "com.squareup.okio",
            license = "Apache-2.0",
            homepage = "https://github.com/square/okio",
            icon = Icons.Rounded.Waves,
        ),
        ThirdPartyEntry(
            name = "Accompanist",
            coordinates = "com.google.accompanist",
            license = "Apache-2.0",
            homepage = "https://github.com/google/accompanist",
            icon = Icons.Rounded.MusicNote,
        ),
        ThirdPartyEntry(
            name = "JSpecify",
            coordinates = "org.jspecify",
            license = "Apache-2.0",
            homepage = "https://jspecify.dev",
            icon = Icons.Rounded.School,
        ),
        ThirdPartyEntry(
            name = "ListenableFuture",
            coordinates = "com.google.guava",
            license = "Apache-2.0",
            homepage = "https://github.com/google/guava",
            icon = Icons.Rounded.Schedule,
        ),
    )

/**
 * 仅在构建时使用、不进入 APK 的工具。
 *
 * 与 [BundledThirdPartyEntries] 分开列，是因为这些工具的许可证义务由源码分发方履行，
 * 不会被打包进应用；混在一起会让读者误以为安装包里带着 Gradle.
 */
internal val BuildToolEntries: List<ThirdPartyEntry> =
    listOf(
        ThirdPartyEntry(
            name = "Gradle",
            coordinates = "gradle",
            license = "Apache-2.0",
            homepage = "https://gradle.org",
            icon = Icons.Rounded.AccountTree,
        ),
        ThirdPartyEntry(
            name = "Android Gradle 插件",
            coordinates = "com.android.tools.build:gradle",
            license = "Apache-2.0",
            homepage = "https://developer.android.com/build",
            icon = Icons.Rounded.Android,
        ),
        ThirdPartyEntry(
            name = "Kotlin Gradle 插件",
            coordinates = "org.jetbrains.kotlin:kotlin-gradle-plugin",
            license = "Apache-2.0",
            homepage = "https://github.com/JetBrains/kotlin",
            icon = Icons.Rounded.Code,
        ),
        ThirdPartyEntry(
            name = "Foojay 工具链解析器",
            coordinates = "org.gradle.toolchains.foojay-resolver-convention",
            license = "Apache-2.0",
            homepage = "https://github.com/gradle/foojay-toolchains",
            icon = Icons.AutoMirrored.Rounded.Label,
        ),
    )

/**
 * 涉及的许可证全文，键为 SPDX 标识。
 *
 * 目前第三方组件只有 Apache-2.0 一种，本项目自身是 GPL-3.0-only，所以是两条。
 * 引入别的许可证时在这里加一条、把官网原文放进 assets，再把相关组件的
 * `ThirdPartyEntry.license` 指向这个键即可——页面的「许可证全文」分组是按
 * 组件表里实际用到的许可证去查这张表的，不用另外维护一份清单。
 */
internal val LicenseTexts: Map<String, LicenseText> =
    mapOf(
        "Apache-2.0" to
            LicenseText(
                name = "Apache License 2.0",
                spdxId = "Apache-2.0",
                assetPath = "licenses/apache-2.0.txt",
            ),
        ProjectLicenseSpdxId to
            LicenseText(
                name = "GNU General Public License v3.0",
                spdxId = ProjectLicenseSpdxId,
                assetPath = "licenses/gpl-3.0.txt",
            ),
    )

/**
 * 本项目自身的许可证（SPDX 标识）。
 *
 * 展示名从 [LicenseTexts] 取
 */
internal const val ProjectLicenseSpdxId = "GPL-3.0-only"

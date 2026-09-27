import org.gradle.api.artifacts.Configuration
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.time.LocalDate

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "dev.hk256.retimer"
    compileSdk = 35

    defaultConfig {
        applicationId = "dev.hk256.retimer"
        minSdk = 30
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
        buildConfigField("String", "BUILD_DATE", "\"${LocalDate.now()}\"")
    }

    buildFeatures {
        buildConfig = true
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_17
    }
}

// 把实际依赖的 group 导出给单元测试比对。只导出 group 不导出 artifact：清单本来
// 就按项目列，同 group 的版本变动不该刷出噪声。
val exportLicenseGroups by tasks.registering {
    description = "导出 release 运行时依赖的 Maven group，供许可清单完整性测试比对"
    group = "verification"
    val runtimeClasspath = configurations.named("releaseRuntimeClasspath")
    val outputFile = layout.buildDirectory.file("generated/license-groups/runtime-groups.txt")
    inputs.files(runtimeClasspath)
    outputs.file(outputFile)
    doLast {
        val classpath: Configuration = runtimeClasspath.get()
        // 本地模块（`:core`）没有 group，留空——它们是本项目自己，不进第三方清单。
        val groups =
            classpath.resolvedConfiguration
                .lenientConfiguration
                .allModuleDependencies
                .map { it.moduleGroup }
                .filter { it.isNotBlank() }
                .toSortedSet()
        outputFile.get().asFile.apply {
            parentFile.mkdirs()
            writeText(groups.joinToString(separator = "\n", postfix = "\n"))
        }
    }
}

tasks.withType<Test>().configureEach {
    // 测试要按相对路径读上面的导出文件和 assets 里的许可证正文，工作目录必须钉死。
    workingDir = projectDir
    dependsOn(exportLicenseGroups)
}

dependencies {
    implementation(project(":core"))
    implementation(platform("androidx.compose:compose-bom:2025.12.01"))
    implementation("androidx.activity:activity-compose:1.10.0")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    // 缩略图加载：Coil 3 的 VideoFrameDecoder 能直接取视频首帧，图片和视频走同一套加载。
    implementation("io.coil-kt.coil3:coil-compose:3.4.0")
    implementation("io.coil-kt.coil3:coil-video:3.4.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.exifinterface:exifinterface:1.4.2")
    debugImplementation("androidx.compose.ui:ui-tooling")
    testImplementation(kotlin("test"))
}

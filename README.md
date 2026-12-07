# Retimer 

[![License](https://img.shields.io/badge/License-GPL%20v3-blue.svg)](LICENSE)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.0-purple.svg)](https://kotlinlang.org/)
[![Android](https://img.shields.io/badge/Android-11%2B-green.svg)](https://developer.android.com/)

---

Retimer 是一款用于修复媒体日期和文件时间戳的开源工具，拯救你混乱的相册排序。目前支持 Android 平台。

> [!IMPORTANT]
> - 本项目仍处于早期开发中，项目主要代码由 DeepSeek V4.1 Flash 完成，**请务必在使用本项目前做好数据备份！**
> - 图片支持常见格式；视频只支持 MP4 系容器（mp4/m4v/mov/3gp/3g2），其他视频容器（MKV/WebM/AVI/TS 等）暂不支持修改拍摄日期，遇到时会跳过并说明原因

## 功能

- 自动解析：支持三种方式：
    - 元数据：图片用 `ExifInterface` 读取 EXIF 信息（优先级：`DateTimeOriginal`→`DateTimeDigitized`→`DateTime`），视频读容器里的拍摄时间（`moov/mvhd` 的 creation_time，与系统扫描相册用的是同一个字段）；文件里没有日期时退回图库记录的拍摄日期（MediaStore 的 `DATE_TAKEN`，即"保存日期"）
    - 文件名：按规则正则在文件名中匹配时间，支持自定义规则
    - 修改时间：文件修改时间
- 手动编辑时间：可以逐项设置时间，也可按需统一设置
- 批量元数据修复：一键将日期写入图片的 Exif 信息和视频容器的拍摄时间（MP4 系）中
- 修改结果实时同步至系统相册 MediaStore，确保第三方相册应用正确排序

## 技术架构

- Kotlin + Jetpack Compose
- 模块化设计：
    - `:core`：纯 Kotlin 逻辑层，包含与平台无关的媒体模型、文件名日期解析、时间转换、ISO-BMFF 容器时间读写和单元测试
    - `:app`：Android 表现层，处理 Android 专用的元数据和 MediaStore 实现
- 设计语言：Material 3 Expressive，支持动态色彩

### 一个文件的处理流程

1. 选入：通过相册选择器/SAF 选中后，反查媒体库条目补全信息（拍摄日期、真实文件名、原始路径），并得到可写的媒体条目地址
2. 按所选来源生成候选时间
3. 编辑：`TimeTransform` 算出目标 `Instant`，可以手动编辑覆盖
4. 修复（写入）：`createWriteRequest` 获取批量写入授权 →
   - 图片：写入 EXIF 信息（`DateTimeOriginal`、`DateTimeDigitized` 和 `DateTime`）
   - 视频：原地改写 MP4 系容器 `moov/mvhd` 及各轨道 `trak/tkhd`、`trak/mdia/mdhd` 的 creation_time/modification_time（长度不变），其他容器跳过
   → 回读校验 → 等待媒体库 `DATE_TAKEN` 跟上（`DATE_TAKEN` 由 MediaProvider 按文件元数据重算，应用不能直接改）→ 可选用真实路径 `setLastModified` 同步文件修改时间
5. 结果：每项返回 成功/部分成功/跳过/失败，失败原因逐条说明并汇总

## 构建

- JDK: 17+
- Android SDK: API 30 (Android 11) or higher
- Build System: Gradle 8.4+

```bash
# 测试 core 模块逻辑
./gradlew :core:test

# 构建 Debug APK
./gradlew :app:assembleDebug
```

对于 Windows，请使用 `gradlew.bat`。Debug APK 会生成在 `app/build/outputs/apk/debug/` 中。

## 许可证

Copyright (C) 2026 白隐Hakuin

本项目采用 [GNU General Public License v3.0](LICENSE) 授权。

应用内亦提供第三方组件的许可证清单（设置 → 关于 → 第三方开源许可），随 APK 一并分发。

# App Isolation Tools

[![GitHub stars](https://img.shields.io/github/stars/Android-Mods-Tools/AppIsolationTools?style=flat-square&color=e0a500&label=stars)](https://github.com/Android-Mods-Tools/AppIsolationTools/stargazers)
[![GitHub release downloads](https://img.shields.io/github/downloads/Android-Mods-Tools/AppIsolationTools/total?style=flat-square&color=007ec6)](https://github.com/Android-Mods-Tools/AppIsolationTools/releases)
[![GitHub release](https://img.shields.io/github/v/release/Android-Mods-Tools/AppIsolationTools?style=flat-square&color=2da44e)](https://github.com/Android-Mods-Tools/AppIsolationTools/releases/latest)
![Android 15–17](https://img.shields.io/badge/Android-15%E2%80%9317-168454?style=flat-square&logo=android&logoColor=white)

[日本語](../README.md) · [English](../README.en.md) · [한국어](README.ko.md) · 简体中文 · [繁體中文](README.zh-TW.md) · [Русский](README.ru.md) · [Português (Brasil)](README.pt-BR.md) · [Bahasa Indonesia](README.id.md) · [Türkçe](README.tr.md) · [Español](README.es.md)

这是一款**专用于 Bootloader 锁定状态下的临时 root（Locked Bootloader / 未解 BL）**的 Android 管理应用。您可以按应用配置隔离环境，查看引擎运行状态以及目标进程的挂载情况。

## 获取方式

从 [GitHub Releases](https://github.com/Android-Mods-Tools/AppIsolationTools/releases) 下载正式版 APK，或在 [Android Mods Manager](https://github.com/Android-Mods-Tools/AndroidModsManager) 中选择 **App Isolation Tools**。

正式版 APK 内置了基于[引擎提交 `6f0d4e9`](https://github.com/Android-Mods-Tools/app-isolation-engine/commit/6f0d4e94adccab19d9f06a28528bc2d31b8c02cd) 构建的以下两个组件，无需手动编译即可直接在管理应用中部署和更新：

- 修改版 OnyxZygisk v1.09 引擎（`v1.09-isolation.1`）
- 适用于 Zygisk Next 的伴生模块 `app_isolation_zn`（v1.1.0，内置版本显示为 `1.1.0-6f0d4e9`）

## 支持环境与限制

- Android 15 / 16 / 17（API 35 及以上），ARM64。运行 Android 16 的 arrows M08 也在支持范围内。
- 需要 Zygisk Next 或 OnyxZygisk v1.09。当两者同时启用时，优先使用 OnyxZygisk。
- 仅管理设备主用户（用户 0）下的应用。

**不支持已解锁 Bootloader（BLU）的设备。** 在基于硬件的 [Android Key Attestation](https://source.android.com/docs/security/features/keystore/attestation) 机制下，验证方可通过 `RootOfTrust` 中的 `deviceLocked` 和 `verifiedBootState` 字段识别解锁状态。挂载或模块隔离无法改变该硬件证明结果。

即使在未解锁 Bootloader 的设备上，也无法保证清除所有 root 痕迹或通过特定应用的全部检测。

## 隔离原理

- **挂载隔离。** 在两个后端上，`StrictClean` 均会处理 Hybrid Mount 在 `/system/lib64` 和 `/vendor/lib64` 创建的 OverlayFS 挂载，以及 `/adb/*` 下被识别为 root 相关的挂载。它会依据 `parent_id` 追踪挂载的父子层级，按先子后父的顺序依次卸载，最多执行 3 轮处理，并在之后重新扫描确认是否仍有残留目标。
- **模块加载控制。** 修改版 OnyxZygisk 引擎会在所选应用的常规进程和隔离进程中跳过 Classic 与 FN 模块的加载。在 Zygisk Next 下，则由伴生模块负责隔离挂载。
- **可选路径保护。** 在兼容的 TempRoot 环境中，可与 LKM 版 SUSFS 联动以隐藏本工具自身的路径。

本工具不会修改目标 APK 或其检测逻辑，也不会 Hook 目标应用的 Java、JNI 或原生函数，更不会篡改检测结果。管理应用本身不包含网络权限（`INTERNET`）或常驻后台服务。

## 不同后端的区别

| 后端 | 隔离机制 | 适用范围与注意事项 |
| --- | --- | --- |
| 修改版 OnyxZygisk v1.09 | 由引擎直接控制模块加载和 `StrictClean`。 | 作用于所选应用的常规进程和隔离进程，不影响其他应用的设置。 |
| 原版 Zygisk Next + 伴生模块 | `app_isolation_zn` 依据 `policy.v1` 执行 `StrictClean`。 | 作用于所选应用。其他 Zygisk 模块是否加载仍取决于其自身设置。 |
| 原版 Zygisk Next + KernelSU 联动 | DenyList 强制模式与 KernelSU 挂载隔离的适用范围不同。 | 影响在 KernelSU 中启用了**卸载模块**的所有非 root 应用。即使未被选中的应用也可能无法使用 GPU 驱动或音频模块。 |

**管理应用中的 KernelSU 挂载隔离联动仅用于状态展示（只读）**，不会通过管理应用注册或取消注册挂载。在**诊断**中可查看 Zygisk Next 的 `memory_type`、`linker`、DenyList 设置以及本次启动期间同步到 KernelSU 的计数。这些计数仅记录挂载注册情况，无法判定特定应用是否成功隔离或哪些模块已被加载。

目前没有在相同设备、应用和模块组合下对比启动时间或内存占用的基准测试。上表仅说明适用范围的差异，不代表性能优劣或拦截率保证。

## 首次配置

打开管理应用并授予 root 权限，然后在**诊断**中查看检测到的后端与版本。

若无法确认 root 权限，应用将显示**无法获取 root 权限**，而非直接展示原始 `su` 错误信息。请在 KernelSU 等 root 管理器中为 App Isolation Tools 授予超级用户权限，然后点击**重新检查**。

### Zygisk Next

Zygisk Next 本体需另行安装。在**应用**标签页的**系统引擎**下选择**安装内置模块**。安装完成后请保存当前工作，点击屏幕顶部的**立即重启**并确认重启设备。

若开启了 DenyList 强制执行，伴生模块将无法在列表中的应用内加载。出现冲突警告卡片时，可选择**切换为仅卸载（just_umount）**。**此更改将影响整个 DenyList。**

### OnyxZygisk v1.09

选择**暂存引擎更新**以备份当前文件并暂存兼容版引擎。保存工作后，选择**激活引擎 · 软重启**并确认。由于会同时重新加载守护进程与 Android 框架，正在运行的应用将被关闭。

即使是手动刷入的引擎，只要模块端与运行时端文件的 SHA-256 哈希值与内置版本一致，管理应用也会将其识别为已暂存。但直接刷入不会在管理应用中生成用于恢复的备份。

## 选择目标应用

1. 点击**选择目标应用**打开全屏应用选择器。可按应用名或包名搜索，并按**用户应用**、**已隔离**或**全部**筛选。**全部**会列出 Android 允许管理应用查看的所有候选目标应用。
2. 点击某一行应用即可返回管理界面。仅选中应用不会修改其设置。
3. 开启或关闭**下次启动时隔离**，然后点击**应用到此应用**确认。仅目标应用会被关闭，下次打开时新设置即生效，无需软重启或重启设备。
4. 点击**已隔离的应用**中的某一行，可在不改动设置的前提下切换当前查看的应用。

**已隔离**表示已保存该应用的隔离规则。您可以在**诊断**中查看引擎加载状态、目标进程以及系统 OverlayFS 挂载数。实际效果请打开目标应用自行验证。

## TempRoot 上的 LKM 版 SUSFS 联动

### 自动检测

仅当 `susfs_guard_lkm` 处于运行状态（`live`），且 KernelSU 同时报告 SUSFS 状态为 `Supported` 并具备 `SUSFS_LKM_MODULES` 特性时，**应用**与**诊断**页面才会显示 SUSFS 卡片。若 `ksud` 为符号链接，仅当其解析后的真实目标位于 `/data/adb` 目录下且为可执行的常规文件时才会被采用。

卡片会显示版本、已启用的核心功能，以及实际存在的工具相关路径总数与已注册数量。若无法获取数量，将显示**未知**。仅凭数量无法判断路径由谁注册，也无法确认各个应用实际可见的内容。

**诊断**中的卡片为只读。不支持官方 KernelSU 的内核源码补丁版。未搭载 SUSFS 的设备不会显示此卡片，界面保持原有样式。

### 保护工具自身路径（可选）

当 `CONFIG_KSU_SUSFS_SUS_PATH` 已启用且管理应用能够读写 `/proc/susfs_path` 时，**应用**标签页会显示**保护工具路径**。

- **开启**并确认后，会将下表中实际存在且尚未注册的路径（最多 4 项）逐一注册到 `/proc/susfs_path`。
- **关闭**后，会依据本次启动 ID 及新增记录，仅移除本应用在本次启动期间添加的路径，保留手动注册或其他模块添加的原有规则。
- **重新同步。** 若在保持路径保护开启的情况下重启设备，之后打开管理应用时若检测到存在漏注册路径，每个会话最多会自动尝试重新同步一次；在存在缺失项时也可手动点击**立即同步**。

### 目录权限自动修复

在每次路径操作前，应用都会检查对应路径的权限，并在操作完成后（包含操作失败的情况）恢复原本的安全权限。每次启用、禁用或同步操作结束时，也会再次复查目标目录。对于如 `0777` 这类允许用户组或其他用户写入的权限，将自动修复为以下默认值：

| 目标目录 | 修复默认值 |
| --- | --- |
| `/data/adb/app-isolation-tools` | `0700` |
| `/data/adb/onyxzygisk` | `0555` |
| `/data/adb/modules/onyxzygisk` | `0755` |
| `/data/adb/modules/app_isolation_zn` | `0755` |

## 更新与恢复

打开管理应用或手动检查状态时，若检测到已安装版本与内置版本不一致且满足更新条件，应用会自动准备更新。OnyxZygisk 要求此前通过管理应用部署过；Zygisk Next 要求已安装伴生模块且当前无待生效的更新文件。

每个后端在单次会话中最多自动尝试更新一次。完成后会通过 Snackbar 提示，应用更新所需的操作仍保留在**应用**标签页顶部的卡片中。**更新绝不会自动触发重启。** 无论是软重启还是整机重启，都必须在确认弹窗中由您明确同意后才会执行。

- **单独取消某个应用的隔离**：关闭该应用的隔离开关并确认即可。若应用已被卸载，请在**已隔离的应用**列表中选择它并点击**移除此注册项**。
- **隔离策略文件损坏时**：选择**恢复隔离策略**。应用会先备份损坏的原文件，再保留可读取且无歧义的有效规则；若无任何规则可恢复，策略将重置为空。
- **Zygisk Next** 的**移除模块**会保留您的隔离设置，仅删除伴生模块及待生效的更新文件。正在运行的伴生模块将在重启设备后停止。
- **OnyxZygisk** 的**恢复之前的引擎**会在保留全部应用隔离规则的前提下，还原已备份的引擎文件。若引擎更新中途中断，请先执行此恢复操作，之后再重新准备更新。恢复后的版本将在系统引擎重新加载后生效。

## 支持语言

本应用支持以下 10 种语言：

- English / 日本語 / 한국어 / 简体中文 / 繁體中文 / Русский / Português (Brasil) / Bahasa Indonesia / Türkçe / Español

支持 Android 13 及以上系统的“应用语言”设置（`locales_config.xml`），您可以在系统设置中单独指定本应用的显示语言。

## 开源代码与许可协议

[管理应用](https://github.com/Android-Mods-Tools/AppIsolationTools)与[配套引擎](https://github.com/Android-Mods-Tools/app-isolation-engine)均基于 [AGPL-3.0](../LICENSE) 协议开源，作者为 ryuya0124。前往**关于** → **开源许可**可查看上游 OnyxZygisk 及各依赖库的许可证与声明。

[开发者文档](DEVELOPMENT.md) · [构建环境](build-environment.md) · [发布流程](releasing.md)

## 支持开发

如果这个项目对你有帮助，欢迎通过 [GitHub Sponsors](https://github.com/sponsors/ryuya0124) 支持我的开发工作。

[![支持开发](https://img.shields.io/badge/Sponsor-EA4AAA?style=for-the-badge&logo=githubsponsors&logoColor=white)](https://github.com/sponsors/ryuya0124)

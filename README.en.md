# App Isolation Tools

[![GitHub stars](https://img.shields.io/github/stars/Android-Mods-Tools/AppIsolationTools?style=flat-square&color=e0a500&label=stars)](https://github.com/Android-Mods-Tools/AppIsolationTools/stargazers)
[![GitHub release downloads](https://img.shields.io/github/downloads/Android-Mods-Tools/AppIsolationTools/total?style=flat-square&color=007ec6)](https://github.com/Android-Mods-Tools/AppIsolationTools/releases)
[![GitHub release](https://img.shields.io/github/v/release/Android-Mods-Tools/AppIsolationTools?style=flat-square&color=2da44e)](https://github.com/Android-Mods-Tools/AppIsolationTools/releases/latest)
![Android 15–17](https://img.shields.io/badge/Android-15%E2%80%9317-168454?style=flat-square&logo=android&logoColor=white)

[日本語](README.md) · English · [한국어](docs/README.ko.md) · [简体中文](docs/README.zh-CN.md) · [繁體中文](docs/README.zh-TW.md) · [Русский](docs/README.ru.md) · [Português (Brasil)](docs/README.pt-BR.md) · [Bahasa Indonesia](docs/README.id.md) · [Türkçe](docs/README.tr.md) · [Español](docs/README.es.md)

App Isolation Tools is an Android manager **exclusively for temporary root with a locked bootloader**. It lets you configure isolation per app, check whether the engine is running, and inspect mounts for the target app’s processes.

## Get the app

Download the release APK from [GitHub Releases](https://github.com/Android-Mods-Tools/AppIsolationTools/releases) or select **App Isolation Tools** in [Android Mods Manager](https://github.com/Android-Mods-Tools/AndroidModsManager).

The release APK bundles two components built from [engine commit `6f0d4e9`](https://github.com/Android-Mods-Tools/app-isolation-engine/commit/6f0d4e94adccab19d9f06a28528bc2d31b8c02cd). You can deploy and update both from the manager without building them yourself.

- The modified OnyxZygisk v1.09 engine (`v1.09-isolation.1`)
- The `app_isolation_zn` companion module for Zygisk Next (v1.1.0, displayed as `1.1.0-6f0d4e9`)

## Requirements and limitations

- Android 15 / 16 / 17 (API 35 or later), ARM64. This includes the arrows M08 running Android 16.
- Zygisk Next or OnyxZygisk v1.09 is required. OnyxZygisk takes priority when both are enabled.
- The manager handles apps belonging to the device’s primary user (user 0).

**Devices with an unlocked bootloader (BLU) are unsupported.** With hardware-backed [Android Key Attestation](https://source.android.com/docs/security/features/keystore/attestation), a verifier can identify an unlocked bootloader from the `deviceLocked` and `verifiedBootState` fields in `RootOfTrust`. Mount and module isolation cannot change this attestation.

Even with a locked bootloader, there is no guarantee that isolation will remove every trace of root or that a particular app’s checks will pass.

## How isolation works

- **Mount isolation.** On both backends, `StrictClean` covers Hybrid Mount’s OverlayFS mounts at `/system/lib64` and `/vendor/lib64`, as well as mounts identified as root-related under `/adb/*`. It follows `parent_id` links to unmount children before their parents. It makes up to three passes and rescans to check for remaining targets.
- **Module loading.** The modified OnyxZygisk engine skips Classic and FN modules in both regular and isolated processes of selected apps. On Zygisk Next, the companion isolates mounts.
- **Optional path protection.** On compatible TempRoot systems, you can use LKM-based SUSFS to hide the tool’s own paths.

The target APK and its checks stay intact. The tool does not hook the target app’s Java, JNI, or native functions or replace check results. The manager has no `INTERNET` permission or persistent service.

## Backend comparison

| Backend | How it works | Scope and caveats |
| --- | --- | --- |
| Modified OnyxZygisk v1.09 | The engine controls module loading and `StrictClean`. | Covers regular and isolated processes of selected apps. Other apps keep their settings. |
| Unmodified Zygisk Next with the companion | `app_isolation_zn` applies `StrictClean` according to `policy.v1`. | Covers selected apps. Other Zygisk modules may still load depending on their own settings. |
| Unmodified Zygisk Next with KernelSU integration | DenyList enforcement and KernelSU mount isolation have different scopes. | KernelSU mount isolation affects all non-root apps with **Unmount modules** enabled in KernelSU. Even unselected apps may lose access to GPU drivers or audio modules. |

**KernelSU mount integration is read-only in the manager.** The manager does not register or unregister mounts. **Diagnostics** shows the Zygisk Next `memory_type`, `linker`, and DenyList settings, along with KernelSU sync counts for the current boot. These counts record mount registrations. They cannot establish whether a particular app was isolated or which modules loaded.

There are no comparative benchmarks for startup time or memory use with the same device, app, and module configuration. The table describes scope. It makes no claim about relative performance or guaranteed blocking rates.

## First-time setup

Open the manager, grant root access, and check the detected backend and version in **Diagnostics**.

When the manager cannot confirm root access, it displays **Root access unavailable** in place of raw `su` errors. Grant App Isolation Tools superuser permission in your root manager, such as KernelSU, then tap **Check again**.

### Zygisk Next

Install Zygisk Next separately. On the **Apps** tab, select **Install bundled module** under **System engine**. After installation, save your work, tap **Restart now** at the top of the screen, and confirm the device restart.

DenyList enforcement prevents the companion from loading in listed apps. If the conflict warning appears, you can choose **Switch to unmount only (just_umount)** on the warning card. **This change affects the entire DenyList.**

### OnyxZygisk v1.09

Choose **Stage engine update** to back up the current files and stage the compatible engine. Save your work, select **Activate engine · Soft restart**, and confirm. This reloads the daemon and Android framework together, closing running apps.

The manager also recognizes a directly flashed engine as staged when the SHA-256 hashes of both the module and runtime files match the bundled copies. Flashing the engine directly does not create a backup in the manager.

## Choose a target app

1. Tap **Choose target app** to open the full-screen picker. Search by app or package name and filter by **User apps**, **Isolated**, or **All**. **All** lists eligible apps that Android allows the manager to see.
2. Tap an app to return to the manager. Selecting an app leaves its settings unchanged.
3. Turn **Isolate on next launch** on or off and confirm with **Apply to this app**. Only the target app closes. The change takes effect the next time you open it. No soft restart or device restart is required.
4. Tap a row under **Isolated apps** to switch the displayed app without changing its settings.

**Isolated** means that an isolation rule is saved. **Diagnostics** shows the engine’s load status, target processes, and system OverlayFS mount counts. Open the target app to verify its behavior.

## LKM-based SUSFS on TempRoot

### Automatic detection

The SUSFS card appears in **Apps** and **Diagnostics** only when `susfs_guard_lkm` is running (`live`) and KernelSU reports both `Supported` for SUSFS and the `SUSFS_LKM_MODULES` feature. The manager accepts a symlinked `ksud` only if it resolves to an executable regular file under `/data/adb`.

The card shows the version, key enabled features, and the registered and total counts for existing tool paths. It shows **Unknown** if the count is unavailable. The count alone cannot identify who registered a path or what individual apps can see.

The **Diagnostics** card is read-only. The official KernelSU kernel source patch is unsupported. Devices without SUSFS keep the usual interface without the card.

### Protect the tool’s own paths (optional)

**Protect tool paths** appears on the **Apps** tab when `CONFIG_KSU_SUSFS_SUS_PATH` is enabled and the manager can read and write `/proc/susfs_path`.

- **Turn it on** and confirm to register each existing, unregistered path from the table below with `/proc/susfs_path` (up to four paths).
- **Turn it off** to remove only paths the manager added during the current boot. It uses the boot ID and its record of additions to preserve pre-existing manual registrations and rules from other modules.
- **Resync** runs automatically at most once per session if the manager finds missing registrations when you open it, for example after restarting the device with protection enabled. You can also tap **Sync now** when registrations are missing.

### Automatic directory permission recovery

The manager checks permissions before each path operation and restores the original safe permissions afterward, even if the operation fails. It also rechecks the directories at the end of each enable, disable, or sync operation. If permissions allow writes by the group or others, as with `0777`, it restores the following defaults.

| Directory | Recovery default |
| --- | --- |
| `/data/adb/app-isolation-tools` | `0700` |
| `/data/adb/onyxzygisk` | `0555` |
| `/data/adb/modules/onyxzygisk` | `0755` |
| `/data/adb/modules/app_isolation_zn` | `0755` |

## Updates and recovery

The manager checks for updates when you open it or request a status check. If the installed version differs from the bundled version, the manager automatically stages eligible updates. OnyxZygisk requires a previous deployment by the manager. For Zygisk Next, the companion must already be installed with no update pending.

The manager attempts an automatic update at most once per backend per session. A Snackbar reports completion. A card at the top of **Apps** stays visible with the action needed to apply the update. **Updates never trigger an automatic restart.** A soft restart or device restart requires your explicit confirmation.

- **To disable isolation for one app**, turn off its isolation switch and confirm. For an uninstalled app, select its entry in the isolated apps list and choose **Remove this registration**.
- **Restore isolation policy** backs up a damaged policy file and keeps valid, unambiguous rules. If none can be recovered, the policy will be empty.
- **Zygisk Next** keeps your isolation settings when you select **Remove module**. This removes the companion and any pending update files. A running companion stops after the device restarts.
- **OnyxZygisk** offers **Restore previous engine** to restore the saved files while keeping all app isolation rules. If an update was interrupted, perform this recovery step first. The restored version takes effect when the system engine reloads.

## Supported languages

The app supports 10 languages:

- English / 日本語 / 한국어 / 简体中文 / 繁體中文 / Русский / Português (Brasil) / Bahasa Indonesia / Türkçe / Español

It supports Android 13+ per-app language settings (`locales_config.xml`), allowing you to choose the display language per app in Android Settings.

## Source and license

The [manager](https://github.com/Android-Mods-Tools/AppIsolationTools) and [engine](https://github.com/Android-Mods-Tools/app-isolation-engine) are published under the [AGPL-3.0](LICENSE) license. The author is ryuya0124. Open **About** → **Open-source licenses** to view licenses and notices for upstream OnyxZygisk and the dependencies.

[Developer documentation](docs/DEVELOPMENT.md) · [Build environment](docs/build-environment.md) · [Release instructions](docs/releasing.md)

## Support development

If this project helps you, consider supporting my work on [GitHub Sponsors](https://github.com/sponsors/ryuya0124).

[![Support development](https://img.shields.io/badge/Sponsor-EA4AAA?style=for-the-badge&logo=githubsponsors&logoColor=white)](https://github.com/sponsors/ryuya0124)

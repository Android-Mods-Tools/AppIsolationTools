# App Isolation Tools

[![GitHub stars](https://img.shields.io/github/stars/Android-Mods-Tools/AppIsolationTools?style=flat-square&color=e0a500&label=stars)](https://github.com/Android-Mods-Tools/AppIsolationTools/stargazers)
[![GitHub release downloads](https://img.shields.io/github/downloads/Android-Mods-Tools/AppIsolationTools/total?style=flat-square&color=007ec6)](https://github.com/Android-Mods-Tools/AppIsolationTools/releases)
[![GitHub release](https://img.shields.io/github/v/release/Android-Mods-Tools/AppIsolationTools?style=flat-square&color=2da44e)](https://github.com/Android-Mods-Tools/AppIsolationTools/releases/latest)
![Android 15–17](https://img.shields.io/badge/Android-15%E2%80%9317-168454?style=flat-square&logo=android&logoColor=white)

[日本語](../README.md) · [English](../README.en.md) · [한국어](README.ko.md) · [简体中文](README.zh-CN.md) · 繁體中文 · [Русский](README.ru.md) · [Português (Brasil)](README.pt-BR.md) · [Bahasa Indonesia](README.id.md) · [Türkçe](README.tr.md) · [Español](README.es.md)

這是一款**專為 Bootloader 鎖定狀態下的臨時 root（Locked Bootloader／未解 BL）打造**的 Android 管理應用程式。您可以針對個別應用程式設定獨立的執行環境隔離，檢視引擎運作狀態，並確認目標處理程序的掛載狀況。

## 取得方式

從 [GitHub Releases](https://github.com/Android-Mods-Tools/AppIsolationTools/releases) 下載正式版 APK，或在 [Android Mods Manager](https://github.com/Android-Mods-Tools/AndroidModsManager) 中選取 **App Isolation Tools**。

正式版 APK 內建了由[引擎提交 `6f0d4e9`](https://github.com/Android-Mods-Tools/app-isolation-engine/commit/6f0d4e94adccab19d9f06a28528bc2d31b8c02cd) 建置的以下兩個元件，無需手動編譯，直接從管理應用程式即可部署與更新：

- 修改版 OnyxZygisk v1.09 引擎（`v1.09-isolation.1`）
- 適用於 Zygisk Next 的協同模組 `app_isolation_zn`（v1.1.0，內建版本顯示為 `1.1.0-6f0d4e9`）

## 支援環境與限制

- Android 15 / 16 / 17（API 35 以上），ARM64。執行 Android 16 的 arrows M08 亦在支援範圍內。
- 需要 Zygisk Next 或 OnyxZygisk v1.09。兩者同時啟用時，將優先使用 OnyxZygisk。
- 僅管理裝置主要使用者（使用者 0）所屬的應用程式。

**不支援已解鎖 Bootloader（BLU）的裝置。** 透過硬體支援的 [Android Key Attestation](https://source.android.com/docs/security/features/keystore/attestation)，驗證端可從 `RootOfTrust` 的 `deviceLocked` 與 `verifiedBootState` 欄位判別 Bootloader 解鎖狀態。掛載或模組隔離無法改變這項證明結果。

即使在未解鎖 Bootloader 的裝置上，也無法保證消除所有 root 痕跡，亦不保證通過特定應用程式的各項檢測。

## 隔離運作原理

- **掛載隔離。** 在兩個後端中，`StrictClean` 皆會處理 Hybrid Mount 於 `/system/lib64` 與 `/vendor/lib64` 建立的 OverlayFS 掛載，以及 `/adb/*` 下識別為 root 相關的掛載。它會透過 `parent_id` 追蹤掛載的父子關聯，依先子後父的順序逐層卸載，最多執行 3 輪處理，並於事後重新掃描確認是否仍有殘留目標。
- **模組載入控制。** 修改版 OnyxZygisk 引擎會在所選應用程式的一般處理程序與隔離處理程序中略過 Classic 與 FN 模組的載入。於 Zygisk Next 環境下，則由協同模組負責隔離掛載。
- **選用路徑保護。** 在相容的 TempRoot 環境中，可搭配 LKM 版 SUSFS 隱藏本工具自身的路徑。

本工具不會修改目標 APK 或其檢測機制，也不會 Hook 目標應用程式的 Java、JNI 或原生函式，更不會竄改檢測結果。管理應用程式本身不具網路權限（`INTERNET`），也沒有常駐背景服務。

## 不同後端的差異

| 後端 | 隔離機制 | 適用範圍與注意事項 |
| --- | --- | --- |
| 修改版 OnyxZygisk v1.09 | 由引擎直接控制模組載入與 `StrictClean`。 | 涵蓋所選應用程式的一般處理程序與隔離處理程序，不會更動其他應用程式的設定。 |
| 原版 Zygisk Next ＋ 協同模組 | `app_isolation_zn` 依照 `policy.v1` 執行 `StrictClean`。 | 涵蓋所選應用程式。其他 Zygisk 模組是否載入仍取決於各模組自身的設定。 |
| 原版 Zygisk Next ＋ KernelSU 整合 | DenyList 強制模式與 KernelSU 掛載隔離的適用範圍不同。 | 會影響在 KernelSU 中啟用**卸載模組**的所有非 root 應用程式。即使未被選取的應用程式，也可能無法存取 GPU 驅動程式或音訊模組。 |

**管理應用程式中的 KernelSU 掛載隔離整合僅供狀態檢視（唯讀）**，不會透過管理應用程式登錄或取消掛載。在**診斷**頁面可確認 Zygisk Next 的 `memory_type`、`linker`、DenyList 設定，以及本次開機期間同步至 KernelSU 的計數。該計數僅記錄掛載登錄狀況，無法判定特定應用程式是否成功隔離或哪些模組已載入。

目前並無在相同裝置、應用程式與模組組合下比較啟動時間或記憶體用量的效能基準測試。上表僅說明適用範圍的差異，不代表效能優劣，也不保證特定阻擋率。

## 初次設定

開啟管理應用程式並允許 root 權限，接著在**診斷**頁面確認偵測到的後端與版本。

若無法確認 root 權限，畫面會顯示**無法取得 root 權限**，而非直接輸出原始 `su` 錯誤。請在 KernelSU 等 root 管理工具中授予 App Isolation Tools 超級使用者權限，再點選**重新檢查**。

### Zygisk Next

Zygisk Next 本體需另行安裝。在**應用程式**分頁的**系統引擎**下選取**安裝內建模組**。安裝完成後請儲存您的工作，點選畫面上方的**立即重新啟動**並確認重新啟動裝置。

若啟用了 DenyList 強制執行，協同模組將無法在清單中的應用程式內載入。出現衝突警告卡片時，可選取**切換為僅卸載（just_umount）**。**此變更將套用至整個 DenyList。**

### OnyxZygisk v1.09

選取**暫存引擎更新**以備份現有檔案並暫存相容版引擎。儲存工作後，選取**啟用引擎 · 軟重新啟動**並確認。此操作會同時重新載入守護程式與 Android 架構，因此執行中的應用程式將會關閉。

即使是直接刷入的引擎，只要模組端與執行階段檔案的 SHA-256 雜湊值與內建版本相符，管理應用程式仍會將其辨識為已暫存。但直接刷入並不會在管理應用程式中建立還原用備份。

## 選擇目標應用程式

1. 點選**選擇目標應用程式**以開啟全螢幕選取清單。可依應用程式或套件名稱搜尋，並透過**使用者應用程式**、**已隔離**或**全部**進行篩選。**全部**會列出 Android 允許管理應用程式檢視的所有符合資格候選項目。
2. 點選任一應用程式列即可返回管理畫面。僅選取項目並不會變更設定。
3. 開啟或關閉**下次啟動時隔離**，再點選**套用至此應用程式**確認。僅目標應用程式會被關閉，下次開啟時設定即生效，無需軟重新啟動或重新啟動裝置。
4. 點選**已隔離的應用程式**中的任一列，即可在不更動設定的情況下切換目前檢視的應用程式。

**已隔離**表示已儲存該應用程式的隔離規則。您可在**診斷**中查看引擎載入狀態、目標處理程序與系統 OverlayFS 掛載數。實際運作情況請開啟目標應用程式驗證。

## TempRoot 的 LKM 版 SUSFS 整合

### 自動偵測

僅當 `susfs_guard_lkm` 正在執行（`live`），且 KernelSU 同時回報 SUSFS 為 `Supported` 並具備 `SUSFS_LKM_MODULES` 功能時，**應用程式**與**診斷**分頁才會顯示 SUSFS 卡片。若 `ksud` 為符號連結，僅在其解析後的實際目標位於 `/data/adb` 目錄下且為可執行的一般檔案時才會使用。

卡片會顯示版本、已啟用的核心功能，以及實際存在的工具相關路徑總數與已登錄數量。若無法取得數量，則會顯示**未知**。單憑數量無法判斷路徑的登錄來源，也無法確認個別應用程式實際看到的狀態。

**診斷**頁面的卡片為唯讀。不支援官方 KernelSU 的核心原始碼修補版。未搭載 SUSFS 的裝置不會顯示此卡片，仍可照常使用既有介面。

### 保護工具自身路徑（選用）

當 `CONFIG_KSU_SUSFS_SUS_PATH` 已啟用且管理應用程式能讀寫 `/proc/susfs_path` 時，**應用程式**分頁會顯示**保護工具路徑**。

- **開啟**並確認後，會將下表中實際存在且尚未登錄的路徑（最多 4 項）逐一登錄至 `/proc/susfs_path`。
- **關閉**後，會依據本次開機 ID 與新增紀錄，僅移除本應用程式在本次開機期間新增的路徑，保留手動登錄或其他模組建立的既有規則。
- **重新同步。** 若在開啟保護的狀態下重新啟動裝置，之後開啟管理應用程式時若發現有漏登錄的路徑，每個工作階段最多會自動嘗試重新同步一次；出現遺漏項目時亦可手動點選**立即同步**。

### 目錄權限自動修復

執行每項路徑操作前，系統會先檢查原本的權限，並於操作完成後（包含失敗情況）恢復為原本的安全權限。每次啟用、停用或同步操作結束時，也會再次檢查目標目錄。若權限允許群組或其他使用者寫入（例如 `0777`），將自動修復為下列預設值：

| 目標目錄 | 修復預設值 |
| --- | --- |
| `/data/adb/app-isolation-tools` | `0700` |
| `/data/adb/onyxzygisk` | `0555` |
| `/data/adb/modules/onyxzygisk` | `0755` |
| `/data/adb/modules/app_isolation_zn` | `0755` |

## 更新與還原

開啟管理應用程式或執行狀態檢查時，若已安裝版本與內建版本不同且符合更新條件，系統會自動準備更新。OnyxZygisk 需具備先前由管理應用程式部署的紀錄；Zygisk Next 則需已安裝協同模組且目前沒有待生效的更新檔案。

每個後端在單一工作階段中最多自動嘗試更新一次。完成後會以 Snackbar 通知，套用更新所需的操作仍會保留在**應用程式**分頁頂端的卡片中。**更新絕不會自動觸發重新啟動。** 無論是軟重新啟動或裝置重新啟動，都只會在您於確認畫面明確核准後才執行。

- **解除單一應用程式的隔離**：關閉該應用程式的隔離切換開關並確認即可。若應用程式已解除安裝，請從**已隔離的應用程式**清單中選取該項目，並點選**移除此登錄項目**。
- **隔離原則檔案損毀時**：選取**還原隔離原則**。系統會先備份損毀的原檔，並保留可讀取且無歧義的有效規則；若無任何規則可復原，原則將重設為空。
- **Zygisk Next** 的**移除模組**會保留您的隔離設定，僅移除協同模組與任何待生效的更新檔案。執行中的協同模組將於裝置重新啟動後停止。
- **OnyxZygisk** 的**還原先前的引擎**會在保留所有應用程式隔離規則的前提下，還原先前備份的引擎檔案。若更新過程曾中斷，請先執行此還原步驟，再重新準備更新。還原後的版本將於系統引擎重新載入後生效。

## 支援語言

支援以下 10 種語言：

- English / 日本語 / 한국어 / 简体中文 / 繁體中文 / Русский / Português (Brasil) / Bahasa Indonesia / Türkçe / Español

支援 Android 13 以上系統的「應用程式語言」設定（`locales_config.xml`），可從裝置系統設定中為本應用程式單獨指定顯示語言。

## 公開原始碼與授權條款

[管理應用程式](https://github.com/Android-Mods-Tools/AppIsolationTools)與[相容引擎](https://github.com/Android-Mods-Tools/app-isolation-engine)皆採用 [AGPL-3.0](../LICENSE) 授權條款公開，作者為 ryuya0124。前往**關於** → **開放原始碼授權條款**即可檢視上游 OnyxZygisk 與各相依函式庫的授權及聲明。

[開發者文件](DEVELOPMENT.md) · [建置環境](build-environment.md) · [發佈流程](releasing.md)

## 支持開發

如果這個專案對你有幫助，歡迎透過 [GitHub Sponsors](https://github.com/sponsors/ryuya0124) 支持我的開發工作。

[![支持開發](https://img.shields.io/badge/Sponsor-EA4AAA?style=for-the-badge&logo=githubsponsors&logoColor=white)](https://github.com/sponsors/ryuya0124)

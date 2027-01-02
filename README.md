# App Isolation Tools

[![GitHub stars](https://img.shields.io/github/stars/Android-Mods-Tools/AppIsolationTools?style=flat-square&color=e0a500&label=stars)](https://github.com/Android-Mods-Tools/AppIsolationTools/stargazers)
[![GitHub release downloads](https://img.shields.io/github/downloads/Android-Mods-Tools/AppIsolationTools/total?style=flat-square&color=007ec6)](https://github.com/Android-Mods-Tools/AppIsolationTools/releases)
[![GitHub release](https://img.shields.io/github/v/release/Android-Mods-Tools/AppIsolationTools?style=flat-square&color=2da44e)](https://github.com/Android-Mods-Tools/AppIsolationTools/releases/latest)
![Android 15–17](https://img.shields.io/badge/Android-15%E2%80%9317-168454?style=flat-square&logo=android&logoColor=white)

日本語 · [English](README.en.md) · [한국어](docs/README.ko.md) · [简体中文](docs/README.zh-CN.md) · [繁體中文](docs/README.zh-TW.md) · [Русский](docs/README.ru.md) · [Português (Brasil)](docs/README.pt-BR.md) · [Bahasa Indonesia](docs/README.id.md) · [Türkçe](docs/README.tr.md) · [Español](docs/README.es.md)

**ブートローダーをロックしたまま使う一時 root（Locked Bootloader／未 BLU）専用**の Android 管理アプリです。アプリごとに実行環境の分離を設定し、エンジンの稼働状況や対象プロセスのマウント状態を確認できます。

## 入手方法

[GitHub Releases](https://github.com/Android-Mods-Tools/AppIsolationTools/releases) からリリース APK をダウンロードするか、[Android Mods Manager](https://github.com/Android-Mods-Tools/AndroidModsManager) で「App Isolation Tools」を選びます。

リリース APK には、[エンジンのコミット `6f0d4e9`](https://github.com/Android-Mods-Tools/app-isolation-engine/commit/6f0d4e94adccab19d9f06a28528bc2d31b8c02cd) からビルドした次の 2 点を同梱しています。どちらも手動ビルドなしで管理アプリから配備・更新できます。

- 改造版 OnyxZygisk v1.09 のエンジン（`v1.09-isolation.1`）
- Zygisk Next 用コンパニオンモジュール `app_isolation_zn`（v1.1.0、内蔵版の表示は `1.1.0-6f0d4e9`）

## 対応環境と制約

- Android 15 / 16 / 17（API 35 以上）、ARM64。Android 16 の arrows M08 も対象です。
- Zygisk Next または OnyxZygisk v1.09 が必要です。両方が有効な場合は OnyxZygisk を優先します。
- 管理対象は端末の所有者ユーザー（ユーザー 0）のアプリです。

**ブートローダーをアンロックした端末（BLU）は対象外です。** ハードウェアに裏付けられた [Android の Key Attestation](https://source.android.com/docs/security/features/keystore/attestation) では、検証側が `RootOfTrust` の `deviceLocked` や `verifiedBootState` からアンロック状態を判別できます。マウントやモジュールを分離しても、この証明は変わりません。

未 BLU 端末でも、すべての root の痕跡が消えることや、個別のアプリの検査に通ることは保証しません。

## 分離の仕組み

- **マウントの分離**。両バックエンドの `StrictClean` は、Hybrid Mount による `/system/lib64`・`/vendor/lib64` の OverlayFS や、`/adb/*` のうち root 関連と識別したマウントも対象にします。`parent_id` からマウントの親子関係をたどり、子から親の順にアンマウントします。最大 3 パスまで処理し、再走査して対象が残っていないか確認します。
- **モジュールの読み込み制御**。改造版 OnyxZygisk は、選択したアプリの通常プロセスと隔離プロセスで Classic・FN モジュールの読み込みをスキップします。Zygisk Next ではコンパニオンがマウントを分離します。
- **任意のパス保護**。対応する TempRoot 環境では、LKM 型 SUSFS と連携してツール自身のパスを隠せます。

対象の APK や検査処理は変更しません。対象アプリの Java・JNI・ネイティブ関数のフックや検査結果の置き換えも行いません。管理アプリには通信権限（`INTERNET`）や常駐サービスがありません。

## バックエンドごとの違い

| バックエンド | 分離の仕組み | 適用範囲と注意点 |
| --- | --- | --- |
| 改造版 OnyxZygisk v1.09 | エンジンがモジュールの読み込みと `StrictClean` を制御します。 | 選択したアプリの通常プロセスと隔離プロセスが対象です。他のアプリの設定は変更しません。 |
| Zygisk Next（本体未改造）＋ コンパニオン | `app_isolation_zn` が `policy.v1` に従って `StrictClean` を実行します。 | 選択したアプリが対象です。他の Zygisk モジュールの読み込みは各モジュールの設定にも依存します。 |
| Zygisk Next（本体未改造）＋ KernelSU 連携 | DenyList の強制と KernelSU のマウント分離では適用範囲が異なります。 | KernelSU で「モジュールをアンマウント」が有効なすべての非 root アプリが対象です。選択外のアプリでも GPU ドライバや音質モジュールが使えなくなる場合があります。 |

**KernelSU のマウント分離連携は状態の表示のみ**です。管理アプリからマウントの登録・解除は行いません。「診断」では Zygisk Next の `memory_type`、`linker`、DenyList の設定と、今回の端末起動中に KernelSU に同期した件数を確認できます。件数はマウントの登録記録であり、特定のアプリの分離結果やモジュールの読み込み有無は判定できません。

同じ端末・アプリ・モジュール構成で起動時間やメモリ使用量を比較したベンチマークはありません。表は適用範囲の違いを示すもので、性能の優劣や遮断率を保証しません。

## 初回の準備

管理アプリを開いて root 権限を許可し、「診断」で検出したバックエンドとバージョンを確認します。

root 権限を確認できない場合は、`su` の生のエラーに代えて「Root権限がありません」と表示します。KernelSU などの root 管理アプリで App Isolation Tools にスーパーユーザー権限を許可し、「もう一度確認」をタップしてください。

### Zygisk Next

Zygisk Next 本体は別途必要です。「アプリ」タブの「システム側エンジン」で「内蔵モジュールを導入」を選びます。導入後は作業を保存し、画面上部の「今すぐ再起動」から端末の再起動を確認します。

DenyList の強制が有効だと、リスト内のアプリでコンパニオンが読み込まれません。競合の警告カードから「アンマウントのみ（just_umount）に切替」を選べます。**変更は DenyList 全体に適用されます。**

### OnyxZygisk v1.09

「エンジンの更新を準備」で現在のファイルをバックアップし、対応版を配備します。作業を保存してから「エンジンを有効化・ソフト再起動」を選び、確認します。デーモンと Android の実行環境を一緒に読み込み直すため、実行中のアプリは終了します。

直接フラッシュしたエンジンも、モジュール側と実行環境側のファイルの SHA-256 が内蔵版と一致すれば配備済みと認識します。直接導入しただけでは、管理アプリによる復元用バックアップは作成されません。

## 対象アプリを選ぶ

1. 「対象アプリを選ぶ」で全画面の一覧を開きます。アプリ名やパッケージ名で検索し、「ユーザーアプリ」「分離中」「すべて」で絞り込めます。「すべて」には Android が管理アプリに表示を許可した対象候補が並びます。
2. アプリの行をタップして管理画面に戻ります。選択しただけでは設定は変わりません。
3. 「次回の起動から分離する」をオンまたはオフにし、「このアプリに反映する」で確定します。対象アプリだけが終了し、次に開くと設定が反映されます。ソフト再起動も端末の再起動も不要です。
4. 「分離中のアプリ」の行をタップすると、設定を変えずに表示対象を切り替えられます。

「分離中」は設定が登録されていることを示します。「診断」でエンジンの読み込み状態、対象プロセス、システム領域の OverlayFS マウント数を確認できます。実際の動作は対象アプリを開いて確認してください。

## TempRoot の LKM 型 SUSFS 連携

### 自動検出

`susfs_guard_lkm` が稼働中（`live`）で、KernelSU が SUSFS の対応（`Supported`）と `SUSFS_LKM_MODULES` を報告した場合だけ、「アプリ」と「診断」に SUSFS カードが表示されます。シンボリックリンクの `ksud` は、リンク解決後の実体が `/data/adb` 配下の実行可能な通常ファイルの場合だけ使用します。

カードにはバージョン、主な有効機能、実在するツール関連パスの総数と登録件数が表示されます。件数を取得できない場合は「不明」と表示されます。件数だけでは登録元や個々のアプリからの見え方は判定できません。

「診断」のカードは読み取り専用です。公式 KernelSU のカーネルソースパッチ型は未サポートです。SUSFS 非搭載端末ではカードは表示されず、従来どおりの画面を使えます。

### ツール自身のパス保護（任意）

`CONFIG_KSU_SUSFS_SUS_PATH` が有効で `/proc/susfs_path` を読み書きできる場合に、「アプリ」タブに「ツールのパスを保護する」が表示されます。

- **オン**にして確認すると、下表のうち実在する未登録のパス（最大 4 件）を `/proc/susfs_path` に個別に登録します。
- **オフ**にすると、端末の起動 ID と追加記録に基づき、今回の端末起動中にこのアプリが追加したパスだけを解除します。手動や他のモジュールによる既存の登録は維持します。
- **再同期**。保護をオンにしたまま端末を再起動した後など、管理アプリを開いたときに未登録のパスがあれば、1 セッションに 1 回まで自動で再同期を試みます。「今すぐ再同期」も選べます。

### ディレクトリ権限の自動復旧

パスごとに操作前の権限を確認し、操作後は失敗時も含めて元の安全な権限に戻します。保護の有効化・解除・再同期の終了時にも対象ディレクトリを再確認します。`0777` などグループまたはその他に書き込みを許可する権限は、次の既定値に修復します。

| 対象ディレクトリ | 復旧時の既定値 |
| --- | --- |
| `/data/adb/app-isolation-tools` | `0700` |
| `/data/adb/onyxzygisk` | `0555` |
| `/data/adb/modules/onyxzygisk` | `0755` |
| `/data/adb/modules/app_isolation_zn` | `0755` |

## 更新と復元

管理アプリを開いたときなどの状態確認で、導入済みの版が内蔵版と異なり、更新できる場合は自動で更新を準備します。OnyxZygisk は管理アプリで配備した履歴がある場合、Zygisk Next はコンパニオンが導入済みで更新待ちのファイルがない場合が対象です。

自動更新の試行は各バックエンドにつき 1 セッションに 1 回までです。完了すると Snackbar で通知し、反映に必要な操作は「アプリ」タブ上部のカードに残ります。**自動で再起動することはありません。** ソフト再起動や端末の再起動は、確認画面で承認した場合だけ実行します。

- **個別の分離解除**は、対象アプリの分離スイッチをオフにして確定します。アンインストール済みの場合は「分離中のアプリ」から選び、「このアプリの登録を解除」を使います。
- **分離設定が破損した場合**は「分離設定を復元」を選びます。原本を退避し、読み取れた登録のうち競合のないものを残します。復旧できる登録がなければ空の設定になります。
- **Zygisk Next** の「モジュールを削除」は分離設定を残し、コンパニオンと更新待ちのファイルを削除します。稼働中のコンパニオンは端末の再起動後に停止します。
- **OnyxZygisk** の「元のエンジンへ戻す」は、全アプリの設定を保持したまま、保存したエンジンのファイルを復元します。更新が中断した場合は、復元後にもう一度更新を準備できます。復元した版はシステム側の再読み込み後に反映されます。

## 対応言語

次の 10 言語に対応しています。

- English / 日本語 / 한국어 / 简体中文 / 繁體中文 / Русский / Português (Brasil) / Bahasa Indonesia / Türkçe / Español

Android 13 以降の OS「アプリの言語」設定（`locales_config.xml`）に対応しており、端末のシステム設定からアプリ単位で表示言語を変更できます。

## 公開ソースとライセンス

[管理アプリ](https://github.com/Android-Mods-Tools/AppIsolationTools) と [対応エンジン](https://github.com/Android-Mods-Tools/app-isolation-engine) は [AGPL-3.0](LICENSE) で公開しています。著者は ryuya0124 です。「情報」→「オープンソースライセンス」で、上流の OnyxZygisk や依存ライブラリのライセンスと告知を確認できます。

[開発者向け文書](docs/DEVELOPMENT.md) · [ビルド環境](docs/build-environment.md) · [配布手順](docs/releasing.md)

## 開発を応援する

このプロジェクトが役に立ったら、[GitHub Sponsors](https://github.com/sponsors/ryuya0124) で開発を応援していただけるとうれしいです。

[![開発を応援する](https://img.shields.io/badge/Sponsor-EA4AAA?style=for-the-badge&logo=githubsponsors&logoColor=white)](https://github.com/sponsors/ryuya0124)

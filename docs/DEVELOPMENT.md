# 開発者向け

管理アプリは Kotlin と Material 3 を使用する。Android 15 / 16 / 17（minSdk 35、targetSdk 37）、ARM64 を対象とする。Root 操作時だけ `app_process` から `RootCli` を呼び出す。管理アプリ本体にサービス、レシーバー、定期処理、通信権限はない。

## 公開ソースとビルド

両リポジトリは AGPL-3.0 で公開する。

```sh
gh repo clone Android-Mods-Tools/AppIsolationTools AppIsolationTools
gh repo clone Android-Mods-Tools/app-isolation-engine OnyxZygisk
cd AppIsolationTools
git -C ../OnyxZygisk checkout "$(python3 -c 'import json; print(json.load(open("engine-source.json"))["commit"])')"
git -C ../OnyxZygisk submodule update --init --recursive
```

[ビルド環境](build-environment.md) に加えて、エンジン側に NDK 27.2.12479018、Rust 1.90.0、cargo-ndk 4.1.2 を用意する。エンジンの手順に従い、同じコミットから OnyxZygisk の ARM64 版と `zn-module/` をビルドする。管理アプリ側で以下を実行する。

```sh
python3 tools/collect_engine.py --engine ../OnyxZygisk
./gradlew :app:testDebugUnitTest :app:lintRelease :app:assembleRelease :app:writeRuntimeDependencyList
python3 tools/legal_catalog.py --check
python3 tools/package_release.py --check-release-apk app/build/outputs/apk/release/app-release-unsigned.apk
```

新規取り込みでは両バックエンドの ARM64 ELF の全 PT_LOAD に 16 KiB 以上の整列を要求し、ハッシュとソース版を照合する。ローダーは APK に `libzygisk.so.bin` として圧縮格納し、展開先では `libzygisk.so` に戻す。配布時の整列検査は既存の 4 KiB 整列ローダーと SHA-256 が一致する場合だけ警告に留める。新たに取り込む場合は外部エンジン側で再ビルドが必要になる。配布用 APK は DEX を圧縮し、JAR 署名を含めない。配布ツールの単体テストは `python3 -m unittest discover -s tools` で実行できる。

単体テスト用の ZIP はテスト内で生成し、アセットには置かない。依存関係を変更した場合は `python3 tools/legal_catalog.py` でライセンスを再生成する。依存関係が変わらず自プロジェクトの版だけを更新する場合は `--update-project` を使える。[配布手順](releasing.md) も参照する。

## バックエンドと更新

有効なモジュールのうち OnyxZygisk v1.09 を優先する。無効化・削除予定のディレクトリやシンボリックリンクは選ばない。対象の APK、関数、検査結果は書き換えない。

- OnyxZygisk では実行用とモジュール用の両方のバックアップを作成してから、配置先ごとに更新開始を記録する。中断時は記録のある更新対象だけを復元し、分離設定は変更しない。所有者、モード、SELinux ラベルを保って原子的に更新し、外部変更の上書きを拒否する。中断した場合は復元を優先する。配備状態と稼働状態を分けて確認する。
- Zygisk Next では Zygisk API v4 の `app_isolation_zn` が共通ポリシーと StrictClean に対応する。内蔵 ZIP と共有ライブラリを検証し、KernelSU、APatch、Magisk の順で利用可能なインストーラを選ぶ。コンパニオンの API、起動 ID、PID、名前空間、ソース版を照合する。DenyList の強制は競合として表示する。モジュールを削除してもポリシーは保持する。

管理画面の `status` 完了時に限り、同じ `IsolationModel` で各バックエンドにつき最大 1 回、自動更新を試みる。初回導入と再起動は自動化しない。更新後は常設カードと Snackbar で案内する。再起動は必ず確認ダイアログを通す。

## ポリシーと試験範囲

`/data/adb/app-isolation-tools/policy.v1` は root 所有の 0600、親ディレクトリは 0700。先頭行は `app-isolation-v1`、続く各行は `UID package.name` とする。所有者の一覧と件数はユーザー 0 の登録に限り、保存時は他のユーザーの行を保持する。固定版の両エンジンはファイル全体に 8192 バイト、32 件の上限があり、同一 UID やパッケージ名の重複を拒否する。設定の更新では所有者ユーザーの対象アプリだけを終了し、失敗時は元のポリシーへ戻す。アンインストール済みなら登録だけを解除する。

書式違反時は `policyCorrupt` とエンジンの状態を返す。ユーザーの確認後に再度破損を確認し、原本を同じディレクトリの `policy.v1.corrupt-<UUID>` に退避する。復旧できた登録を原子的に保存する。

実機では通常プロセス、同一アプリの子プロセスと隔離 UID、類似名、別ユーザーの同名アプリ、未選択アプリを分けて確認する。隔離 UID は同じ Android ユーザーかつプロセスのベース名が完全一致する場合だけ対象とする。JVM 試験、配備、再起動後の稼働、対象アプリの結果を区別する。

## Root 操作

`RootCli` はインストール済みの管理 APK、操作名、対象パッケージ名の順に受け取り、1 行の JSON を返す。固定した操作だけを実行する。

| 操作 | 内容 |
| --- | --- |
| `status` | 読み取り専用の状態確認 |
| `enable` / `disable` | 分離設定の保存と選択アプリの終了 |
| `restore-policy` | 破損した分離設定の退避と復旧 |
| `stage-engine` / `restore-engine` | OnyxZygisk の更新準備と復元 |
| `install-zn-module` / `uninstall-zn-module` | 分離モジュールの導入と削除 |
| `zn-denylist-umount` | DenyList 全体をアンマウントのみに変更 |
| `activate-engine` / `reboot-device` | 確認後のソフト再起動または端末全体の再起動 |

`--auto` は `stage-engine` と `install-zn-module` の第 4 引数に限る。操作ロックの取得後に更新条件を再確認する。

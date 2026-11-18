# 開発者向け

## 構成

Android側はKotlin / SDK 37 / Material 3。管理アプリにはXposed APIや対象アプリのフックコードを含めない。`RootCli`をGUIとコマンドで共用し、処理時のみRootプロセスを起動する。待機ワーカーは1秒で解放する。

システム側はOnyxZygisk v1.09ベースのApp Isolation API 1対応版。正確なソースは`engine-source.json`に固定する。対象のUID・プロセス名・Androidユーザーを確認し、通常のZygiskモジュールとFNモジュールの取得・ロードを省略する。元からあるzygote側の仕組みを使い、対象APKのJava/JNI/ネイティブ関数や検出結果を置き換えない。

実行時の検証前に完全な注入痕跡の消失を断定しない。既存のインジェクターの後始末、隔離プロセスへの適用、他アプリの描画と既存モジュールを分けて確認する。

## ポリシー

`/data/adb/app-isolation-tools/policy.v1`はroot所有・0600、親ディレクトリは0700。ヘッダー`app-isolation-v1`と、`UID package.name`の行からなる。上限8192バイト・32件。重複・シェル文字列・別ユーザー・似たパッケージ名を拒否する。隔離UIDは同じAndroidユーザーかつ正確なプロセスのベース名が一致する場合だけ対象とする。

管理アプリの内部データは自分のアプリ内。Rootエンジンへ渡すポリシーと復元用ファイルだけをRoot専用ディレクトリへ保存する。他の管理アプリや共有キャッシュには依存しない。モジュール自身の内部ライブラリがすべての対象から消えているかは、ロード省略のテストだけでは証明できない。

## エンジンの配備

現在のOnyxZygiskのARM64ライブラリとデーモンを保存し、同じ2ファイルへ検証済みバイナリを原子的に配置する。所有者・mode・SELinuxラベルを維持する。現在動いているプロセスをkill/restartしない。スクリプトや他モジュール設定は変更しない。

途中の失敗は復元する。中断状態が残る場合は新しい更新を拒否し、復元を優先する。初回のバックアップを上書きせず、外部更新が入っていたら新しい配備を拒否する。稼働状態はデーモンのAPI版・PID・boot ID・ソース版・名前空間準備状態を照合する。

## コマンド

インストール済み管理APKをCLASSPATHに指定し、Rootから次を実行する。

```sh
CLASSPATH=/path/to/installed/base.apk app_process /system/bin \
  dev.ryuya.appisolationtools.RootCli /path/to/installed/base.apk status
```

最終引数は`status`、`enable`、`disable`、`stage-engine`、`restore-engine`。返り値は1行のJSON。コマンドからも対象アプリの起動や再起動はしない。

## ビルド・試験

JDK 27、Android SDK 37、Onyx側のNDK 27.2.12479018、固定したRust 1.90.0とcargo-ndk 4.1.2が必要。管理アプリは`./gradlew :app:testDebugUnitTest :app:lintRelease :app:assembleRelease`。依存ライセンスは`writeRuntimeDependencyList`と`tools/legal_catalog.py`で照合する。

エンジンは対応ソースをビルドし、`python3 tools/collect_engine.py --engine ../OnyxZygisk`で取り込む。取り込みはコミット済みソースだけを受け付ける。エミュレーターはAPI 36/37を別ポート・read-only/no-snapshot/no-audioで使い、実機の画面操作と混同しない。

Rootのマウント切り替えや警告回避について、ビルド・純粋関数のテストだけで実機成功とは記録しない。

## Privateチェックアウト

```sh
gh repo clone ryuya0124/app-isolation-tools AppIsolationTools
gh repo clone ryuya0124/app-isolation-engine OnyxZygisk
```

エンジンは`engine-source.json`のコミットへチェックアウトし、サブモジュールを初期化してビルドします。ローカルのフォルダ名は既存のビルド手順に合わせます。

対象アプリの切り替えはRootCliの第3引数へパッケージ名を渡します。`enable`/`disable`は設定を原子的に保存し、対象アプリだけを終了して次回起動へ反映します。

[Build environment / ビルド環境](build-environment.md)

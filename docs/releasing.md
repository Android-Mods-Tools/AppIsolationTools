# 配布手順

管理アプリは [Android-Mods-Tools/AppIsolationTools](https://github.com/Android-Mods-Tools/AppIsolationTools)、エンジンは [Android-Mods-Tools/app-isolation-engine](https://github.com/Android-Mods-Tools/app-isolation-engine) で公開する。両リポジトリが Public で、利用者が対応するソースとビルド手順を取得できることを確認する。

1. ARM64 用の OnyxZygisk v1.09 フォークと Zygisk Next 用の `zn-module/` を同じコミットからビルドする。作業ツリーとサブモジュールに未コミットの変更を残さない。
2. 管理アプリ側で `python3 tools/collect_engine.py --engine ../OnyxZygisk` を実行する。両方の検証に成功したら `engine-source.json` とエンジンのコミットを照合する。アセットは生成物として Git から除外する。
3. [開発者向けの試験](DEVELOPMENT.md) を実行し、ライセンス一覧、通知、対応ソースを確認して管理アプリ側をコミットする。
4. `python3 tools/package_release.py --source-ref HEAD` を実行する。テスト、lint、ライセンス、内蔵物、APK 構造、署名証明書、アラインメントを確認する。ソース版が混在した APK は配布しない。
5. 管理アプリの公開リリースに署名済み release APK、対応ソース ZIP、SHA-256 一覧、署名検証結果を添付する。ZIP には管理アプリ、固定したエンジンとそのサブモジュール、ビルド手順、AGPL-3.0 と依存ライセンスを含める。

対応環境は Android 15 / 16 / 17（minSdk 35、targetSdk 37）。更新の準備と再起動後の確認は別々に記録する。設定の保存だけで実機での効果を断定しない。

## 署名と非公開情報

署名鍵は `.signing/release.keystore`、別名は `appisolationtools-release`、パスワードは `.signing/password` を使う。各ファイルは 0600、ディレクトリは 0700 とし、アプリごとに非公開のバックアップを保管する。CI に鍵を渡さない。署名情報の秘密部分、第三者の APK、逆コンパイル結果、個人ログ、デバッグ APK を公開しない。

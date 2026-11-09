# 配布

管理アプリと対応エンジンはryuya0124のPrivateリポジトリで管理する。push・Release作成の前にvisibility=privateを照合する。公開リポジトリ、公開カタログ、F-Droidへの掲載には改めてユーザーの許可が必要。

署名済みrelease APKだけを配布する。debug APK、対象アプリのAPK・逆コンパイル結果、署名鍵・パスワード、個人ログは配布しない。

1. Onyx側の対応ソースをコミットし、指定NDKでreleaseエンジンをビルドする。
2. `tools/collect_engine.py`でバイナリとソース版を照合して取り込む。
3. 管理アプリのソースとエンジン版をコミットする。
4. `python3 tools/package_release.py --source-ref HEAD`でテスト・lint・ライセンス・APK構造・継続署名を検査する。
5. APK、対応ソースZIP、SHA-256、署名検証結果を利用者向けのPrivate Releaseへ添付する。ソースZIPには対応エンジンとサブモジュールのソースも含める。

鍵は`.signing/release.keystore`、aliasは`appisolationtools-release`、パスワードは`.signing/password`。各ファイルを0600・ディレクトリを0700にし、DocumentsとWindows Bドライブのアプリ別バックアップへ保存する。

配布文には対応環境、読み込み手順、実機検証の範囲を記載する。設定を保存しただけの版を回避確認済みと表現しない。CIへ署名鍵を渡さず、APKをCI artifactへアップロードしない。

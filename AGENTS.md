# App Isolation Tools

- 管理アプリは https://github.com/Android-Mods-Tools/AppIsolationTools 、対応エンジンは https://github.com/Android-Mods-Tools/app-isolation-engine で公開する。両方とも AGPL-3.0。公開カタログや F-Droid への掲載は別途承認を受ける。
- Kotlin、minSdk 35、targetSdk 37、Android 15 / 16 / 17、ARM64 を対象とする。コメントと文書は日本語、識別子は英語にする。
- Zygisk Next の分離モジュールと OnyxZygisk v1.09 の両方を維持する。対象 APK の改変、Java・JNI・ネイティブのフック、判定結果の置換、maps のフィルタ、システムコールの偽装は禁止する。
- 管理アプリに INTERNET 権限、サービス、レシーバー、起動時の処理、定期処理、常駐ワーカーを追加しない。
- Root 操作は固定コマンド、上限付き入出力、原子的なポリシー保存、復元可能なバックアップを使う。選択していないアプリは変更しない。バックエンドの変更時は隔離プロセス、別ユーザー、類似名を含む適用範囲を検証する。
- 自動更新は各バックエンドにつき同一セッションで最大 1 回。常設カードと Snackbar で案内する。Android、zygote、SystemUI、ホーム、端末を自動で再起動しない。反映操作はユーザーが確認画面で明示的に承認した場合だけ実行する。
- 配布する APK は release 版だけにする。対応するソースとビルド手順を公開し、鍵とパスワードは非公開でアプリ別にバックアップする。第三者の APK、逆コンパイル結果、個人ログはルートの .workspace 配下だけに置く。

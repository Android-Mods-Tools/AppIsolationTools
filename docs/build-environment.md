# ビルド環境

| 項目 | 版 |
| --- | --- |
| ビルド用 JDK | 27 |
| Gradle Wrapper | 9.9.4（配布物の SHA-256 を固定） |
| Android Gradle Plugin | 9.5.1 |
| Kotlin コンパイラ | 2.4.21 |
| コンパイル用 SDK | Android 17、API 37.2 |
| ビルドツール | 37.0.0 |
| Java / Kotlin バイトコード | Java 17 |
| 実行対象 | Android 15 / 16 / 17、minSdk 35、targetSdk 37 |

AGP 内蔵の Kotlin でコンパイルします。依存ライブラリの版は Gradle 設定で固定します。CI のソース検査ではエンジンのアセットを必要としません。配布する場合は両エンジンの取り込みと署名が必要です。

[ビルドと試験](DEVELOPMENT.md) · [配布手順](releasing.md)

# ==============================================================================
# AppIsolationTools R8 最適化ルール
# ==============================================================================

# 積極的なインライン化・アクセス最適化・内部パッケージ集約を有効化
-optimizationpasses 5
-allowaccessmodification
-repackageclasses 'o'

# app_process からクラス名指定で起動されるルート CLI エントリーポイントを保持
-keep class dev.ryuya.appisolationtools.RootCli {
    public static void main(java.lang.String[]);
}

# ViewModelProvider によるリフレクション生成用コンストラクタを保持
-keep class dev.ryuya.appisolationtools.IsolationModel {
    public <init>(android.app.Application);
}

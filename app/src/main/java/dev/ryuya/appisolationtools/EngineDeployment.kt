package dev.ryuya.appisolationtools

/** 有効化の前に両方の配置先を準備する。 */
internal class EngineDeployment(private val module: EngineFiles, private val runtime: EngineFiles) {
    fun stage(payload: EnginePayload, automatic: Boolean = false) {
        // 実行用ファイルの変更前に、モジュール側の中断や外部変更も確認する。
        val previous = module.checkStage(payload, automatic)
        val loader = payload.copy(files = mapOf("libzygisk.so" to payload.files.getValue("libzygisk.so")))
        runtime.stage(loader, automatic, previous?.getProperty("sha256.libzygisk.so"))
        try {
            module.stage(payload, automatic)
        } catch (failure: Exception) {
            runCatching { runtime.restore() }.exceptionOrNull()?.let(failure::addSuppressed)
            throw failure
        }
    }

    fun restore(hasRuntimeBackup: Boolean) {
        module.restore()
        if (hasRuntimeBackup) runtime.restore()
    }
}

package dev.ryuya.appisolationtools

/** 両方の退避を済ませ、最初の書き換えから最後の記録まで中断を検出できるようにする。 */
internal class EngineDeployment(private val module: EngineFiles, private val runtime: EngineFiles) {
    // 旧版では実行用の更新完了からモジュールの更新開始まで記録が片側にしかない。
    val pending get() = module.pending || runtime.pending || (runtime.hasRecord && !module.hasRecord)

    fun stage(payload: EnginePayload, automatic: Boolean = false) {
        require(!pending) { "Unfinished engine transaction: restore first" }
        val previous = module.checkStage(payload, automatic)
        val loader = payload.copy(files = mapOf("libzygisk.so" to payload.files.getValue("libzygisk.so")))
        val previousLoader = previous?.getProperty("sha256.libzygisk.so")
        runtime.checkStage(loader, automatic, previousLoader)
        module.backup()
        runtime.backup()
        try {
            runtime.replace(loader, automatic, previousLoader)
            module.replace(payload, automatic)
            runtime.commit()
            module.commit()
        } catch (failure: Exception) {
            if (runtime.pending || module.pending) {
                runCatching { restore() }.exceptionOrNull()?.let(failure::addSuppressed)
            }
            throw failure
        }
    }

    fun restore() {
        // 実行用だけが更新中なら、前回の配備記録があるモジュールにも触れない。
        val restoreModule = module.hasRecord && (!runtime.pending || module.pending)
        val restoreRuntime = runtime.hasRecord
        if (restoreModule) module.checkRestore()
        if (restoreRuntime) runtime.checkRestore()
        if (restoreModule) module.restore()
        if (restoreRuntime) runtime.restore()
    }
}

package dev.ryuya.appisolationtools

/** Both disk locations must be prepared before a zygote reload. */
internal class EngineDeployment(private val module: EngineFiles, private val runtime: EngineFiles) {
    fun stage(payload: EnginePayload) {
        runtime.stage(payload.copy(files = mapOf("libzygisk.so" to payload.files.getValue("libzygisk.so"))))
        try {
            module.stage(payload)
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

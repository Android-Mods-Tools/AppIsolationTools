package dev.ryuya.appisolationtools

import android.app.Application
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.MutableLiveData
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.ScheduledFuture

data class IsolationState(
    val target: String = IsolationPolicy.TARGET,
    val labels: Map<String, String> = emptyMap(),
    val loading: Boolean = false,
    val data: JSONObject? = null,
    val error: String? = null,
    val rootUnavailable: Boolean = false,
    val autoStaging: Boolean = false,
    val autoStaged: Boolean = false,
    val autoUpdatingZn: Boolean = false,
    val autoUpdatedZn: Boolean = false,
    val autoSyncingSusfs: Boolean = false,
    val autoSyncedSusfs: Boolean = false,
) {
    val policyCorrupt get() = data?.optBoolean("policyCorrupt") == true
    val registered get() = data?.optBoolean("registered") == true
    val packages = data?.ownerPackages().orEmpty()

    fun shouldRefresh(confirming: Boolean) = !loading && !confirming

    /** 画面の有効状態と実行直前の判定に同じ取得結果を使う。 */
    fun canPerform(operation: String): Boolean {
        if (loading) return false
        if (operation == "status") return true
        if (data == null || error != null || rootUnavailable || data.optString("package") != target) return false
        return when (operation) {
            "restore-policy" -> policyCorrupt
            "enable" -> !policyCorrupt && !registered && data.optBoolean("installed") &&
                data.optString("registrationBlock").isEmpty()
            "disable" -> !policyCorrupt && registered
            "restore-engine" -> data.optBoolean("enginePending") || data.optBoolean("enginePreviouslyStaged")
            "stage-engine", "activate-engine" -> !data.optBoolean("enginePending")
            else -> true
        }
    }
}

private fun JSONObject.ownerPackages(): List<String> {
    val packages = optJSONArray("isolatedPackages") ?: return emptyList()
    return List(packages.length()) { packages.getString(it) }
}

internal fun JSONObject.overlayCount(): Int? =
    (opt("systemOverlays") as? Number)?.toInt()?.takeIf { it >= 0 }

internal fun failedState(target: String, failure: Throwable) =
    if (failure is RootUnavailableException) IsolationState(target = target, rootUnavailable = true)
    else IsolationState(target = target, error = failure.message ?: failure.javaClass.simpleName)

internal class RootUnavailableException : IllegalStateException("Root unavailable")

private fun rootResponseJson(output: String): JSONObject? = output.lineSequence()
    .map(String::trim)
    .filter { it.startsWith('{') }
    .mapNotNull { runCatching { JSONObject(it) }.getOrNull() }
    .lastOrNull()

internal fun isRootUnavailableFailure(exitCode: Int?, timedOut: Boolean, output: String): Boolean {
    if (timedOut || exitCode == null || exitCode == 0) return false
    val json = rootResponseJson(output)
    if (json?.has("ok") == true && !json.optBoolean("ok")) {
        return json.optString("error") == "Root is required"
    }
    if (output.isBlank()) return true
    val normalizedOutput = output.lowercase(java.util.Locale.ROOT)
    if (listOf("permission denied", "not found", "inaccessible", "no such file",
            "operation not permitted", "not allowed", "denied").any(normalizedOutput::contains)) return true
    return json == null && exitCode in setOf(126, 127, 13, 1)
}

/** 操作を開始する前に試行を記録し、失敗時にも同一セッションで再試行しない。 */
internal class SessionUpdates {
    private var autoStageAttempted = false
    private var autoZnUpdateAttempted = false
    private var autoSusfsSyncAttempted = false

    fun claim(backend: String, canAutoStage: Boolean, canAutoUpdateZn: Boolean, canAutoSyncSusfs: Boolean = false): String? = when {
        backend == "onyx" && canAutoStage && !autoStageAttempted -> {
            autoStageAttempted = true
            "stage-engine"
        }
        backend == "zygisk_next" && canAutoUpdateZn && !autoZnUpdateAttempted -> {
            autoZnUpdateAttempted = true
            "install-zn-module"
        }
        canAutoSyncSusfs && !autoSusfsSyncAttempted -> {
            autoSusfsSyncAttempted = true
            "susfs-sync"
        }
        else -> null
    }
}

class IsolationModel(application: Application) : AndroidViewModel(application) {
    val state = MutableLiveData(IsolationState())
    private val preferences by lazy { application.getSharedPreferences("targets", Application.MODE_PRIVATE) }

    fun selectPackage(packageName: String) {
        require(IsolationPolicy.validPackage(packageName) && packageName !in IsolationPolicy.PROTECTED_PACKAGES)
        execute("status", packageName)
    }

    private val workers = ThreadPoolExecutor(0, 1, 1, TimeUnit.SECONDS, LinkedBlockingQueue())
    private val watchdog = ScheduledThreadPoolExecutor(1).apply {
        setKeepAliveTime(1, TimeUnit.SECONDS)
        allowCoreThreadTimeOut(true)
        removeOnCancelPolicy = true
    }
    private val current = AtomicReference<Process?>()
    private val updates = SessionUpdates()
    @Volatile private var closed = false

    fun perform(operation: String = "status") = execute(operation, null)

    private fun execute(operation: String, selection: String?) {
        val previous = state.value ?: return
        if (closed || !previous.canPerform(operation)) return
        require(operation in setOf("status", "enable", "disable", "stage-engine", "restore-engine", "restore-policy",
            "activate-engine", "install-zn-module", "uninstall-zn-module", "zn-denylist-umount", "reboot-device",
            "susfs-enable", "susfs-disable", "susfs-sync"))
        state.value = if (selection != null) IsolationState(target = selection, loading = true)
        else previous.copy(loading = true, error = null, rootUnavailable = false,
            autoStaged = false, autoUpdatedZn = false, autoSyncedSusfs = false)
        workers.execute {
            var target = selection ?: previous.target
            val next = runCatching {
                if (selection != null) {
                    preferences.edit { putString("selected", selection) }
                } else if (operation == "status") {
                    target = preferences.getString("selected", null)?.takeIf {
                        IsolationPolicy.validPackage(it) && it !in IsolationPolicy.PROTECTED_PACKAGES
                    } ?: previous.target
                }
                val apk = getApplication<Application>().applicationInfo.sourceDir
                val result = runRoot(apk, target, operation)
                if (result.optBoolean("restartScheduled") || result.optBoolean("rebootScheduled")) {
                    return@runCatching IsolationState(target = target)
                }
                val initial = snapshot(target, result)
                val update = if (operation == "status" && !initial.policyCorrupt && !result.optBoolean("enginePending")) {
                    updates.claim(result.optString("backend"), result.optBoolean("canAutoStage"),
                        result.optBoolean("canAutoUpdateZn"),
                        canAutoSyncSusfs = result.optBoolean("susfsDetected") && result.optBoolean("susfsNeedsSync"))
                } else null
                if (update == null) return@runCatching initial
                val zn = update == "install-zn-module"
                val susfs = update == "susfs-sync"
                if (!closed) state.postValue(initial.copy(loading = true, autoStaging = !zn && !susfs,
                    autoUpdatingZn = zn, autoSyncingSusfs = susfs))
                val updated = runRoot(apk, target, update, automatic = true)
                snapshot(target, updated, initial.labels).copy(autoStaged = !zn && !susfs,
                    autoUpdatedZn = zn, autoSyncedSusfs = susfs)
            }.getOrElse { failedState(target, it) }
            if (!closed) state.postValue(next)
        }
    }

    /** 設定の読み出しと同じ直列キューで、表示に必要な名前だけを解決する。 */
    private fun snapshot(target: String, data: JSONObject, known: Map<String, String> = emptyMap()): IsolationState {
        require(data.getString("package") == target && data.has("backend"))
        if (!data.getBoolean("policyCorrupt")) require(data.optJSONArray("isolatedPackages") != null)
        val manager = getApplication<Application>().packageManager
        val labels = (data.ownerPackages() + target).toSet().associateWith { name ->
            known[name] ?: runCatching { manager.getApplicationInfo(name, 0).loadLabel(manager).toString() }
                .getOrDefault(name)
        }
        return IsolationState(target = target, labels = labels, data = data)
    }

    fun consumeNotices() {
        val currentState = state.value ?: return
        if (currentState.autoStaged || currentState.autoUpdatedZn || currentState.autoSyncedSusfs) {
            state.value = currentState.copy(autoStaged = false, autoUpdatedZn = false, autoSyncedSusfs = false)
        }
    }

    private fun runRoot(apk: String, selectedTarget: String, operation: String, automatic: Boolean = false): JSONObject {
        require(!automatic || operation in setOf("stage-engine", "install-zn-module", "susfs-sync"))
        val command = "CLASSPATH=${shellQuote(apk)} /system/bin/app_process /system/bin dev.ryuya.appisolationtools.RootCli ${shellQuote(apk)} $operation ${shellQuote(selectedTarget)}" +
            if (automatic) " --auto" else ""
        val process = synchronized(current) {
            check(!closed)
            try {
                ProcessBuilder("su", "-c", command).redirectErrorStream(true).start().also(current::set)
            } catch (_: IOException) {
                throw RootUnavailableException()
            }
        }
        var timeout: ScheduledFuture<*>? = null
        val timedOut = AtomicBoolean(false)
        try {
            timeout = watchdog.schedule({ timedOut.set(true); process.destroyForcibly() }, 35, TimeUnit.SECONDS)
            val text = process.inputStream.use { input ->
                val data = input.readNBytes(131073)
                require(data.size <= 131072) { "Root response is too large" }
                data.toString(Charsets.UTF_8)
            }
            val exited = process.waitFor(1, TimeUnit.SECONDS)
            if (!exited || timedOut.get()) error("Operation timed out")
            val exitCode = process.exitValue()
            if (exitCode != 0) {
                if (isRootUnavailableFailure(exitCode, false, text)) throw RootUnavailableException()
                val failure = rootResponseJson(text)
                if (failure?.has("ok") == true && !failure.optBoolean("ok")) {
                    if (failure.optString("error") == "Root is required") throw RootUnavailableException()
                    error(failure.optString("error", "Root operation failed"))
                }
                error("Root command failed (exit $exitCode)")
            }
            val json = rootResponseJson(text) ?: error("Root response is missing")
            if (!json.optBoolean("ok")) {
                if (json.optString("error") == "Root is required") throw RootUnavailableException()
                error(json.optString("error", "Root operation failed"))
            }
            return json
        } finally {
            timeout?.cancel(false)
            current.compareAndSet(process, null)
            process.destroy()
        }
    }

    override fun onCleared() {
        synchronized(current) {
            closed = true
            current.getAndSet(null)?.destroyForcibly()
        }
        workers.shutdownNow()
        watchdog.shutdownNow()
    }
}

internal fun shellQuote(value: String): String = "'" + value.replace("'", "'\\''") + "'"

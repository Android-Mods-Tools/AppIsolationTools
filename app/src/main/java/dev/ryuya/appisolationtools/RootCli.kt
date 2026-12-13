package dev.ryuya.appisolationtools

import android.os.Process
import android.system.Os
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.LinkOption
import java.util.concurrent.TimeUnit

/** 配備と有効化は別の操作とし、アプリからの自動実行は配備だけに限定する。 */
object RootCli {
    private val root = File("/data/adb/app-isolation-tools")
    private val module = File("/data/adb/modules/onyxzygisk")
    private val policy = File(root, "policy.v1")
    private var targetPackage = IsolationPolicy.TARGET

    @JvmStatic fun main(args: Array<String>) {
        try {
            require(Process.myUid() == 0) { "Root is required" }
            val automatic = args.size == 4 && args[1] == "stage-engine" && args[3] == "--auto"
            require(args.size in 2..3 || automatic)
            targetPackage = args.getOrNull(2) ?: IsolationPolicy.TARGET
            require(IsolationPolicy.validPackage(targetPackage) && targetPackage !in IsolationPolicy.PROTECTED_PACKAGES) { "Unsupported target package" }
            val apk = File(args[0])
            require(apk.isFile && apk.name.endsWith(".apk"))
            when (args[1]) {
                "status" -> Unit
                "enable" -> locked { updatePolicy(true) }
                "disable" -> locked { updatePolicy(false) }
                "stage-engine" -> locked {
                    require(onyxSupported()) { "OnyxZygisk v1.09 is required" }
                    if (automatic) {
                        // status 取得後の復元や別セッションでの更新を上書きしない。
                        val state = engineState(EngineManifest.fromApk(apk), enginePending())
                        require(state.canAutoStage) { "Engine state changed; check again" }
                    }
                    val payload = EnginePayload.fromApk(apk)
                    deployment().stage(payload, automatic)
                    protectBackups()
                }
                "restore-engine" -> locked {
                    updatePolicy(false)
                    deployment().restore(File(root, "runtime/originals/libzygisk.so").isFile)
                }
                "activate-engine" -> {
                    locked { activateEngine(apk) }
                    println(JSONObject().put("ok", true).put("restartScheduled", true))
                    return
                }
                else -> error("Unknown operation")
            }
            println(snapshot(apk).put("ok", true))
        } catch (failure: Exception) {
            println(JSONObject().put("ok", false).put("error", (failure.message ?: failure.javaClass.simpleName).take(400)))
        }
    }

    private fun command(vararg args: String): String {
        val process = ProcessBuilder(*args).redirectErrorStream(true).start()
        // All commands here have bounded output. A root helper never invokes arbitrary input.
        try {
            check(process.waitFor(5, TimeUnit.SECONDS)) { "System query timed out" }
            val text = process.inputStream.use { it.readNBytes(131073) }.toString(Charsets.UTF_8)
            require(text.length <= 131072)
            check(process.exitValue() == 0) { text.take(250) }
            return text
        } finally { process.destroy() }
    }

    private fun uid(): Int? {
        val text = command("/system/bin/cmd", "package", "list", "packages", "--user", "0", "-U", targetPackage)
        return text.lineSequence().mapNotNull { line ->
            Regex("package:${Regex.escape(targetPackage)} uid:([0-9]+)").matchEntire(line.trim())?.groupValues?.get(1)?.toIntOrNull()
        }.singleOrNull()
    }

    private fun ensurePrivateRoot() {
        require(!Files.isSymbolicLink(root.toPath()))
        check(root.mkdirs() || root.isDirectory)
        Os.chown(root.path, 0, 0)
        Os.chmod(root.path, 0x1c0) // 0700
    }

    private fun locked(action: () -> Unit) {
        ensurePrivateRoot()
        RandomAccessFile(File(root, "operation.lock"), "rw").use { handle ->
            handle.channel.lock().use { action() }
        }
    }

    private fun updatePolicy(enabled: Boolean) {
        ensurePrivateRoot()
        val rules = if (policy.exists()) IsolationPolicy.decode(readBounded(policy, 8192)) else emptyList()
        val remaining = rules.filterNot { it.packageName == targetPackage }
        val next = if (enabled) remaining + IsolationRule(requireNotNull(uid()) { "Target app is not installed" }, targetPackage) else remaining
        fun save(values: List<IsolationRule>) {
            atomicWrite(policy, IsolationPolicy.encode(values).toByteArray()) { Os.chmod(it.path, 0x180); Os.chown(it.path, 0, 0) }
        }
        save(next)
        try {
            command("/system/bin/am", "force-stop", "--user", "0", targetPackage)
        } catch (failure: Exception) {
            save(rules)
            throw failure
        }
    }

    private fun deployment() = EngineDeployment(
        EngineFiles(module, root, prepare = ::prepareFile),
        EngineFiles(File("/data/adb/onyxzygisk"), File(root, "runtime"), mapOf("libzygisk.so" to "lib64/libzygisk.so"), ::prepareFile),
    )

    private fun prepareFile(staged: File, destination: File) {
        val attributes = Os.stat(destination.path)
        Os.chown(staged.path, attributes.st_uid, attributes.st_gid)
        Os.chmod(staged.path, attributes.st_mode and 0x1ff)
        // Preserve the execute label, not just Unix mode, on the staged inode.
        val selinux = Class.forName("android.os.SELinux")
        val context = selinux.getMethod("getFileContext", String::class.java).invoke(null, destination.path) as? String
        require(!context.isNullOrBlank()) { "Cannot read original SELinux context" }
        check(selinux.getMethod("setFileContext", String::class.java, String::class.java).invoke(null, staged.path, context) == true) { "Cannot preserve SELinux context" }
    }

    internal fun onyxSupported(prop: File = File(module, "module.prop")): Boolean = runCatching {
        prop.isFile && !Files.isSymbolicLink(prop.toPath()) && readBounded(prop, 4096).lineSequence().any {
            it == "version=v1.09" || it == "version=v1.09-isolation.1"
        }
    }.getOrDefault(false)

    private fun enginePending(): Boolean = listOf("engine.pending", "runtime/engine.pending").any {
        !Files.notExists(File(root, it).toPath(), LinkOption.NOFOLLOW_LINKS)
    }

    private fun engineState(
        bundled: EngineManifest,
        pending: Boolean,
        runtimeText: String = "",
        daemonLive: Boolean = false,
    ) = EngineUpdateState.evaluate(
        bundled = bundled,
        moduleInstalled = readEngineProperties(File(root, "installed.properties")),
        runtimeInstalled = readEngineProperties(File(root, "runtime/installed.properties")),
        runtimeStatusText = runtimeText,
        daemonLive = daemonLive,
        enginePending = pending,
        onyxSupported = onyxSupported(),
    )

    /** 明示的なソフト再起動の確認後だけ実行する。 */
    private fun activateEngine(apk: File) {
        val pending = enginePending()
        require(!pending) { "Unfinished engine transaction: restore first" }
        val bundled = EngineManifest.fromApk(apk)
        val state = engineState(bundled, pending)
        require(state.engineStaged && state.runtimeStaged) { "Stage the complete engine update first" }
        val daemon = File("/proc").listFiles().orEmpty().filter { it.name.all(Char::isDigit) }.singleOrNull { dir ->
            runCatching {
                val args = File(dir, "cmdline").inputStream().use { it.readNBytes(1024) }.toString(Charsets.UTF_8).split('\u0000')
                args.getOrNull(0)?.substringAfterLast('/') == "zygiskd64" && args.getOrNull(1) == "--workdir" && args.getOrNull(2) == "/data/adb/onyxzygisk"
            }.getOrDefault(false)
        }
        val pid = daemon?.name?.toIntOrNull()
        require(pid != null && pid > 1) { "Expected OnyxZygisk daemon is not running" }
        require(Os.readlink("/proc/$pid/exe").removeSuffix(" (deleted)") == File(module, "bin/zygiskd64").path)
        EnginePayload.destinations.forEach { (name, relative) ->
            require(sha256(readEngineBinary(File(module, relative))) == bundled.hashes.getValue(name)) { "Staged engine changed" }
        }
        require(sha256(readEngineBinary(File("/data/adb/onyxzygisk/lib64/libzygisk.so"))) == bundled.hashes.getValue("libzygisk.so")) {
            "Runtime loader was not updated"
        }
        require(File("/system/bin/setsid").canExecute()) { "Detached reload helper is unavailable" }
        val script = File(root, "activate.sh")
        // Trap also starts zygote on error; a bounded stop must precede daemon termination.
        val commands = EngineActivationPlan.script(pid)
        atomicWrite(script, commands.toByteArray()) { Os.chmod(it.path, 0x1c0) }
        ProcessBuilder("/system/bin/setsid", "/system/bin/sh", script.path)
            .redirectInput(File("/dev/null")).redirectOutput(File(root, "activation.log")).redirectErrorStream(true).start()
    }

    private fun protectBackups() {
        val directory = File(root, "originals")
        Os.chmod(directory.path, 0x1c0)
        directory.listFiles().orEmpty().forEach { Os.chmod(it.path, 0x180) }
        root.listFiles().orEmpty().filter { it.isFile }.forEach { Os.chmod(it.path, 0x180) }
    }

    private fun snapshot(apk: File): JSONObject {
        val targetUid = uid()
        val rules = if (policy.exists()) IsolationPolicy.decode(readBounded(policy, 8192)) else emptyList()
        val bundled = EngineManifest.fromApk(apk)
        val runtime = File("/data/adb/onyxzygisk/isolation.status")
        val runtimeText = if (runtime.isFile) readBounded(runtime, 4096) else ""
        val daemonPid = Regex("(?m)^pid=([0-9]+)$").find(runtimeText)?.groupValues?.get(1)
        val boot = readBounded(File("/proc/sys/kernel/random/boot_id"), 4096).trim()
        val daemonLive = daemonPid != null && runtimeText.lineSequence().any { it == "boot=$boot" }
            && runCatching { readBounded(File("/proc/$daemonPid/comm"), 4096).contains("zygiskd") }.getOrDefault(false)
        val pending = enginePending()
        val engine = engineState(bundled, pending, runtimeText, daemonLive)
        val enabled = rules.any { it.packageName == targetPackage && it.uid == targetUid }
        val observations = JSONArray()
        File("/proc").listFiles().orEmpty().filter { it.name.all(Char::isDigit) }.forEach { dir ->
            val name = runCatching { File(dir, "cmdline").inputStream().use { it.readNBytes(512) }.toString(Charsets.UTF_8).substringBefore('\u0000') }.getOrNull()
            if (name == targetPackage || name?.startsWith(targetPackage + ":") == true) {
                val mounts = runCatching { readBounded(File(dir, "mountinfo"), 1048576) }.getOrNull()
                val overlays = mounts?.lineSequence()?.count { line ->
                    val fields = line.split(' ')
                    val split = fields.indexOf("-")
                    split >= 0 && fields.getOrNull(split + 1) in setOf("overlay", "overlayfs") && fields.getOrNull(4)?.let { p -> listOf("/system", "/vendor", "/product", "/system_ext", "/odm").any { p == it || p.startsWith("$it/") } } == true
                }
                observations.put(JSONObject().put("process", name).put("pid", dir.name).put("systemOverlays", overlays ?: JSONObject.NULL))
            }
        }
        return JSONObject().put("package", targetPackage).put("installed", targetUid != null)
            .put("enabled", enabled).put("enginePending", pending)
            .put("engineStaged", engine.engineStaged).put("runtimeStaged", engine.runtimeStaged)
            .put("engineReady", engine.engineReady).put("engineOutdated", engine.engineOutdated)
            .put("enginePreviouslyStaged", engine.previouslyStaged)
            .put("engineActivationNeeded", engine.engineActivationNeeded).put("canAutoStage", engine.canAutoStage)
            .put("bundledSource", engine.bundledSource).put("stagedSource", engine.stagedSource)
            .put("processes", observations).put("targetHook", false).put("bypassVerified", false)
    }
}

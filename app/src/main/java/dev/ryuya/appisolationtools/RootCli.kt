package dev.ryuya.appisolationtools

import android.os.Process
import android.system.Os
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import java.io.RandomAccessFile

/** CLI and GUI share this backend. It never starts the target or restarts Android. */
object RootCli {
    private val root = File("/data/adb/app-isolation-tools")
    private val module = File("/data/adb/modules/onyxzygisk")
    private val policy = File(root, "policy.v1")
    private var targetPackage = IsolationPolicy.TARGET

    @JvmStatic fun main(args: Array<String>) {
        try {
            require(Process.myUid() == 0) { "Root is required" }
            require(args.size in 2..3)
            targetPackage = args.getOrNull(2) ?: IsolationPolicy.TARGET
            require(IsolationPolicy.validPackage(targetPackage) && targetPackage !in IsolationPolicy.PROTECTED_PACKAGES) { "Unsupported target package" }
            val apk = File(args[0])
            require(apk.isFile && apk.name.endsWith(".apk"))
            when (args[1]) {
                "status" -> Unit
                "enable" -> locked { updatePolicy(true) }
                "disable" -> locked { updatePolicy(false) }
                "stage-engine" -> locked {
                    require(File(module, "module.prop").readText().lineSequence().any { it in setOf("version=v1.09", "version=v1.09-isolation.1") }) { "OnyxZygisk v1.09 is required" }
                    ensurePrivateRoot()
                    val payload = EnginePayload.fromApk(apk)
                    deployment().stage(payload)
                    protectBackups()
                }
                "restore-engine" -> locked {
                    updatePolicy(false)
                    deployment().restore(File(root, "runtime/originals/libzygisk.so").isFile)
                }
                "activate-engine" -> {
                    locked { activateEngine() }
                    println(JSONObject().put("ok", true).put("restartScheduled", true))
                    return
                }
                else -> error("Unknown operation")
            }
            println(snapshot().put("ok", true))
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

    /** Runs only after the explicit soft-restart confirmation, never during staging. */
    private fun activateEngine() {
        require(File(root, "installed.properties").isFile && File(root, "runtime/installed.properties").isFile) { "Stage the complete engine update first" }
        require(!File(root, "engine.pending").exists() && !File(root, "runtime/engine.pending").exists())
        val daemon = File("/proc").listFiles().orEmpty().filter { it.name.all(Char::isDigit) }.singleOrNull { dir ->
            runCatching {
                val args = File(dir, "cmdline").inputStream().use { it.readNBytes(1024) }.toString(Charsets.UTF_8).split('\u0000')
                args.getOrNull(0)?.substringAfterLast('/') == "zygiskd64" && args.getOrNull(1) == "--workdir" && args.getOrNull(2) == "/data/adb/onyxzygisk"
            }.getOrDefault(false)
        }
        val pid = daemon?.name?.toIntOrNull()
        require(pid != null && pid > 1) { "Expected OnyxZygisk daemon is not running" }
        require(Os.readlink("/proc/$pid/exe").removeSuffix(" (deleted)") == File(module, "bin/zygiskd64").path)
        val moduleHash = sha256(File(module, "lib64/libzygisk.so").readBytes())
        require(moduleHash == sha256(File("/data/adb/onyxzygisk/lib64/libzygisk.so").readBytes())) { "Runtime loader was not updated" }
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

    private fun snapshot(): JSONObject {
        val targetUid = uid()
        val rules = if (policy.exists()) IsolationPolicy.decode(readBounded(policy, 8192)) else emptyList()
        val installed = File(root, "installed.properties")
        val runtime = File("/data/adb/onyxzygisk/isolation.status")
        val runtimeText = if (runtime.isFile) readBounded(runtime, 4096) else ""
        val daemonPid = Regex("(?m)^pid=([0-9]+)$").find(runtimeText)?.groupValues?.get(1)
        val properties = java.util.Properties().apply { if (installed.isFile) installed.inputStream().use { load(it) } }
        val source = properties.getProperty("source", "")
        val runtimeSourceMatches = source.length == 40 && runtimeText.lineSequence().any { it.startsWith("version=") && it.contains(source.take(7)) }
        val boot = File("/proc/sys/kernel/random/boot_id").readText().trim()
        val daemonLive = daemonPid != null && runtimeText.lineSequence().any { it == "boot=$boot" }
            && File("/proc/$daemonPid/comm").run { isFile && readText().contains("zygiskd") }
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
        val runtimeStaged = File(root, "runtime/installed.properties").isFile
        return JSONObject().put("package", targetPackage).put("installed", targetUid != null)
            .put("enabled", enabled).put("engineStaged", installed.isFile).put("enginePending", File(root, "engine.pending").exists())
            .put("engineReady", daemonLive && runtimeSourceMatches && runtimeText.lineSequence().any { it == "api=1" } && runtimeText.lineSequence().any { it == "strict_namespace=1" })
            .put("runtimeStaged", runtimeStaged)
            .put("enginePending", File(root, "engine.pending").exists() || File(root, "runtime/engine.pending").exists())
            .put("processes", observations).put("targetHook", false).put("bypassVerified", false)
    }
}

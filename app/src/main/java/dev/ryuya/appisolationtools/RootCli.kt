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

    @JvmStatic fun main(args: Array<String>) {
        try {
            require(Process.myUid() == 0) { "Root is required" }
            require(args.size == 2)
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
                    installer().stage(payload)
                    protectBackups()
                }
                "restore-engine" -> locked { updatePolicy(false); installer().restore() }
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
        val text = command("/system/bin/cmd", "package", "list", "packages", "--user", "0", "-U", IsolationPolicy.TARGET)
        return text.lineSequence().mapNotNull { line ->
            Regex("package:${Regex.escape(IsolationPolicy.TARGET)} uid:([0-9]+)").matchEntire(line.trim())?.groupValues?.get(1)?.toIntOrNull()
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
        val remaining = rules.filterNot { it.packageName == IsolationPolicy.TARGET }
        val next = if (enabled) remaining + IsolationRule(requireNotNull(uid()) { "Target app is not installed" }, IsolationPolicy.TARGET) else remaining
        atomicWrite(policy, IsolationPolicy.encode(next).toByteArray()) { Os.chmod(it.path, 0x180); Os.chown(it.path, 0, 0) }
    }

    private fun installer() = EngineFiles(module, root) { staged, destination ->
        val attributes = Os.stat(destination.path)
        Os.chown(staged.path, attributes.st_uid, attributes.st_gid)
        Os.chmod(staged.path, attributes.st_mode and 0x1ff)
        // Preserve the execute label, not just Unix mode, on the staged inode.
        val selinux = Class.forName("android.os.SELinux")
        val context = selinux.getMethod("getFileContext", String::class.java).invoke(null, destination.path) as? String
        require(!context.isNullOrBlank()) { "Cannot read original SELinux context" }
        check(selinux.getMethod("setFileContext", String::class.java, String::class.java).invoke(null, staged.path, context) == true) { "Cannot preserve SELinux context" }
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
        val enabled = rules.any { it.packageName == IsolationPolicy.TARGET && it.uid == targetUid }
        val observations = JSONArray()
        File("/proc").listFiles().orEmpty().filter { it.name.all(Char::isDigit) }.forEach { dir ->
            val name = runCatching { File(dir, "cmdline").inputStream().use { it.readNBytes(512) }.toString(Charsets.UTF_8).substringBefore('\u0000') }.getOrNull()
            if (name == IsolationPolicy.TARGET || name?.startsWith(IsolationPolicy.TARGET + ":") == true) {
                val mounts = runCatching { readBounded(File(dir, "mountinfo"), 1048576) }.getOrNull()
                val overlays = mounts?.lineSequence()?.count { line ->
                    val fields = line.split(' ')
                    val split = fields.indexOf("-")
                    split >= 0 && fields.getOrNull(split + 1) in setOf("overlay", "overlayfs") && fields.getOrNull(4)?.let { p -> listOf("/system", "/vendor", "/product", "/system_ext", "/odm").any { p == it || p.startsWith("$it/") } } == true
                }
                observations.put(JSONObject().put("process", name).put("pid", dir.name).put("systemOverlays", overlays ?: JSONObject.NULL))
            }
        }
        return JSONObject().put("package", IsolationPolicy.TARGET).put("installed", targetUid != null)
            .put("enabled", enabled).put("engineStaged", installed.isFile).put("enginePending", File(root, "engine.pending").exists())
            .put("engineReady", daemonLive && runtimeSourceMatches && runtimeText.lineSequence().any { it == "api=1" } && runtimeText.lineSequence().any { it == "strict_namespace=1" })
            .put("processes", observations).put("targetHook", false).put("bypassVerified", false)
    }
}

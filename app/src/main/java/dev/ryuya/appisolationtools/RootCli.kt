package dev.ryuya.appisolationtools

import android.os.Process
import android.system.Os
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardOpenOption
import java.util.UUID
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

/** 配備と有効化は別の操作とし、自動実行は許可した更新と SUSFS 再同期に限定する。 */
object RootCli {
    private val root = File("/data/adb/app-isolation-tools")
    private val module = File("/data/adb/modules/onyxzygisk")
    private val runtimeDir = File("/data/adb/onyxzygisk")
    private val runtimeDestinations = mapOf("libzygisk.so" to "lib64/libzygisk.so")
    private val zn = File("/data/adb/modules/zygisksu")
    private val installedModule = File("/data/adb/modules/$ZN_ID")
    private val pendingModule = File("/data/adb/modules_update/$ZN_ID")
    private const val KSUD = "/data/adb/ksu/bin/ksud"
    private val magisk = listOf("/system/bin/magisk", "/debug_ramdisk/magisk", "/sbin/magisk")
    private val policy = File(root, "policy.v1")
    private val susfsInitState = File("/sys/module/susfs_guard_lkm/initstate")
    private val susfsPathNode = File("/proc/susfs_path")
    private val susfsOptIn = File(root, "susfs-protect.enabled")
    private val susfsSyncStatus = File(root, "susfs-sync.status")
    private var targetPackage = IsolationPolicy.TARGET

    @JvmStatic fun main(args: Array<String>) {
        try {
            require(Process.myUid() == 0) { "Root is required" }
            val automatic = args.size == 4 && args[1] in setOf("stage-engine", "install-zn-module", "susfs-sync") && args[3] == "--auto"
            require(args.size in 2..3 || automatic)
            targetPackage = args.getOrNull(2) ?: IsolationPolicy.TARGET
            require(IsolationPolicy.validPackage(targetPackage) && targetPackage !in IsolationPolicy.PROTECTED_PACKAGES) { "Unsupported target package" }
            val apk = File(args[0])
            require(apk.isFile && apk.name.endsWith(".apk"))
            when (args[1]) {
                "status" -> Unit
                "enable" -> locked { updatePolicy(true) }
                "disable" -> locked { updatePolicy(false) }
                "susfs-enable" -> locked { enableSusfsProtection() }
                "susfs-disable" -> locked { disableSusfsProtection() }
                "susfs-sync" -> locked { syncSusfsProtection(automatic) }
                "stage-engine" -> locked {
                    require(isModuleActive(module) && onyxSupported()) { "OnyxZygisk v1.09 is required" }
                    if (automatic) {
                        // status 取得後の復元や別セッションでの更新を上書きしない。
                        val state = engineState(EngineManifest.fromApk(apk), enginePending())
                        require(state.canAutoStage) { "Engine state changed; check again" }
                    }
                    val payload = EnginePayload.fromApk(apk)
                    deployment().stage(payload, automatic)
                    protectBackups()
                }
                "restore-engine" -> locked { deployment().restore() }
                "restore-policy" -> locked { restorePolicy(policy) }
                "install-zn-module" -> locked { installZn(apk, automatic) }
                "uninstall-zn-module" -> locked { uninstallZn() }
                "zn-denylist-umount" -> locked {
                    require(backend() == "zygisk_next")
                    znCommand("enforce-denylist", "just_umount")
                }
                "reboot-device" -> {
                    println(JSONObject().put("ok", true).put("rebootScheduled", true))
                    System.out.flush()
                    ProcessBuilder(rebootCommand(executable("/system/bin/setsid")))
                        .redirectInput(File("/dev/null")).redirectOutput(File("/dev/null")).redirectErrorStream(true).start()
                    return
                }
                "activate-engine" -> {
                    require(isModuleActive(module) && onyxSupported())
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

    private fun command(vararg args: String, timeout: Long = 5): String {
        val process = ProcessBuilder(*args).redirectErrorStream(true).start()
        // インストーラが出力待ちで停止しないよう、終了を待つ間も上限付きで読み出す。
        val result = FutureTask { process.inputStream.use { it.readNBytes(131073) } }
        try {
            Thread(result).apply { isDaemon = true }.start()
            check(process.waitFor(timeout, TimeUnit.SECONDS)) { "コマンドがタイムアウトしました" }
            val bytes = result.get(1, TimeUnit.SECONDS)
            require(bytes.size <= 131072)
            val text = bytes.toString(Charsets.UTF_8)
            check(process.exitValue() == 0) { text.take(250).ifBlank { "コマンドに失敗しました" } }
            return text
        } finally {
            if (process.isAlive) process.destroyForcibly()
            result.cancel(true)
        }
    }

    internal fun isModuleActive(dir: File) = Files.isDirectory(dir.toPath(), LinkOption.NOFOLLOW_LINKS) &&
        listOf("disable", "remove").all { Files.notExists(File(dir, it).toPath(), LinkOption.NOFOLLOW_LINKS) }

    internal fun backend(onyxActive: Boolean = isModuleActive(module), znActive: Boolean = isModuleActive(zn)) = when {
        onyxActive -> "onyx"
        znActive -> "zygisk_next"
        else -> "none"
    }

    internal fun resolveZnBinary(znDir: File): File {
        val bin = File(znDir, "bin")
        require(Files.isDirectory(znDir.toPath(), LinkOption.NOFOLLOW_LINKS))
        require(Files.isDirectory(bin.toPath(), LinkOption.NOFOLLOW_LINKS))
        // 1.5.3 の zygiskd はリンク。zygiskd64 が存在しない場合だけ旧名の実体を許可する。
        val daemon64 = File(bin, "zygiskd64")
        val binary = if (Files.notExists(daemon64.toPath(), LinkOption.NOFOLLOW_LINKS)) {
            File(bin, "zygiskd")
        } else daemon64
        require(Files.isRegularFile(binary.toPath(), LinkOption.NOFOLLOW_LINKS) && binary.canExecute()) {
            "Zygisk Next の実行ファイルが無効です"
        }
        return binary
    }

    private fun znCommand(vararg args: String): String {
        val binary = resolveZnBinary(zn)
        return command(binary.path, *args)
    }

    private fun regularFileExists(file: File): Boolean {
        val path = file.toPath()
        if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) {
            // 権限不足などで存在を確認できない場合は、新規作成を許可しない。
            require(Files.notExists(path, LinkOption.NOFOLLOW_LINKS))
            return false
        }
        require(Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) { "${file.name} は通常ファイルではありません" }
        return true
    }

    private fun metadata(file: File, limit: Int = 4096): String? =
        if (regularFileExists(file)) readBounded(file, limit) else null

    private fun bootId() = readBounded(File("/proc/sys/kernel/random/boot_id"), 4096).trim()

    /** 親ディレクトリのリンクも解決し、許可範囲内の実行可能な実体だけを返す。 */
    internal fun resolveKsuBinary(
        candidates: List<File> = listOf(File("/data/adb/ksud"), File(KSUD)),
        allowedDir: File = File("/data/adb"),
    ): File? {
        val allowedReal = runCatching {
            allowedDir.toPath().toRealPath().takeIf { Files.isDirectory(it) }
        }.getOrNull() ?: return null
        return candidates.firstNotNullOfOrNull { candidate ->
            runCatching {
                val real = candidate.toPath().toRealPath()
                real.toFile().takeIf { binary ->
                    real.startsWith(allowedReal) && Files.isRegularFile(real, LinkOption.NOFOLLOW_LINKS) &&
                        binary.canExecute()
                }
            }.getOrNull()
        }
    }

    private fun kernelUmountState(boot: String): KernelUmountState {
        val feature = resolveKsuBinary()?.let { binary ->
            runCatching { parseKsuFeature(command(binary.path, "feature", "get", "kernel_umount")) }.getOrNull()
        }
        val enabled = File(root, "zn-kernel-umount.enabled")
        val record = runCatching { metadata(File(root, "zn-kernel-umount.status"), 64 * 1024) }.getOrNull()
        return parseKernelUmountStatus(record.orEmpty(), boot).copy(
            supported = feature != null, featureEnabled = feature == true,
            optInEnabled = Files.isRegularFile(enabled.toPath(), LinkOption.NOFOLLOW_LINKS),
        )
    }

    /** 仮想ファイルの公称サイズは内容の長さと異なるため、実際の読み取り量に上限を設ける。 */
    private fun readSusfsNode(file: File, limit: Int): String? = runCatching {
        val path = file.toPath()
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) return@runCatching null
        Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS).use { input ->
            val bytes = input.readNBytes(limit + 1)
            require(bytes.size <= limit)
            bytes.decodeToString(throwOnInvalidSequence = true)
        }
    }.getOrNull()

    internal fun susfsState(
        binary: File? = resolveKsuBinary(),
        initState: File = susfsInitState,
        pathNode: File = susfsPathNode,
        pathExists: (String) -> Boolean = { Files.exists(File(it).toPath(), LinkOption.NOFOLLOW_LINKS) },
        optInFile: File = susfsOptIn,
        pathWritable: (File) -> Boolean = { it.canWrite() },
        execute: (List<String>) -> String = { command(*it.toTypedArray(), timeout = 1) },
    ): SusfsState {
        if (binary == null) return SusfsState()
        val initStateText = readSusfsNode(initState, 64) ?: return SusfsState()
        fun query(vararg args: String) = runCatching { execute(listOf(binary.path, *args)) }.getOrDefault("")
        val support = query("susfs", "support")
        if (!parseSusfsSupported(support)) return SusfsState()

        // 機能一覧だけで管理画面への応答上限を使い切らないようにする。
        val features = query("susfs", "features").takeIf { it.length <= 16384 }.orEmpty()
        val state = SusfsState.evaluate(support, features, initStateText)
        if (!state.detected) return state
        return state.withDetails(
            versionText = query("susfs", "version"),
            variantText = query("susfs", "variant"),
            procPathText = readSusfsNode(pathNode, 131072),
            existingOwnPaths = OWN_SUSFS_PATHS.filter(pathExists),
            procPathWritable = pathWritable(pathNode),
            optInEnabled = Files.isRegularFile(optInFile.toPath(), LinkOption.NOFOLLOW_LINKS),
            selinuxHideEnabled = parseKsuFeature(query("feature", "get", "selinux_hide")),
            avcSpoofEnabled = parseKsuFeature(query("feature", "get", "avc_spoof")),
        )
    }

    internal fun writeSusfsPathCommand(pathNode: File, action: String, path: String) {
        val payload = formatSusfsPathCommand(action, path)
        require(Files.isRegularFile(pathNode.toPath(), LinkOption.NOFOLLOW_LINKS)) { "SUSFS 制御ノードが無効です" }
        withRestoredSusfsDirectoryMode(path) {
            FileOutputStream(pathNode).use { it.write(payload.toByteArray(Charsets.UTF_8)) }
        }
    }

    internal fun withRestoredSusfsDirectoryMode(
        path: String,
        isDirectory: (String) -> Boolean = { Files.isDirectory(File(it).toPath(), LinkOption.NOFOLLOW_LINKS) },
        readMode: (String) -> Int = { Os.lstat(it).st_mode and 0x1ff },
        setMode: (String, Int) -> Unit = { target, mode -> Os.chmod(target, mode) },
        write: () -> Unit,
    ) {
        val targetMode = if (isDirectory(path)) safeSusfsDirectoryMode(path, readMode(path)) else null
        try {
            write()
        } finally {
            if (targetMode != null && isDirectory(path)) setMode(path, targetMode)
        }
    }

    internal fun restoreOwnDirectoryModes(
        paths: Collection<String>,
        isDirectory: (String) -> Boolean = { Files.isDirectory(File(it).toPath(), LinkOption.NOFOLLOW_LINKS) },
        readMode: (String) -> Int = { Os.lstat(it).st_mode and 0x1ff },
        setMode: (String, Int) -> Unit = { target, mode -> Os.chmod(target, mode) },
    ) {
        for (path in paths) {
            if (path !in OWN_SUSFS_PATHS || !isDirectory(path)) continue
            val observedMode = readMode(path)
            if ((observedMode and 0x12) != 0 && isDirectory(path)) {
                setMode(path, safeSusfsDirectoryMode(path, observedMode))
            }
        }
    }

    private fun addMissingSusfsPaths(
        pathNode: File, syncStatusFile: File, boot: String, current: SusfsState,
        prepare: (File) -> Unit, writeCommand: (File, String, String) -> Unit,
    ) {
        val added = parseSusfsSyncAdded(metadata(syncStatusFile).orEmpty(), boot).toMutableSet()
        try {
            for (path in current.missingOwnPaths) {
                writeCommand(pathNode, "add", path)
                added.add(path)
                atomicWrite(syncStatusFile, encodeSusfsSyncStatus(boot, added).toByteArray(), prepare)
            }
            if (current.missingOwnPaths.isEmpty()) {
                atomicWrite(syncStatusFile, encodeSusfsSyncStatus(boot, added).toByteArray(), prepare)
            }
        } catch (failure: Exception) {
            atomicWrite(syncStatusFile, encodeSusfsSyncStatus(boot, added).toByteArray(), prepare)
            throw failure
        }
    }

    internal fun enableSusfsProtection(
        pathNode: File = susfsPathNode,
        optInFile: File = susfsOptIn,
        syncStatusFile: File = susfsSyncStatus,
        boot: String = bootId(),
        current: SusfsState = susfsState(),
        prepare: (File) -> Unit = ::preparePrivateFile,
        writeCommand: (File, String, String) -> Unit = ::writeSusfsPathCommand,
        restoreModes: (Collection<String>) -> Unit = { restoreOwnDirectoryModes(it) },
    ) {
        require(current.canToggleProtect) { "LKM 型 SUSFS のパス保護制御が利用できません" }
        try {
            atomicWrite(optInFile, "api=1\n".toByteArray(), prepare)
            addMissingSusfsPaths(pathNode, syncStatusFile, boot, current, prepare, writeCommand)
        } finally {
            restoreModes(current.existingOwnPaths)
        }
    }

    internal fun disableSusfsProtection(
        pathNode: File = susfsPathNode,
        optInFile: File = susfsOptIn,
        syncStatusFile: File = susfsSyncStatus,
        boot: String = bootId(),
        current: SusfsState = susfsState(),
        prepare: (File) -> Unit = ::preparePrivateFile,
        writeCommand: (File, String, String) -> Unit = ::writeSusfsPathCommand,
        restoreModes: (Collection<String>) -> Unit = { restoreOwnDirectoryModes(it) },
    ) {
        try {
            if (regularFileExists(optInFile)) check(optInFile.delete()) { "SUSFS 保護設定を削除できません" }
            val previousAdded = parseSusfsSyncAdded(metadata(syncStatusFile).orEmpty(), boot)
            if (!current.canToggleProtect) return
            val remaining = previousAdded.filter { it in current.protectedOwnPaths }.toMutableSet()
            try {
                for (path in remaining.toList()) {
                    writeCommand(pathNode, "del", path)
                    remaining.remove(path)
                    if (remaining.isNotEmpty()) {
                        atomicWrite(syncStatusFile, encodeSusfsSyncStatus(boot, remaining).toByteArray(), prepare)
                    }
                }
            } catch (failure: Exception) {
                atomicWrite(syncStatusFile, encodeSusfsSyncStatus(boot, remaining).toByteArray(), prepare)
                throw failure
            }
            if (regularFileExists(syncStatusFile)) check(syncStatusFile.delete()) { "SUSFS 同期記録を削除できません" }
        } finally {
            restoreModes(current.existingOwnPaths)
        }
    }

    internal fun syncSusfsProtection(
        automatic: Boolean,
        pathNode: File = susfsPathNode,
        syncStatusFile: File = susfsSyncStatus,
        boot: String = bootId(),
        current: SusfsState = susfsState(),
        prepare: (File) -> Unit = ::preparePrivateFile,
        writeCommand: (File, String, String) -> Unit = ::writeSusfsPathCommand,
        restoreModes: (Collection<String>) -> Unit = { restoreOwnDirectoryModes(it) },
    ) {
        require(current.canToggleProtect) { "LKM 型 SUSFS のパス保護制御が利用できません" }
        if (automatic) require(current.needsSync) { "SUSFS 保護の状態が変わりました" }
        try {
            if (!current.optInEnabled) return
            addMissingSusfsPaths(pathNode, syncStatusFile, boot, current, prepare, writeCommand)
        } finally {
            restoreModes(current.existingOwnPaths)
        }
    }

    private fun znState(
        bundled: ZnManifest?, backend: String, boot: String, status: ZygiskNextStatus?,
        kernelUmount: KernelUmountState = KernelUmountState(),
    ): ZnModuleState {
        val text = metadata(File(root, "zn-companion.status")).orEmpty()
        val pid = text.field("pid").toIntOrNull()
        val live = pid != null && pid > 1 && File("/proc/$pid").isDirectory
        fun properties(dir: File) = if (isModuleActive(dir)) metadata(File(dir, "module.prop")) else null
        return ZnModuleState.evaluate(
            bundled, backend, properties(installedModule), properties(pendingModule), text, boot, live, status, kernelUmount,
        )
    }

    private fun executable(path: String) = File(path).let { it.isFile && it.canExecute() }

    private fun resolveModuleManager(): String? =
        resolveKsuBinary()?.path ?: "/data/adb/ap/bin/apd".takeIf(::executable)

    internal fun rebootCommand(detached: Boolean): List<String> {
        val reboot = "/system/bin/svc power reboot || /system/bin/reboot"
        return if (detached) listOf("/system/bin/setsid", "/system/bin/sh", "-c", "sleep 0.3; $reboot")
        else listOf("/system/bin/sh", "-c", reboot)
    }

    private fun installZn(apk: File, automatic: Boolean) {
        val payload = ZnPayload.fromApk(apk)
        val current = backend()
        require(current != "onyx") { "OnyxZygisk が有効です" }
        if (automatic) {
            // 自動更新条件は DenyList のモードに依存しない。
            val state = znState(payload.manifest, current, bootId(), null)
            require(state.canAutoUpdate) { "モジュールの状態が変わりました。再確認してください" }
        }
        val manager = resolveModuleManager()
        val installer = manager ?: magisk.firstOrNull(::executable)
            ?: error("KernelSU、APatch、Magisk のインストーラが見つかりません")
        val file = File(root, ".zn-module-install.zip")
        atomicWrite(file, payload.zipBytes) { Os.chmod(it.path, 0x180) }
        try {
            if (manager != null) command(manager, "module", "install", file.path, timeout = 30)
            else command(installer, "--install-module", file.path, timeout = 30)
        } finally {
            Files.deleteIfExists(file.toPath())
        }
    }

    private fun uninstallZn() {
        val manager = resolveModuleManager()
        if (manager != null) {
            command(manager, "module", "uninstall", ZN_ID, timeout = 30)
        } else if (Files.isDirectory(installedModule.toPath(), LinkOption.NOFOLLOW_LINKS)) {
            atomicWrite(File(installedModule, "remove"), byteArrayOf())
        }
        removePendingModule(pendingModule)
    }

    /** 更新用ディレクトリ以外には移動せず、内部のリンクもたどらない。 */
    internal fun removePendingModule(dir: File) {
        val path = dir.toPath()
        if (Files.notExists(path, LinkOption.NOFOLLOW_LINKS)) return
        require(dir.name == ZN_ID && dir.canonicalFile == dir.absoluteFile)
        require(Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS))
        Files.walk(path, 16).use { paths ->
            val entries = paths.limit(1025).iterator().asSequence().toList()
            require(entries.size <= 1024)
            entries.asReversed().forEach { Files.delete(it) }
        }
    }

    private fun uid(): Int? {
        val text = command("/system/bin/cmd", "package", "list", "packages", "--user", "0", "-U", targetPackage)
        return text.lineSequence().mapNotNull { line ->
            Regex("package:${Regex.escape(targetPackage)} uid:([0-9]+)").matchEntire(line.trim())?.groupValues?.get(1)?.toIntOrNull()
        }.singleOrNull()?.takeIf { IsolationPolicy.selectable(targetPackage, it) }
    }

    private fun ensurePrivateRoot() {
        require(!Files.isSymbolicLink(root.toPath()))
        check(root.mkdirs() || root.isDirectory)
        Os.chown(root.path, 0, 0)
        Os.chmod(root.path, 0x1c0) // 0700
    }

    private fun locked(action: () -> Unit) {
        ensurePrivateRoot()
        val lockFile = File(root, "operation.lock")
        regularFileExists(lockFile)
        FileChannel.open(lockFile.toPath(), StandardOpenOption.CREATE, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS).use { channel ->
            preparePrivateFile(lockFile)
            channel.lock().use { action() }
        }
    }

    private fun preparePrivateFile(file: File) {
        Os.chmod(file.path, 0x180) // 0600
        Os.chown(file.path, 0, 0)
    }

    internal fun readPolicy(file: File): List<IsolationRule> {
        if (!regularFileExists(file)) return emptyList()
        return IsolationPolicy.decode(readBounded(file, IsolationPolicy.MAX_BYTES))
    }

    /** 書式違反だけを復旧可能な状態として返す。リンクや入出力エラーは操作を拒否する。 */
    internal fun policySnapshot(file: File, name: String, uid: Int?): JSONObject {
        val result = JSONObject().put("package", name).put("installed", uid != null)
        val present = regularFileExists(file)
        val rules = try {
            if (present) IsolationPolicy.decode(readBounded(file, IsolationPolicy.MAX_BYTES)) else emptyList()
        } catch (failure: IllegalArgumentException) {
            return result.put("policyCorrupt", true)
                .put("policyError", (failure.message ?: "Invalid policy").take(160))
        }
        val packages = IsolationPolicy.ownerPackages(rules)
        return result.put("policyCorrupt", false)
            .put("isolatedPackages", JSONArray(packages))
            .put("registered", name in packages)
            .put("enabled", rules.any { it.isOwner && it.packageName == name && it.uid == uid })
            .put("registrationBlock", IsolationPolicy.registrationBlock(rules, name, uid))
    }

    private fun savePolicy(file: File, rules: List<IsolationRule>, prepare: (File) -> Unit) {
        atomicWrite(file, IsolationPolicy.encode(rules).toByteArray(), prepare)
    }

    /** 確認後も破損している場合だけ原本を別名で保持し、復旧結果を原子的に公開する。 */
    internal fun restorePolicy(file: File, prepare: (File) -> Unit = ::preparePrivateFile) {
        if (!regularFileExists(file)) return
        // 形式上の上限を超える原本も読み取り量を制限し、途中で切れた行は採用しない。
        val limit = 131072
        val bytes = file.inputStream().use { it.readNBytes(limit + 1) }
        val raw = bytes.toString(Charsets.UTF_8)
        val text = if (bytes.size > limit) raw.substringBeforeLast('\n', "") else raw
        try {
            require(bytes.size <= IsolationPolicy.MAX_BYTES)
            IsolationPolicy.decode(text)
            return
        } catch (_: IllegalArgumentException) {
            // 大きな原本もコピーせず保持する。退避できない場合は上書きしない。
            val backup = File(file.parentFile, "${file.name}.corrupt-${UUID.randomUUID()}")
            val recovered = IsolationPolicy.recover(text)
            Files.createLink(backup.toPath(), file.toPath())
            savePolicy(file, recovered, prepare)
        }
    }

    internal fun updatePolicy(
        enabled: Boolean,
        file: File = policy,
        name: String = targetPackage,
        installedUid: Int? = uid(),
        prepare: (File) -> Unit = ::preparePrivateFile,
        stop: () -> Unit = { command("/system/bin/am", "force-stop", "--user", "0", name) },
    ) {
        val rules = readPolicy(file)
        val next = IsolationPolicy.updateOwner(rules, name, installedUid, enabled)
        if (next == rules) return
        savePolicy(file, next, prepare)
        if (installedUid == null) return
        try {
            stop()
        } catch (failure: Exception) {
            savePolicy(file, rules, prepare)
            throw failure
        }
    }

    private fun deployment() = EngineDeployment(
        EngineFiles(module, root, prepare = ::prepareFile),
        EngineFiles(runtimeDir, File(root, "runtime"), runtimeDestinations, ::prepareFile),
    )

    private fun prepareFile(staged: File, destination: File) {
        val attributes = Os.stat(destination.path)
        Os.chown(staged.path, attributes.st_uid, attributes.st_gid)
        Os.chmod(staged.path, attributes.st_mode and 0x1ff)
        // 置換後も実行に必要な SELinux ラベルを保つ。
        val context = Os.getxattr(destination.path, "security.selinux")
        require(context.isNotEmpty()) { "SELinux ラベルがありません" }
        Os.setxattr(staged.path, "security.selinux", context, 0)
        check(Os.getxattr(staged.path, "security.selinux").contentEquals(context)) { "SELinux ラベルを保持できません" }
    }

    internal fun onyxSupported(prop: File = File(module, "module.prop")): Boolean = runCatching {
        val line = metadata(prop)?.lineSequence()?.singleOrNull { it.startsWith("version=") }
        line != null && Regex("version=v1[.]09(?:-[a-zA-Z0-9._+-]+)?").matches(line)
    }.getOrDefault(false)

    private fun enginePending() = deployment().pending

    internal fun filesMatchBundled(
        dir: File,
        destinations: Map<String, String>,
        bundled: EngineManifest,
    ): Boolean = runCatching {
        if (!dir.isDirectory) return@runCatching false
        val prefix = dir.canonicalPath + File.separator
        destinations.all { (name, relative) ->
            val target = File(dir, relative)
            Files.isRegularFile(target.toPath(), LinkOption.NOFOLLOW_LINKS) &&
                target.canonicalPath.startsWith(prefix) && sha256(readEngineBinary(target)) == bundled.hashes[name]
        }
    }.getOrDefault(false)

    private fun engineState(
        bundled: EngineManifest,
        pending: Boolean,
        runtimeText: String = "",
        daemonLive: Boolean = false,
    ): EngineUpdateState {
        val moduleInstalled = readEngineProperties(File(root, "installed.properties"))
        val runtimeInstalled = readEngineProperties(File(root, "runtime/installed.properties"))
        val state = EngineUpdateState.evaluate(
            bundled = bundled,
            moduleInstalled = moduleInstalled,
            runtimeInstalled = runtimeInstalled,
            runtimeStatusText = runtimeText,
            daemonLive = daemonLive,
            enginePending = pending,
            onyxSupported = isModuleActive(module) && onyxSupported(),
            moduleDirectMatch = moduleInstalled == null && !pending &&
                filesMatchBundled(module, EnginePayload.destinations, bundled),
            runtimeDirectMatch = runtimeInstalled == null && !pending &&
                filesMatchBundled(runtimeDir, runtimeDestinations, bundled),
        )
        // 実行用だけを復元した直後は、旧版に記録された内容と一致しない限り手動で再配備する。
        if (state.canAutoStage && runtimeInstalled == null) {
            val previous = moduleInstalled?.getProperty("sha256.libzygisk.so")
            val matches = runCatching { sha256(readEngineBinary(File(runtimeDir, "lib64/libzygisk.so"))) == previous }
            if (!matches.getOrDefault(false)) return state.copy(canAutoStage = false)
        }
        return state
    }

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
        // 停止の待ち時間に上限を設け、失敗時も終了処理で zygote を起動する。
        val commands = EngineActivationPlan.script(pid)
        atomicWrite(script, commands.toByteArray()) { Os.chmod(it.path, 0x1c0) }
        val log = File(root, "activation.log")
        regularFileExists(log)
        atomicWrite(log, byteArrayOf(), ::preparePrivateFile)
        ProcessBuilder("/system/bin/setsid", "/system/bin/sh", script.path)
            .redirectInput(File("/dev/null")).redirectOutput(log).redirectErrorStream(true).start()
    }

    private fun protectBackups() {
        val directory = File(root, "originals")
        Os.chmod(directory.path, 0x1c0)
        for (dir in listOf(directory, root)) {
            dir.listFiles().orEmpty().filter { Files.isRegularFile(it.toPath(), LinkOption.NOFOLLOW_LINKS) }
                .forEach { Os.chmod(it.path, 0x180) }
        }
    }

    private fun snapshot(apk: File): JSONObject {
        val targetUid = uid()
        val bundled = EngineManifest.fromApk(apk)
        val runtime = File("/data/adb/onyxzygisk/isolation.status")
        val runtimeText = metadata(runtime).orEmpty()
        val daemonPid = Regex("(?m)^pid=([0-9]+)$").find(runtimeText)?.groupValues?.get(1)
        val boot = bootId()
        val daemonLive = daemonPid != null && runtimeText.lineSequence().any { it == "boot=$boot" }
            && runCatching { readBounded(File("/proc/$daemonPid/comm"), 4096).contains("zygiskd") }.getOrDefault(false)
        val pending = enginePending()
        val engine = engineState(bundled, pending, runtimeText, daemonLive)
        val onyxActive = isModuleActive(module)
        val znActive = isModuleActive(zn)
        val backend = backend(onyxActive, znActive)
        val status = ZygiskNextStatus.parse(
            if (znActive) metadata(File(zn, "module.prop")).orEmpty() else "",
            if (znActive) runCatching { znCommand("status") }.getOrDefault("") else "",
        )
        val kernel = if (backend == "zygisk_next") kernelUmountState(boot) else KernelUmountState()
        // 旧形式の内蔵版は更新に使わず、診断と導入済みモジュールの削除は利用可能にする。
        val znManifest = runCatching { ZnManifest.fromApk(apk) }.getOrNull()
        val znState = znState(znManifest, backend, boot, status, kernel)
        val removalPending = Files.exists(File(installedModule, "remove").toPath(), LinkOption.NOFOLLOW_LINKS)
        val observations = JSONArray()
        File("/proc").listFiles().orEmpty().filter { it.name.all(Char::isDigit) }.forEach { dir ->
            val name = runCatching { File(dir, "cmdline").inputStream().use { it.readNBytes(512) }.toString(Charsets.UTF_8).substringBefore('\u0000') }.getOrNull()
            if (targetUid != null && name != null && name.substringBefore(':') == targetPackage) {
                val processUid = runCatching {
                    readBounded(File(dir, "status"), 16384).field("Uid", ':').substringBefore('\t').toInt()
                }.getOrNull() ?: return@forEach
                if (!IsolationPolicy.matchesProcess(targetPackage, targetUid, name, processUid)) return@forEach
                val mounts = runCatching { readBounded(File(dir, "mountinfo"), 1048576) }.getOrNull()
                val overlays = mounts?.lineSequence()?.count { line ->
                    val fields = line.split(' ')
                    val split = fields.indexOf("-")
                    split >= 0 && fields.getOrNull(split + 1) in setOf("overlay", "overlayfs") && fields.getOrNull(4)?.let { p -> listOf("/system", "/vendor", "/product", "/system_ext", "/odm").any { p == it || p.startsWith("$it/") } } == true
                }
                observations.put(JSONObject().put("process", name).put("pid", dir.name).put("systemOverlays", overlays ?: JSONObject.NULL))
            }
        }
        return policySnapshot(policy, targetPackage, targetUid)
            .put("enginePending", pending)
            .put("engineStaged", engine.engineStaged).put("runtimeStaged", engine.runtimeStaged)
            .put("engineReady", engine.engineReady).put("engineOutdated", engine.engineOutdated)
            .put("enginePreviouslyStaged", engine.previouslyStaged)
            .put("engineActivationNeeded", engine.engineActivationNeeded).put("canAutoStage", engine.canAutoStage)
            .put("bundledSource", engine.bundledSource).put("stagedSource", engine.stagedSource)
            .put("backend", backend).put("onyxActive", onyxActive).put("znActive", znActive)
            .put("onyxVersion", if (onyxActive) metadata(File(module, "module.prop")).orEmpty().field("version") else "")
            .put("znVersion", status.version).put("znEnforceDenylist", status.enforceDenylist)
            .put("znMemoryType", status.memoryType).put("znLinker", status.linker)
            .put("ksuKernelUmountSupported", kernel.supported).put("ksuKernelUmountFeatureEnabled", kernel.featureEnabled)
            .putSusfsState(susfsState())
            .put("znKernelUmountEnabled", kernel.optInEnabled).put("znKernelUmountActive", kernel.active)
            .put("znKernelUmountSyncedThisBoot", kernel.syncedThisBoot)
            .put("znKernelUmountTotal", kernel.totalTargets).put("znKernelUmountAdded", kernel.addedCount)
            .put("znKernelUmountAlready", kernel.alreadyCount).put("znKernelUmountFailed", kernel.failedCount)
            .put("znMode", znState.mode)
            .put("znInjectState", status.injectState).put("znRootStatus", status.rootStatus)
            .put("znModuleLoaded", status.znModuleLoaded)
            .put("znInstalled", znState.installed).put("znPendingUpdate", znState.pendingUpdate)
            .put("znInstalledVersion", znState.installedVersion).put("znPendingVersion", znState.pendingVersion)
            .put("znBundledVersion", znState.bundledVersion).put("znBundledSource", znState.bundledSource)
            .put("znOutdated", znState.outdated).put("znRebootRequired", znState.rebootRequired || removalPending)
            .put("znCompanionLive", znState.companionLive).put("znReady", znState.ready)
            .put("znDenylistConflict", znState.denylistConflict).put("canAutoUpdateZn", znState.canAutoUpdate)
            .put("effectiveReady", when (backend) {
                "onyx" -> engine.engineReady
                "zygisk_next" -> znState.ready
                else -> false
            })
            .put("processes", observations).put("targetHook", false).put("bypassVerified", false)
    }
}

package dev.ryuya.appisolationtools

import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.Properties
import java.util.zip.ZipFile

internal fun sha256(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

internal fun readBounded(file: File, limit: Int = 131072): String =
    readBoundedBytes(file, limit).toString(Charsets.UTF_8)

private fun readBoundedBytes(file: File, limit: Int): ByteArray {
    require(file.length() <= limit) { "File exceeds read limit" }
    return file.inputStream().use { input ->
        val bytes = input.readNBytes(limit + 1)
        require(bytes.size <= limit) { "File changed beyond read limit" }
        bytes
    }
}

private const val MAX_ENGINE_BYTES = 16 * 1024 * 1024

internal fun readEngineBinary(file: File): ByteArray {
    require(file.isFile && !Files.isSymbolicLink(file.toPath())) { "Invalid engine binary" }
    return readBoundedBytes(file, MAX_ENGINE_BYTES)
}

internal fun readEngineProperties(file: File): Properties? {
    if (Files.notExists(file.toPath(), LinkOption.NOFOLLOW_LINKS)) return null
    require(file.isFile && !Files.isSymbolicLink(file.toPath())) { "Invalid engine metadata file" }
    return Properties().apply { load(readBounded(file, 4096).reader()) }
}

internal fun atomicWrite(file: File, bytes: ByteArray, prepare: (File) -> Unit = {}) {
    require(!Files.isSymbolicLink(file.toPath())) { "Symlink destination refused" }
    // 強制終了後に同じ PID が再利用されても、以前の一時ファイルと衝突しない。
    val pending = Files.createTempFile(requireNotNull(file.parentFile).toPath(), ".${file.name}.pending-", "").toFile()
    try {
        FileOutputStream(pending).use { output -> output.write(bytes); output.fd.sync() }
        prepare(pending)
        Files.move(pending.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    } finally { pending.delete() }
}

internal data class EngineManifest(val source: String, val hashes: Map<String, String>) {
    companion object {
        fun fromApk(apk: File): EngineManifest = ZipFile(apk).use { fromZip(it) }

        fun fromZip(zip: ZipFile): EngineManifest {
            val manifestEntry = requireNotNull(zip.getEntry("assets/engine/engine.properties")) { "Engine payload is absent" }
            require(manifestEntry.size in 1..4096)
            val bytes = zip.getInputStream(manifestEntry).use { it.readNBytes(4097) }
            require(bytes.size.toLong() == manifestEntry.size) { "Invalid engine metadata size" }
            val props = Properties().apply { load(bytes.inputStream()) }
            require(props.getProperty("api") == "1" && props.getProperty("abi") == "arm64-v8a")
            require(props.getProperty("asset.libzygisk.so") == EnginePayload.LOADER_ASSET)
            val source = requireNotNull(props.getProperty("source"))
            require(Regex("[0-9a-f]{40}").matches(source))
            val hashes = EnginePayload.destinations.keys.associateWith { name ->
                val hash = requireNotNull(props.getProperty("sha256.$name"))
                require(Regex("[0-9a-f]{64}").matches(hash)) { "Invalid engine checksum" }
                hash
            }
            return EngineManifest(source, hashes)
        }
    }
}

internal data class EngineUpdateState(
    val previouslyStaged: Boolean,
    val moduleMatchesBundled: Boolean,
    val runtimeMatchesBundled: Boolean,
    val engineOutdated: Boolean,
    val runningMatchesBundled: Boolean,
    val engineActivationNeeded: Boolean,
    val canAutoStage: Boolean,
    val bundledSource: String,
    val stagedSource: String,
) {
    val engineStaged get() = moduleMatchesBundled
    val runtimeStaged get() = runtimeMatchesBundled
    val engineReady get() = runningMatchesBundled && engineStaged && runtimeStaged

    companion object {
        fun evaluate(
            bundled: EngineManifest,
            moduleInstalled: Properties?,
            runtimeInstalled: Properties?,
            runtimeStatusText: String,
            daemonLive: Boolean,
            enginePending: Boolean,
            onyxSupported: Boolean,
            moduleDirectMatch: Boolean = false,
            runtimeDirectMatch: Boolean = false,
        ): EngineUpdateState {
            fun matches(installed: Properties?, names: Collection<String>): Boolean =
                installed?.getProperty("api") == "1" && installed.getProperty("source") == bundled.source &&
                    names.all { installed.getProperty("sha256.$it") == bundled.hashes.getValue(it) }

            val moduleMatches = !enginePending && (matches(moduleInstalled, EnginePayload.destinations.keys) ||
                (moduleInstalled == null && moduleDirectMatch))
            val runtimeMatches = !enginePending && (matches(runtimeInstalled, listOf("libzygisk.so")) ||
                (runtimeInstalled == null && runtimeDirectMatch))
            // 直接導入は配備済みと判定しても、バックアップを伴うアプリの配備履歴には含めない。
            val previouslyStaged = moduleInstalled != null
            val outdated = !enginePending && previouslyStaged && (!moduleMatches || !runtimeMatches)
            val source = bundled.source.take(7)
            val lines = runtimeStatusText.lineSequence()
            val running = daemonLive && lines.any { it.startsWith("version=") && it.contains(source) } &&
                lines.any { it == "api=1" } && lines.any { it == "strict_namespace=1" }
            return EngineUpdateState(
                previouslyStaged = previouslyStaged,
                moduleMatchesBundled = moduleMatches,
                runtimeMatchesBundled = runtimeMatches,
                engineOutdated = outdated,
                runningMatchesBundled = running,
                engineActivationNeeded = !enginePending && moduleMatches && runtimeMatches && !running,
                canAutoStage = outdated && onyxSupported,
                bundledSource = source,
                stagedSource = moduleInstalled?.getProperty("source")?.take(7) ?: if (moduleMatches) source else "",
            )
        }
    }
}

internal data class EnginePayload(val source: String, val files: Map<String, ByteArray>) {
    companion object {
        const val LOADER_ASSET = "libzygisk.so.bin"
        val destinations = linkedMapOf("libzygisk.so" to "lib64/libzygisk.so", "zygiskd64" to "bin/zygiskd64")

        fun fromApk(apk: File): EnginePayload = ZipFile(apk).use { zip ->
            val manifest = EngineManifest.fromZip(zip)
            val files = destinations.keys.associateWith { name ->
                val asset = if (name == "libzygisk.so") LOADER_ASSET else name
                val entry = requireNotNull(zip.getEntry("assets/engine/arm64-v8a/$asset"))
                require(entry.size in 1..MAX_ENGINE_BYTES)
                val data = zip.getInputStream(entry).use { it.readNBytes(MAX_ENGINE_BYTES + 1) }
                require(data.size.toLong() == entry.size && sha256(data) == manifest.hashes.getValue(name)) { "Engine checksum mismatch" }
                require(data.take(4) == listOf<Byte>(0x7f, 0x45, 0x4c, 0x46)) { "Engine is not an ELF image" }
                data
            }
            EnginePayload(manifest.source, files)
        }
    }
}

/** 次回起動用のファイルだけを置き換え、実行中のプロセスには通知しない。 */
internal class EngineFiles(
    private val module: File,
    private val privateRoot: File,
    private val destinations: Map<String, String> = EnginePayload.destinations,
    private val prepare: (File, File) -> Unit,
) {
    private val backups get() = File(privateRoot, "originals")
    private val installed get() = File(privateRoot, "installed.properties")
    private val journal get() = File(privateRoot, "engine.pending")

    val pending get() = !Files.notExists(journal.toPath(), LinkOption.NOFOLLOW_LINKS)
    val hasRecord get() = pending || !Files.notExists(installed.toPath(), LinkOption.NOFOLLOW_LINKS)

    private fun checkDirectories() {
        for (dir in listOf(privateRoot, backups)) {
            require(Files.notExists(dir.toPath(), LinkOption.NOFOLLOW_LINKS) ||
                Files.isDirectory(dir.toPath(), LinkOption.NOFOLLOW_LINKS)) { "Invalid backup directory" }
        }
    }

    private fun existing(destination: File) {
        require(destination.isFile && !Files.isSymbolicLink(destination.toPath())) { "Expected Onyx file is absent or linked" }
        require(destination.canonicalPath.startsWith(module.canonicalPath + File.separator))
    }

    fun checkStage(payload: EnginePayload, automatic: Boolean, previousLoader: String? = null): Properties? {
        require(!pending) { "Unfinished engine transaction: restore first" }
        checkDirectories()
        require(payload.files.keys == destinations.keys)
        val properties = readEngineProperties(installed)
        destinations.forEach { (name, relative) ->
            val target = File(module, relative)
            existing(target)
            val backup = File(backups, name)
            val hasBackup = !Files.notExists(backup.toPath(), LinkOption.NOFOLLOW_LINKS)
            if (hasBackup || properties != null) {
                require(backup.isFile && !Files.isSymbolicLink(backup.toPath()) && backup.length() in 1..MAX_ENGINE_BYTES) {
                    "Complete backup is required"
                }
            }
            if (automatic || hasBackup) {
                val digest = sha256(readEngineBinary(target))
                // 旧版に実行用の配備記録がない場合は、モジュールに記録されたローダーと照合する。
                val expected = if (properties == null && name == "libzygisk.so") {
                    previousLoader
                } else {
                    properties?.getProperty("sha256.$name")
                }
                require(digest == expected || (!automatic && digest == sha256(readEngineBinary(backup)))) {
                    "Onyx changed outside this app; refusing to overwrite"
                }
            }
        }
        return properties
    }

    fun backup() {
        checkDirectories()
        require(backups.mkdirs() || Files.isDirectory(backups.toPath(), LinkOption.NOFOLLOW_LINKS))
        destinations.forEach { (name, relative) ->
            val backup = File(backups, name)
            if (Files.notExists(backup.toPath(), LinkOption.NOFOLLOW_LINKS)) {
                val target = File(module, relative)
                existing(target)
                val original = readEngineBinary(target)
                require(original.isNotEmpty())
                atomicWrite(backup, original)
            }
        }
    }

    fun replace(payload: EnginePayload, automatic: Boolean, previousLoader: String? = null) {
        // 退避後に別の更新が行われていないことを、書き換える直前に再確認する。
        checkStage(payload, automatic, previousLoader)
        val hashes = payload.files.entries.joinToString("") { "sha256.${it.key}=${sha256(it.value)}\n" }
        // 実行用の記録がない旧版からの移行でも、最初の置換前に中断した状態を識別する。
        val previous = previousLoader?.let { "previous.libzygisk.so=$it\n" }.orEmpty()
        atomicWrite(journal, (hashes + previous).toByteArray())
        destinations.forEach { (name, relative) ->
            val target = File(module, relative)
            atomicWrite(target, payload.files.getValue(name)) { prepare(it, target) }
        }
        atomicWrite(installed, "api=1\nsource=${payload.source}\n$hashes".toByteArray())
    }

    fun commit() = Files.delete(journal.toPath())

    fun checkRestore() {
        checkDirectories()
        require(destinations.keys.all { File(backups, it).isFile }) { "Complete backup is required" }
        val transaction = readEngineProperties(journal)
        val accepted = listOfNotNull(readEngineProperties(installed), transaction)
        destinations.forEach { (name, relative) ->
            val target = File(module, relative)
            existing(target)
            val digest = sha256(readEngineBinary(target))
            val original = readEngineBinary(File(backups, name))
            require(original.isNotEmpty())
            require(digest == sha256(original) || digest == transaction?.getProperty("previous.$name") ||
                accepted.any { it.getProperty("sha256.$name") == digest }) {
                "Onyx changed outside this app; refusing to restore over it"
            }
        }
    }

    fun restore() {
        if (!hasRecord) return
        checkRestore()
        // 手動復元の途中で停止したときも、残りのファイルを再度復元できるようにする。
        if (!pending) atomicWrite(journal, readBoundedBytes(installed, 4096))
        destinations.forEach { (name, relative) ->
            val target = File(module, relative)
            existing(target)
            val original = readEngineBinary(File(backups, name))
            if (!original.contentEquals(readEngineBinary(target))) {
                atomicWrite(target, original) { prepare(it, target) }
            }
        }
        Files.deleteIfExists(installed.toPath())
        Files.deleteIfExists(journal.toPath())
    }
}

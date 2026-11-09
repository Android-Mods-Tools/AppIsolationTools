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

internal fun readBounded(file: File, limit: Int = 131072): String {
    require(file.length() <= limit) { "File exceeds read limit" }
    return file.inputStream().use { input ->
        val bytes = input.readNBytes(limit + 1)
        require(bytes.size <= limit) { "File changed beyond read limit" }
        bytes.toString(Charsets.UTF_8)
    }
}

internal fun atomicWrite(file: File, bytes: ByteArray, prepare: (File) -> Unit = {}) {
    require(!Files.isSymbolicLink(file.toPath())) { "Symlink destination refused" }
    val pending = File(file.parentFile, ".${file.name}.pending-${ProcessHandleCompat.pid()}")
    require(!Files.exists(pending.toPath(), LinkOption.NOFOLLOW_LINKS)) { "Pending write already exists" }
    try {
        FileOutputStream(pending).use { output -> output.write(bytes); output.fd.sync() }
        prepare(pending)
        Files.move(pending.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    } finally { pending.delete() }
}

/** Avoids a host-only ProcessHandle dependency in Android bytecode. */
internal object ProcessHandleCompat {
    fun pid(): String = File("/proc/self").canonicalFile.name.filter { it.isDigit() }.ifEmpty { "self" }
}

internal data class EnginePayload(val source: String, val files: Map<String, ByteArray>) {
    companion object {
        val destinations = linkedMapOf("libzygisk.so" to "lib64/libzygisk.so", "zygiskd64" to "bin/zygiskd64")

        fun fromApk(apk: File): EnginePayload = ZipFile(apk).use { zip ->
            val manifestEntry = requireNotNull(zip.getEntry("assets/engine/engine.properties")) { "Engine payload is absent" }
            require(manifestEntry.size in 1..4096)
            val props = Properties().apply { zip.getInputStream(manifestEntry).use { load(it) } }
            require(props.getProperty("api") == "1" && props.getProperty("abi") == "arm64-v8a")
            val source = requireNotNull(props.getProperty("source"))
            require(Regex("[0-9a-f]{40}").matches(source))
            val files = destinations.keys.associateWith { name ->
                val entry = requireNotNull(zip.getEntry("assets/engine/arm64-v8a/$name"))
                require(entry.size in 1..16777216)
                val data = zip.getInputStream(entry).use { it.readNBytes(16777217) }
                require(data.size.toLong() == entry.size && sha256(data) == props.getProperty("sha256.$name")) { "Engine checksum mismatch" }
                require(data.take(4) == listOf<Byte>(0x7f, 0x45, 0x4c, 0x46)) { "Engine is not an ELF image" }
                data
            }
            EnginePayload(source, files)
        }
    }
}

/** Stages future-start binaries only; never signals a running process. */
internal class EngineFiles(
    private val module: File,
    private val privateRoot: File,
    private val prepare: (File, File) -> Unit,
) {
    private val backups get() = File(privateRoot, "originals")
    private val installed get() = File(privateRoot, "installed.properties")
    private val journal get() = File(privateRoot, "engine.pending")

    private fun existing(destination: File) {
        require(destination.isFile && !Files.isSymbolicLink(destination.toPath())) { "Expected Onyx file is absent or linked" }
        require(destination.canonicalPath.startsWith(module.canonicalPath + File.separator))
    }

    fun stage(payload: EnginePayload) {
        require(!journal.exists()) { "Unfinished engine transaction: restore first" }
        require(payload.files.keys == EnginePayload.destinations.keys)
        val properties = Properties().apply {
            if (installed.exists()) installed.inputStream().use { load(it) }
        }
        EnginePayload.destinations.forEach { (name, relative) ->
            val target = File(module, relative)
            existing(target)
            val backup = File(backups, name)
            if (backup.exists()) {
                val digest = sha256(target.readBytes())
                require(digest == sha256(backup.readBytes()) || digest == properties.getProperty("sha256.$name")) { "Onyx changed outside this app; refusing to overwrite" }
            }
        }
        require(backups.mkdirs() || backups.isDirectory)
        EnginePayload.destinations.forEach { (name, relative) ->
            val backup = File(backups, name)
            if (!backup.exists()) atomicWrite(backup, File(module, relative).readBytes())
        }
        val pendingState = payload.files.entries.joinToString("") { "sha256.${it.key}=${sha256(it.value)}\n" }
        atomicWrite(journal, pendingState.toByteArray())
        try {
            EnginePayload.destinations.forEach { (name, relative) ->
                val target = File(module, relative)
                atomicWrite(target, requireNotNull(payload.files[name])) { prepare(it, target) }
            }
            val state = "api=1\nsource=${payload.source}\n" + payload.files.entries.joinToString("") { "sha256.${it.key}=${sha256(it.value)}\n" }
            atomicWrite(installed, state.toByteArray())
            check(journal.delete())
        } catch (failure: Exception) {
            runCatching { restore() }.exceptionOrNull()?.let(failure::addSuppressed)
            throw failure
        }
    }

    fun restore() {
        require(EnginePayload.destinations.keys.all { File(backups, it).isFile }) { "Complete backup is required" }
        val accepted = listOf(installed, journal).filter { it.isFile }.map { file ->
            Properties().apply { file.inputStream().use { load(it) } }
        }
        EnginePayload.destinations.forEach { (name, relative) ->
            val target = File(module, relative)
            existing(target)
            val digest = sha256(target.readBytes())
            require(digest == sha256(File(backups, name).readBytes()) || accepted.any { it.getProperty("sha256.$name") == digest }) {
                "Onyx changed outside this app; refusing to restore over it"
            }
        }
        EnginePayload.destinations.forEach { (name, relative) ->
            val target = File(module, relative)
            existing(target)
            atomicWrite(target, File(backups, name).readBytes()) { prepare(it, target) }
        }
        installed.delete()
        journal.delete()
    }
}

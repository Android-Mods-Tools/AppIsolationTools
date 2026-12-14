package dev.ryuya.appisolationtools

import java.io.File
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream

internal const val ZN_ID = "app_isolation_zn"
private const val MAX_ZIP = 8 * 1024 * 1024

private fun ZipFile.asset(name: String, limit: Int): ByteArray {
    val entry = requireNotNull(getEntry("assets/engine/zn/$name")) { "内蔵モジュールがありません" }
    require(entry.size in 1..limit)
    return getInputStream(entry).use { it.readNBytes(limit + 1) }.also { require(it.size.toLong() == entry.size) }
}

/** 同一キーが複数ある場合は値を確定しない。 */
internal fun String.field(key: String, separator: Char = '='): String =
    lineSequence().filter { separator in it && it.substringBefore(separator).trim() == key }
        .singleOrNull()?.substringAfter(separator)?.trim().orEmpty()

internal data class ZnManifest(
    val moduleId: String, val version: String, val versionCode: Int, val source: String,
    val sha256So: String, val sha256Zip: String, val sha256Sync: String,
) {
    companion object {
        fun fromApk(apk: File) = ZipFile(apk).use { fromZip(it) }

        fun fromZip(zip: ZipFile) = parse(zip.asset("zn.properties", 4096))

        fun parse(bytes: ByteArray): ZnManifest {
            require(bytes.size in 1..4096)
            val text = bytes.decodeToString(throwOnInvalidSequence = true)
            require(text.field("api") == "1" && text.field("abi") == "arm64-v8a")
            require(text.field("moduleId") == ZN_ID)
            val version = text.field("version")
            val code = requireNotNull(text.field("versionCode").toIntOrNull())
            val source = text.field("source")
            require(version.isNotBlank() && code > 0 && Regex("[0-9a-f]{40}").matches(source))
            fun digest(key: String) = text.field(key).also { require(Regex("[0-9a-f]{64}").matches(it)) }
            return ZnManifest(ZN_ID, version, code, source, digest("sha256.so"), digest("sha256.zip"), digest("sha256.sync"))
        }
    }
}

internal data class ZnPayload(val manifest: ZnManifest, val zipBytes: ByteArray) {
    companion object {
        fun fromApk(apk: File): ZnPayload = ZipFile(apk).use { apkZip ->
            verify(ZnManifest.fromZip(apkZip), apkZip.asset("$ZN_ID.zip", MAX_ZIP))
        }

        fun verify(manifest: ZnManifest, bytes: ByteArray): ZnPayload {
            require(bytes.size in 1..MAX_ZIP)
            require(sha256(bytes) == manifest.sha256Zip) { "モジュールの ZIP が破損しています" }
            ZipInputStream(bytes.inputStream()).use { archive ->
                val expected = mapOf("zygisk/arm64-v8a.so" to manifest.sha256So, "bin/zn-umount-sync" to manifest.sha256Sync)
                val found = mutableSetOf<String>()
                val revision = manifest.source.take(7).toByteArray()
                var remaining = 16 * 1024 * 1024
                var entries = 0
                while (true) {
                    val entry = archive.nextEntry ?: break
                    require(++entries <= 128 && !entry.name.startsWith('/') && ".." !in entry.name.split('/'))
                    val data = archive.readNBytes(remaining + 1)
                    remaining -= data.size
                    require(remaining >= 0)
                    val digest = expected[entry.name] ?: continue
                    require(found.add(entry.name) && sha256(data) == digest) { "内蔵ファイルの重複または破損です" }
                    require(data.size >= 64 && data.take(6) == listOf<Byte>(127, 69, 76, 70, 2, 1) &&
                        data[18] == 183.toByte() && data[19] == 0.toByte()) { "ARM64 用の ELF が必要です" }
                    require((0..data.size - revision.size).any { start ->
                        revision.indices.all { data[start + it] == revision[it] }
                    }) { "内蔵ファイルのソース版が一致しません" }
                }
                require(found == expected.keys) { "内蔵ファイルが不足しています" }
            }
            return ZnPayload(manifest, bytes)
        }
    }
}

internal data class ZygiskNextStatus(
    val version: String, val enforceDenylist: Int, val injectState: Int, val rootStatus: String,
    val znModuleLoaded: Boolean, val memoryType: Int = -1, val linker: Int = -1,
) {
    companion object {
        fun parse(modulePropText: String, znctlStatusText: String): ZygiskNextStatus {
            fun value(key: String) = znctlStatusText.field(key, ':')
            fun option(key: String) = when (value(key)) {
                "0" -> 0
                "1" -> 1
                else -> -1
            }
            return ZygiskNextStatus(
                modulePropText.field("version"),
                value("enforce_denylist").toIntOrNull()?.takeIf { it in 0..2 } ?: -1,
                value("inject_state").toIntOrNull() ?: -1,
                value("root_status"),
                value("modules64").split(',').any { it.trim() == ZN_ID },
                option("memory_type"), option("linker"),
            )
        }
    }
}

internal data class ZnModuleState(
    val bundledVersion: String, val bundledSource: String,
    val installedVersion: String, val pendingVersion: String,
    val companionLive: Boolean, val outdated: Boolean, val denylistConflict: Boolean,
    val ready: Boolean, val canAutoUpdate: Boolean, val enforcedKernelMode: Boolean,
) {
    val installed get() = installedVersion.isNotBlank()
    val pendingUpdate get() = pendingVersion.isNotBlank()
    val rebootRequired get() = pendingUpdate || (installed && bundledVersion.isNotBlank() && !companionLive && !enforcedKernelMode)
    val mode get() = when {
        enforcedKernelMode -> "enforced_kernel"
        denylistConflict -> "conflict"
        ready -> "companion"
        else -> "inactive"
    }

    companion object {
        fun evaluate(
            bundled: ZnManifest?, backend: String, installedPropText: String?, pendingPropText: String?,
            companionStatusText: String, bootId: String, companionPidLive: Boolean, znStatus: ZygiskNextStatus?,
            kernelUmount: KernelUmountState = KernelUmountState(),
        ): ZnModuleState {
            val version = installedPropText.orEmpty().field("version")
            val pending = pendingPropText.orEmpty().field("version")
            val live = bundled != null && companionPidLive && bootId.isNotBlank() && with(companionStatusText) {
                field("api") == "1" && field("boot") == bootId &&
                    field("strict_namespace") == "1" && field("commit") == bundled.source
            }
            val active = backend == "zygisk_next"
            val outdated = bundled != null && version.isNotBlank() && version != bundled.version && pending != bundled.version
            val enforced = active && znStatus?.enforceDenylist == 1
            val kernel = enforced && kernelUmount.active
            val conflict = enforced && !kernelUmount.active
            return ZnModuleState(
                bundled?.version.orEmpty(), bundled?.source.orEmpty().take(7), version, pending, live, outdated, conflict,
                ready = kernel || (active && version.isNotBlank() && live && pending.isBlank() && !outdated && !conflict),
                canAutoUpdate = active && outdated && pending.isBlank(),
                enforcedKernelMode = kernel,
            )
        }
    }
}

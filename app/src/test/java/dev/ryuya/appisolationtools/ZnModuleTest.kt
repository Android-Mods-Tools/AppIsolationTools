package dev.ryuya.appisolationtools

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ZnModuleTest {
    @get:Rule val temp = TemporaryFolder()

    private fun executable(dir: File, name: String) = File(dir, name).apply {
        check(createNewFile() && setExecutable(true))
    }

    @Test fun prefersZnDaemon64EvenWithAnExecutableFallback() {
        val bin = temp.newFolder("bin")
        val daemon = executable(bin, "zygiskd64")
        assertEquals(daemon, RootCli.resolveZnBinary(temp.root))
        executable(bin, "zygiskd")
        assertEquals(daemon, RootCli.resolveZnBinary(temp.root))
    }

    @Test fun selectsZnDaemon64WithRelativeSymlinkAsIn153() {
        val bin = temp.newFolder("bin")
        val daemon = executable(bin, "zygiskd64")
        Files.createSymbolicLink(File(bin, "zygiskd").toPath(), File("./zygiskd64").toPath())
        assertEquals(daemon, RootCli.resolveZnBinary(temp.root))
    }

    @Test fun fallsBackOnlyWhenZnDaemon64IsAbsent() {
        val bin = temp.newFolder("bin")
        val fallback = executable(bin, "zygiskd")
        assertEquals(fallback, RootCli.resolveZnBinary(temp.root))
        val daemon = File(bin, "zygiskd64")
        assertTrue(daemon.createNewFile())
        assertThrows(IllegalArgumentException::class.java) { RootCli.resolveZnBinary(temp.root) }
        Files.delete(daemon.toPath())
        Files.createSymbolicLink(daemon.toPath(), File("missing").toPath())
        assertThrows(IllegalArgumentException::class.java) { RootCli.resolveZnBinary(temp.root) }
    }

    @Test fun rejectsZnSymlinkEvenWhenItPointsInsideBin() {
        val bin = temp.newFolder("bin")
        val other = executable(bin, "other")
        Files.createSymbolicLink(File(bin, "zygiskd").toPath(), other.toPath())
        assertThrows(IllegalArgumentException::class.java) { RootCli.resolveZnBinary(temp.root) }
    }

    @Test fun rejectsEitherZnBinaryLinkedOutsideBin() {
        val bin = temp.newFolder("bin")
        val outside = executable(temp.root, "outside")
        for (name in listOf("zygiskd64", "zygiskd")) {
            val link = Files.createSymbolicLink(File(bin, name).toPath(), outside.toPath())
            assertThrows(IllegalArgumentException::class.java) { RootCli.resolveZnBinary(temp.root) }
            Files.delete(link)
        }
    }

    @Test fun rejectsLinkedZnBinDirectory() {
        val outside = temp.newFolder("outside")
        executable(outside, "zygiskd64")
        val module = temp.newFolder("module")
        Files.createSymbolicLink(File(module, "bin").toPath(), outside.toPath())
        assertThrows(IllegalArgumentException::class.java) { RootCli.resolveZnBinary(module) }
    }

    private val source = "ab12".repeat(10)
    private val so = ByteArray(64).apply {
        byteArrayOf(127, 69, 76, 70, 2, 1).copyInto(this)
        this[18] = 183.toByte()
    } + source.take(7).toByteArray()
    private val sync = so + 2.toByte()
    private val path = "zygisk/arm64-v8a.so"
    private val syncPath = "bin/zn-umount-sync"
    private val zip = archive(path to so, syncPath to sync)
    private val manifest = ZnManifest(ZN_ID, "1.0", 10, source, sha256(so), sha256(zip), sha256(sync))
    private val properties = """
        api=1
        abi=arm64-v8a
        moduleId=$ZN_ID
        version=1.0
        versionCode=10
        source=$source
        sha256.so=${manifest.sha256So}
        sha256.sync=${manifest.sha256Sync}
        sha256.zip=${manifest.sha256Zip}
    """.trimIndent() + "\n"

    private fun archive(vararg files: Pair<String, ByteArray>): ByteArray {
        val stream = ByteArrayOutputStream()
        ZipOutputStream(stream).use { out ->
            for ((name, bytes) in files) {
                out.putNextEntry(ZipEntry(name))
                out.write(bytes)
                out.closeEntry()
            }
        }
        return stream.toByteArray()
    }

    private fun withApk(text: String? = properties, bytes: ByteArray? = zip, test: (File) -> Unit) {
        val file = File.createTempFile("module", ".apk")
        try {
            val files = listOfNotNull(
                text?.let { "assets/engine/zn/zn.properties" to it.toByteArray() },
                bytes?.let { "assets/engine/zn/$ZN_ID.zip" to it },
            )
            file.writeBytes(archive(*files.toTypedArray()))
            test(file)
        } finally { file.delete() }
    }

    @Test fun checksBothArchivesAndAcceptsMaximumMetadataLength() {
        withApk(properties.padEnd(4096)) {
            assertEquals(manifest, ZnManifest.fromApk(it))
            assertArrayEquals(zip, ZnPayload.fromApk(it).zipBytes)
        }
    }

    @Test fun rejectsInvalidAndAmbiguousProperties() {
        val edits = listOf(
            "api=1" to "api=2", "arm64-v8a" to "x86_64", ZN_ID to "other",
            "version=1.0" to "version= ", "versionCode=10" to "versionCode=0",
            "versionCode=10" to "versionCode=2147483648", source to source.uppercase(),
            source to source.dropLast(1), manifest.sha256So to "A".repeat(64),
            manifest.sha256Zip to "0".repeat(63), manifest.sha256Sync to "a".repeat(63),
            "sha256.sync=" to "missing=", manifest.sha256Sync to "G".repeat(64),
        )
        for (text in edits.map { (a, b) -> properties.replace(a, b) } +
            listOf(null, properties.padEnd(4097), properties + "api=1\n", properties + "sha256.sync=${manifest.sha256Sync}\n")) {
            withApk(text) { assertThrows(IllegalArgumentException::class.java) { ZnManifest.fromApk(it) } }
        }
    }

    @Test fun rejectsMissingTamperedOrOversizedPayload() {
        for (bytes in listOf(null, zip + 1.toByte(), ByteArray(8 * 1024 * 1024 + 1))) {
            withApk(bytes = bytes) { assertThrows(IllegalArgumentException::class.java) { ZnPayload.fromApk(it) } }
        }
        for (bytes in listOf(archive(syncPath to sync), archive(path to so), archive(path to so + 0.toByte(), syncPath to sync),
            archive(path to so, syncPath to so), archive("../other" to so, path to so, syncPath to sync))) {
            withApk(properties.replace(manifest.sha256Zip, sha256(bytes)), bytes) {
                assertThrows(IllegalArgumentException::class.java) { ZnPayload.fromApk(it) }
            }
        }
    }

    @Test fun checksBothElfHeadersAndRevisionsEvenWhenAllChecksumsMatch() {
        assertArrayEquals(zip, ZnPayload.verify(ZnManifest.parse(properties.toByteArray()), zip).zipBytes)
        for (name in listOf(path, syncPath)) {
            for (index in listOf(0, 4, 5, 18, 19, 64)) {
                val library = so.clone()
                val helper = sync.clone()
                val bad = if (name == path) library else helper
                bad[index] = (bad[index] + 1).toByte()
                val bytes = archive(path to library, syncPath to helper)
                val metadata = manifest.copy(sha256Zip = sha256(bytes), sha256So = sha256(library), sha256Sync = sha256(helper))
                assertThrows(IllegalArgumentException::class.java) { ZnPayload.verify(metadata, bytes) }
            }
        }
    }

    @Test fun readsOnlyExactUnambiguousBinaryOptions() {
        for (value in listOf("0", "1", "2", "-1", "01", "?", "")) {
            val result = ZygiskNextStatus.parse("", "memory_type: $value\nlinker: $value")
            val expected = if (value in listOf("0", "1")) value.toInt() else -1
            assertEquals(expected, result.memoryType)
            assertEquals(expected, result.linker)
        }
        val mixed = ZygiskNextStatus.parse("", "memory_type: 0\nlinker: 1")
        assertEquals(0, mixed.memoryType)
        assertEquals(1, mixed.linker)
        val ambiguous = ZygiskNextStatus.parse("", "memory_type: 0\nmemory_type: 1\nalt_linker: 1")
        assertEquals(-1, ambiguous.memoryType)
        assertEquals(-1, ambiguous.linker)
    }

    @Test fun parsesExactFieldsAndCommaSeparatedModuleNames() {
        val info = "inject_state: 3\nroot_status: rooted\nmodules64: x, $ZN_ID , y\n"
        for (mode in 0..2) {
            assertEquals(ZygiskNextStatus("v1", mode, 3, "rooted", true),
                ZygiskNextStatus.parse("id=abc\nversion=v1", info + "enforce_denylist: $mode"))
        }
        val unknown = ZygiskNextStatus.parse("", "modules64: ${ZN_ID}_fake\nenforce_denylist: 7\ninject_state: x")
        assertEquals(ZygiskNextStatus("", -1, -1, "", false), unknown)
        assertEquals(-1, ZygiskNextStatus.parse("", "").enforceDenylist)
    }

    private val status = "api=1\nboot=boot-id\nstrict_namespace=1\ncommit=$source"
    private fun state(
        installed: String? = "1.0", pending: String? = null, backend: String = "zygisk_next",
        text: String = status, live: Boolean = true, mode: Int = 2,
        kernel: KernelUmountState = KernelUmountState(),
    ) = ZnModuleState.evaluate(manifest, backend, installed?.let { "version=$it" }, pending?.let { "version=$it" },
        text, "boot-id", live, ZygiskNextStatus("v1", mode, 1, "", true), kernel)

    @Test fun reportsOnlyTheCurrentBackendAndBoot() {
        val kernel = KernelUmountState(supported = true, featureEnabled = true, optInEnabled = true, syncedThisBoot = true)
        val enforced = state(installed = null, live = false, mode = 1, kernel = kernel)
        assertTrue(enforced.ready)
        assertFalse(enforced.denylistConflict)
        assertEquals("enforced_kernel", enforced.mode)
        assertEquals("companion", state().mode)
        assertEquals("inactive", state(live = false).mode)
        assertEquals("inactive", state(backend = "onyx", mode = 1, kernel = kernel).mode)
        for (invalid in listOf(kernel.copy(syncedThisBoot = false), kernel.copy(optInEnabled = false),
            kernel.copy(featureEnabled = false), kernel.copy(failedCount = 1))) {
            val result = state(mode = 1, kernel = invalid)
            assertEquals("conflict", result.mode)
            assertFalse(result.ready)
            assertTrue(result.denylistConflict)
        }
    }

    @Test fun invalidBundleDoesNotTriggerUpdateOrReboot() {
        val result = ZnModuleState.evaluate(null, "zygisk_next", "version=old", null, status, "boot-id", true, null)
        assertTrue(result.installed)
        assertFalse(result.ready)
        assertFalse(result.canAutoUpdate)
        assertFalse(result.rebootRequired)
    }

    @Test fun requiresLivePidCurrentBootAndExactCommit() {
        assertTrue(state().ready)
        assertEquals(source.take(7), state().bundledSource)
        for (line in status.lines()) {
            val stale = state(text = status.replace(line, line + "x"))
            assertFalse(stale.companionLive)
            assertFalse(stale.ready)
            assertTrue(stale.rebootRequired)
        }
        assertFalse(state(live = false).ready)
        assertFalse(state(text = status + "\napi=1").ready)
        assertTrue(state(mode = 1).denylistConflict)
        assertFalse(state(mode = 1).ready)
        assertTrue(state(mode = 0).ready)
    }

    @Test fun autoUpdateOnlyForExistingOutdatedModuleWithoutQueuedChange() {
        assertTrue(state("old").canAutoUpdate)
        assertFalse(state("old").ready)
        assertFalse(state(null).installed)
        assertFalse(state(null).rebootRequired)
        assertFalse(state(null).canAutoUpdate)
        for (pending in listOf("old", "1.0")) {
            val next = state("old", pending)
            assertEquals(pending != "1.0", next.outdated)
            assertTrue(next.rebootRequired)
            assertFalse(next.canAutoUpdate)
            assertFalse(next.ready)
        }
        for (backend in listOf("onyx", "none")) {
            assertFalse(state(backend = backend).ready)
            assertFalse(state("old", backend = backend).canAutoUpdate)
            assertFalse(state(backend = backend, mode = 1).denylistConflict)
        }
    }

    @Test fun sessionAttemptsOnlyOneUpdatePerActiveBackendAndNeverClaimsARestart() {
        val session = SessionUpdates()
        assertNull(session.claim("none", true, true))
        assertNull(session.claim("onyx", false, true))
        assertNull(session.claim("zygisk_next", true, false))
        assertEquals("install-zn-module", session.claim("zygisk_next", true, true))
        assertNull(session.claim("zygisk_next", true, true))
        assertEquals("stage-engine", session.claim("onyx", true, true))
        assertNull(session.claim("onyx", true, true))
        assertNull(session.claim("zygisk_next", true, true))
        assertEquals("install-zn-module", SessionUpdates().claim("zygisk_next", false, true))
    }

    @Test fun checksBackendPriorityModuleMarkersAndSafeVersions() {
        assertEquals("onyx", RootCli.backend(true, true))
        assertEquals("onyx", RootCli.backend(true, false))
        assertEquals("zygisk_next", RootCli.backend(false, true))
        assertEquals("none", RootCli.backend(false, false))
        val dir = Files.createTempDirectory("modules").toFile().canonicalFile
        try {
            val prop = File(dir, "module.prop")
            for (value in listOf("v1.09", "v1.09-isolation.1", "v1.09-patch_3")) {
                prop.writeText("version=$value")
                assertTrue(RootCli.onyxSupported(prop))
            }
            for (value in listOf("v1.090", "v1.09-", "v1.09-;id", "v1.09-/etc", "v1.09\nversion=v1.09")) {
                prop.writeText("version=$value")
                assertFalse(RootCli.onyxSupported(prop))
            }
            assertTrue(RootCli.isModuleActive(dir))
            for (marker in listOf("disable", "remove")) {
                val file = File(dir, marker)
                file.createNewFile()
                assertFalse(RootCli.isModuleActive(dir))
                file.delete()
            }
            val update = File(dir, ZN_ID)
            Files.createSymbolicLink(update.toPath(), dir.toPath())
            assertFalse(RootCli.isModuleActive(update))
            assertThrows(IllegalArgumentException::class.java) { RootCli.removePendingModule(update) }
            update.delete()
            update.mkdir()
            Files.createSymbolicLink(File(update, "link").toPath(), prop.toPath())
            RootCli.removePendingModule(update)
            assertFalse(update.exists())
            assertTrue(prop.isFile)
        } finally { dir.deleteRecursively() }
    }
}

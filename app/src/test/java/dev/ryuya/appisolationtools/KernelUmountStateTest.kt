package dev.ryuya.appisolationtools

import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class KernelUmountStateTest {
    @get:Rule val temp = TemporaryFolder()

    private val record = """
        api=1
        boot=abc
        version=1.1.0
        commit=abcdef0
        total_targets=3
        added_count=1
        already_count=2
        failed_count=0
        added=/sample
    """.trimIndent()

    @Test fun resolvesKsuExecutableAndInternalLinkInCandidateOrder() {
        val allowed = temp.newFolder("adb")
        val binary = File(allowed, "ksud").apply { check(createNewFile() && setExecutable(true)) }
        val bin = temp.newFolder("adb", "ksu", "bin")
        val link = File(bin, "ksud")
        Files.createSymbolicLink(link.toPath(), File("../../ksud").toPath())
        assertEquals(binary.canonicalFile, RootCli.resolveKsuBinary(listOf(binary), allowed))
        assertEquals(binary.canonicalFile, RootCli.resolveKsuBinary(listOf(link), allowed))

        val other = File(bin, "other").apply { check(createNewFile() && setExecutable(true)) }
        val broken = File(allowed, "broken")
        Files.createSymbolicLink(broken.toPath(), File(allowed, "missing").toPath())
        assertEquals(binary.canonicalFile, RootCli.resolveKsuBinary(listOf(broken, link, other), allowed))
    }

    @Test fun rejectsKsuPathsOutsideAllowedDirectoryAndInvalidCandidates() {
        val allowed = temp.newFolder("adb")
        val outside = temp.newFolder("adb-other")
        val external = File(outside, "ksud").apply { check(createNewFile() && setExecutable(true)) }
        val link = File(allowed, "ksud")
        Files.createSymbolicLink(link.toPath(), external.toPath())
        val broken = File(allowed, "broken")
        Files.createSymbolicLink(broken.toPath(), File(allowed, "missing").toPath())
        val nonExecutable = File(allowed, "disabled").apply { check(createNewFile() && setExecutable(false, false)) }
        for (candidate in listOf(external, File(allowed, "../adb-other/ksud"), link, broken, allowed, nonExecutable)) {
            assertNull(candidate.path, RootCli.resolveKsuBinary(listOf(candidate), allowed))
        }
        assertNull(RootCli.resolveKsuBinary(listOf(external), external))
        assertNull(RootCli.resolveKsuBinary(listOf(external), File(allowed, "missing")))
    }

    @Test fun readsFeatureAndRejectsConflictingOrUnknownOutput() {
        for (text in listOf("Value: 1", "Status: enabled", "Value: 1\nStatus: enabled")) {
            assertTrue(parseKsuFeatureEnabled(text))
        }
        for (text in listOf("Value: 0", "Status: disabled")) assertEquals(false, parseKsuFeature(text))
        for (text in listOf("OtherValue: 1", "Value: 11", "Status: enabled\nValue: 0", "Value: 1\nValue: 1", "")) {
            assertNull(parseKsuFeature(text))
            assertFalse(parseKsuFeatureEnabled(text))
        }
    }

    @Test fun checksCountsAndBootBeforeReportingSync() {
        val sync = parseKernelUmountStatus(record, "abc")
        assertTrue(sync.syncedThisBoot)
        assertEquals(3, sync.totalTargets)
        assertEquals(1, sync.addedCount)
        assertEquals(2, sync.alreadyCount)
        assertEquals(0, sync.failedCount)
        assertFalse(sync.active)
        val partial = parseKernelUmountStatus(record.replace("targets=3", "targets=4").replace("failed_count=0", "failed_count=1"), "abc")
        assertTrue(partial.syncedThisBoot)
        assertEquals(1, partial.failedCount)
        assertFalse(partial.copy(supported = true, featureEnabled = true, optInEnabled = true).active)
    }

    @Test fun ignoresStaleTruncatedAndAmbiguousRecords() {
        assertEquals(KernelUmountState(), parseKernelUmountStatus(record, "def"))
        assertEquals(KernelUmountState(), parseKernelUmountStatus(record.replace("boot=abc", "boot="), ""))
        for (invalid in listOf(record.replace("api=1", "api=2"), record + "\nboot=abc",
            record.replace("targets=3", "targets=4"), record.replace("count=2", "count=-2"),
            record.replace("count=1", "count=2147483648"), record.substringBefore("failed_count"), "")) {
            assertEquals(KernelUmountState(), parseKernelUmountStatus(invalid, "abc"))
        }
    }
}

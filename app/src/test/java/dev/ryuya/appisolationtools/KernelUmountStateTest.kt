package dev.ryuya.appisolationtools

import org.junit.Assert.*
import org.junit.Test

class KernelUmountStateTest {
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

package dev.ryuya.appisolationtools

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RootClientErrorTest {
    @Test fun recognizesMissingOrDeniedRootShell() {
        for (exitCode in listOf(13, 126, 127, 1)) {
            for (output in listOf("", "Permission denied", "su: not found", "inaccessible or not found")) {
                assertTrue("exit=$exitCode, output=$output", isRootUnavailableFailure(exitCode, false, output))
            }
        }
        for (output in listOf("No such file or directory", "Operation not permitted", "not allowed", "denied")) {
            assertTrue(output, isRootUnavailableFailure(2, false, output))
        }
    }

    @Test fun preservesTimeoutsAndSuccessfulExits() {
        assertFalse(isRootUnavailableFailure(127, true, "su: not found"))
        assertFalse(isRootUnavailableFailure(0, false, "Permission denied"))
        assertFalse(isRootUnavailableFailure(null, false, "Permission denied"))
    }

    @Test fun preservesBusinessErrorsFromRootCli() {
        val businessError = """{"ok":false,"error":"LKM 型 SUSFS のパス保護制御が利用できません"}"""
        assertFalse(isRootUnavailableFailure(1, false, businessError))
        assertFalse(isRootUnavailableFailure(1, false,
            """{"ok":false,"error":"Unfinished engine transaction: restore first"}"""))
        assertFalse(isRootUnavailableFailure(1, false,
            """{"ok":false,"error":"Operation denied by engine"}"""))
        assertTrue(isRootUnavailableFailure(1, false,
            """{"ok":false,"error":"Root is required"}"""))
    }
}

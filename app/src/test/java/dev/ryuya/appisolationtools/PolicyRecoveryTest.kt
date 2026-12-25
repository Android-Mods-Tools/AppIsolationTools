package dev.ryuya.appisolationtools

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

class PolicyRecoveryTest {
    private val target = IsolationRule(10001, "dev.target")
    private val neighbor = IsolationRule(10002, "dev.target.other")
    private val otherUser = IsolationRule(1010001, "dev.foreign")

    private fun withPolicy(test: (File) -> Unit) {
        val directory = Files.createTempDirectory("policy-test").toFile()
        try {
            test(directory.resolve("policy.v1"))
        } finally {
            directory.deleteRecursively()
        }
    }

    private fun status(file: File, uid: Int? = target.uid): IsolationState {
        val data = RootCli.policySnapshot(file, target.packageName, uid).put("backend", "onyx")
        return IsolationState(target = target.packageName, data = data)
    }

    @Test fun damagedPolicyDoesNotMaskPendingEngineOrAllowOrdinaryEdits() = withPolicy { file ->
        for (bad in listOf("invalid", "x".repeat(8193), "${IsolationPolicy.HEADER}\ninvalid\n")) {
            file.writeText(bad)
            val state = status(file)
            val data = requireNotNull(state.data).put("enginePending", true)
            assertTrue(state.policyCorrupt)
            assertFalse(data.has("isolatedPackages"))
            assertFalse(data.has("enabled"))
            assertTrue(state.canPerform("restore-policy"))
            assertTrue(state.canPerform("restore-engine"))
            for (operation in listOf("enable", "disable", "stage-engine", "activate-engine")) {
                assertFalse(state.canPerform(operation))
            }
            assertThrows(IllegalArgumentException::class.java) {
                RootCli.updatePolicy(false, file, target.packageName, target.uid, {}) { fail() }
            }
            assertEquals(bad, file.readText())
            RootCli.restorePolicy(file) {}
            assertEquals("${IsolationPolicy.HEADER}\n", file.readText())
            assertFalse(status(file).policyCorrupt)
        }
    }

    @Test fun recoveryPreservesValidRulesAndOriginalAndRechecksBeforeSaving() = withPolicy { file ->
        val rules = listOf(target, neighbor, otherUser)
        val broken = IsolationPolicy.encode(rules) + "malformed\n10001 dev.target\n10004 dev.a\n10004 dev.b\n"
        file.writeText(broken)
        RootCli.restorePolicy(file) {}
        assertEquals(rules, RootCli.readPolicy(file))
        val original = requireNotNull(file.parentFile).listFiles()!!.single { it != file }
        assertEquals(broken, original.readText())
        RootCli.restorePolicy(file) { fail("正常なポリシーを上書きしました") }
        assertFalse(status(file).canPerform("restore-policy"))
        assertEquals(2, requireNotNull(file.parentFile).listFiles()!!.size)
    }

    @Test fun recoveryRetainsCanonicalRowsAcrossLineEndingDamage() {
        val text = "${IsolationPolicy.HEADER}\r\n10001 dev.target\r\n010002 dev.invalid\r\n1010001 dev.foreign"
        assertEquals(listOf(target, otherUser), IsolationPolicy.recover(text))
        assertTrue(IsolationPolicy.recover("app-isolation-v2\n10001 dev.target\n").isEmpty())
    }

    @Test fun recoveryDoesNotTruncateOnWriteFailureOrOversizedInput() = withPolicy { file ->
        val broken = IsolationPolicy.encode(listOf(target)) + "x".repeat(9000) + "\n1010001 dev.foreign\n"
        file.writeText(broken)
        assertThrows(IllegalStateException::class.java) { RootCli.restorePolicy(file) { error("保存失敗") } }
        assertEquals(broken, file.readText())
        RootCli.restorePolicy(file) {}
        assertEquals(listOf(target, otherUser), RootCli.readPolicy(file))
    }

    @Test fun uninstalledAppCanOnlyRemoveItsOwnRegistrationWithoutStopping() = withPolicy { file ->
        file.writeText(IsolationPolicy.encode(listOf(target, neighbor, otherUser)))
        val state = status(file, null)
        assertTrue(state.registered)
        assertFalse(state.canPerform("enable"))
        assertTrue(state.canPerform("disable"))
        assertEquals(listOf(target.packageName, neighbor.packageName), state.packages)
        RootCli.updatePolicy(false, file, target.packageName, null, {}) { fail("未インストールのアプリを終了しました") }
        assertEquals(listOf(neighbor, otherUser), RootCli.readPolicy(file))
        assertFalse(status(file, null).canPerform("disable"))
        assertThrows(IllegalArgumentException::class.java) {
            RootCli.updatePolicy(true, file, target.packageName, null, {}) { fail() }
        }
    }

    @Test fun installedAppIsStoppedAndFailedStopRollsBackOnlyTheEdit() = withPolicy { file ->
        val rules = listOf(neighbor, otherUser)
        file.writeText(IsolationPolicy.encode(rules))
        assertThrows(IllegalStateException::class.java) {
            RootCli.updatePolicy(true, file, target.packageName, target.uid, {}) {
                assertEquals(rules + target, RootCli.readPolicy(file))
                error("終了失敗")
            }
        }
        assertEquals(rules, RootCli.readPolicy(file))
        var stopped = false
        RootCli.updatePolicy(true, file, target.packageName, target.uid, {}) { stopped = true }
        assertTrue(stopped)
        assertEquals(rules + target, RootCli.readPolicy(file))
        assertEquals(listOf(neighbor.packageName, target.packageName), status(file).packages)
    }

    @Test fun anotherUsersSamePackageIsNeverShownOverwrittenOrStopped() = withPolicy { file ->
        val rules = listOf(otherUser.copy(packageName = target.packageName), neighbor)
        file.writeText(IsolationPolicy.encode(rules))
        val state = status(file)
        assertEquals(listOf(neighbor.packageName), state.packages)
        assertFalse(state.registered)
        assertFalse(state.canPerform("disable"))
        assertFalse(state.canPerform("enable"))
        RootCli.updatePolicy(false, file, target.packageName, target.uid, { fail() }) { fail() }
        assertThrows(IllegalArgumentException::class.java) {
            RootCli.updatePolicy(true, file, target.packageName, target.uid, {}) { fail() }
        }
        assertEquals(rules, RootCli.readPolicy(file))
    }

    @Test fun ownerCountIsSeparateFromEngineFileCapacity() = withPolicy { file ->
        val owners = List(32) { IsolationRule(11000 + it, "dev.example$it") }
        val mixed = owners.dropLast(1) + otherUser
        file.writeText(IsolationPolicy.encode(mixed))
        assertEquals(31, status(file).packages.size)
        assertEquals("engineLimit", IsolationPolicy.registrationBlock(mixed, target.packageName, target.uid))
        assertEquals("ownerLimit", IsolationPolicy.registrationBlock(owners, target.packageName, target.uid))
        assertEquals("", IsolationPolicy.registrationBlock(mixed.drop(1), target.packageName, target.uid))
        assertEquals(mixed.drop(1), IsolationPolicy.updateOwner(mixed, owners.first().packageName, null, false))
    }

    @Test fun resumeDoesNotCompeteWithConfirmationAndFailureRevokesActions() {
        val ready = IsolationState(data = JSONObject().put("package", IsolationPolicy.TARGET).put("installed", true))
        assertTrue(ready.shouldRefresh(false))
        assertFalse(ready.shouldRefresh(true))
        assertTrue(ready.canPerform("enable"))
        assertFalse(ready.copy(loading = true).canPerform("enable"))
        for (error in listOf(RootUnavailableException(), IllegalStateException("取得失敗"))) {
            val failed = failedState(ready.target, error)
            assertNull(failed.data)
            assertTrue(failed.canPerform("status"))
            for (operation in listOf("enable", "disable", "restore-policy", "restore-engine", "reboot-device",
                "stage-engine", "install-zn-module", "activate-engine", "susfs-sync")) {
                assertFalse(failed.canPerform(operation))
            }
        }
    }

    @Test fun unavailableOverlayCountIsDistinctFromZero() {
        assertNull(JSONObject().overlayCount())
        assertNull(JSONObject().put("systemOverlays", JSONObject.NULL).overlayCount())
        assertNull(JSONObject().put("systemOverlays", "null").overlayCount())
        assertEquals(0, JSONObject().put("systemOverlays", 0).overlayCount())
        assertEquals(7, JSONObject().put("systemOverlays", 7).overlayCount())
    }
}

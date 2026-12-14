package dev.ryuya.appisolationtools

import java.io.File
import java.io.IOException
import java.nio.file.Files
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SusfsStateTest {
    @get:Rule val temp = TemporaryFolder()

    private val features = """
        SUSFS_LKM_MODULES
        CONFIG_KSU_SUSFS_SUS_PATH
        CONFIG_KSU_SUSFS_SUS_MOUNT
        CONFIG_KSU_SUSFS_SUS_KSTAT
        CONFIG_KSU_SUSFS_SUS_MAP
        CONFIG_KSU_SUSFS_HIDE_KSU_SUSFS_SYMBOLS
    """.trimIndent()
    private val firstPath = "/data/adb/app-isolation-tools"
    private val secondPath = "/data/adb/onyxzygisk"
    private val procText = """
        hide_from_apps=1  enoent: getattr=96 perm=0 nameop=0 meta=0
        path=/sys/module/susfs_guard_lkm  dev=21 ino=151261 name=susfs_guard_lkm  [ours: clear/del refuse it]
        path=$firstPath  dev=266338364 ino=1454740 name=app-isolation-tools
    """.trimIndent()
    private val live = SusfsState.evaluate("Supported\n", features, "live\n")

    @Test fun requiresAnExactSupportResponse() {
        assertTrue(parseSusfsSupported("Supported\n"))
        assertTrue(parseSusfsSupported(" \tSupported\r\n"))
        for (invalid in listOf("", "Unsupported", "Not Supported", "Supported!", "Supported\nError")) {
            assertFalse(invalid, parseSusfsSupported(invalid))
        }
    }

    @Test fun filtersAndDeduplicatesFeatureLinesInOrder() {
        val extra = "\n\nSUSFS_LKM_MODULES\ninvalid\nA B\nA-B\n NAME_2 \r\nA=B\nNAME_2"
        assertEquals(features.lines() + "NAME_2", parseSusfsFeatures(features + extra))
        assertEquals(emptyList<String>(), parseSusfsFeatures(" \t\n"))
    }

    @Test fun summarizesOnlyRecognizedFeatureNames() {
        assertEquals(listOf("SUS_PATH", "SUS_MOUNT", "SUS_MAP", "HIDE_KSU_SUSFS_SYMBOLS"),
            susfsFeatureSummary(live.features))
        assertEquals(listOf("SUS_MAP"), susfsFeatureSummary(listOf(
            "SUS_PATH", "CONFIG_KSU_SUSFS_SUS_PATH_EXTRA", "CONFIG_KSU_SUSFS_SUS_MAP",
        )))
    }

    @Test fun readsOnlyAbsolutePathFieldsAtTheStartOfLines() {
        val extra = "\n  path=$secondPath\tdev=1\npath=$firstPath\npath=\npath=relative\npath= /bad\nx path=/other"
        assertEquals(setOf("/sys/module/susfs_guard_lkm", firstPath, secondPath),
            parseSusfsProtectedPaths(procText + extra))
        assertTrue(parseSusfsProtectedPaths("").isEmpty())
    }

    @Test fun detectsOnlyTheSupportedLiveModule() {
        assertTrue(live.lkmSupported)
        assertTrue(live.lkmLoaded)
        assertTrue(live.detected)
        assertEquals(features.lines(), live.features)
        assertFalse(SusfsState.evaluate("Unsupported", features, "live").detected)
        assertTrue(SusfsState.evaluate("Supported", "SUSFS_LKM_MODULES", "live").detected)
    }

    @Test fun excludesKernelPatchesAndSimilarFeatureNamesEvenWithLiveState() {
        val patched = features.substringAfter('\n')
        for (output in listOf(patched, "$patched\nSUSFS_LKM_MODULES_EXTRA", "")) {
            val state = SusfsState.evaluate("Supported", output, "live")
                .withDetails("v2.3.0", "GKI", procText, listOf(firstPath), true, true)
            assertFalse(state.lkmSupported)
            assertFalse(state.detected)
            assertEquals("", state.version)
            assertEquals("", state.variant)
            assertTrue(state.features.isEmpty())
            assertNull(state.protectedPathsCount)
            assertNull(state.avcSpoofEnabled)
        }
    }

    @Test fun requiresExactLiveState() {
        for (initState in listOf("", "coming", "going", "LIVE", "live\ncoming", "not live")) {
            val state = SusfsState.evaluate("Supported", features, initState)
            assertTrue(state.lkmSupported)
            assertFalse(state.lkmLoaded)
            assertFalse(state.detected)
        }
    }

    @Test fun limitsDisplayValuesAndRemovesControlCharacters() {
        val state = live.withDetails(" \u0000v2.\t3.0\r\nsecond line", "G\u202EK\u2028I\n", null, emptyList())
        assertEquals("v2.3.0", state.version)
        assertEquals("GKI", state.variant)
        val long = "X".repeat(100)
        val bounded = live.withDetails(long, long, null, emptyList())
        assertEquals(long.take(64), bounded.version)
        assertEquals(long.take(64), bounded.variant)
    }

    @Test fun countsOnlyDistinctExistingPathsWithExactMatches() {
        val existing = listOf(firstPath, secondPath, firstPath, "/data/adb/modules/other")
        val entries = "$procText\npath=${secondPath}_old\npath=$secondPath/sub\npath=/data/adb/modules/other"
        val partial = live.withDetails("v2.3.0", "GKI", entries, existing)
        assertEquals(2, partial.existingPathsCount)
        assertEquals(1, partial.protectedPathsCount)
        val complete = live.withDetails("", "", "$entries\npath=$secondPath\npath=$secondPath", existing)
        assertEquals(2, complete.protectedPathsCount)
        val absent = live.withDetails("", "", entries, emptyList())
        assertEquals(0, absent.existingPathsCount)
        assertEquals(0, absent.protectedPathsCount)
    }

    @Test fun distinguishesUnreadableRulesFromNoRegistrations() {
        val unknown = live.withDetails("", "", null, listOf(firstPath))
        val empty = live.withDetails("", "", "", listOf(firstPath))
        assertTrue(unknown.detected)
        assertNull(unknown.protectedPathsCount)
        assertEquals(-1, JSONObject().putSusfsState(unknown).getInt("susfsProtectedPathsCount"))
        assertEquals(0, JSONObject().putSusfsState(empty).getInt("susfsProtectedPathsCount"))
        assertFalse(unknown.pathControlAvailable)
        assertFalse(unknown.canToggleProtect)
    }

    @Test fun serializesCountsAndFeatureStatesWithoutPassingRawPaths() {
        val state = live.withDetails("v2.3.0\n", "GKI\n", procText, listOf(firstPath, secondPath), true, false)
        val json = JSONObject().put("backend", "onyx").putSusfsState(state)
        assertEquals("onyx", json.getString("backend"))
        assertTrue(json.getBoolean("susfsDetected"))
        assertTrue(json.getBoolean("susfsLkmSupported"))
        assertTrue(json.getBoolean("susfsLkmLoaded"))
        assertEquals("v2.3.0", json.getString("susfsVersion"))
        assertEquals("GKI", json.getString("susfsVariant"))
        val names = json.getJSONArray("susfsFeatures")
        assertEquals(features.lines(), (0 until names.length()).map { names.getString(it) })
        assertEquals(2, json.getInt("susfsExistingPathsCount"))
        assertEquals(1, json.getInt("susfsProtectedPathsCount"))
        assertEquals(1, json.getInt("ksuSelinuxHide"))
        assertEquals(0, json.getInt("ksuAvcSpoof"))
        assertFalse(json.getBoolean("susfsPathControl"))
        assertFalse(json.getBoolean("susfsProtectEnabled"))
        assertFalse(json.getBoolean("susfsNeedsSync"))
        assertFalse(json.getBoolean("susfsFullyProtected"))
        assertFalse(json.toString().contains("/data/"))
        assertFalse(json.toString().contains("/sys/"))
        val absent = JSONObject().putSusfsState(SusfsState())
        assertFalse(absent.getBoolean("susfsDetected"))
        assertEquals(-1, absent.getInt("ksuSelinuxHide"))
        assertEquals(-1, absent.getInt("ksuAvcSpoof"))
    }

    private val calls = mutableListOf<List<String>>()
    private val responses = mutableMapOf(
        "susfs support" to "Supported\n",
        "susfs features" to features,
        "susfs version" to "v2.3.0\n",
        "susfs variant" to "GKI\n",
        "feature get selinux_hide" to "Value: 0\nStatus: disabled",
        "feature get avc_spoof" to "Status: enabled",
    )

    /** 実機のディレクトリやコマンドにアクセスせずに問い合わせを記録する。 */
    private fun probe(
        binary: File? = File("ksud"),
        initState: File = temp.newFile().apply { writeText("live\n") },
        pathNode: File = temp.newFile().apply { writeText(procText) },
    ): SusfsState {
        calls.clear()
        return RootCli.susfsState(binary, initState, pathNode, { it == firstPath || it == secondPath },
            optInFile = File(temp.root, "absent-opt-in"), pathWritable = { true }) { args ->
            calls.add(args)
            responses[args.drop(1).joinToString(" ")] ?: throw IOException("問い合わせに失敗しました")
        }
    }

    @Test fun skipsCommandsWithoutKsuOrReadableModuleState() {
        assertEquals(SusfsState(), probe(binary = null))
        assertTrue(calls.isEmpty())
        val valid = temp.newFile().apply { writeText("live\n") }
        val link = File(temp.root, "init-link")
        Files.createSymbolicLink(link.toPath(), valid.toPath())
        for (invalid in listOf(link, temp.newFolder(), File(temp.root, "missing"),
            temp.newFile().apply { writeText("live".padEnd(65)) })) {
            assertEquals(SusfsState(), probe(initState = invalid))
            assertTrue(calls.isEmpty())
        }
        assertTrue(probe(initState = temp.newFile().apply { writeText("live".padEnd(64)) }).detected)
    }

    @Test fun stopsAfterUnsupportedOrFailedSupportQuery() {
        for (output in listOf("Unsupported", "", "Supported\nerror", null)) {
            if (output == null) responses.remove("susfs support") else responses["susfs support"] = output
            assertEquals(SusfsState(), probe())
            assertEquals(listOf(listOf("ksud", "susfs", "support")), calls)
        }
    }

    @Test fun skipsDetailsWithoutAnUnambiguousLkmFeature() {
        for (output in listOf("CONFIG_KSU_SUSFS_SUS_PATH", features + "\n" + "X".repeat(16384), null)) {
            if (output == null) responses.remove("susfs features") else responses["susfs features"] = output
            assertFalse(probe().detected)
            assertEquals(listOf(listOf("ksud", "susfs", "support"), listOf("ksud", "susfs", "features")), calls)
        }
    }

    @Test fun readsOnlyFixedQueriesAndLeavesTheRegistrationFileUnchanged() {
        val node = temp.newFile().apply { writeText(procText) }
        val state = probe(pathNode = node)
        assertEquals(live.withDetails("v2.3.0", "GKI", procText, listOf(firstPath, secondPath), false, true,
            procPathWritable = true), state)
        assertEquals(listOf(
            listOf("ksud", "susfs", "support"),
            listOf("ksud", "susfs", "features"),
            listOf("ksud", "susfs", "version"),
            listOf("ksud", "susfs", "variant"),
            listOf("ksud", "feature", "get", "selinux_hide"),
            listOf("ksud", "feature", "get", "avc_spoof"),
        ), calls)
        assertEquals(procText, node.readText())
    }

    @Test fun reportsUnknownForOptionalQueriesThatFailOrDisagree() {
        responses.remove("susfs version")
        responses.remove("feature get avc_spoof")
        responses["feature get selinux_hide"] = "Value: 1\nStatus: disabled"
        val state = probe()
        assertTrue(state.detected)
        assertEquals("", state.version)
        assertEquals("GKI", state.variant)
        assertNull(state.avcSpoofEnabled)
        assertNull(state.selinuxHideEnabled)
    }

    @Test fun rejectsSymlinksAndOversizedRuleListsWithoutLosingModuleStatus() {
        val node = temp.newFile().apply { writeText(procText.padEnd(131072)) }
        assertEquals(1, probe(pathNode = node).protectedPathsCount)
        val link = File(temp.root, "rules-link")
        Files.createSymbolicLink(link.toPath(), node.toPath())
        assertNull(probe(pathNode = link).protectedPathsCount)
        node.appendText("x")
        val oversized = probe(pathNode = node)
        assertTrue(oversized.detected)
        assertNull(oversized.protectedPathsCount)
    }

    @Test fun acceptsOnlyIndividualCommandsForOwnedPaths() {
        for (path in OWN_SUSFS_PATHS) {
            assertEquals("add $path\n", formatSusfsPathCommand("add", path))
            assertEquals("del $path\n", formatSusfsPathCommand("del", path))
        }
        for (path in listOf("/data/adb/modules/other", "$firstPath/child", "$firstPath\nclear")) {
            assertThrows(IllegalArgumentException::class.java) { formatSusfsPathCommand("add", path) }
        }
        assertThrows(IllegalArgumentException::class.java) { formatSusfsPathCommand("clear", firstPath) }
    }

    @Test fun preservesSafeDirectoryModesAndRepairsUnsafeModes() {
        val defaults = mapOf(
            firstPath to 0x1c0,
            secondPath to 0x16d,
            OWN_SUSFS_PATHS[2] to 0x1ed,
            OWN_SUSFS_PATHS[3] to 0x1ed,
        )
        for ((path, fallback) in defaults) {
            for (safeMode in listOf(0x1c0, 0x1ed, 0x16d)) {
                assertEquals(safeMode, safeSusfsDirectoryMode(path, safeMode))
            }
            for (unsafeMode in listOf(0x1ff, 0x1fd, 0x1f8, null)) {
                assertEquals(fallback, safeSusfsDirectoryMode(path, unsafeMode))
            }
        }
    }

    @Test fun restoresOriginalSafeModeAfterSusfsWrite() {
        val directory = temp.newFolder()
        for (originalMode in listOf(0x1c0, 0x1ed)) {
            var observedMode = originalMode
            val restoredModes = mutableListOf<Int>()
            RootCli.withRestoredSusfsDirectoryMode(directory.path,
                readMode = { observedMode },
                setMode = { _, mode -> observedMode = mode; restoredModes.add(mode) },
            ) {
                observedMode = 0x1ff
                assertEquals(0x1ff, observedMode)
            }
            assertEquals(originalMode, observedMode)
            assertEquals(listOf(originalMode), restoredModes)
        }
    }

    @Test fun restoresModeWhenSusfsWriteFails() {
        val directory = temp.newFolder()
        var observedMode = 0x1c0
        assertThrows(IOException::class.java) {
            RootCli.withRestoredSusfsDirectoryMode(directory.path,
                readMode = { observedMode },
                setMode = { _, mode -> observedMode = mode },
            ) {
                observedMode = 0x1ff
                throw IOException("書き込みに失敗しました")
            }
        }
        assertEquals(0x1c0, observedMode)
    }

    @Test fun neverChangesModeThroughASymbolicLink() {
        val directory = temp.newFolder()
        val link = File(temp.root, "directory-link")
        Files.createSymbolicLink(link.toPath(), directory.toPath())
        var wrote = false
        RootCli.withRestoredSusfsDirectoryMode(link.path,
            readMode = { error("リンク先の権限を読んではいけません") },
            setMode = { _, _ -> error("リンク先の権限を変えてはいけません") },
        ) { wrote = true }
        assertTrue(wrote)
    }

    @Test fun repairsOnlyUnsafeOwnedDirectories() {
        val modes = mutableMapOf(firstPath to 0x1ff, secondPath to 0x16d,
            OWN_SUSFS_PATHS[2] to 0x1fd, OWN_SUSFS_PATHS[3] to 0x1f8)
        val restored = mutableMapOf<String, Int>()
        RootCli.restoreOwnDirectoryModes(OWN_SUSFS_PATHS + "/data/adb/modules/other",
            isDirectory = { it != OWN_SUSFS_PATHS[3] && it != "/data/adb/modules/other" },
            readMode = { modes.getValue(it) },
            setMode = { path, mode -> restored[path] = mode; modes[path] = mode },
        )
        assertEquals(mapOf(firstPath to 0x1c0, OWN_SUSFS_PATHS[2] to 0x1ed), restored)
    }

    @Test fun restoresOnlyOwnedEntriesFromTheSameBoot() {
        val encoded = encodeSusfsSyncStatus("boot-a", listOf(secondPath, firstPath, secondPath, "/other"))
        assertEquals("api=1\nboot=boot-a\nadded=$secondPath\nadded=$firstPath\n", encoded)
        assertEquals(setOf(firstPath, secondPath), parseSusfsSyncAdded(encoded + "added=/other\n", "boot-a"))
        assertTrue(parseSusfsSyncAdded(encoded, "boot-b").isEmpty())
        assertTrue(parseSusfsSyncAdded(encoded, "").isEmpty())
        assertTrue(parseSusfsSyncAdded(encoded.replace("api=1", "api=2"), "boot-a").isEmpty())
        assertThrows(IllegalArgumentException::class.java) { encodeSusfsSyncStatus("bad\nboot", listOf(firstPath)) }
    }

    private fun controlState(
        registered: Collection<String> = emptyList(),
        existing: List<String> = listOf(firstPath, secondPath),
        optedIn: Boolean = false,
        writable: Boolean = true,
    ): SusfsState = live.withDetails("", "", registered.joinToString("\n") { "path=$it" }, existing,
        procPathWritable = writable, optInEnabled = optedIn)

    @Test fun derivesProtectionStateWithoutExposingPathValues() {
        val partial = controlState(listOf(secondPath), optedIn = true)
        assertTrue(partial.pathControlAvailable)
        assertTrue(partial.canToggleProtect)
        assertEquals(listOf(firstPath), partial.missingOwnPaths)
        assertTrue(partial.needsSync)
        assertFalse(partial.fullyProtected)
        val json = JSONObject().putSusfsState(partial)
        assertTrue(json.getBoolean("susfsPathControl"))
        assertTrue(json.getBoolean("susfsProtectEnabled"))
        assertTrue(json.getBoolean("susfsNeedsSync"))
        assertFalse(json.toString().contains(firstPath))
        val full = controlState(listOf(firstPath, secondPath), optedIn = true)
        assertTrue(full.fullyProtected)
        assertFalse(full.needsSync)
        assertFalse(controlState(writable = false).canToggleProtect)
    }

    @Test fun enablesOnlyMissingPathsAndDisablesOnlyPathsAddedByThisApp() {
        val node = temp.newFile()
        val optIn = File(temp.root, "susfs-protect.enabled")
        val status = File(temp.root, "susfs-sync.status")
        val commands = mutableListOf<String>()
        val writer: (File, String, String) -> Unit = { _, action, path ->
            commands.add(formatSusfsPathCommand(action, path))
        }
        RootCli.enableSusfsProtection(node, optIn, status, "boot-a", controlState(listOf(secondPath)), {}, writer)
        assertEquals("api=1\n", optIn.readText())
        assertEquals(listOf("add $firstPath\n"), commands)
        assertEquals(setOf(firstPath), parseSusfsSyncAdded(status.readText(), "boot-a"))
        RootCli.disableSusfsProtection(node, optIn, status, "boot-a",
            controlState(listOf(firstPath, secondPath), optedIn = true), {}, writer)
        assertEquals(listOf("add $firstPath\n", "del $firstPath\n"), commands)
        assertFalse(optIn.exists())
        assertFalse(status.exists())
    }

    @Test fun repairsRegisteredDirectoriesAcrossProtectionOperations() {
        val node = temp.newFile()
        val optIn = File(temp.root, "susfs-protect.enabled")
        val status = File(temp.root, "susfs-sync.status")
        val current = controlState(listOf(firstPath, secondPath), optedIn = true)
        val calls = mutableListOf<Collection<String>>()
        val restoreModes: (Collection<String>) -> Unit = { calls.add(it.toList()) }
        val writer: (File, String, String) -> Unit = { _, _, _ -> error("登録済みパスを再登録してはいけません") }
        RootCli.enableSusfsProtection(node, optIn, status, "boot-a", current, {}, writer, restoreModes)
        RootCli.syncSusfsProtection(false, node, status, "boot-a", current, {}, writer, restoreModes)
        RootCli.disableSusfsProtection(node, optIn, status, "boot-a", current, {}, writer, restoreModes)
        assertEquals(List(3) { current.existingOwnPaths }, calls)
    }

    @Test fun resyncsOptedInPathsAfterRebootAndRejectsUnavailableControl() {
        val node = temp.newFile()
        val status = File(temp.root, "susfs-sync.status")
        status.writeText(encodeSusfsSyncStatus("old-boot", listOf(firstPath)))
        val commands = mutableListOf<String>()
        val writer: (File, String, String) -> Unit = { _, action, path ->
            commands.add(formatSusfsPathCommand(action, path))
        }
        RootCli.syncSusfsProtection(true, node, status, "new-boot", controlState(optedIn = true), {}, writer)
        assertEquals(OWN_SUSFS_PATHS.take(2).map { "add $it\n" }, commands)
        assertEquals(setOf(firstPath, secondPath), parseSusfsSyncAdded(status.readText(), "new-boot"))
        assertTrue(parseSusfsSyncAdded(status.readText(), "old-boot").isEmpty())
        val unavailable = controlState(writable = false, optedIn = true)
        assertThrows(IllegalArgumentException::class.java) {
            RootCli.enableSusfsProtection(node, File(temp.root, "opt-in"), status, "new-boot", unavailable, {}, writer)
        }
        assertThrows(IllegalArgumentException::class.java) {
            RootCli.syncSusfsProtection(true, node, status, "new-boot", unavailable, {}, writer)
        }
        assertEquals(2, commands.size)
    }

    @Test fun preservesAddedPathsWhenLaterWritesFail() {
        val node = temp.newFile()
        val optIn = File(temp.root, "susfs-protect.enabled")
        val status = File(temp.root, "susfs-sync.status")
        val writer: (File, String, String) -> Unit = { _, action, path ->
            if (path == secondPath) throw IOException("failed")
            formatSusfsPathCommand(action, path)
        }
        assertThrows(IOException::class.java) {
            RootCli.enableSusfsProtection(node, optIn, status, "boot-a", controlState(), {}, writer)
        }
        assertEquals(setOf(firstPath), parseSusfsSyncAdded(status.readText(), "boot-a"))
    }

    @Test fun keepsOnlyUnremovedEntriesAfterPartialDisable() {
        val node = temp.newFile()
        val optIn = temp.newFile()
        val status = temp.newFile().apply {
            writeText(encodeSusfsSyncStatus("boot-a", listOf(firstPath, secondPath)))
        }
        val commands = mutableListOf<String>()
        val writer: (File, String, String) -> Unit = { _, action, path ->
            if (path == secondPath) throw IOException("failed")
            commands.add(formatSusfsPathCommand(action, path))
        }
        assertThrows(IOException::class.java) {
            RootCli.disableSusfsProtection(node, optIn, status, "boot-a",
                controlState(listOf(firstPath, secondPath), optedIn = true), {}, writer)
        }
        assertFalse(optIn.exists())
        assertEquals(listOf("del $firstPath\n"), commands)
        assertEquals(setOf(secondPath), parseSusfsSyncAdded(status.readText(), "boot-a"))
    }

    @Test fun automaticallySyncsOnceAfterHigherPriorityUpdates() {
        val session = SessionUpdates()
        assertEquals("stage-engine", session.claim("onyx", true, true, true))
        assertEquals("susfs-sync", session.claim("onyx", true, false, true))
        assertNull(session.claim("onyx", false, false, true))
        val znSession = SessionUpdates()
        assertEquals("install-zn-module", znSession.claim("zygisk_next", false, true, true))
        assertEquals("susfs-sync", znSession.claim("zygisk_next", false, false, true))
        assertNull(znSession.claim("none", false, false, true))
    }
}

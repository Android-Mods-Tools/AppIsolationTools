package dev.ryuya.appisolationtools

import java.io.File
import java.nio.file.Files
import java.util.Properties
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Test

class EngineFilesTest {
    private val source = "abcdef0123456789".repeat(2) + "abcdef01"
    private val oldSource = "b".repeat(40)
    private val binaries = EnginePayload.destinations.keys.associateWith { "\u007fELF-$it".toByteArray() }
    private val bundled = EngineManifest(source, binaries.mapValues { sha256(it.value) })
    private val metadata = "api=1\nabi=arm64-v8a\nsource=$source\n" +
        bundled.hashes.entries.joinToString("") { "sha256.${it.key}=${it.value}\n" }
    private val running = "version=v1.09-${source.take(7)}\napi=1\nstrict_namespace=1\n"

    @Test fun activationChecksExecutableAfterWaitingAndRestartsZygoteOnce() {
        val daemon = "/data/adb/modules/onyxzygisk/bin/zygiskd64"
        val pid = Int.MAX_VALUE
        val script = EngineActivationPlan.script(pid)
        val check = script.indexOf("readlink /proc/$pid/exe")
        assertTrue(script.indexOf("getprop init.svc.zygote") in 0 until check)
        assertTrue(script.indexOf("kill -TERM $pid") > check)
        // 実際のプロセスや Android のプロパティには触れず、呼び出し順を記録する。
        val harness = """
            sleep() { :; }
            setprop() { echo "$*"; }
            getprop() { echo stopped; }
            readlink() { echo "${'$'}testExe"; [ "${'$'}readFailed" = false ]; }
            recordKill() { echo "$*"; }
        """.trimIndent() + "\n" + script.replace("kill -TERM", "recordKill -TERM")
        fun checkActivation(executable: String, expectedCode: Int, events: List<String>, readFailed: Boolean = false) {
            val process = ProcessBuilder("/bin/sh", "-c", harness).apply {
                environment()["testExe"] = executable
                environment()["readFailed"] = readFailed.toString()
            }.redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().use { it.readLines() }
            assertEquals(output.toString(), expectedCode, process.waitFor())
            assertEquals(listOf("ctl.stop zygote") + events + "ctl.start zygote", output)
        }
        for (path in listOf(daemon, "$daemon (deleted)")) {
            checkActivation(path, 0, listOf("-TERM $pid"))
        }
        for (path in listOf("", "$daemon.old", "$daemon (deleted) ", "/other/zygiskd64")) {
            checkActivation(path, 3, emptyList())
        }
        checkActivation(daemon, 3, emptyList(), readFailed = true)
    }

    @Test fun rebootDetachesAndDelaysOnlyWhenSetsidIsAvailable() {
        val command = "/system/bin/svc power reboot || /system/bin/reboot"
        assertEquals(listOf("/system/bin/setsid", "/system/bin/sh", "-c", "sleep 0.3; $command"), RootCli.rebootCommand(true))
        assertEquals(listOf("/system/bin/sh", "-c", command), RootCli.rebootCommand(false))
    }

    private fun withApk(manifest: String?, files: Map<String, ByteArray> = emptyMap(), test: (File) -> Unit) {
        val apk = File.createTempFile("engine-test", ".apk")
        try {
            ZipOutputStream(apk.outputStream()).use { zip ->
                fun entry(name: String, bytes: ByteArray) {
                    zip.putNextEntry(ZipEntry("assets/engine/$name"))
                    zip.write(bytes)
                    zip.closeEntry()
                }
                if (manifest != null) entry("engine.properties", manifest.toByteArray())
                files.forEach { (name, bytes) -> entry("arm64-v8a/$name", bytes) }
            }
            test(apk)
        } finally { apk.delete() }
    }

    @Test fun manifestReadsOnlyMetadataUpToFourKiB() {
        withApk(metadata.padEnd(4096)) { assertEquals(bundled, EngineManifest.fromApk(it)) }
        withApk(metadata, binaries) { apk ->
            val payload = EnginePayload.fromApk(apk)
            assertEquals(bundled.source, payload.source)
            binaries.forEach { (name, bytes) -> assertArrayEquals(bytes, payload.files[name]) }
        }
    }

    @Test fun rejectsMissingOversizedAndInvalidMetadata() {
        val loaderHash = bundled.hashes.getValue("libzygisk.so")
        for (invalid in listOf(
            null, "", metadata.padEnd(4097), metadata.replace("api=1", "api=2"),
            metadata.replace("arm64-v8a", "x86_64"), metadata.replace(source, source.uppercase()),
            metadata.replace(source, source.dropLast(1)), metadata.substringBefore("sha256.zygiskd64"),
            metadata.replace(loaderHash, "g".repeat(64)), metadata.replace(loaderHash, "A".repeat(64)),
            metadata.replace(loaderHash, loaderHash.dropLast(1)),
        )) {
            withApk(invalid, binaries) { apk ->
                assertThrows(IllegalArgumentException::class.java) { EngineManifest.fromApk(apk) }
                assertThrows(IllegalArgumentException::class.java) { EnginePayload.fromApk(apk) }
            }
        }
    }

    @Test fun payloadDetectsBinaryTamperingEvenWithValidManifest() {
        withApk(metadata, binaries + ("zygiskd64" to "\u007fELF-edited".toByteArray())) { apk ->
            assertEquals(bundled, EngineManifest.fromApk(apk))
            assertThrows(IllegalArgumentException::class.java) { EnginePayload.fromApk(apk) }
        }
    }

    private fun record(version: String = source, runtimeOnly: Boolean = false) = Properties().apply {
        load(metadata.reader())
        setProperty("source", version)
        if (runtimeOnly) remove("sha256.zygiskd64")
    }

    private fun evaluate(
        module: Properties? = record(),
        runtime: Properties? = record(runtimeOnly = true),
        status: String = running,
        live: Boolean = true,
        pending: Boolean = false,
        supported: Boolean = true,
    ) = EngineUpdateState.evaluate(bundled, module, runtime, status, live, pending, supported)

    private fun directInstall(
        moduleDirectMatch: Boolean = true,
        runtimeDirectMatch: Boolean = true,
        live: Boolean = true,
        pending: Boolean = false,
    ) = EngineUpdateState.evaluate(
        bundled = bundled,
        moduleInstalled = null,
        runtimeInstalled = null,
        runtimeStatusText = running,
        daemonLive = live,
        enginePending = pending,
        onyxSupported = true,
        moduleDirectMatch = moduleDirectMatch,
        runtimeDirectMatch = runtimeDirectMatch,
    )

    @Test fun firstInstallWithoutMatchingFilesRequiresManualStaging() {
        for (runtime in listOf(null, record())) {
            val state = evaluate(null, runtime)
            assertFalse(state.previouslyStaged)
            assertFalse(state.engineStaged)
            assertFalse(state.engineOutdated)
            assertFalse(state.engineReady)
            assertFalse(state.engineActivationNeeded)
            assertFalse(state.canAutoStage)
            assertEquals("", state.stagedSource)
        }
    }

    @Test fun directInstallWithLiveDaemonIsReadyWithoutDeploymentHistory() {
        val state = directInstall()
        assertTrue(state.engineStaged)
        assertTrue(state.runtimeStaged)
        assertTrue(state.engineReady)
        assertFalse(state.previouslyStaged)
        assertFalse(state.engineOutdated)
        assertFalse(state.canAutoStage)
        assertFalse(state.engineActivationNeeded)
        assertEquals(source.take(7), state.stagedSource)
    }

    @Test fun directInstallNeedsActivationUntilDaemonIsLive() {
        val state = directInstall(live = false)
        assertTrue(state.engineActivationNeeded)
        assertFalse(state.engineReady)
        assertFalse(state.canAutoStage)
    }

    @Test fun partialDirectInstallIsNeitherReadyNorActivatable() {
        for (moduleMatches in listOf(true, false)) for (live in listOf(true, false)) {
            val state = directInstall(moduleDirectMatch = moduleMatches, runtimeDirectMatch = !moduleMatches, live = live)
            assertEquals(moduleMatches, state.engineStaged)
            assertEquals(!moduleMatches, state.runtimeStaged)
            assertFalse(state.engineReady)
            assertFalse(state.engineActivationNeeded)
            assertFalse(state.canAutoStage)
        }
    }

    @Test fun pendingTransactionPreventsDirectMatches() {
        val state = directInstall(pending = true)
        assertFalse(state.engineStaged)
        assertFalse(state.runtimeStaged)
        assertFalse(state.engineReady)
        assertFalse(state.engineActivationNeeded)
        assertFalse(state.canAutoStage)
        assertEquals("", state.stagedSource)
    }

    @Test fun directMatchesCannotOverrideExistingRecords() {
        val state = EngineUpdateState.evaluate(
            bundled, record(oldSource), record(oldSource), running, true, false, true,
            moduleDirectMatch = true, runtimeDirectMatch = true,
        )
        assertFalse(state.engineStaged)
        assertFalse(state.runtimeStaged)
        assertFalse(state.engineReady)
        assertTrue(state.canAutoStage)
        assertEquals(oldSource.take(7), state.stagedSource)
    }

    @Test fun oldEngineIsOutdatedEvenWhenItsOwnDaemonIsLive() {
        val status = running.replace(source.take(7), oldSource.take(7))
        val state = evaluate(record(oldSource), record(oldSource), status)
        assertTrue(state.previouslyStaged)
        assertFalse(state.moduleMatchesBundled)
        assertFalse(state.runtimeMatchesBundled)
        assertFalse(state.runningMatchesBundled)
        assertFalse(state.engineReady)
        assertTrue(state.engineOutdated)
        assertTrue(state.canAutoStage)
        assertFalse(state.engineActivationNeeded)
        assertEquals(source.take(7), state.bundledSource)
        assertEquals(oldSource.take(7), state.stagedSource)
    }

    @Test fun stagingRequiresBothRecordsAndFullSourceAndHashes() {
        val samePrefix = source.dropLast(1) + "9"
        val wrongApi = record().apply { setProperty("api", "2") }
        val wrongLoader = record().apply { setProperty("sha256.libzygisk.so", "0".repeat(64)) }
        val wrongDaemon = record().apply { remove("sha256.zygiskd64") }
        for (state in listOf(
            evaluate(module = record(samePrefix)), evaluate(module = wrongApi),
            evaluate(module = wrongLoader), evaluate(module = wrongDaemon),
            evaluate(runtime = record(samePrefix)), evaluate(runtime = wrongApi),
            evaluate(runtime = wrongLoader), evaluate(runtime = null),
        )) {
            assertTrue(state.engineStaged xor state.runtimeStaged)
            assertTrue(state.runningMatchesBundled)
            assertFalse(state.engineReady)
            assertTrue(state.engineOutdated)
            assertTrue(state.canAutoStage)
            assertFalse(state.engineActivationNeeded)
        }
    }

    @Test fun completeStageWaitsForLiveCompatibleDaemon() {
        for (state in listOf(
            evaluate(live = false), evaluate(status = ""),
            evaluate(status = running.replace(source.take(7), oldSource.take(7))),
            evaluate(status = running.replace("version=", "other=")),
            evaluate(status = running.replace("api=1", "api=10")),
            evaluate(status = running.replace("strict_namespace=1", "strict_namespace=0")),
        )) {
            assertTrue(state.engineStaged && state.runtimeStaged)
            assertFalse(state.runningMatchesBundled)
            assertFalse(state.engineReady)
            assertTrue(state.engineActivationNeeded)
            assertFalse(state.engineOutdated)
            assertFalse(state.canAutoStage)
        }
        val ready = evaluate()
        assertTrue(ready.engineReady)
        assertTrue(ready.runningMatchesBundled)
        assertFalse(ready.engineActivationNeeded)
        assertFalse(ready.engineOutdated)
        assertFalse(ready.canAutoStage)
    }

    @Test fun interruptionAndUnsupportedOnyxSuppressAutomaticUpdates() {
        val interrupted = evaluate(runtime = null, pending = true)
        assertFalse(interrupted.engineOutdated)
        assertFalse(interrupted.canAutoStage)
        assertFalse(evaluate(live = false, pending = true).engineActivationNeeded)
        val unsupported = evaluate(module = record(oldSource), supported = false)
        assertTrue(unsupported.engineOutdated)
        assertFalse(unsupported.canAutoStage)
    }

    @Test fun acceptsOnlySupportedOnyxVersionsAndHandlesMissingOrOversizedFiles() =
        scenario { module, _, _, _ ->
            val prop = File(module, "module.prop")
            assertFalse(RootCli.onyxSupported(prop))
            for (version in listOf("v1.09", "v1.09-isolation.1", "v1.09-isolation.10")) {
                prop.writeText("id=onyxzygisk\r\nversion=$version\r\n")
                assertTrue(RootCli.onyxSupported(prop))
            }
            for (invalid in listOf("version=v1.090", "version=v1.09-isolation.10;", "version=v1.09\n".padEnd(4097))) {
                prop.writeText(invalid)
                assertFalse(RootCli.onyxSupported(prop))
            }
        }

    private fun scenario(test: (File, File, EngineFiles, EnginePayload) -> Unit) {
        val base = Files.createTempDirectory("isolation-engine-test").toFile()
        try {
            val module = File(base, "module")
            val root = File(base, "private").apply { mkdirs() }
            EnginePayload.destinations.values.forEach { relative -> File(module, relative).apply { requireNotNull(parentFile).mkdirs(); writeText("original-$relative") } }
            val payload = EnginePayload("a".repeat(40), EnginePayload.destinations.keys.associateWith { "new-$it".toByteArray() })
            test(module, root, EngineFiles(module, root) { _, _ -> }, payload)
        } finally { base.deleteRecursively() }
    }

    @Test fun directMatchRequiresAllBundledFilesWithoutSymlinks() = scenario { module, _, _, _ ->
        val destinations = EnginePayload.destinations
        destinations.forEach { (name, relative) -> File(module, relative).writeBytes(binaries.getValue(name)) }
        assertTrue(RootCli.filesMatchBundled(module, destinations, bundled))
        val daemon = File(module, destinations.getValue("zygiskd64"))
        daemon.writeText("modified")
        assertFalse(RootCli.filesMatchBundled(module, destinations, bundled))
        assertTrue(daemon.delete())
        assertFalse(RootCli.filesMatchBundled(module, destinations, bundled))
        val copy = File(module, "copy").apply { writeBytes(binaries.getValue("zygiskd64")) }
        Files.createSymbolicLink(daemon.toPath(), copy.toPath())
        assertFalse(RootCli.filesMatchBundled(module, destinations, bundled))
    }

    @Test fun directMatchRejectsFilesOutsideTheRuntimeDirectory() = scenario { module, root, _, _ ->
        val loader = File(module, "lib64/libzygisk.so")
        loader.writeBytes(binaries.getValue("libzygisk.so"))
        val destinations = mapOf("libzygisk.so" to "lib64/libzygisk.so")
        assertTrue(RootCli.filesMatchBundled(module, destinations, bundled))
        Files.createSymbolicLink(File(root, "lib64").toPath(), loader.parentFile.toPath())
        assertFalse(RootCli.filesMatchBundled(root, destinations, bundled))
    }

    @Test fun stagesAndRestoresExactOriginalBytes() = scenario { module, root, files, payload ->
        files.stage(payload)
        assertTrue(File(root, "installed.properties").exists())
        payload.files.forEach { (name, bytes) -> assertArrayEquals(bytes, File(module, EnginePayload.destinations.getValue(name)).readBytes()) }
        files.restore()
        EnginePayload.destinations.values.forEach { assertEquals("original-$it", File(module, it).readText()) }
        assertFalse(File(root, "installed.properties").exists())
    }

    @Test fun failingSecondReplacementRollsBackFirst() = scenario { module, root, _, payload ->
        var calls = 0
        val files = EngineFiles(module, root) { _, _ -> if (++calls == 2) error("simulated label failure") }
        assertThrows(IllegalStateException::class.java) { files.stage(payload) }
        EnginePayload.destinations.values.forEach { assertEquals("original-$it", File(module, it).readText()) }
        assertFalse(File(root, "engine.pending").exists())
    }

    @Test fun refusesToClobberExternalEngineChanges() = scenario { module, _, files, payload ->
        files.stage(payload)
        File(module, "lib64/libzygisk.so").writeText("external-update")
        assertThrows(IllegalArgumentException::class.java) { files.stage(payload) }
        assertThrows(IllegalArgumentException::class.java) { files.restore() }
        assertEquals("external-update", File(module, "lib64/libzygisk.so").readText())
    }

    @Test fun rejectsLinkedDestinationBeforeAnyReplacement() = scenario { module, _, files, payload ->
        val destination = File(module, "lib64/libzygisk.so")
        destination.delete()
        Files.createSymbolicLink(destination.toPath(), File(module, "bin/zygiskd64").toPath())
        assertThrows(IllegalArgumentException::class.java) { files.stage(payload) }
        assertEquals("original-bin/zygiskd64", File(module, "bin/zygiskd64").readText())
    }

    private fun deploymentScenario(test: (File, File, File, EngineDeployment) -> Unit) =
        scenario { module, root, files, previous ->
            val runtime = File(root, "runtime-workdir")
            val loader = File(runtime, "lib64/libzygisk.so")
            requireNotNull(loader.parentFile).mkdirs()
            loader.writeText("original-runtime")
            val runtimeFiles = EngineFiles(runtime, File(root, "runtime"), mapOf("libzygisk.so" to "lib64/libzygisk.so")) { _, _ -> }
            val deployment = EngineDeployment(files, runtimeFiles)
            deployment.stage(previous)
            test(module, root, loader, deployment)
        }

    @Test fun automaticUpdatePreservesFirstBackupsWithMissingRuntimeRecord() =
        deploymentScenario { module, root, loader, deployment ->
            assertTrue(File(root, "runtime/installed.properties").delete())
            deployment.stage(EnginePayload(source, binaries), automatic = true)
            val state = evaluate(
                readEngineProperties(File(root, "installed.properties")),
                readEngineProperties(File(root, "runtime/installed.properties")),
            )
            assertTrue(state.engineReady)
            assertArrayEquals(binaries.getValue("libzygisk.so"), loader.readBytes())
            deployment.restore(true)
            assertEquals("original-runtime", loader.readText())
            EnginePayload.destinations.values.forEach { assertEquals("original-$it", File(module, it).readText()) }
        }

    @Test fun restoreFinishesBeforePolicyCleanupAndIgnoresStopFailure() =
        deploymentScenario { module, root, loader, deployment ->
            val policy = File(root, "policy.v1")
            val other = IsolationRule(110001, "com.example.other")
            policy.writeText(IsolationPolicy.encode(listOf(
                IsolationRule(10001, IsolationPolicy.TARGET), other, IsolationRule(10002, "com.example.owner"),
            )))
            File(root, "engine.pending").writeText("pending")
            var stopped = false
            RootCli.restoreEngine(deployment, policy, {
                assertFalse(File(root, "engine.pending").exists())
                assertEquals("original-runtime", loader.readText())
                assertEquals("original-bin/zygiskd64", File(module, "bin/zygiskd64").readText())
            }) {
                assertEquals(listOf(other), RootCli.readPolicy(policy))
                stopped = true
                error("停止失敗")
            }
            assertTrue(stopped)
            assertEquals(listOf(other), RootCli.readPolicy(policy))
        }

    @Test fun restoreKeepsOtherUsersSelectionWithoutStoppingOwnerApp() =
        deploymentScenario { _, root, loader, deployment ->
            val policy = File(root, "policy.v1")
            val rules = listOf(IsolationRule(1010001, IsolationPolicy.TARGET))
            policy.writeText(IsolationPolicy.encode(rules))
            var stopped = false
            RootCli.restoreEngine(deployment, policy, {}) { stopped = true }
            assertFalse(stopped)
            assertEquals("original-runtime", loader.readText())
            assertEquals(rules, RootCli.readPolicy(policy))
        }

    @Test fun restoreWritesEmptyPolicyForOwnerAndSkipsUnrelatedTarget() =
        deploymentScenario { _, root, _, deployment ->
            val policy = File(root, "policy.v1")
            policy.writeText(IsolationPolicy.encode(listOf(IsolationRule(10001, "${IsolationPolicy.TARGET}.other"))))
            RootCli.restoreEngine(deployment, policy, {}) { fail("未選択のアプリを終了しました") }
            assertEquals("${IsolationPolicy.HEADER}\n", policy.readText())
        }

    @Test fun restoreResetsMalformedAndOversizedPolicyOnlyAfterSuccessfulRecovery() =
        deploymentScenario { _, root, loader, deployment ->
            val policy = File(root, "policy.v1")
            for (text in listOf("invalid\n", "x".repeat(8193))) {
                policy.writeText(text)
                assertThrows(IllegalArgumentException::class.java) { RootCli.readPolicy(policy) }
                RootCli.restoreEngine(deployment, policy, {}) {}
                assertEquals("original-runtime", loader.readText())
                assertEquals("${IsolationPolicy.HEADER}\n", policy.readText())
            }
            loader.writeText("external")
            policy.writeText("invalid")
            assertThrows(IllegalArgumentException::class.java) { RootCli.restoreEngine(deployment, policy, {}) {} }
            assertEquals("invalid", policy.readText())
        }

    @Test fun policyLinksAreRejectedEvenDuringRecoveryWithoutBlockingEngineRestore() =
        deploymentScenario { _, root, loader, deployment ->
            val policy = File(root, "policy.v1")
            val target = File(root, "outside")
            Files.createSymbolicLink(policy.toPath(), target.toPath())
            assertThrows(IllegalArgumentException::class.java) { RootCli.readPolicy(policy) }
            target.writeText("untouched")
            assertThrows(IllegalArgumentException::class.java) { RootCli.restoreEngine(deployment, policy, {}) {} }
            assertEquals("original-runtime", loader.readText())
            assertEquals("untouched", target.readText())
            assertTrue(Files.isSymbolicLink(policy.toPath()))
        }

    @Test fun pendingTransactionOnEitherSideBlocksBothWrites() =
        deploymentScenario { module, root, loader, deployment ->
            for (path in listOf("engine.pending", "runtime/engine.pending")) {
                val pending = File(root, path).apply { writeText("pending") }
                assertThrows(IllegalArgumentException::class.java) {
                    deployment.stage(EnginePayload(source, binaries), automatic = true)
                }
                assertEquals("new-libzygisk.so", loader.readText())
                assertEquals("new-zygiskd64", File(module, "bin/zygiskd64").readText())
                assertEquals("pending", pending.readText())
                assertTrue(pending.delete())
            }
        }

    @Test fun automaticUpdateRejectsExternalChangesBeforeReplacingEitherSide() =
        deploymentScenario { module, root, loader, deployment ->
            val daemon = File(module, "bin/zygiskd64")
            for (target in listOf(daemon, loader)) {
                val before = target.readText()
                target.writeText("external")
                assertThrows(IllegalArgumentException::class.java) {
                    deployment.stage(EnginePayload(source, binaries), automatic = true)
                }
                assertEquals("external", target.readText())
                target.writeText(before)
                assertEquals("new-libzygisk.so", loader.readText())
                assertEquals("new-zygiskd64", daemon.readText())
                assertTrue(File(root, "runtime/installed.properties").isFile)
            }
        }

    @Test fun rejectsOversizedInstalledRecordBeforeRuntimeWrites() =
        deploymentScenario { _, root, loader, deployment ->
            File(root, "installed.properties").writeText("x".repeat(4097))
            assertThrows(IllegalArgumentException::class.java) {
                deployment.stage(EnginePayload(source, binaries), automatic = true)
            }
            assertEquals("new-libzygisk.so", loader.readText())
        }

    @Test fun automaticUpdateRejectsExternalRevertAndMissingBackup() =
        deploymentScenario { module, root, loader, deployment ->
            val daemon = File(module, "bin/zygiskd64")
            val original = File(root, "originals/zygiskd64")
            daemon.writeBytes(original.readBytes())
            assertThrows(IllegalArgumentException::class.java) {
                deployment.stage(EnginePayload(source, binaries), automatic = true)
            }
            assertEquals("original-bin/zygiskd64", daemon.readText())
            daemon.writeText("new-zygiskd64")
            assertTrue(original.delete())
            assertThrows(IllegalArgumentException::class.java) {
                deployment.stage(EnginePayload(source, binaries), automatic = true)
            }
            assertEquals("new-libzygisk.so", loader.readText())
            assertFalse(original.exists())
        }
}

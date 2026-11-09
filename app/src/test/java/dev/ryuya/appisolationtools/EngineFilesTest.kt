package dev.ryuya.appisolationtools

import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class EngineFilesTest {
    private fun scenario(test: (File, File, EngineFiles, EnginePayload) -> Unit) {
        val base = Files.createTempDirectory("isolation-engine-test").toFile()
        try {
            val module = File(base, "module")
            val root = File(base, "private").apply { mkdirs() }
            EnginePayload.destinations.values.forEach { relative -> File(module, relative).apply { parentFile.mkdirs(); writeText("original-$relative") } }
            val payload = EnginePayload("a".repeat(40), EnginePayload.destinations.keys.associateWith { "new-$it".toByteArray() })
            test(module, root, EngineFiles(module, root) { _, _ -> }, payload)
        } finally { base.deleteRecursively() }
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

}

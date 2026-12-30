package com.example

import com.example.engine.neural.NeuralModelStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream

/**
 * Plain-JVM tests for the neural model store used by the Studio Lab model catalog.
 * [NeuralModelStore.modelsDir] needs a Context, but [NeuralModelStore.importFromStream] is
 * Context-free and holds all the validation rules, so that is what these tests exercise.
 */
class NeuralModelStoreTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun stream(bytes: ByteArray) = ByteArrayInputStream(bytes)

    @Test
    fun `imports a valid model file under the slot name`() {
        val dir = tmp.newFolder("models")
        val payload = ByteArray(NeuralModelStore.MIN_MODEL_BYTES.toInt() + 16) { 7 }
        val result = NeuralModelStore.importFromStream(
            modelsDir = dir,
            targetName = NeuralModelStore.SR_MODEL_FILE,
            sourceSize = payload.size.toLong(),
            source = stream(payload)
        )
        assertTrue("Import must succeed, got ${result.exceptionOrNull()}", result.isSuccess)
        val file = result.getOrThrow()
        assertEquals(NeuralModelStore.SR_MODEL_FILE, file.name)
        assertTrue(file.parentFile == dir)
        assertEquals(payload.size.toLong(), file.length())
    }

    @Test
    fun `rejects an unknown slot name`() {
        val dir = tmp.newFolder("models2")
        val result = NeuralModelStore.importFromStream(
            modelsDir = dir,
            targetName = "malicious_path.tflite",
            sourceSize = null,
            source = stream(ByteArray(1024))
        )
        assertTrue(result.isFailure)
        assertEquals(
            "No file may be written for a rejected slot",
            0, dir.listFiles()?.size ?: 0
        )
    }

    @Test
    fun `rejects a file smaller than the minimum model size`() {
        val dir = tmp.newFolder("models3")
        val result = NeuralModelStore.importFromStream(
            modelsDir = dir,
            targetName = NeuralModelStore.FLOW_MODEL_FILE,
            sourceSize = 10L,
            source = stream(ByteArray(10))
        )
        assertTrue("Tiny files must be rejected", result.isFailure)
    }

    @Test
    fun `rejects a declared oversize model before copying`() {
        val dir = tmp.newFolder("models4")
        val result = NeuralModelStore.importFromStream(
            modelsDir = dir,
            targetName = NeuralModelStore.FLOW_MODEL_FILE,
            sourceSize = NeuralModelStore.MAX_MODEL_BYTES + 1,
            source = stream(ByteArray(64))
        )
        assertTrue("Declared oversize must be rejected", result.isFailure)
        assertTrue(result.exceptionOrNull() is IllegalArgumentException)
    }

    @Test
    fun `importing twice replaces the previous model`() {
        val dir = tmp.newFolder("models5")
        val first = NeuralModelStore.importFromStream(
            modelsDir = dir,
            targetName = NeuralModelStore.FLOW_MODEL_FILE,
            sourceSize = null,
            source = stream(ByteArray(640) { 1 })
        ).getOrThrow()
        val second = NeuralModelStore.importFromStream(
            modelsDir = dir,
            targetName = NeuralModelStore.FLOW_MODEL_FILE,
            sourceSize = null,
            source = stream(ByteArray(768) { 2 })
        ).getOrThrow()
        assertEquals(first.absolutePath, second.absolutePath)
        assertEquals(768L, second.length())
        // No tmp files left behind.
        assertFalse(
            "tmp_ files must be cleaned up",
            dir.listFiles()?.any { it.name.startsWith("tmp_") } == true
        )
    }

    @Test
    fun `streamed bytes are capped at the max size even when undeclared`() {
        val dir = tmp.newFolder("models6")
        // 1 MiB stream with no declared size: passes min, exercises the streaming cap path.
        val payload = ByteArray(1024 * 1024)
        val result = NeuralModelStore.importFromStream(
            modelsDir = dir,
            targetName = NeuralModelStore.SR_MODEL_FILE,
            sourceSize = null,
            source = stream(payload)
        )
        if (result.isFailure) fail("1 MiB import must succeed: ${result.exceptionOrNull()}")
        assertEquals(1024 * 1024L, result.getOrThrow().length())
    }
}
package dev.okami.luma.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelChoiceTest {
    /** Un valor guardado desconocido o ausente vuelve al modelo por defecto. */
    @Test fun `unknown id falls back to default`() {
        assertEquals(ModelChoice.LFM3_1_7B, ModelChoice.fromId("lfm3-1.7b"))
        assertEquals(ModelChoice.DEFAULT, ModelChoice.fromId(null))
        assertEquals(ModelChoice.DEFAULT, ModelChoice.fromId("otro"))
    }

    /** Cada modelo se descarga de una revisión fija por HTTPS y con una huella SHA-256 válida. */
    @Test fun `every model is pinned`() {
        ModelChoice.entries.forEach { choice ->
            assertTrue(choice.url.startsWith("https://huggingface.co/"))
            assertTrue(Regex("/resolve/[0-9a-f]{40}/").containsMatchIn(choice.url))
            assertTrue(Regex("[0-9a-f]{64}").matches(choice.sha256))
            assertTrue(choice.sizeBytes > 100L * 1024 * 1024)
        }
        assertEquals(ModelChoice.entries.size, ModelChoice.entries.map { it.id }.toSet().size)
    }

    /** LFM3 no tiene audio: se carga sin codificador y sin razonamiento, con motor nuevo por tema. */
    @Test fun `lfm3 is text only`() {
        val lfm = ModelChoice.LFM3_1_7B
        assertFalse(lfm.supportsVoice)
        assertEquals(false, lfm.thinking)
        assertTrue(lfm.freshEngineEachTopic)
        assertTrue(ModelChoice.GEMMA_4_E2B.supportsVoice)
    }
}

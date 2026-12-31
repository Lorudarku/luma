package dev.okami.luma.assistant

import dev.okami.luma.domain.model.Category
import dev.okami.luma.domain.model.TransactionType
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Lo que solo se entiende con el mensaje anterior, y durante un único mensaje. */
class ConversationMemoryTest {
    private val today = LocalDate.of(2026, 12, 14)
    private val categories = listOf(Category("leisure", "Ocio", "🎮", false))
    private val dinner = MovementDraft(TransactionType.EXPENSE, "12", "14/12/2026", "default-eating-out", "Cena")

    /** «No, eran 15» y «fue ayer» cambian solo eso en la tarjeta que sigue abierta. */
    @Test fun `an open card is corrected in place`() {
        assertEquals(listOf(dinner.copy(amountText = "15")), created("no, eran 15"))
        assertEquals(listOf(dinner.copy(amountText = "15,50")), created("mejor quince con cincuenta"))
        assertEquals(listOf(dinner.copy(dateText = "13/12/2026")), created("no, fue ayer"))
        assertEquals(listOf(dinner.copy(dateText = "12/12/2026")), created("eso fue el sábado"))
        assertEquals(listOf(dinner.copy(amountText = "45")), created("perdona, 45"))
        listOf("ponlo en ocio", "no, cámbialo a Ocio", "es ocio").forEach { assertEquals(it, listOf(dinner.copy(categoryId = "leisure")), created(it)) }
    }

    /** «Y otro igual» no pierde el que aún no se ha guardado ni repite el que ya lo está. */
    @Test fun `repeating keeps the unsaved one`() {
        val yesterday = dinner.copy(dateText = "13/12/2026")
        assertEquals(listOf(dinner, yesterday), created("y otro igual ayer"))
        assertEquals(listOf(yesterday), created("y otro igual ayer", saved = true))
    }

    /** Si ya se guardó, se busca ese movimiento para corregirlo. */
    @Test fun `a saved movement is edited`() {
        val edit = (memory(saved = true).next("no, eran 15", null, emptyList(), today, AssistantLanguage.SPANISH) as NextStep.Propose).request as ParsedRequest.Edit
        assertEquals(MovementQuery("Cena", "14/12/2026", "12", TransactionType.EXPENSE), edit.query)
        assertEquals(MovementChanges(amountText = "15"), edit.changes)
    }

    /** Un mensaje que nombra otra cosa, no cambia nada o llega más tarde va al modelo tal cual. */
    @Test fun `anything else goes to the model`() {
        listOf("15 de pan", "y 15", "vale, gracias", "no, 15 o 16", "borra el taxi de ayer", "la semana pasada", "ponlo en viajes", "pon el taxi en ocio").forEach { assertAsked(it, memory()) }
        val late = memory()
        late.next("hola", null, emptyList(), today, AssistantLanguage.SPANISH)
        assertAsked("no, eran 15", late)
        val several = ConversationMemory().apply { talkedAboutCard(listOf(dinner, dinner), saved = false) }
        assertAsked("no, eran 15", several)
    }

    /** El importe que faltaba completa el mensaje anterior; una pregunta con cifras inventadas cierra el tema. */
    @Test fun `a missing amount completes the previous message`() {
        val memory = ConversationMemory()
        assertFalse(memory.remember("Apunta lo del cine", Interpretation(emptyList(), missingAmount = true), ModelReply.Text("¿Cuánto?"), today, AssistantLanguage.SPANISH))
        assertEquals(NextStep.AskModel("Apunta lo del cine, 9 euros"), memory.next("9 euros", null, emptyList(), today, AssistantLanguage.SPANISH))
        assertTrue(memory.remember("Lo del cine", Interpretation(emptyList()), ModelReply.Text("¿Cuánto fue?"), today, AssistantLanguage.SPANISH))
        assertFalse(memory.remember("Lo del cine", Interpretation(emptyList()), ModelReply.Text("¿Fueron 20 euros?"), today, AssistantLanguage.SPANISH))
    }

    /** Memoria con la tarjeta de la cena recién propuesta o guardada. */
    private fun memory(saved: Boolean = false) = ConversationMemory().apply { talkedAboutCard(listOf(dinner), saved) }

    /** Movimientos que propone un mensaje dicho justo después de esa tarjeta. */
    private fun created(text: String, saved: Boolean = false): List<MovementDraft> {
        val request = (memory(saved).next(text, null, categories, today, AssistantLanguage.SPANISH) as NextStep.Propose).request
        return ((request as ParsedRequest.Ready).proposal as AssistantProposal.CreateMovements).drafts
    }

    /** Comprueba que el mensaje llega al modelo sin tocar. */
    private fun assertAsked(text: String, memory: ConversationMemory) =
        assertEquals(text, NextStep.AskModel(text), memory.next(text, null, categories, today, AssistantLanguage.SPANISH))
}

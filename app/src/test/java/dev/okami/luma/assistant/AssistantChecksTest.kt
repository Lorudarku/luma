package dev.okami.luma.assistant

import dev.okami.luma.domain.model.Category
import dev.okami.luma.domain.model.Money
import dev.okami.luma.domain.model.Transaction
import dev.okami.luma.domain.model.TransactionType
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Comprobaciones deterministas que rodean al modelo: importes, candidatos y voz. */
class AssistantChecksTest {
    /** Un importe que el usuario no escribió se marca; los escritos de cualquier forma, no. */
    @Test fun `amount cross check flags invented amounts`() {
        val mentioned = AmountCrossCheck.mentionedAmounts("Ayer 30 de gasolina, 8,50 de café y 1.200 de nómina", AssistantLanguage.SPANISH)
        assertFalse(AmountCrossCheck.needsReview("30,00", mentioned))
        assertFalse(AmountCrossCheck.needsReview("8,5", mentioned))
        assertFalse(AmountCrossCheck.needsReview("1200", mentioned))
        assertTrue(AmountCrossCheck.needsReview("12,50", mentioned))
        assertTrue(AmountCrossCheck.needsReview("abc", mentioned))
        assertFalse(AmountCrossCheck.needsReview("", mentioned))
    }

    /** La marca se aplica por borrador dentro de la propuesta. */
    @Test fun `mark sets the flag per draft`() {
        val proposal = AssistantProposal.CreateMovements(listOf(draft("12"), draft("15")))
        val marked = AmountCrossCheck.mark(proposal, "12 en el super", AssistantLanguage.SPANISH) as AssistantProposal.CreateMovements
        assertEquals(listOf(false, true), marked.drafts.map { it.amountNeedsReview })
    }

    /** Los candidatos deben contener las palabras dichas; importe y fecha ordenan. */
    @Test fun `matcher filters by words and ranks by amount and date`() {
        val zone = ZoneOffset.UTC
        val cinema = movement("1", "Cine", 1500, LocalDate.of(2026, 12, 12))
        val cinemaOld = movement("2", "Cine", 900, LocalDate.of(2026, 11, 2))
        val coffee = movement("3", "Café", 150, LocalDate.of(2026, 12, 12))
        val query = MovementQuery(text = "cine", dateText = "12/12/2026", amountText = "15")
        val ranked = MovementMatcher.rank(listOf(cinemaOld, coffee, cinema), query, emptyList(), zone, "EUR")
        assertEquals(listOf("1", "2"), ranked.map { it.id })
    }

    /** Sin palabras, el más reciente va primero («borra el último»). */
    @Test fun `matcher without words prefers the most recent`() {
        val older = movement("1", null, 100, LocalDate.of(2026, 12, 1))
        val newer = movement("2", null, 100, LocalDate.of(2026, 12, 10))
        val ranked = MovementMatcher.rank(listOf(older, newer), MovementQuery(null, null, null), emptyList(), ZoneOffset.UTC, "EUR")
        assertEquals("2", ranked.first().id)
    }

    /** Un importe o una fecha ilegibles no convierten «todos los de…» en todos. */
    @Test fun `bulk matcher rejects unreadable criteria`() {
        val coffee = listOf(movement("1", "Café", 150, LocalDate.of(2026, 12, 12)))
        fun all(date: String?, amount: String?) = MovementMatcher.all(coffee, MovementQuery("cafe", date, amount), emptyList(), ZoneOffset.UTC, "EUR").size
        assertEquals(1, all(null, "1,50"))
        assertEquals(0, all(null, "uno con cincuenta"))
        assertEquals(0, all("", null))
    }

    /** El nombre de la categoría también cuenta como texto del movimiento. */
    @Test fun `matcher uses category names`() {
        val category = Category("fuel", "Combustible", "⛽", true)
        val fuel = movement("1", null, 3000, LocalDate.of(2026, 12, 13)).copy(categoryId = "fuel")
        val ranked = MovementMatcher.rank(listOf(fuel), MovementQuery("combustible", null, null), listOf(category), ZoneOffset.UTC, "EUR")
        assertEquals(listOf("1"), ranked.map { it.id })
    }

    /** La ventana de búsqueda rodea la fecha dicha o cubre los últimos meses. */
    @Test fun `search window depends on the date`() {
        val today = LocalDate.of(2026, 12, 14)
        assertEquals(LocalDate.of(2026, 12, 5)..LocalDate.of(2026, 12, 19),
            MovementMatcher.searchWindow(MovementQuery(null, "12/12/2026", null), today))
        assertEquals(today.minusDays(DEFAULT_SEARCH_DAYS)..today, MovementMatcher.searchWindow(MovementQuery(null, null, null), today))
    }

    /** El silencio no llega al modelo; una señal sostenida sí. */
    @Test fun `voice activity ignores silence and short clicks`() {
        val silence = VoiceRecorder.wav(ByteArray(VOICE_SAMPLE_RATE * 2))
        assertFalse(VoiceActivity.hasSpeech(silence))
        val click = pcm(VOICE_SAMPLE_RATE) { i -> if (i < 400) 20_000 else 0 }
        assertFalse(VoiceActivity.hasSpeech(VoiceRecorder.wav(click)))
        val voice = pcm(VOICE_SAMPLE_RATE) { i -> if ((i / 20) % 2 == 0) 3_000 else -3_000 }
        assertTrue(VoiceActivity.hasSpeech(VoiceRecorder.wav(voice)))
    }

    /** La cabecera WAV declara el tamaño y la duración se calcula bien. */
    @Test fun `wav header and duration`() {
        val wav = VoiceRecorder.wav(ByteArray(VOICE_SAMPLE_RATE * 2 * 3))
        assertEquals("RIFF", String(wav, 0, 4, Charsets.US_ASCII))
        assertEquals("WAVE", String(wav, 8, 4, Charsets.US_ASCII))
        assertEquals(3, VoiceRecorder.seconds(wav))
    }

    private fun draft(amount: String) = MovementDraft(TransactionType.EXPENSE, amount, "14/12/2026", null, "")

    private fun movement(id: String, description: String?, minor: Long, date: LocalDate) = Transaction(
        id = id, type = TransactionType.EXPENSE, money = Money(minor, "EUR"),
        occurredAt = date.atStartOfDay(ZoneOffset.UTC).toInstant(), description = description,
    )

    /** Genera PCM de 16 bits little-endian con la muestra indicada para cada posición. */
    private fun pcm(samples: Int, value: (Int) -> Int): ByteArray = ByteArray(samples * 2).also { bytes ->
        for (i in 0 until samples) {
            val v = value(i)
            bytes[i * 2] = (v and 0xFF).toByte()
            bytes[i * 2 + 1] = ((v shr 8) and 0xFF).toByte()
        }
    }

    /** Las reglas se buscan por palabras e importe, y sin palabras coincidentes no hay candidatos. */
    @Test fun `rules are ranked by words and amount`() {
        val rules = listOf(
            dev.okami.luma.domain.model.RecurringExpense("rent", dev.okami.luma.domain.model.Money(70000, "EUR"), 1, java.time.LocalDate.of(2026, 1, 1), "Alquiler", null, true),
            dev.okami.luma.domain.model.RecurringExpense("salary", dev.okami.luma.domain.model.Money(100000, "EUR"), 1, java.time.LocalDate.of(2026, 1, 1), "Nómina", null, true,
                dev.okami.luma.domain.model.TransactionType.INCOME),
        )
        assertEquals(listOf("salary"), MovementMatcher.rankRules(rules, MovementQuery("la nomina", null, null), emptyList(), "EUR").map { it.id })
        assertEquals("rent", MovementMatcher.rankRules(rules, MovementQuery(null, null, "700"), emptyList(), "EUR").first().id)
        assertTrue(MovementMatcher.rankRules(rules, MovementQuery("gimnasio", null, null), emptyList(), "EUR").isEmpty())
        // Un importe que no es de ninguna regla las ofrece todas, pero no marca ninguna.
        val unknownAmount = MovementMatcher.matchRules(rules, MovementQuery(null, null, "5"), "borra el mensual de 5", emptyList(), "EUR")
        assertEquals(2, unknownAmount.candidates.size)
        assertEquals(null, unknownAmount.selectedId)
        assertEquals("rent", MovementMatcher.matchRules(rules, MovementQuery(null, null, "700"), "borra el mensual de 700", emptyList(), "EUR").selectedId)
    }
}

package dev.okami.luma.ui.assistant

import android.net.Uri
import dev.okami.luma.MainDispatcherRule
import dev.okami.luma.assistant.AssistantContext
import dev.okami.luma.assistant.AssistantEngine
import dev.okami.luma.assistant.AssistantModel
import dev.okami.luma.assistant.AssistantProposal
import dev.okami.luma.assistant.ModelImportResult
import dev.okami.luma.assistant.ModelReply
import dev.okami.luma.assistant.ToolCallRequest
import dev.okami.luma.assistant.VOICE_SAMPLE_RATE
import dev.okami.luma.assistant.VoiceRecorder
import dev.okami.luma.domain.model.Category
import dev.okami.luma.domain.model.Money
import dev.okami.luma.domain.model.RecurringExpense
import dev.okami.luma.domain.model.Transaction
import dev.okami.luma.domain.model.TransactionType
import dev.okami.luma.domain.repository.CategoryRepository
import dev.okami.luma.domain.repository.RecurringExpenseRepository
import dev.okami.luma.domain.repository.TransactionRepository
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** El asistente solo escribe lo que el usuario confirma y siempre con las reglas de Luma. */
class AssistantViewModelTest {
    @get:Rule val main = MainDispatcherRule()
    private val clock = Clock.fixed(Instant.parse("2026-12-14T12:00:00Z"), ZoneOffset.UTC)
    private val transactions = FakeTransactions()
    private val recurring = FakeRecurring()
    private val engine = FakeEngine()
    private var nextId = 0

    /** Texto → tarjeta → confirmar guarda el lote de una vez; nada se escribe antes. */
    @Test fun `confirmed movements are saved together`() = runTest {
        engine.reply = calls("crear_movimientos", mapOf("fecha" to "2026-12-13", "movimientos" to listOf(
            mapOf("tipo" to "gasto", "importe" to "30", "categoria" to "Combustible"),
            mapOf("tipo" to "gasto", "importe" to "8"),
        )))
        val model = ready()
        model.sendText("ayer 30 de gasolina y 8 de café")
        assertTrue(model.uiState.value.proposal is AssistantProposal.CreateMovements)
        assertTrue(transactions.items.isEmpty())

        model.confirm()
        assertEquals(listOf(3000L, 800L), transactions.items.map { it.money.amountMinor })
        assertEquals(1, transactions.batches)
        assertEquals("fuel", transactions.items.first().categoryId)
        assertNull(model.uiState.value.proposal)
        assertEquals(AssistantNote.SAVED, model.uiState.value.entries.last().note)
    }

    /** Un importe inválido bloquea todo el lote y se señala en su fila. */
    @Test fun `invalid draft blocks the batch`() = runTest {
        engine.reply = calls("crear_movimientos", mapOf("movimientos" to listOf(mapOf("importe" to "5"), mapOf("importe" to "0"))))
        val model = ready()
        model.sendText("5 y 0")
        model.confirm()
        assertTrue(transactions.items.isEmpty())
        assertEquals(setOf(1), model.uiState.value.draftErrors.keys)
        assertEquals(setOf(DraftError.AMOUNT), model.uiState.value.draftErrors[1])
    }

    /** Un importe que no se escribió llega marcado para revisar. */
    @Test fun `invented amounts are flagged`() = runTest {
        engine.reply = calls("crear_movimientos", mapOf("movimientos" to listOf(mapOf("importe" to "12.50"))))
        val model = ready()
        model.sendText("12 en el super")
        val drafts = (model.uiState.value.proposal as AssistantProposal.CreateMovements).drafts
        assertTrue(drafts.single().amountNeedsReview)
    }

    /** Deshacer elimina lo que se acaba de crear. */
    @Test fun `undo removes created movements`() = runTest {
        engine.reply = calls("crear_movimientos", mapOf("movimientos" to listOf(mapOf("importe" to "5"))))
        val model = ready()
        model.sendText("5 de pan")
        model.confirm()
        val saved = model.uiState.value.entries.last()
        assertTrue(saved.canUndo)
        model.undo(saved.id)
        assertTrue(transactions.items.isEmpty())
        assertEquals(AssistantNote.UNDONE, model.uiState.value.entries.last().note)
    }

    /** Corregir busca candidatos en Luma, cambia solo lo pedido y se puede deshacer. */
    @Test fun `edit changes only requested fields and can be undone`() = runTest {
        val cinema = Transaction("cine", TransactionType.EXPENSE, Money(1500, "EUR"),
            LocalDate.of(2026, 12, 12).atStartOfDay(ZoneOffset.UTC).toInstant(), "Cine", "leisure")
        transactions.items += cinema
        engine.reply = calls("editar_movimiento", mapOf("buscar_texto" to "cine", "nuevo_importe" to "18"))
        val model = ready()
        model.sendText("el cine eran 18, no 15")
        val proposal = model.uiState.value.proposal as AssistantProposal.EditMovement
        assertEquals("cine", proposal.selectedId)

        model.confirm()
        val updated = transactions.items.single()
        assertEquals(1800L, updated.money.amountMinor)
        assertEquals("Cine", updated.description)
        assertEquals("leisure", updated.categoryId)
        assertEquals(cinema.occurredAt, updated.occurredAt)

        model.undo(model.uiState.value.entries.last().id)
        assertEquals(cinema, transactions.items.single())
    }

    /** Sin candidatos no hay tarjeta, solo un aviso. */
    @Test fun `edit without candidates explains it`() = runTest {
        engine.reply = calls("borrar_movimiento", mapOf("buscar_texto" to "cine"))
        val model = ready()
        model.sendText("borra el cine")
        assertNull(model.uiState.value.proposal)
        assertEquals(AssistantNote.NOT_FOUND, model.uiState.value.entries.last().note)
    }

    /** Borrar y deshacer devuelve el movimiento intacto. */
    @Test fun `delete can be undone`() = runTest {
        val coffee = Transaction("cafe", TransactionType.EXPENSE, Money(150, "EUR"), clock.instant(), "Café")
        transactions.items += coffee
        engine.reply = calls("borrar_movimiento", mapOf("buscar_texto" to "café"))
        val model = ready()
        model.sendText("borra el último café")
        model.confirm()
        assertTrue(transactions.items.isEmpty())
        model.undo(model.uiState.value.entries.last().id)
        assertEquals(listOf(coffee), transactions.items)
    }

    /** El gasto mensual empieza en la próxima fecha con ese día y nunca inventa cargos pasados. */
    @Test fun `monthly expense starts on next matching day`() = runTest {
        engine.reply = calls("crear_pago_mensual", mapOf("importe" to "13.99", "dia_del_mes" to 5, "nota" to "Netflix"))
        val model = ready()
        model.sendText("Netflix 13,99 todos los días 5")
        model.confirm()
        val rule = recurring.saved.single()
        assertEquals(LocalDate.of(2027, 1, 5), rule.startDate)
        assertEquals(1399L, rule.money.amountMinor)
        assertEquals(5, rule.dayOfMonth)
    }

    /** El ajuste usa el saldo de Luma hasta hoy y propone solo la diferencia, en «Otros». */
    @Test fun `balance adjustment proposes the difference`() = runTest {
        transactions.items += Transaction("salary", TransactionType.INCOME, Money(212_700, "EUR"), clock.instant().minusSeconds(3600), "Nómina")
        transactions.items += Transaction("future", TransactionType.EXPENSE, Money(5_000, "EUR"), clock.instant().plusSeconds(86_400 * 2), "Futuro")
        engine.reply = calls("ajustar_saldo", mapOf("saldo_real" to "1950"))
        val model = ready()
        model.sendText("Luma dice 2.127 pero tengo 1.950, ajústalo")
        val proposal = model.uiState.value.proposal as AssistantProposal.CreateMovements
        val draft = proposal.drafts.single()
        assertEquals(TransactionType.EXPENSE, draft.type)
        assertEquals("177,00", draft.amountText)
        assertEquals("default-other", draft.categoryId)
        assertEquals(212_700L, proposal.adjustment?.currentMinor)
        assertTrue(!draft.amountNeedsReview)

        model.confirm()
        assertEquals(17_700L, transactions.items.last().money.amountMinor)
    }

    /** Un saldo que ya cuadra no crea nada. */
    @Test fun `matching balance needs no adjustment`() = runTest {
        engine.reply = calls("ajustar_saldo", mapOf("saldo_real" to "0"))
        val model = ready()
        model.sendText("tengo 0 euros")
        assertNull(model.uiState.value.proposal)
        assertEquals(AssistantNote.BALANCE_MATCHES, model.uiState.value.entries.last().note)
    }

    /** Fecha del primer cargo: hoy si coincide, el mes siguiente si ya pasó, y meses cortos. */
    @Test fun `first monthly date`() {
        val today = LocalDate.of(2026, 12, 14)
        assertEquals(today, AssistantViewModel.firstMonthlyDate(14, today))
        assertEquals(LocalDate.of(2026, 12, 20), AssistantViewModel.firstMonthlyDate(20, today))
        assertEquals(LocalDate.of(2027, 2, 28), AssistantViewModel.firstMonthlyDate(31, LocalDate.of(2027, 2, 1)))
    }

    /** Una pregunta del modelo se muestra y mantiene el tema abierto. */
    @Test fun `text reply keeps the topic`() = runTest {
        engine.reply = ModelReply.Text("¿Cuánto fue?")
        val model = ready()
        model.sendText("gasté en el cine")
        assertEquals("¿Cuánto fue?", model.uiState.value.entries.last().text)
        assertEquals(0, engine.newTopics)
    }

    /** Una nota de voz en silencio no llega al modelo. */
    @Test fun `silent voice note is not sent`() = runTest {
        val model = ready()
        model.sendVoice(VoiceRecorder.wav(ByteArray(VOICE_SAMPLE_RATE * 2)), 1)
        assertEquals(0, engine.transcriptions)
        assertEquals(AssistantNote.NOT_HEARD, model.uiState.value.entries.last().note)
    }

    /** Descartar no escribe nada. */
    @Test fun `discard writes nothing`() = runTest {
        engine.reply = calls("crear_movimientos", mapOf("movimientos" to listOf(mapOf("importe" to "5"))))
        val model = ready()
        model.sendText("5 de pan")
        model.discard()
        assertTrue(transactions.items.isEmpty())
        assertEquals(AssistantNote.DISCARDED, model.uiState.value.entries.last().note)
    }

    private fun ready(): AssistantViewModel = AssistantViewModel(
        transactions, recurring, FakeCategories(), FakeModel(engine), clock, idFactory = { "id-${nextId++}" },
    ).also { it.open() }

    private fun calls(name: String, arguments: Map<String, Any?>) = ModelReply.ToolCalls(listOf(ToolCallRequest(name, arguments)))

    private class FakeEngine : AssistantEngine {
        var reply: ModelReply = ModelReply.Text("")
        var newTopics = 0
        var transcriptions = 0

        /** Sin carga real. */
        override suspend fun prepare() = Unit

        /** Devuelve la respuesta preparada por el test. */
        override suspend fun send(text: String, context: AssistantContext): ModelReply = reply

        /** Cuenta las transcripciones pedidas. */
        override suspend fun transcribe(wav: ByteArray): String {
            transcriptions++
            return "5 de pan"
        }

        /** Cuenta los temas cerrados. */
        override fun startNewTopic() {
            newTopics++
        }

        /** Nada que liberar. */
        override fun close() = Unit
    }

    private class FakeModel(private val engine: AssistantEngine) : AssistantModel {
        /** Siempre instalado. */
        override fun isInstalled() = true

        /** Tamaño ficticio. */
        override fun installedBytes() = 1L

        /** No se usa en estos tests. */
        override suspend fun import(uri: Uri, onProgress: (Float) -> Unit) = ModelImportResult.OK

        /** No se usa en estos tests. */
        override fun delete() = Unit

        /** Devuelve el motor falso. */
        override fun createEngine(): AssistantEngine = engine
    }

    private class FakeCategories : CategoryRepository {
        /** Catálogo ficticio con dos categorías. */
        override fun observeCategories(): Flow<List<Category>> =
            flowOf(listOf(Category("fuel", "Combustible", "⛽", true), Category("leisure", "Ocio", "🎮", true), Category("default-other", "Otros", "📦", true)))

        /** No se usa. */
        override suspend fun add(category: Category) = Unit

        /** No se usa. */
        override suspend fun update(category: Category) = Unit

        /** No se usa. */
        override suspend fun delete(id: String) = Unit
    }

    private class FakeTransactions : TransactionRepository {
        val items = mutableListOf<Transaction>()
        var batches = 0

        /** Expone el estado actual. */
        override fun observeTransactions(): Flow<List<Transaction>> = MutableStateFlow(items.toList())

        /** Añade uno. */
        override suspend fun add(transaction: Transaction) {
            items += transaction
        }

        /** Sustituye por identificador. */
        override suspend fun update(transaction: Transaction) {
            items.replaceAll { if (it.id == transaction.id) transaction else it }
        }

        /** Quita por identificador. */
        override suspend fun delete(id: String) {
            items.removeAll { it.id == id }
        }

        /** Añade un lote y lo cuenta. */
        override suspend fun addAll(transactions: List<Transaction>) {
            batches++
            items += transactions
        }

        /** Filtra por intervalo y ordena del más reciente al más antiguo. */
        override suspend fun findBetween(from: Instant, to: Instant, limit: Int): List<Transaction> =
            items.filter { it.occurredAt in from..to }.sortedByDescending { it.occurredAt }.take(limit)

        /** Ingresos menos gastos anteriores a [before]. */
        override suspend fun balanceBefore(currency: String, before: Instant): Long =
            items.filter { it.money.currencyCode == currency && it.occurredAt < before }
                .sumOf { if (it.type == TransactionType.INCOME) it.money.amountMinor else -it.money.amountMinor }
    }

    private class FakeRecurring : RecurringExpenseRepository {
        val saved = mutableListOf<RecurringExpense>()

        /** Registra la regla guardada. */
        override suspend fun saveAndGenerate(rule: RecurringExpense, throughDate: LocalDate, zoneId: ZoneId) {
            saved += rule
        }

        /** No se usa. */
        override fun observeRules(): Flow<List<RecurringExpense>> = flowOf(emptyList())

        /** No se usa. */
        override suspend fun add(rule: RecurringExpense) = Unit

        /** No se usa. */
        override suspend fun update(rule: RecurringExpense) = Unit

        /** No se usa. */
        override suspend fun deactivate(id: String) = Unit

        /** No se usa. */
        override suspend fun generateDue(throughDate: LocalDate, zoneId: ZoneId) = Unit

        /** No se usa. */
        override suspend fun setMonthlyRecurrence(transaction: Transaction, enabled: Boolean, throughDate: LocalDate, zoneId: ZoneId) = Unit
    }
}

package dev.okami.luma.ui.assistant

import android.net.Uri
import dev.okami.luma.MainDispatcherRule
import dev.okami.luma.assistant.AssistantContext
import dev.okami.luma.assistant.AssistantEngine
import dev.okami.luma.assistant.AssistantLanguage
import dev.okami.luma.assistant.AssistantModel
import dev.okami.luma.assistant.AssistantProposal
import dev.okami.luma.assistant.ModelImportResult
import dev.okami.luma.assistant.ModelReply
import dev.okami.luma.assistant.MovementDraft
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
import dev.okami.luma.ui.common.formatMinorForInput
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    private val categories = FakeCategories()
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

    /** Si el modelo cambia el importe, la tarjeta muestra el que escribió el usuario. */
    @Test fun `the amount the user wrote replaces the invented one`() = runTest {
        engine.reply = calls("crear_movimientos", mapOf("movimientos" to listOf(mapOf("importe" to "12.50"))))
        val model = ready()
        model.sendText("12 en el super")
        val drafts = (model.uiState.value.proposal as AssistantProposal.CreateMovements).drafts
        assertEquals("12", drafts.single().amountText)
        assertFalse(drafts.single().amountNeedsReview)
    }

    /** Un importe calculado por el modelo («2 entradas a 9») no está escrito: llega marcado para revisar. */
    @Test fun `computed amounts are flagged`() = runTest {
        engine.reply = calls("crear_movimientos", mapOf("movimientos" to listOf(mapOf("importe" to "18"))))
        val model = ready()
        model.sendText("2 entradas a 9 euros")
        val drafts = (model.uiState.value.proposal as AssistantProposal.CreateMovements).drafts
        assertEquals("18", drafts.single().amountText)
        assertTrue(drafts.single().amountNeedsReview)
    }

    /** «Límite de 250» → tarjeta → confirmar cambia solo la categoría; deshacer recupera el límite anterior. */
    @Test fun `limit is saved after confirming and can be undone`() = runTest {
        categories.items.value = categories.items.value.map { if (it.id == "leisure") it.copy(monthlyLimit = Money(10_000, "EUR")) else it }
        engine.reply = calls("limite_categoria", mapOf("categoria" to "Ocio", "importe" to "250"))
        val model = ready()
        model.sendText("Ponme un límite de 250 € al mes en ocio")
        assertEquals(AssistantProposal.SetLimit("leisure", "250", Money(10_000, "EUR"), false), model.uiState.value.proposal)
        assertEquals(10_000L, limitOf("leisure"))
        model.confirm()
        assertEquals(25_000L, limitOf("leisure"))
        assertTrue(transactions.items.isEmpty() && recurring.saved.isEmpty())
        val saved = model.uiState.value.entries.last()
        assertEquals(AssistantNote.LIMIT_SAVED, saved.note)
        model.undo(saved.id)
        assertEquals(10_000L, limitOf("leisure"))
    }

    /** «Súbelo a 300» cambia el límite recién guardado; «quítalo» lo quita, siempre con confirmación. */
    @Test fun `follow up changes the same limit`() = runTest {
        engine.reply = calls("limite_categoria", mapOf("categoria" to "Ocio", "importe" to "250"))
        val model = ready()
        model.sendText("Límite de 250 en ocio")
        model.confirm()
        engine.reply = ModelReply.Text("No debería usarse")
        model.sendText("Súbelo a 300")
        model.confirm()
        assertEquals(30_000L, limitOf("leisure"))
        model.sendText("quítalo")
        assertEquals(30_000L, limitOf("leisure"))
        model.confirm()
        assertNull(limitOf("leisure"))
        assertTrue(categories.items.value.any { it.id == "leisure" })
    }

    /** Sin categoría no se guarda: la tarjeta la pide. Un límite de cero tampoco vale. */
    @Test fun `limit needs a category and a valid amount`() = runTest {
        val model = ready()
        model.sendText("Ponme un límite de 80 euros")
        model.confirm()
        assertEquals(setOf(DraftError.CATEGORY_MISSING), model.uiState.value.draftErrors[0])
        model.updateLimit("fuel", "0")
        model.confirm()
        assertEquals(setOf(DraftError.AMOUNT), model.uiState.value.draftErrors[0])
        model.updateLimit("fuel", "80")
        model.confirm()
        assertEquals(8_000L, limitOf("fuel"))
    }

    /** Quitar un límite que no existe se dice en el chat, sin tarjeta. */
    @Test fun `removing a missing limit says so`() = runTest {
        val model = ready()
        model.sendText("Quita el límite de ocio")
        assertNull(model.uiState.value.proposal)
        assertEquals(AssistantNote.LIMIT_NOT_FOUND, model.uiState.value.entries.last().note)
    }

    /** Si falta el importe se pregunta, y contestar solo con él completa la petición. */
    @Test fun `answering with the amount completes the request`() = runTest {
        engine.reply = calls("crear_movimientos", mapOf("movimientos" to listOf(mapOf("importe" to "20", "nota" to "Cine", "categoria" to "Ocio"))))
        val model = ready()
        model.sendText("Apunta lo del cine")
        assertNull(model.uiState.value.proposal)
        assertEquals(AssistantNote.MISSING_AMOUNT, model.uiState.value.entries.last().note)
        model.sendText("9 euros")
        val draft = (model.uiState.value.proposal as AssistantProposal.CreateMovements).drafts.single()
        assertEquals("9" to "leisure", draft.amountText to draft.categoryId)
    }

    /** «No, eran 15» corrige la tarjeta abierta con lo que ya había en ella; una vez guardada, propone editar el movimiento. */
    @Test fun `a correction changes the card or the saved movement`() = runTest {
        engine.reply = calls("crear_movimientos", mapOf("movimientos" to listOf(mapOf("importe" to "12", "nota" to "Cine", "categoria" to "Ocio"))))
        val model = ready()
        model.sendText("12 de cine")
        model.sendText("no, eran 15")
        val draft = (model.uiState.value.proposal as AssistantProposal.CreateMovements).drafts.single()
        assertEquals(listOf("15", "leisure", "Cine", "false"), listOf(draft.amountText, draft.categoryId, draft.description, draft.amountNeedsReview.toString()))
        model.confirm()
        model.sendText("no, eran 18")
        val edit = model.uiState.value.proposal as AssistantProposal.EditMovement
        assertEquals("18", edit.changes.amountText)
        assertEquals(1, transactions.items.size)
        // Descartar la tarjeta también la olvida: el siguiente mensaje empieza de cero.
        model.discard()
        engine.reply = ModelReply.Text("¿Qué quieres apuntar?")
        model.sendText("no, eran 20")
        assertNull(model.uiState.value.proposal as? AssistantProposal.EditMovement)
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
        assertEquals(formatMinorForInput(17_700, "EUR"), draft.amountText)
        assertEquals("Ajuste de saldo", draft.description)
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

    /** Un ingreso mensual se guarda como regla de ingreso. */
    @Test fun `monthly income is saved as income rule`() = runTest {
        engine.reply = calls("crear_pago_mensual", mapOf("tipo" to "ingreso", "importe" to "1000", "dia_del_mes" to 1, "nota" to "Nómina"))
        val model = ready()
        model.sendText("genérame un ingreso mensual de 1000 euros el día 1")
        model.confirm()
        val rule = recurring.saved.single()
        assertEquals(TransactionType.INCOME, rule.type)
        assertEquals(100_000L, rule.money.amountMinor)
        assertEquals(LocalDate.of(2027, 1, 1), rule.startDate)
    }

    /** Borrar un mensual elige la regla parecida y respeta si se borran sus movimientos. */
    @Test fun `delete monthly removes chosen rule`() = runTest {
        recurring.rules += RecurringExpense("netflix", Money(1399, "EUR"), 5, LocalDate.of(2026, 1, 5), "Netflix", "leisure", true)
        recurring.rules += RecurringExpense("rent", Money(70000, "EUR"), 1, LocalDate.of(2026, 1, 1), "Alquiler", null, true)
        engine.reply = calls("borrar_pago_mensual", mapOf("buscar_texto" to "netflix"))
        val model = ready()
        model.sendText("borra el mensual de netflix, lo creé por error")
        val proposal = model.uiState.value.proposal as AssistantProposal.DeleteMonthly
        assertEquals(listOf("netflix"), proposal.candidates.map { it.id })
        model.updateDeleteMovements(false)
        model.confirm()
        assertEquals(listOf("netflix" to false), recurring.deleted)
        assertEquals(AssistantNote.MONTHLY_DELETED, model.uiState.value.entries.last().note)
    }

    /** Regresión: si el modelo no dice qué mensual es, nunca sale marcado uno que el usuario no nombró. */
    @Test fun `delete monthly never preselects an unnamed rule`() = runTest {
        recurring.rules += RecurringExpense("rent", Money(70000, "EUR"), 1, LocalDate.of(2026, 1, 1), "Alquiler", null, true)
        recurring.rules += RecurringExpense("gym", Money(3500, "EUR"), 5, LocalDate.of(2026, 1, 5), "Gimnasio", null, true)
        engine.reply = calls("borrar_pago_mensual", emptyMap())
        val model = ready()
        // 1. El nombre que escribió el usuario basta para encontrarla.
        model.sendText("elimina el gasto mensual del gimnasio")
        assertEquals(AssistantProposal.DeleteMonthly(listOf(recurring.rules[1]), "gym"), model.uiState.value.proposal)
        model.discard()
        // 2. Sin nombre se ofrecen todas sin marcar y confirmar no borra nada hasta elegir.
        model.sendText("elimina un gasto mensual")
        val proposal = model.uiState.value.proposal as AssistantProposal.DeleteMonthly
        assertEquals(listOf("rent", "gym"), proposal.candidates.map { it.id })
        assertNull(proposal.selectedId)
        model.confirm()
        assertTrue(recurring.deleted.isEmpty())
        model.selectCandidate("gym")
        model.confirm()
        assertEquals(listOf("gym" to true), recurring.deleted)
    }

    /** Regresión: el modelo solo dice «todos» y la fecha y el tipo salen del texto del usuario. */
    @Test fun `delete all takes missing date and type from user text`() = runTest {
        val today = clock.instant()
        transactions.items += listOf(
            Transaction("a", TransactionType.EXPENSE, Money(500, "EUR"), today, "Pan"),
            Transaction("income", TransactionType.INCOME, Money(5000, "EUR"), today, "Bizum"),
            Transaction("yesterday", TransactionType.EXPENSE, Money(800, "EUR"), today.minusSeconds(86_400), "Café"),
        )
        engine.reply = calls("borrar_movimiento", mapOf("todos" to true))
        val model = ready()
        model.sendText("Borra todos los gastos de hoy")
        assertEquals(setOf("a"), (model.uiState.value.proposal as AssistantProposal.DeleteMovement).selectedIds)
        model.discard()
        model.sendText("Borra todos los movimientos de hoy")
        assertEquals(setOf("a", "income"), (model.uiState.value.proposal as AssistantProposal.DeleteMovement).selectedIds)
        model.discard()
        // Solo el tipo no basta: serían todos los gastos guardados.
        model.sendText("Borra todos los gastos")
        assertNull(model.uiState.value.proposal)
    }

    /** «Borra todos los gastos de hoy» marca exactamente esos, permite desmarcar y deshacer. */
    @Test fun `delete all expenses of today`() = runTest {
        val today = clock.instant()
        transactions.items += listOf(
            Transaction("a", TransactionType.EXPENSE, Money(500, "EUR"), today, "Pan"),
            Transaction("b", TransactionType.EXPENSE, Money(1200, "EUR"), today.minusSeconds(3600), "Taxi"),
            Transaction("c", TransactionType.EXPENSE, Money(300, "EUR"), today.minusSeconds(7200), null),
            Transaction("income", TransactionType.INCOME, Money(5000, "EUR"), today, "Bizum"),
            Transaction("yesterday", TransactionType.EXPENSE, Money(800, "EUR"), today.minusSeconds(86_400), "Café"),
        )
        engine.reply = calls("borrar_movimiento", mapOf("buscar_fecha" to "2026-12-14", "buscar_tipo" to "gasto", "todos" to true))
        val model = ready()
        model.sendText("borra todos los gastos del día de hoy")
        val proposal = model.uiState.value.proposal as AssistantProposal.DeleteMovement
        assertEquals(setOf("a", "b", "c"), proposal.candidates.map { it.id }.toSet())
        assertEquals(setOf("a", "b", "c"), proposal.selectedIds)
        model.selectCandidate("c")
        model.confirm()
        assertEquals(setOf("c", "income", "yesterday"), transactions.items.map { it.id }.toSet())
        assertEquals(2, model.uiState.value.entries.last().count)
        model.undo(model.uiState.value.entries.last().id)
        assertEquals(5, transactions.items.size)
    }

    /** «Todos» sin ningún criterio no propone borrar el histórico. */
    @Test fun `delete all without criteria finds nothing`() = runTest {
        transactions.items += Transaction("a", TransactionType.EXPENSE, Money(500, "EUR"), clock.instant(), "Pan")
        engine.reply = calls("borrar_movimiento", mapOf("todos" to true))
        val model = ready()
        model.sendText("borra todo")
        assertNull(model.uiState.value.proposal)
        assertEquals(1, transactions.items.size)
    }

    /** «5 de café, 2 de parking y 20 de gasolina» crea tres movimientos, cada uno con su categoría. */
    @Test fun `three movements from one sentence keep their categories`() = runTest {
        engine.reply = calls("crear_movimientos", mapOf("movimientos" to listOf(
            mapOf("tipo" to "gasto", "importe" to "5", "categoria" to "Ocio", "nota" to "Café"),
            mapOf("tipo" to "gasto", "importe" to "2", "categoria" to "Otros", "nota" to "Parking"),
            mapOf("tipo" to "gasto", "importe" to "20", "categoria" to "Combustible", "nota" to "Gasolina"),
        )))
        val model = ready()
        model.sendText("me he gastado 5 euros en café, 2 en un parking y 20 en gasolina")
        val drafts = (model.uiState.value.proposal as AssistantProposal.CreateMovements).drafts
        assertTrue(drafts.none { it.amountNeedsReview })
        model.confirm()
        assertEquals(listOf("leisure", "default-other", "fuel"), transactions.items.map { it.categoryId })
        assertEquals(1, transactions.batches)
    }

    /** Si el modelo olvida `todos` en «elimina los gastos de hoy», el plural del usuario lo decide. */
    @Test fun `plural request selects every match`() = runTest {
        val today = clock.instant()
        transactions.items += listOf(
            Transaction("a", TransactionType.EXPENSE, Money(500, "EUR"), today, "Café"),
            Transaction("b", TransactionType.EXPENSE, Money(200, "EUR"), today.minusSeconds(60), "Parking"),
            Transaction("c", TransactionType.EXPENSE, Money(2000, "EUR"), today.minusSeconds(120), "Gasolina"),
            Transaction("old", TransactionType.EXPENSE, Money(800, "EUR"), today.minusSeconds(86_400), "Café"),
        )
        engine.reply = calls("borrar_movimiento", mapOf("buscar_fecha" to "2026-12-14", "buscar_texto" to "gastos de hoy", "buscar_tipo" to "gasto"))
        val model = ready()
        model.sendText("elimíname todos los gastos del día 14")
        val proposal = model.uiState.value.proposal as AssistantProposal.DeleteMovement
        assertTrue(proposal.multiple)
        assertEquals(setOf("a", "b", "c"), proposal.selectedIds)
        model.confirm()
        assertEquals(listOf("old"), transactions.items.map { it.id })
    }

    /** Dos borrados en la misma respuesta se confirman juntos en una lista. */
    @Test fun `several delete calls become one list`() = runTest {
        transactions.items += listOf(
            Transaction("a", TransactionType.EXPENSE, Money(500, "EUR"), clock.instant(), "Café"),
            Transaction("b", TransactionType.EXPENSE, Money(1200, "EUR"), clock.instant(), "Taxi"),
        )
        engine.reply = ModelReply.ToolCalls(listOf(
            ToolCallRequest("borrar_movimiento", mapOf("buscar_texto" to "café")),
            ToolCallRequest("borrar_movimiento", mapOf("buscar_texto" to "taxi")),
        ))
        val model = ready()
        model.sendText("borra el café y el taxi")
        val proposal = model.uiState.value.proposal as AssistantProposal.DeleteMovement
        assertEquals(setOf("a", "b"), proposal.selectedIds)
    }

    /** Crear una categoría: se puede cambiar antes de guardar, se guarda al confirmar y se puede deshacer. */
    @Test fun `new category is editable confirmed and undoable`() = runTest {
        engine.reply = calls("crear_categoria", mapOf("nombre" to "panadería", "emoji" to "🥐"))
        val model = ready()
        model.sendText("créame una categoría de gasto para la panadería")
        assertEquals(AssistantProposal.CreateCategory("Panadería", "🥐"), model.uiState.value.proposal)
        model.updateCategory("Bollos", "🥐")
        model.confirm()
        assertTrue(categories.items.value.any { it.name == "Bollos" && it.emoji == "🥐" && !it.isDefault })
        assertEquals(AssistantNote.CATEGORY_SAVED, model.uiState.value.entries.last().note)
        model.undo(model.uiState.value.entries.last().id)
        assertTrue(categories.items.value.none { it.name == "Bollos" })
    }

    /** Una categoría repetida se avisa al mostrarla y no se guarda. */
    @Test fun `duplicate category is flagged and not saved`() = runTest {
        engine.reply = calls("crear_categoria", mapOf("nombre" to "pan", "emoji" to "🍞"))
        val model = ready()
        model.sendText("créame una categoría solo de comprar pan")
        assertEquals(setOf(DraftError.CATEGORY_DUPLICATE), model.uiState.value.draftErrors[0])
        model.confirm()
        assertEquals(1, categories.items.value.count { it.name == "Pan" })
        assertTrue(model.uiState.value.proposal is AssistantProposal.CreateCategory)
    }

    /** Eliminar una categoría la busca en el catálogo local y la borra al confirmar. */
    @Test fun `delete category by name`() = runTest {
        engine.reply = calls("borrar_categoria", mapOf("nombre" to "pan"))
        val model = ready()
        model.sendText("elimina la categoría del pan")
        val proposal = model.uiState.value.proposal as AssistantProposal.DeleteCategory
        assertEquals("bread", proposal.selectedId)
        model.confirm()
        assertTrue(categories.items.value.none { it.id == "bread" })
        assertEquals(AssistantNote.CATEGORY_DELETED, model.uiState.value.entries.last().note)
    }

    /** Una categoría que no existe no abre tarjeta. */
    @Test fun `unknown category is not deleted`() = runTest {
        engine.reply = calls("borrar_categoria", mapOf("nombre" to "viajes"))
        val model = ready()
        model.sendText("borra la categoría viajes")
        assertNull(model.uiState.value.proposal)
        assertEquals(AssistantNote.CATEGORY_NOT_FOUND, model.uiState.value.entries.last().note)
    }

    /** Una fecha rota del modelo con «todos» no borra el histórico; si el usuario dijo «ayer», se usa esa. */
    @Test fun `broken model date never widens a bulk delete`() = runTest {
        val yesterday = clock.instant().minusSeconds(86_400)
        transactions.items += listOf(
            Transaction("y", TransactionType.EXPENSE, Money(500, "EUR"), yesterday, "Café"),
            Transaction("old", TransactionType.EXPENSE, Money(800, "EUR"), yesterday.minusSeconds(5 * 86_400), "Taxi"),
        )
        engine.reply = calls("borrar_movimiento", mapOf("buscar_fecha" to "20266-14", "todos" to true))
        val model = ready()
        model.sendText("borra todos los gastos")
        assertNull(model.uiState.value.proposal)
        model.sendText("elimina todos los gastos de ayer")
        assertEquals(setOf("y"), (model.uiState.value.proposal as AssistantProposal.DeleteMovement).selectedIds)
    }

    /** Una fecha rota en un lote nuevo se sustituye por la que dijo el usuario. */
    @Test fun `broken draft date uses the one the user said`() = runTest {
        engine.reply = calls("crear_movimientos", mapOf("fecha" to "2026-12015", "movimientos" to listOf(mapOf("importe" to "5"))))
        val model = ready()
        model.sendText("ayer 5 de café")
        assertEquals("13/12/2026", (model.uiState.value.proposal as AssistantProposal.CreateMovements).drafts.single().dateText)
    }

    /** Fecha del primer cargo: hoy si coincide, el mes siguiente si ya pasó, y meses cortos. */
    @Test fun `first monthly date`() {
        val today = LocalDate.of(2026, 12, 14)
        assertEquals(today, AssistantViewModel.firstMonthlyDate(14, today))
        assertEquals(LocalDate.of(2026, 12, 20), AssistantViewModel.firstMonthlyDate(20, today))
        assertEquals(LocalDate.of(2027, 2, 28), AssistantViewModel.firstMonthlyDate(31, LocalDate.of(2027, 2, 1)))
    }

    /** Una pregunta del modelo mantiene el tema abierto, pero se hace con una frase de Luma y no con la suya. */
    @Test fun `text reply keeps the topic`() = runTest {
        engine.reply = ModelReply.Text("¿Cuánto fue?")
        val model = ready()
        model.sendText("gasté en el cine")
        assertEquals(AssistantNote.NEEDS_DETAIL, model.uiState.value.entries.last().note)
        assertNull(model.uiState.value.entries.last().text)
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

    /** Una pregunta se responde con cifras de Luma, sin tarjeta y sin escribir nada. */
    @Test fun `questions are answered from local data`() = runTest {
        transactions.items += expense("nov", LocalDate.of(2026, 11, 30), 2000, "Gasolina")
        transactions.items += expense("dec", LocalDate.of(2026, 12, 1), 3050, "Gasolina")
        engine.reply = calls("consultar", mapOf("dato" to "gastado", "buscar_texto" to "gasolina"))
        val model = ready()
        model.sendText("¿Cuánto he gastado en gasolina?")
        val answer = requireNotNull(model.uiState.value.entries.last().answer)
        assertEquals(3050L, answer.amounts.single().amountMinor)
        assertTrue(answer.question.periodAssumed)
        assertNull(model.uiState.value.proposal)

        // «¿Y en noviembre?» no necesita al modelo: aunque conteste otra cosa, se reutiliza la pregunta.
        engine.reply = ModelReply.Text("")
        model.sendText("¿Y en noviembre?")
        assertEquals(2000L, model.uiState.value.entries.last().answer?.amounts?.single()?.amountMinor)
        assertEquals(2, transactions.items.size)
    }

    /** Una pregunta clara se responde aunque el modelo proponga cambiar algo o conteste por su cuenta. */
    @Test fun `clear questions never become changes`() = runTest {
        transactions.items += expense("dec", LocalDate.of(2026, 12, 1), 3050, "Gasolina")
        val model = ready()
        listOf(calls("ajustar_saldo", mapOf("saldo_real" to "0")), ModelReply.Text("Tienes 900 €")).forEach { reply ->
            engine.reply = reply
            model.sendText("¿Cuánto dinero tengo ahora?")
            assertNull(model.uiState.value.proposal)
            assertEquals(-3050L, model.uiState.value.entries.last().answer?.amounts?.single()?.amountMinor)
        }
    }

    /** El modelo no ve los datos: una cifra suya en una respuesta libre es inventada y no cuenta como pregunta. */
    @Test fun `figures invented in free text are not a question`() = runTest {
        engine.reply = ModelReply.Text("Has gastado 350 € este mes.")
        val model = ready()
        model.sendText("Dame un resumen")
        assertEquals(AssistantNote.NOT_UNDERSTOOD, model.uiState.value.entries.last().note)
        engine.reply = ModelReply.Text("¿En qué gastaste los 12 €?")
        model.sendText("gasté 12")
        assertEquals(AssistantNote.NEEDS_DETAIL, model.uiState.value.entries.last().note)
    }

    /** En inglés cambian las instrucciones, las reglas y el separador decimal; al cambiar de idioma se empieza otro tema. */
    @Test fun `speaks the language of the screen`() = runTest {
        val region = Locale.getDefault()
        Locale.setDefault(Locale.UK)
        try {
            val model = ready()
            model.sendText("hola")
            assertTrue("Eres el asistente" in engine.instructions)
            val topics = engine.newTopics
            model.open(AssistantLanguage.ENGLISH)
            assertEquals(topics + 1, engine.newTopics)
            engine.reply = calls("add_transactions", mapOf("transactions" to listOf(mapOf("type" to "income", "amount" to "12.50", "category" to "Otros"))))
            model.sendText("I paid 12.50 for petrol yesterday")
            assertTrue("You are the assistant" in engine.instructions)
            val draft = (model.uiState.value.proposal as AssistantProposal.CreateMovements).drafts.single()
            assertEquals(MovementDraft(TransactionType.EXPENSE, "12.50", "13/12/2026", "default-other", "Petrol"), draft)
            model.confirm()
            assertEquals(1250L, transactions.items.single().money.amountMinor)
        } finally {
            Locale.setDefault(region)
        }
    }

    /** Gasto ficticio a mediodía. */
    private fun expense(id: String, date: LocalDate, minor: Long, note: String) =
        Transaction(id, TransactionType.EXPENSE, Money(minor, "EUR"), date.atTime(12, 0).toInstant(ZoneOffset.UTC), note)

    private fun ready(): AssistantViewModel = AssistantViewModel(
        transactions, recurring, categories, FakeModel(engine), "Ajuste de saldo", clock, idFactory = { "id-${nextId++}" },
        computeDispatcher = Dispatchers.Unconfined,
    ).also { it.open(AssistantLanguage.SPANISH) }

    private fun calls(name: String, arguments: Map<String, Any?>) = ModelReply.ToolCalls(listOf(ToolCallRequest(name, arguments)))

    /** Límite guardado de una categoría, en unidades mínimas. */
    private fun limitOf(id: String) = categories.items.value.first { it.id == id }.monthlyLimit?.amountMinor

    private class FakeEngine : AssistantEngine {
        var reply: ModelReply = ModelReply.Text("")
        var newTopics = 0
        var transcriptions = 0
        var instructions = ""

        /** Sin carga real. */
        override suspend fun prepare() = Unit

        /** Devuelve la respuesta preparada por el test. */
        override suspend fun send(text: String, context: AssistantContext): ModelReply = reply.also { instructions = context.instructions }

        /** Cuenta las transcripciones pedidas. */
        override suspend fun transcribe(wav: ByteArray, language: AssistantLanguage): String {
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
        val items = MutableStateFlow(listOf(
            Category("fuel", "Combustible", "⛽", true), Category("leisure", "Ocio", "🎮", true),
            Category("default-other", "Otros", "📦", true), Category("bread", "Pan", "🍞", false),
        ))

        /** Catálogo ficticio observable. */
        override fun observeCategories(): Flow<List<Category>> = items

        /** Añade al catálogo. */
        override suspend fun add(category: Category) {
            items.value = items.value + category
        }

        /** No se usa. */
        override suspend fun update(category: Category) {
            items.value = items.value.map { if (it.id == category.id) category else it }
        }

        /** Quita del catálogo. */
        override suspend fun delete(id: String) {
            items.value = items.value.filterNot { it.id == id }
        }
    }

    private class FakeTransactions : TransactionRepository {
        val items = mutableListOf<Transaction>()
        var batches = 0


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

        /** Borra un lote. */
        override suspend fun deleteAll(ids: List<String>) {
            items.removeAll { it.id in ids }
        }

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
        override fun observeRules(): Flow<List<RecurringExpense>> = flowOf(rules.toList())

        /** No se usa. */
        override suspend fun add(rule: RecurringExpense) = Unit


        /** No se usa. */
        override suspend fun deactivate(id: String) = Unit

        val deleted = mutableListOf<Pair<String, Boolean>>()
        val rules = mutableListOf<RecurringExpense>()

        /** Registra el borrado pedido. */
        override suspend fun delete(id: String, deleteMovements: Boolean) {
            deleted += id to deleteMovements
        }

        /** No se usa. */
        override suspend fun countMovements(id: String) = 0

        /** No se usa. */
        override suspend fun generateDue(throughDate: LocalDate, zoneId: ZoneId) = Unit

        /** No se usa. */
        override suspend fun setMonthlyRecurrence(transaction: Transaction, enabled: Boolean, throughDate: LocalDate, zoneId: ZoneId) = Unit
    }
}

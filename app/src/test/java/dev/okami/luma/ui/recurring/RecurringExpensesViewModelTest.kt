package dev.okami.luma.ui.recurring

import dev.okami.luma.MainDispatcherRule
import dev.okami.luma.domain.model.*
import dev.okami.luma.domain.repository.*
import java.time.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RecurringExpensesViewModelTest {
    @get:Rule val main = MainDispatcherRule(StandardTestDispatcher())
    private val clock = Clock.fixed(Instant.parse("2026-09-05T12:00:00Z"), ZoneOffset.UTC)

    /** Un fallo atómico conserva el borrador y su ID; el reintento persiste una única identidad. */
    @Test fun failedSaveRetriesWithSameIdentity() = runTest {
        val repository = Rules()
        var ids = 0
        val model = RecurringExpensesViewModel(repository, Categories(), Suggestions(), clock) { "draft-${++ids}" }
        model.showAddForm(); model.updateAmount("25,00")
        repository.fail = true
        model.save(); runCurrent()
        assertTrue(model.uiState.value.error)
        assertTrue(model.uiState.value.isFormVisible)
        assertFalse(model.uiState.value.isSaving)
        repository.fail = false
        model.save(); runCurrent()
        assertEquals(listOf("draft-1", "draft-1"), repository.attempts.map { it.id })
        assertEquals(1, ids)
        assertFalse(model.uiState.value.isFormVisible)
    }

    /** Una regla nueva puede ser un ingreso; al editarla ya no cambia de tipo. */
    @Test fun incomeRuleKeepsItsType() = runTest {
        val repository = Rules()
        val model = RecurringExpensesViewModel(repository, Categories(), Suggestions(), clock) { "income" }
        model.showAddForm(); model.updateType(TransactionType.INCOME); model.updateAmount("1000")
        model.save(); runCurrent()
        val saved = repository.attempts.single()
        assertEquals(TransactionType.INCOME, saved.type)
        model.edit(saved); model.updateType(TransactionType.EXPENSE)
        assertEquals(TransactionType.INCOME, model.uiState.value.form.type)
    }

    /** Una regla que empieza el mes que viene se puede corregir sin adelantar su primer cargo. */
    @Test fun ruleThatHasNotStartedCanBeEdited() = runTest {
        val rule = RecurringExpense("rule", Money(1000, "EUR"), 1, LocalDate.of(2026, 10, 1), null, null, true)
        val repository = Rules(listOf(rule))
        val model = RecurringExpensesViewModel(repository, Categories(), Suggestions(), clock)
        runCurrent()
        model.edit(rule); model.updateAmount("12"); model.save(); runCurrent()
        assertEquals(rule.copy(money = Money(1200, "EUR")), repository.attempts.single())
        // Más allá de su propia fecha sigue siendo un error.
        model.edit(rule); model.updateStartDate("02/10/2026"); model.save()
        assertTrue(model.uiState.value.form.futureDate)
    }

    /** Borrar cuenta antes los movimientos, deja elegir si se borran y no hace nada sin confirmar. */
    @Test fun deleteAsksAndRespectsChoice() = runTest {
        val repository = Rules()
        val model = RecurringExpensesViewModel(repository, Categories(), Suggestions(), clock)
        val rule = RecurringExpense("rule", Money(1000, "EUR"), 1, LocalDate.of(2026, 8, 1), null, null, true, TransactionType.INCOME)
        model.requestDelete(rule); runCurrent()
        assertEquals(3, model.uiState.value.pendingDelete?.movementCount)
        assertTrue(model.uiState.value.pendingDelete!!.deleteMovements)
        model.dismissDelete()
        assertTrue(repository.deleted.isEmpty())
        model.requestDelete(rule); runCurrent()
        model.updateDeleteMovements(false); model.confirmDelete(); runCurrent()
        assertEquals(listOf("rule" to false), repository.deleted)
        assertNull(model.uiState.value.pendingDelete)
    }

    /** Dos envíos sin ejecutar la coroutine y un tercero mientras espera no producen llamadas duplicadas. */
    @Test fun doubleSubmissionAndEditsAreBlockedDuringSave() = runTest {
        val repository = Rules()
        repository.gate = CompletableDeferred()
        val model = RecurringExpensesViewModel(repository, Categories(), Suggestions(), clock) { "stable" }
        model.showAddForm(); model.updateAmount("10")
        model.save(); model.save()
        assertTrue(model.uiState.value.isSaving)
        runCurrent()
        model.save(); model.updateAmount("99"); model.dismissForm()
        assertEquals(1, repository.attempts.size)
        assertEquals("10", model.uiState.value.form.amountText)
        assertTrue(model.uiState.value.isFormVisible)
        repository.gate!!.complete(Unit); runCurrent()
        assertFalse(model.uiState.value.isSaving)
        assertEquals(1000L, repository.attempts.single().money.amountMinor)
    }

    /** Aceptar crea la regla propuesta; editarla cambia sus datos y conserva el día 31 si no se toca la fecha. */
    @Test fun suggestionIsAcceptedEditedOrDismissed() = runTest {
        val suggestions = Suggestions()
        val model = RecurringExpensesViewModel(Rules(), Categories(), suggestions, clock) { "new" }
        runCurrent()
        val suggestion = model.uiState.value.suggestions.single()
        model.acceptSuggestion(suggestion); model.acceptSuggestion(suggestion); runCurrent()
        assertEquals(listOf(suggestion.toRule("new")), suggestions.accepted)

        model.editSuggestion(suggestion)
        model.updateType(TransactionType.INCOME); model.updateAmount("15,50"); model.save(); runCurrent()
        assertEquals(suggestion.toRule("new").copy(money = Money(1550, "EUR")), suggestions.accepted.last())
        assertFalse(model.uiState.value.isFormVisible)

        model.dismissSuggestion(suggestion); runCurrent()
        assertEquals(listOf(suggestion), suggestions.dismissed)
    }

    private class Suggestions : MonthlySuggestionRepository {
        val accepted = mutableListOf<RecurringExpense>()
        val dismissed = mutableListOf<MonthlySuggestion>()
        /** Propone un cargo del día 31 cuyo último mes, junio, tiene 30 días. */
        override fun observeSuggestions(today: LocalDate, zoneId: ZoneId): Flow<List<MonthlySuggestion>> = flowOf(listOf(
            MonthlySuggestion("EUR|ficticio", Money(1299, "EUR"), 31, LocalDate.of(2026, 6, 30),
                listOf(LocalDate.of(2026, 4, 30), LocalDate.of(2026, 5, 31), LocalDate.of(2026, 6, 30)), "Ficticio", null)))
        /** Registra la regla confirmada. */
        override suspend fun accept(suggestion: MonthlySuggestion, rule: RecurringExpense, throughDate: LocalDate, zoneId: ZoneId) { accepted += rule }
        /** Registra el descarte. */
        override suspend fun dismiss(suggestion: MonthlySuggestion) { dismissed += suggestion }
    }

    private class Rules(private val stored: List<RecurringExpense> = emptyList()) : RecurringExpenseRepository {
        val attempts = mutableListOf<RecurringExpense>()
        var fail = false
        var gate: CompletableDeferred<Unit>? = null
        /** Emite las reglas ficticias indicadas, ninguna por defecto, para aislar el guardado. */
        override fun observeRules(): Flow<List<RecurringExpense>> = MutableStateFlow(stored)
        /** Registra una operación atómica y puede fallar o esperar para probar reintentos/doble envío. */
        override suspend fun saveAndGenerate(rule: RecurringExpense, throughDate: LocalDate, zoneId: ZoneId) {
            attempts += rule
            gate?.await()
            if (fail) error("injected storage failure")
        }
        /** Las operaciones separadas no deben utilizarse al guardar desde el ViewModel. */
        override suspend fun add(rule: RecurringExpense) { error("non atomic save") }
        /** No interviene en los escenarios de guardado. */
        override suspend fun deactivate(id: String) = Unit
        val deleted = mutableListOf<Pair<String, Boolean>>()
        /** Registra el borrado pedido. */
        override suspend fun delete(id: String, deleteMovements: Boolean) { deleted += id to deleteMovements }
        /** Tres movimientos ficticios ya creados. */
        override suspend fun countMovements(id: String) = 3
        /** No interviene en los escenarios de guardado. */
        override suspend fun generateDue(throughDate: LocalDate, zoneId: ZoneId) = Unit
        /** No interviene en los escenarios de guardado. */
        override suspend fun setMonthlyRecurrence(transaction: Transaction, enabled: Boolean, throughDate: LocalDate, zoneId: ZoneId) = Unit
    }

    private class Categories : CategoryRepository {
        /** Emite un catálogo ficticio vacío. */
        override fun observeCategories(): Flow<List<Category>> = flowOf(emptyList())
        /** No se usa en estas pruebas de reglas. */
        override suspend fun add(category: Category) = Unit
        /** No se usa en estas pruebas de reglas. */
        override suspend fun update(category: Category) = Unit
        /** No se usa en estas pruebas de reglas. */
        override suspend fun delete(id: String) = Unit
    }
}

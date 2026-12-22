package dev.okami.luma.ui.recurring

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import dev.okami.luma.domain.model.Category
import dev.okami.luma.domain.model.MonthlySuggestion
import dev.okami.luma.domain.model.RecurringExpense
import dev.okami.luma.domain.model.TransactionType
import dev.okami.luma.domain.repository.CategoryRepository
import dev.okami.luma.domain.repository.MonthlySuggestionRepository
import dev.okami.luma.domain.repository.RecurringExpenseRepository
import dev.okami.luma.domain.validation.AmountInputError
import dev.okami.luma.domain.validation.TransactionDateCodec
import dev.okami.luma.domain.validation.TransactionValidationResult
import dev.okami.luma.domain.validation.TransactionValidator
import dev.okami.luma.ui.common.DEFAULT_CURRENCY_CODE
import dev.okami.luma.ui.common.formatMinorForInput
import java.time.Clock
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class RecurringExpenseFormState(
    val editingId: String? = null,
    val type: TransactionType = TransactionType.EXPENSE,
    val amountText: String = "",
    val currencyCode: String = DEFAULT_CURRENCY_CODE,
    val startDateText: String,
    val descriptionText: String = "",
    val categoryId: String? = null,
    val amountError: AmountInputError? = null,
    val invalidDate: Boolean = false,
    val futureDate: Boolean = false,
    val descriptionTooLong: Boolean = false,
    /** Propuesta que se está editando antes de aceptarla, si el formulario viene de una. */
    val suggestion: MonthlySuggestion? = null,
)

data class RecurringExpensesUiState(
    val rules: List<RecurringExpense> = emptyList(),
    val suggestions: List<MonthlySuggestion> = emptyList(),
    val categories: List<Category> = emptyList(),
    val form: RecurringExpenseFormState,
    val today: LocalDate = LocalDate.now(),
    val isLoading: Boolean = true,
    val isFormVisible: Boolean = false,
    val isSaving: Boolean = false,
    val pendingDeactivateId: String? = null,
    val pendingDelete: PendingRuleDelete? = null,
    val error: Boolean = false,
)

/**
 * Borrado de una regla esperando confirmación.
 *
 * [movementCount] son los movimientos que ya creó; [deleteMovements] indica si se borran con
 * ella (lo habitual si se creó por error) o se conservan como movimientos normales.
 */
data class PendingRuleDelete(
    val rule: RecurringExpense,
    val movementCount: Int,
    val deleteMovements: Boolean = true,
)

class RecurringExpensesViewModel(
    private val repository: RecurringExpenseRepository,
    categoryRepository: CategoryRepository,
    private val suggestionRepository: MonthlySuggestionRepository,
    private val clock: Clock = Clock.systemDefaultZone(),
    private val idFactory: () -> String = { UUID.randomUUID().toString() },
) : ViewModel() {
    private val _uiState = MutableStateFlow(
        RecurringExpensesUiState(
            form = emptyForm(),
            today = LocalDate.now(clock),
        )
    )
    val uiState: StateFlow<RecurringExpensesUiState> = _uiState.asStateFlow()

    private var draftId: String? = null

    init {
        observeRules()
        observeSuggestions()
        observeCategories(categoryRepository)
    }

    /**
     * Abre un formulario vacío para una regla mensual.
     *
     * Efectos: usa hoy como primera fecha posible y descarta borradores anteriores.
     */
    fun showAddForm() {
        if (_uiState.value.isSaving) return
        draftId = null
        _uiState.update { it.copy(form = emptyForm(), isFormVisible = true) }
    }

    /**
     * Carga una regla existente sin modificar sus ocurrencias históricas.
     *
     * Entrada: regla seleccionada.
     */
    fun edit(rule: RecurringExpense) {
        if (_uiState.value.isSaving) return
        draftId = null
        _uiState.update {
            it.copy(
                form = RecurringExpenseFormState(
                    editingId = rule.id,
                    type = rule.type,
                    amountText = formatMinorForInput(
                        rule.money.amountMinor,
                        rule.money.currencyCode,
                    ),
                    currencyCode = rule.money.currencyCode,
                    startDateText = TransactionDateCodec.format(rule.startDate),
                    descriptionText = rule.description.orEmpty(),
                    categoryId = rule.categoryId,
                ),
                isFormVisible = true,
            )
        }
    }

    /**
     * Abre una propuesta en el formulario para cambiarla antes de aceptarla.
     *
     * Entrada: propuesta elegida. Efectos: no escribe nada hasta guardar.
     */
    fun editSuggestion(suggestion: MonthlySuggestion) {
        if (_uiState.value.isSaving) return
        draftId = null
        _uiState.update {
            it.copy(
                form = RecurringExpenseFormState(
                    amountText = formatMinorForInput(suggestion.money.amountMinor, suggestion.money.currencyCode),
                    currencyCode = suggestion.money.currencyCode,
                    startDateText = TransactionDateCodec.format(suggestion.lastDate),
                    descriptionText = suggestion.description.orEmpty(),
                    categoryId = suggestion.categoryId,
                    suggestion = suggestion,
                ),
                isFormVisible = true,
            )
        }
    }

    /**
     * Acepta una propuesta tal como se muestra.
     *
     * Efectos: crea su regla; el primer cargo será el siguiente al último ya apuntado.
     */
    fun acceptSuggestion(suggestion: MonthlySuggestion) =
        persist { suggestionRepository.accept(suggestion, suggestion.toRule(idFactory()), LocalDate.now(clock), clock.zone) }

    /** Descarta una propuesta; no volverá a aparecer. */
    fun dismissSuggestion(suggestion: MonthlySuggestion) = persist { suggestionRepository.dismiss(suggestion) }

    /**
     * Cierra el editor sin persistir cambios.
     *
     * Efectos: restablece el formulario recurrente.
     */
    fun dismissForm() {
        if (_uiState.value.isSaving) return
        draftId = null
        _uiState.update { it.copy(form = emptyForm(), isFormVisible = false) }
    }

    /**
     * Elige si la regla crea gastos o ingresos; solo al crearla, porque sus cuotas ya creadas
     * tienen el tipo original.
     *
     * Entrada: tipo elegido.
     */
    fun updateType(type: TransactionType) = updateForm {
        if (editingId == null && suggestion == null) copy(type = type) else this
    }

    /**
     * Actualiza el importe textual y limpia su error.
     *
     * Entrada: valor del campo.
     */
    fun updateAmount(value: String) = updateForm {
        copy(amountText = value, amountError = null)
    }

    /**
     * Actualiza la fecha inicial seleccionada por el calendario.
     *
     * Entrada: fecha visible `dd/MM/aaaa`.
     */
    fun updateStartDate(value: String) = updateForm {
        copy(startDateText = value, invalidDate = false, futureDate = false)
    }

    /**
     * Actualiza la descripción opcional de futuras ocurrencias.
     *
     * Entrada: texto actual.
     */
    fun updateDescription(value: String) = updateForm {
        copy(descriptionText = value, descriptionTooLong = false)
    }

    /**
     * Asigna o limpia la categoría opcional de la regla.
     *
     * Entrada: ID de categoría o `null`.
     */
    fun updateCategory(categoryId: String?) = updateForm {
        copy(categoryId = categoryId)
    }

    /**
     * Valida, persiste y genera las ocurrencias ya vencidas de la regla.
     *
     * Efectos: crea o actualiza la regla y nunca materializa fechas futuras.
     */
    fun save() {
        if (_uiState.value.isSaving) return
        val form = _uiState.value.form
        val existing = _uiState.value.rules.firstOrNull { it.id == form.editingId }
        val validation = TransactionValidator.validate(
            id = form.editingId ?: draftId ?: idFactory().also { draftId = it },
            type = form.type,
            amountText = form.amountText,
            currencyCode = form.currencyCode,
            dateText = form.startDateText,
            descriptionText = form.descriptionText,
            zoneId = clock.zone,
            // Una regla que aún no ha empezado se puede editar sin adelantar su primer cargo.
            today = maxOf(LocalDate.now(clock), existing?.startDate ?: LocalDate.MIN),
            categoryId = form.categoryId,
        )
        if (validation is TransactionValidationResult.Invalid) {
            _uiState.update {
                it.copy(
                    form = form.copy(
                        amountError = validation.errors.amount,
                        invalidDate = validation.errors.invalidDate,
                        futureDate = validation.errors.futureDate,
                        descriptionTooLong = validation.errors.descriptionTooLong,
                    )
                )
            }
            return
        }

        val transaction = (validation as TransactionValidationResult.Valid).transaction
        val startDate = transaction.occurredAt.atZone(clock.zone).toLocalDate()
        // Un día 31 que empieza en un mes corto se conserva mientras no se cambie la fecha.
        val original = existing?.let { it.startDate to it.dayOfMonth } ?: form.suggestion?.let { it.lastDate to it.dayOfMonth }
        val rule = RecurringExpense(
            id = transaction.id,
            money = transaction.money,
            dayOfMonth = original?.takeIf { it.first == startDate }?.second ?: startDate.dayOfMonth,
            startDate = startDate,
            description = transaction.description,
            categoryId = transaction.categoryId,
            active = existing?.active ?: true,
            type = existing?.type ?: form.type,
        )
        persist {
            // La regla y sus cuotas se confirman juntas o se revierten juntas.
            val today = LocalDate.now(clock)
            if (form.suggestion == null) repository.saveAndGenerate(rule, today, clock.zone)
            else suggestionRepository.accept(form.suggestion, rule, today, clock.zone)
            draftId = null
            _uiState.update { it.copy(form = emptyForm(), isFormVisible = false) }
        }
    }

    /**
     * Ejecuta una escritura cada vez y publica su progreso.
     *
     * Entrada: operación suspendida. Efectos: ignora envíos mientras hay otro en curso; un fallo
     * deja un error visible y conserva el formulario para reintentar.
     */
    private fun persist(write: suspend () -> Unit) {
        if (_uiState.value.isSaving) return
        _uiState.update { it.copy(isSaving = true) }
        viewModelScope.launch {
            try {
                write()
                _uiState.update { it.copy(error = false) }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                _uiState.update { it.copy(error = true) }
            } finally {
                _uiState.update { it.copy(isSaving = false) }
            }
        }
    }

    /**
     * Solicita confirmación antes de detener futuras ocurrencias.
     *
     * Entrada: identificador de regla activa.
     */
    fun requestDeactivate(id: String) {
        _uiState.update { it.copy(pendingDeactivateId = id) }
    }

    /**
     * Cancela la desactivación pendiente.
     *
     * Efectos: mantiene la regla activa.
     */
    fun dismissDeactivate() {
        _uiState.update { it.copy(pendingDeactivateId = null) }
    }

    /**
     * Desactiva la regla confirmada conservando su histórico.
     *
     * Efectos: actualiza la regla mediante una coroutine cancelable.
     */
    fun confirmDeactivate() {
        val id = _uiState.value.pendingDeactivateId ?: return
        viewModelScope.launch {
            try {
                repository.deactivate(id)
                _uiState.update { it.copy(pendingDeactivateId = null, error = false) }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                _uiState.update { it.copy(pendingDeactivateId = null, error = true) }
            }
        }
    }

    /**
     * Prepara el borrado de una regla contando antes sus movimientos para explicarlo.
     *
     * Entrada: regla elegida. Efectos: abre el diálogo de confirmación.
     */
    fun requestDelete(rule: RecurringExpense) {
        viewModelScope.launch {
            try {
                val count = repository.countMovements(rule.id)
                _uiState.update { it.copy(pendingDelete = PendingRuleDelete(rule, count)) }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                _uiState.update { it.copy(error = true) }
            }
        }
    }

    /** Elige si se borran también los movimientos ya creados por la regla. */
    fun updateDeleteMovements(delete: Boolean) {
        _uiState.update { state -> state.copy(pendingDelete = state.pendingDelete?.copy(deleteMovements = delete)) }
    }

    /** Cierra el diálogo de borrado sin cambios. */
    fun dismissDelete() {
        _uiState.update { it.copy(pendingDelete = null) }
    }

    /**
     * Borra la regla confirmada y, si se eligió, sus movimientos.
     *
     * Efectos: escritura atómica en el repositorio; un fallo se muestra sin perder datos.
     */
    fun confirmDelete() {
        val pending = _uiState.value.pendingDelete ?: return
        viewModelScope.launch {
            try {
                repository.delete(pending.rule.id, pending.deleteMovements)
                _uiState.update { it.copy(pendingDelete = null, error = false) }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                _uiState.update { it.copy(pendingDelete = null, error = true) }
            }
        }
    }

    /**
     * Oculta el mensaje de error recuperable.
     *
     * Efectos: cambia solo el estado visible.
     */
    fun dismissError() {
        _uiState.update { it.copy(error = false) }
    }

    /**
     * Mantiene las reglas sincronizadas con Room.
     *
     * Efectos: publica la lista y completa la carga inicial.
     */
    private fun observeRules() {
        viewModelScope.launch {
            repository.observeRules()
                .catch { cause ->
                    if (cause is CancellationException) throw cause
                    _uiState.update { it.copy(isLoading = false, error = true) }
                }
                .collect { rules ->
                    _uiState.update { it.copy(rules = rules, isLoading = false) }
                }
        }
    }

    /**
     * Mantiene al día los gastos que parecen mensuales.
     *
     * Efectos: publica las propuestas; un fallo de lectura no impide usar las reglas.
     */
    private fun observeSuggestions() {
        viewModelScope.launch {
            suggestionRepository.observeSuggestions(LocalDate.now(clock), clock.zone)
                .catch { cause ->
                    if (cause is CancellationException) throw cause
                    _uiState.update { it.copy(error = true) }
                }
                .collect { suggestions -> _uiState.update { it.copy(suggestions = suggestions) } }
        }
    }

    /**
     * Mantiene disponibles las categorías opcionales de cada regla.
     *
     * Entrada: repositorio local de categorías.
     */
    private fun observeCategories(categoryRepository: CategoryRepository) {
        viewModelScope.launch {
            categoryRepository.observeCategories()
                .catch { cause ->
                    if (cause is CancellationException) throw cause
                    _uiState.update { it.copy(error = true) }
                }
                .collect { categories ->
                    _uiState.update { it.copy(categories = categories) }
                }
        }
    }

    /**
     * Aplica una transformación inmutable al formulario recurrente.
     *
     * Entrada: transformación de estado.
     */
    private fun updateForm(
        transform: RecurringExpenseFormState.() -> RecurringExpenseFormState,
    ) {
        if (_uiState.value.isSaving) return
        _uiState.update { it.copy(form = it.form.transform()) }
    }

    /**
     * Crea el formulario inicial con la fecha de hoy.
     *
     * Salida: borrador recurrente vacío y determinista mediante [clock].
     */
    private fun emptyForm() = RecurringExpenseFormState(
        startDateText = TransactionDateCodec.format(LocalDate.now(clock)),
    )

    companion object {
        /**
         * Construye la factory manual del gestor de recurrencias.
         *
         * Entradas: repositorios de reglas, categorías y propuestas.
         * Salida: factory que solo construye [RecurringExpensesViewModel]; rechaza otras clases.
         */
        fun factory(
            repository: RecurringExpenseRepository,
            categoryRepository: CategoryRepository,
            suggestionRepository: MonthlySuggestionRepository,
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer { RecurringExpensesViewModel(repository, categoryRepository, suggestionRepository) }
        }
    }
}

package dev.okami.luma.ui.categories

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import dev.okami.luma.domain.model.Category
import dev.okami.luma.domain.model.MAX_CATEGORY_EMOJI_CODE_POINTS
import dev.okami.luma.domain.model.MAX_CATEGORY_NAME_LENGTH
import dev.okami.luma.domain.repository.CategoryRepository
import dev.okami.luma.domain.validation.AmountInputError
import dev.okami.luma.domain.validation.AmountParseResult
import dev.okami.luma.domain.validation.MoneyInputParser
import dev.okami.luma.ui.common.DEFAULT_CURRENCY_CODE
import dev.okami.luma.ui.common.formatMinorForInput
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class CategoryFormState(
    val editingId: String? = null,
    val name: String = "",
    val emoji: String = "🍎",
    val limitText: String = "",
    val limitCurrency: String = DEFAULT_CURRENCY_CODE,
    val invalidName: Boolean = false,
    val invalidEmoji: Boolean = false,
    val limitError: AmountInputError? = null,
)

data class CategoriesUiState(
    val categories: List<Category> = emptyList(),
    val form: CategoryFormState = CategoryFormState(),
    val isFormVisible: Boolean = false,
    val pendingDeleteId: String? = null,
    val isLoading: Boolean = true,
    val error: Boolean = false,
)

class CategoriesViewModel(
    private val categoryRepository: CategoryRepository,
    private val idFactory: () -> String = { UUID.randomUUID().toString() },
) : ViewModel() {
    private val _uiState = MutableStateFlow(CategoriesUiState())
    val uiState: StateFlow<CategoriesUiState> = _uiState.asStateFlow()

    init {
        observeCategories()
    }

    /**
     * Abre un formulario limpio para una categoría personalizada.
     *
     * Efectos: descarta valores anteriores y muestra el diálogo.
     */
    fun showAddForm() {
        _uiState.update { it.copy(form = CategoryFormState(), isFormVisible = true) }
    }

    /**
     * Carga una categoría existente para editarla.
     *
     * Entrada: categoría seleccionada.
     * Efectos: publica sus campos en el formulario.
     */
    fun edit(category: Category) {
        _uiState.update {
            it.copy(
                form = CategoryFormState(
                    category.id, category.name, category.emoji,
                    limitText = category.monthlyLimit?.let { limit -> formatMinorForInput(limit.amountMinor, limit.currencyCode) }.orEmpty(),
                    limitCurrency = category.monthlyLimit?.currencyCode ?: DEFAULT_CURRENCY_CODE,
                ),
                isFormVisible = true,
            )
        }
    }

    /**
     * Cierra el formulario sin persistir cambios.
     *
     * Efectos: restablece el borrador.
     */
    fun dismissForm() {
        _uiState.update { it.copy(form = CategoryFormState(), isFormVisible = false) }
    }

    /**
     * Actualiza el nombre del borrador y limpia su error.
     *
     * Entrada: texto actual.
     */
    fun updateName(name: String) {
        _uiState.update { it.copy(form = it.form.copy(name = name, invalidName = false)) }
    }

    /**
     * Actualiza el emoji del borrador y limpia su error.
     *
     * Entrada: texto Unicode actual.
     */
    fun updateEmoji(emoji: String) {
        _uiState.update { it.copy(form = it.form.copy(emoji = emoji, invalidEmoji = false)) }
    }

    /**
     * Actualiza el límite mensual del borrador y limpia su error.
     *
     * Entrada: importe escrito; vacío significa sin límite.
     */
    fun updateLimit(limit: String) {
        _uiState.update { it.copy(form = it.form.copy(limitText = limit, limitError = null)) }
    }

    /**
     * Valida y persiste una categoría nueva o editada.
     *
     * Efectos: muestra errores locales o ejecuta la operación suspendida correspondiente.
     */
    fun save() {
        val form = _uiState.value.form
        val name = form.name.trim()
        val emoji = form.emoji.trim()
        val invalidName = name.isEmpty() || name.length > MAX_CATEGORY_NAME_LENGTH
        val invalidEmoji = emoji.isEmpty() ||
            emoji.codePointCount(0, emoji.length) > MAX_CATEGORY_EMOJI_CODE_POINTS
        // El límite es opcional: solo se interpreta si hay algo escrito.
        val limit = form.limitText.takeIf { it.isNotBlank() }?.let { MoneyInputParser.parse(it, form.limitCurrency) }
        val limitError = (limit as? AmountParseResult.Invalid)?.error
        if (invalidName || invalidEmoji || limitError != null) {
            _uiState.update {
                it.copy(form = form.copy(invalidName = invalidName, invalidEmoji = invalidEmoji, limitError = limitError))
            }
            return
        }

        val existing = _uiState.value.categories.firstOrNull { it.id == form.editingId }
        val category = Category(
            id = form.editingId ?: idFactory(),
            name = name,
            emoji = emoji,
            isDefault = existing?.isDefault ?: false,
            monthlyLimit = (limit as? AmountParseResult.Valid)?.money,
        )
        viewModelScope.launch {
            try {
                // 1. El ID del formulario decide si se inserta o actualiza.
                if (form.editingId == null) categoryRepository.add(category)
                else categoryRepository.update(category)
                _uiState.update {
                    it.copy(form = CategoryFormState(), isFormVisible = false, error = false)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                // 2. El fallo incluye duplicados sin exponer detalles de SQLite.
                _uiState.update { it.copy(error = true) }
            }
        }
    }

    /**
     * Solicita confirmación para eliminar una categoría.
     *
     * Entrada: identificador seleccionado.
     */
    fun requestDelete(id: String) {
        _uiState.update { it.copy(pendingDeleteId = id) }
    }

    /**
     * Cancela la eliminación pendiente.
     *
     * Efectos: conserva categoría y movimientos.
     */
    fun dismissDelete() {
        _uiState.update { it.copy(pendingDeleteId = null) }
    }

    /**
     * Elimina la categoría confirmada y deja sus referencias sin categoría.
     *
     * Efectos: delega la operación atómica al repositorio.
     */
    fun confirmDelete() {
        val id = _uiState.value.pendingDeleteId ?: return
        viewModelScope.launch {
            try {
                categoryRepository.delete(id)
                _uiState.update {
                    it.copy(pendingDeleteId = null, error = false)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                _uiState.update { it.copy(pendingDeleteId = null, error = true) }
            }
        }
    }

    /**
     * Descarta el error visible después de que el usuario lo lea.
     *
     * Efectos: actualiza solo la bandera de error.
     */
    fun dismissError() {
        _uiState.update { it.copy(error = false) }
    }

    /**
     * Mantiene el catálogo de UI sincronizado con Room.
     *
     * Efectos: publica categorías y finaliza el estado de carga inicial.
     */
    private fun observeCategories() {
        viewModelScope.launch {
            categoryRepository.observeCategories()
                .catch { cause ->
                    if (cause is CancellationException) throw cause
                    _uiState.update { it.copy(isLoading = false, error = true) }
                }
                .collect { categories ->
                    _uiState.update { it.copy(categories = categories, isLoading = false) }
                }
        }
    }

    companion object {
        /**
         * Crea la factory de categorías para la composición manual de dependencias.
         *
         * Entrada: repositorio local de categorías.
         * Salida: factory que solo construye [CategoriesViewModel]; rechaza otras clases.
         */
        fun factory(categoryRepository: CategoryRepository): ViewModelProvider.Factory = viewModelFactory {
            initializer { CategoriesViewModel(categoryRepository) }
        }
    }
}

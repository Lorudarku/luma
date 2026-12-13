package dev.okami.luma.ui.explorer

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.cachedIn
import dev.okami.luma.domain.model.*
import dev.okami.luma.domain.repository.CategoryRepository
import dev.okami.luma.domain.repository.ExplorerRepository
import dev.okami.luma.domain.repository.SavedFilter
import java.math.BigDecimal
import java.time.Clock
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

data class ExplorerSummary(val rows: List<AggregateRow> = emptyList(), val dashboards: List<ExplorerDashboard> = emptyList(), val loading: Boolean = true, val error: Boolean = false)

/** Fuente compartida de filtros, páginas y agregados; no conserva movimientos del histórico completo. */
@OptIn(ExperimentalCoroutinesApi::class)
class ExplorerViewModel(private val repository: ExplorerRepository, categories: CategoryRepository,
    private val clock: Clock = Clock.systemDefaultZone()) : ViewModel() {
    private val mutableFilter = MutableStateFlow(TransactionFilter(start = LocalDate.now(clock).withDayOfMonth(1), end = LocalDate.now(clock), period = StatisticsPeriod.MONTH))
    val filter = mutableFilter.asStateFlow()
    val today: LocalDate get() = LocalDate.now(clock)
    private val mutableError = MutableStateFlow(false)
    /** Selección vigente antes de abrir el detalle de una categoría; se restaura al cerrarlo. */
    private var filterBeforeCategoryFocus: TransactionFilter? = null
    val error = mutableError.asStateFlow()
    val catalog = categories.observeCategories().recoverReadError().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val currencies = repository.currencies().recoverReadError().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val saved = repository.saved().recoverReadError().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** Convierte fallos de lectura en un estado visible; conserva la cancelación de la sesión. */
    private fun <T> Flow<List<T>>.recoverReadError(): Flow<List<T>> = catch { cause ->
        if (cause is CancellationException) throw cause
        mutableError.value = true
        emit(emptyList())
    }

    val pages = filter.flatMapLatest { selected ->
        Pager(PagingConfig(pageSize = 40, initialLoadSize = 40, enablePlaceholders = false)) {
            repository.pages(selected, clock.zone)
        }.flow
    }.cachedIn(viewModelScope)

    val summary = filter.flatMapLatest { selected ->
        combine(
            repository.aggregates(selected, clock.zone),
            repository.aggregates(TransactionFilter(currencies = selected.currencies, end = today), clock.zone),
            repository.aggregates(previousFilter(selected, today), clock.zone),
        ) { rows, history, previous ->
            val dashboards = (rows + history).map { it.currencyCode }.distinct().sorted().map { currency ->
                calculateExplorerDashboard(rows, history, previous, selected, currency, today)
            }
            ExplorerSummary(rows, dashboards, loading = false)
        }
            .onStart { emit(ExplorerSummary()) }
            .catch { cause ->
                if (cause is CancellationException) throw cause
                emit(ExplorerSummary(loading = false, error = true))
            }
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), ExplorerSummary())

    /** Aplica una selección validada a todas las pantallas; nunca publica fechas futuras. */
    fun apply(value: TransactionFilter) {
        require(value.end == null || value.end <= today)
        require(value.start == null || value.start <= today)
        mutableFilter.value = value
    }

    /** Valida fechas e importes del borrador; devuelve false sin alterar la selección ante error. */
    fun applyDraft(draft: TransactionFilter, start: String, end: String, min: String, max: String): Boolean = try {
        val formatter = DateTimeFormatter.ofPattern("dd/MM/uuuu").withResolverStyle(ResolverStyle.STRICT)
        val currency = draft.currencies.singleOrNull()
        apply(draft.copy(start = start.takeIf { it.isNotBlank() }?.let { LocalDate.parse(it, formatter) },
            end = end.takeIf { it.isNotBlank() }?.let { LocalDate.parse(it, formatter) },
            minimum = parseLimit(min, currency), maximum = parseLimit(max, currency)))
        true
    } catch (_: Exception) { false }

    /** Convierte un límite no negativo sin redondear ni aceptar separadores de miles ambiguos. */
    private fun parseLimit(text: String, currency: String?): Long? {
        if (text.isBlank()) return null
        require(text.trim().matches(Regex("[0-9]+([.,][0-9]+)?")))
        val digits = currencyScale(requireNotNull(currency))
        val decimal = BigDecimal(text.trim().replace(',', '.'))
        require(digits in 0..9 && decimal.scale() <= digits)
        return decimal.movePointRight(digits).longValueExact().also { require(it >= 0) }
    }

    /** Retira criterios y muestra todo el histórico hasta hoy. */
    fun clear() { mutableFilter.value = TransactionFilter(end = today) }

    /** Guarda en SQLCipher un filtro con nombre visible; errores recuperables sin logs sensibles. */
    fun save(name: String) {
        if (name.trim().length !in 1..40) { mutableError.value = true; return }
        val selected = SavedFilter(name.trim(), filter.value)
        viewModelScope.launch {
            try { repository.save(selected) }
            catch (error: CancellationException) { throw error }
            catch (_: Exception) { mutableError.value = true }
        }
    }

    /** Restaura un filtro cifrado después de validarlo y limita fechas a hoy. */
    fun load(saved: SavedFilter) {
        try { apply(saved.filter) }
        catch (_: Exception) { mutableError.value = true }
    }

    /** Elimina una preferencia elegida sin afectar a movimientos. */
    fun delete(name: String) {
        viewModelScope.launch {
            try { repository.delete(name) }
            catch (error: CancellationException) { throw error }
            catch (_: Exception) { mutableError.value = true }
        }
    }

    /** Descarta un error de preferencias después de mostrarlo. */
    fun dismissError() { mutableError.value = false }

    /** Acota el contexto a una categoría; los demás criterios continúan activos. */
    fun category(id: String?) { apply(filter.value.copy(categoryIds = setOfNotNull(id), uncategorized = id == null, types = setOf(TransactionType.EXPENSE))) }

    /**
     * Acota la selección al intervalo representado por una barra de flujo.
     *
     * Entradas: panel de la moneda mostrada y fecha final de la barra elegida.
     * Efectos: publica un filtro de rango personalizado en esa moneda, compartido por todas las pantallas.
     * Pasos: 1) localiza la barra; 2) su inicio es el día siguiente a la barra anterior o, para la
     * primera, el inicio del filtro actual; 3) aplica el rango sin periodo natural.
     */
    fun drillDownToInterval(dashboard: ExplorerDashboard, date: LocalDate) {
        val current = filter.value
        // 1-2. Las barras son cierres consecutivos: cada una cubre desde el cierre anterior.
        val index = dashboard.flow.indexOfFirst { it.date == date }
        val start = if (index > 0) dashboard.flow[index - 1].date.plusDays(1)
        else current.start ?: dashboard.flow.firstOrNull()?.date ?: date
        // 3. Un rango explícito deja de desplazarse como semana, mes o año.
        apply(current.copy(start = start, end = date, currencies = setOf(dashboard.currency), period = null))
    }

    /**
     * Acota la selección a los gastos de una categoría en una moneda.
     *
     * Entradas: moneda mostrada y categoría, o `null` para los gastos sin categoría.
     * Efectos: conserva fechas y demás criterios, y publica el filtro resultante.
     */
    fun drillDownToCategory(currency: String, categoryId: String?) {
        apply(filter.value.copy(currencies = setOf(currency), categoryIds = setOfNotNull(categoryId),
            uncategorized = categoryId == null, types = setOf(TransactionType.EXPENSE)))
    }

    /**
     * Abre el contexto de una categoría recordando la selección anterior.
     *
     * Entrada: categoría elegida en el resumen.
     * Efectos: guarda el filtro vigente solo la primera vez y acota a esa categoría. Al vivir en el
     * ViewModel, la selección anterior sobrevive a rotaciones.
     */
    fun focusCategory(id: String) {
        if (filterBeforeCategoryFocus == null) filterBeforeCategoryFocus = filter.value
        category(id)
    }

    /**
     * Cierra el contexto de categoría y restaura la selección guardada, si existe.
     *
     * Efectos: publica el filtro anterior y olvida la copia guardada.
     */
    fun clearCategoryFocus() {
        filterBeforeCategoryFocus?.let { apply(it) }
        filterBeforeCategoryFocus = null
    }

    /**
     * Cambia la escala del periodo (semana, mes, año o todo el histórico) sin perder el contexto.
     *
     * Entrada: escala natural, o `null` para todo el histórico hasta hoy.
     * Efectos: publica un rango que contiene el final de la selección actual (o hoy) y conserva
     * los demás criterios; nunca termina después de hoy.
     */
    fun selectScale(period: StatisticsPeriod?) {
        val current = filter.value
        if (period == null) {
            apply(current.copy(start = null, end = today, period = null))
            return
        }
        // El ancla es el final visible para que «mes» tras ver una semana muestre ese mismo mes.
        val anchor = (current.end ?: today).coerceAtMost(today)
        val (start, end) = periodRange(period, anchor)
        apply(current.copy(start = start, end = end.coerceAtMost(today), period = period))
    }

    /** Desplaza un rango completo manteniendo su longitud; rechaza todo avance al futuro. */
    fun shift(direction: Int) {
        val f = filter.value
        val next = shiftedRange(f, direction, today)
        if (next.first <= today) apply(f.copy(start = next.first, end = next.second.coerceAtMost(today)))
    }

    companion object {
        /**
         * Crea la factory del explorador para el propietario de ViewModels de la sesión.
         *
         * Entradas: repositorios de consultas del explorador y de categorías.
         * Salida: factory que solo construye [ExplorerViewModel]; no conserva datos tras bloquear.
         */
        fun factory(repository: ExplorerRepository, categories: CategoryRepository): ViewModelProvider.Factory =
            viewModelFactory { initializer { ExplorerViewModel(repository, categories) } }
    }
}

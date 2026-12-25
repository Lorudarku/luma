package dev.okami.luma.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.okami.luma.R
import dev.okami.luma.domain.model.Category
import dev.okami.luma.domain.model.CategoryLimitStatus
import dev.okami.luma.domain.model.ExplorerDashboard
import dev.okami.luma.domain.model.RecurringExpense
import dev.okami.luma.domain.model.TransactionType
import dev.okami.luma.domain.model.SpendingHistory
import dev.okami.luma.domain.model.SpendingPace
import dev.okami.luma.domain.model.StatisticsPeriod
import dev.okami.luma.domain.model.TransactionFilter
import dev.okami.luma.domain.model.nextOccurrenceDate
import dev.okami.luma.ui.common.LumaCard
import dev.okami.luma.ui.common.SectionHeader
import dev.okami.luma.ui.common.formatMoneyDisplay
import dev.okami.luma.ui.common.formatPeriodLabel
import dev.okami.luma.ui.common.formatSignedMoney
import dev.okami.luma.ui.explorer.ActiveFilterChips
import dev.okami.luma.ui.explorer.ChartLegend
import dev.okami.luma.ui.explorer.CurrencySelector
import dev.okami.luma.ui.explorer.ExplorerViewModel
import dev.okami.luma.ui.explorer.PaceChart
import dev.okami.luma.ui.explorer.PeriodHeader
import dev.okami.luma.ui.explorer.SpendingBarsChart
import dev.okami.luma.ui.explorer.chartFraction
import dev.okami.luma.ui.recurring.RecurringExpensesViewModel
import dev.okami.luma.ui.recurring.SuggestionActions
import dev.okami.luma.ui.recurring.SuggestionCard
import dev.okami.luma.ui.theme.LumaThemeTokens
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale

/** Número máximo de filas en las tarjetas de resumen de Inicio. */
private const val HOME_PREVIEW_ROWS = 3

/** Acciones de navegación que la app entrega a Inicio; sin asistente en este móvil, la suya es `null`. */
class HomeActions(
    val onOpenSettings: () -> Unit,
    val onOpenFilters: () -> Unit,
    val onOpenTransactions: () -> Unit,
    val onManageRecurring: () -> Unit,
    val onOpenAssistant: (() -> Unit)?,
    val onAdd: () -> Unit,
)

/**
 * Pantalla de inicio: cuánto tienes, cómo va el periodo y en qué se va el dinero, en frases.
 *
 * Entradas: explorador (periodo y panel), mensualidades, acciones de navegación y modificador.
 * Salida: lista de tarjetas que se leen de arriba abajo sin porcentajes: dinero actual, resultado
 * del periodo, límites del mes, ritmo de gasto (semana o mes) o gasto por meses (año o todo),
 * categorías y pagos.
 * Pasos: 1) cabecera y periodo; 2) moneda y estados; 3) tarjetas del panel; 4) gastos que parecen
 * mensuales, de uno en uno, y próximos pagos.
 */
@Composable
fun HomeScreen(
    explorer: ExplorerViewModel,
    recurring: RecurringExpensesViewModel,
    actions: HomeActions,
    modifier: Modifier = Modifier,
) {
    val summary by explorer.summary.collectAsStateWithLifecycle()
    val filter by explorer.filter.collectAsStateWithLifecycle()
    val categories by explorer.catalog.collectAsStateWithLifecycle()
    val limits by explorer.limits.collectAsStateWithLifecycle()
    val recurringState by recurring.uiState.collectAsStateWithLifecycle()
    var currency by remember { mutableStateOf<String?>(null) }
    val dashboard = summary.dashboards.firstOrNull { it.currency == currency } ?: summary.dashboards.firstOrNull()
    val today = explorer.today
    val upcoming = remember(recurringState.rules, today) {
        recurringState.rules.mapNotNull { rule -> nextOccurrenceDate(rule, today)?.let { rule to it } }
            .sortedBy { it.second }.take(HOME_PREVIEW_ROWS)
    }
    val categoryOf = { id: String? -> categories.firstOrNull { it.id == id } }

    LazyColumn(
        modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 1. Identidad, ajustes y periodo compartido.
        item { HomeTopBar(actions.onOpenSettings, actions.onOpenAssistant) }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PeriodHeader(explorer, actions.onOpenFilters)
                ActiveFilterChips(explorer)
            }
        }
        // 2. Nunca se mezclan monedas.
        if (summary.dashboards.size > 1) item {
            CurrencySelector(summary.dashboards.map { it.currency }, dashboard?.currency) { currency = it }
        }
        if (summary.loading) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        if (summary.error) item { Text(stringResource(R.string.explore_error), color = MaterialTheme.colorScheme.error) }
        if (!summary.loading && dashboard == null) item { EmptyHome(actions.onAdd) }
        // 3. De lo general (cuánto tienes) a lo concreto (en qué se ha ido).
        if (dashboard != null) {
            item { NowCard(dashboard) }
            item { ResultCard(dashboard, filter, today) }
            // «Este mes» solo tiene sentido si el periodo visible incluye hoy.
            val current = limits.filter { it.limit.currencyCode == dashboard.currency }
            if (current.isNotEmpty() && filter.end.let { it == null || it >= today }) item {
                LimitsCard(current) { status ->
                    explorer.showLimitMovements(status)
                    actions.onOpenTransactions()
                }
            }
            dashboard.pace?.let { pace -> item { PaceCard(pace, dashboard.currency, today) } }
            dashboard.history?.let { history ->
                item { HistoryCard(history, dashboard.currency) { date -> explorer.showPeriod(if (history.byYear) StatisticsPeriod.YEAR else StatisticsPeriod.MONTH, date) } }
            }
            if (dashboard.categoryExpenses.isNotEmpty()) item {
                CategoriesCard(dashboard, categoryOf) { id ->
                    explorer.drillDownToCategory(dashboard.currency, id)
                    actions.onOpenTransactions()
                }
            }
        }
        // 4. Lo que viene: primero lo que espera una respuesta.
        recurringState.suggestions.firstOrNull()?.let { suggestion ->
            item {
                if (recurringState.error) Text(stringResource(R.string.recurring_save_error), color = MaterialTheme.colorScheme.error)
                SuggestionCard(suggestion, categoryOf(suggestion.categoryId)?.let { "${it.emoji} ${it.name}" }, recurringState.isSaving,
                    SuggestionActions(recurring::acceptSuggestion, onEdit = {
                        // El formulario vive en la página de mensuales.
                        recurring.editSuggestion(it)
                        actions.onManageRecurring()
                    }, recurring::dismissSuggestion))
            }
        }
        if (upcoming.isNotEmpty()) item { UpcomingCard(upcoming, categoryOf, today, actions.onManageRecurring) }
    }
}

/**
 * Cabecera de Inicio: nombre de la app y accesos al asistente y a Ajustes.
 *
 * Entradas: acción que abre Ajustes (mensualidades, categorías, tema, seguridad y copias) y la que
 * abre el asistente, o `null` para no mostrar su botón donde no puede funcionar.
 */
@Composable
internal fun HomeTopBar(onOpenSettings: () -> Unit, onOpenAssistant: (() -> Unit)?) {
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f).semantics { heading() })
        if (onOpenAssistant != null) IconButton(onClick = onOpenAssistant) {
            Icon(painterResource(R.drawable.ic_assistant), contentDescription = stringResource(R.string.assistant_open))
        }
        IconButton(onClick = onOpenSettings) {
            Icon(painterResource(R.drawable.ic_settings), contentDescription = stringResource(R.string.settings_open))
        }
    }
}

/**
 * Lo que tienes hoy en la moneda mostrada: la cifra más importante, la primera.
 *
 * Entrada: panel de una moneda. No depende del periodo ni de los filtros.
 */
@Composable
private fun NowCard(data: ExplorerDashboard) {
    LumaCard(Modifier.fillMaxWidth(), contentPadding = PaddingValues(20.dp)) {
        Text(stringResource(R.string.home_now_title), style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(formatMoneyDisplay(data.balanceNow, data.currency), style = MaterialTheme.typography.displaySmall,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(stringResource(R.string.home_now_hint), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/**
 * Resultado del periodo visible: lo que ha entrado, lo que ha salido y la diferencia explicada.
 *
 * Entradas: panel, filtro visible y hoy.
 * Pasos: 1) título con el periodo («Diciembre 2026, hasta hoy»); 2) entradas, salidas y resultado;
 * 3) una frase que dice qué significa el resultado.
 */
@Composable
private fun ResultCard(data: ExplorerDashboard, filter: TransactionFilter, today: LocalDate) {
    val finance = LumaThemeTokens.financeColors
    // 1. El título nombra el periodo y si todavía está en curso.
    val label = formatPeriodLabel(filter.start, filter.end ?: today, filter.period, stringResource(R.string.explore_all))
    val title = when {
        filter.start == null -> stringResource(R.string.home_result_all)
        filter.period != null && filter.end != null && filter.end >= today -> stringResource(R.string.home_result_to_date, label)
        else -> label
    }
    LumaCard(Modifier.fillMaxWidth(), contentPadding = PaddingValues(20.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
        // 2. Tres filas, con signo y color; el signo basta sin color.
        AmountRow(stringResource(R.string.home_came_in), formatSignedMoney(data.income, data.currency), finance.income)
        AmountRow(stringResource(R.string.home_went_out), formatSignedMoney(-data.expense, data.currency), finance.expense)
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        AmountRow(stringResource(R.string.home_result), formatSignedMoney(data.net, data.currency), MaterialTheme.colorScheme.onSurface, bold = true)
        // 3. Qué significa, en una frase.
        val amount = formatMoneyDisplay(kotlin.math.abs(data.net), data.currency)
        Text(when {
            data.net < 0 -> stringResource(R.string.home_result_negative, amount)
            data.net > 0 -> stringResource(R.string.home_result_positive, amount)
            else -> stringResource(R.string.home_result_even)
        }, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/**
 * Fila etiqueta-importe alineada a los extremos.
 *
 * Entradas: etiqueta, importe ya formateado, color del importe y si va en negrita.
 */
@Composable
private fun AmountRow(label: String, amount: String, color: Color, bold: Boolean = false) {
    val weight = if (bold) FontWeight.SemiBold else null
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyLarge, fontWeight = weight, modifier = Modifier.weight(1f))
        Text(amount, style = MaterialTheme.typography.titleMedium, color = color, fontWeight = weight)
    }
}

/**
 * Cuánto queda este mes en cada categoría con límite, en frases y en dinero.
 *
 * Entradas: límites, primero los más justos, y acción al tocar uno (abre sus movimientos del mes).
 * La barra solo acompaña: se llena con lo gastado y cambia de color al pasarse.
 */
@Composable
private fun LimitsCard(limits: List<CategoryLimitStatus>, onOpen: (CategoryLimitStatus) -> Unit) {
    LumaCard(Modifier.fillMaxWidth(), contentPadding = PaddingValues(20.dp)) {
        Text(stringResource(R.string.limits_title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
        limits.forEach { status ->
            val currency = status.limit.currencyCode
            val amount = formatMoneyDisplay(kotlin.math.abs(status.remaining), currency)
            val sentence = when {
                status.remaining > 0 -> stringResource(R.string.limit_left, amount, status.category.name)
                status.remaining < 0 -> stringResource(R.string.limit_exceeded, amount, status.category.name)
                else -> stringResource(R.string.limit_reached, status.category.name)
            }
            Column(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).clickable { onOpen(status) }.padding(vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("${status.category.emoji} $sentence", style = MaterialTheme.typography.bodyLarge)
                ProportionBar(chartFraction(status.spent, 0, status.limit.amountMinor),
                    if (status.remaining < 0) LumaThemeTokens.financeColors.expense else MaterialTheme.colorScheme.primary)
                Text(stringResource(R.string.limit_spent, formatMoneyDisplay(status.spent, currency), formatMoneyDisplay(status.limit.amountMinor, currency)),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/**
 * ¿Gastas más de lo normal? Gasto de la semana o el mes frente a lo habitual, con gráfica.
 *
 * Entradas: ritmo de gasto, moneda y hoy.
 * Pasos: 1) frase con lo gastado y lo habitual hasta el mismo día; 2) píldora con la diferencia
 * en dinero; 3) gráfica con ejes, leyenda y de dónde sale «lo habitual».
 */
@Composable
private fun PaceCard(pace: SpendingPace, currency: String, today: LocalDate) {
    val locale = Locale.getDefault()
    val week = pace.period == StatisticsPeriod.WEEK
    val spent = formatMoneyDisplay(pace.spent, currency)
    val typical = pace.typicalToDate
    LumaCard(Modifier.fillMaxWidth(), contentPadding = PaddingValues(20.dp)) {
        Text(stringResource(R.string.pace_title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
        // 1. La comparación, en palabras.
        val sentence = when {
            typical == null -> stringResource(R.string.pace_spent_only, spent)
            pace.inProgress && week -> stringResource(R.string.pace_week_to_date, spent,
                today.dayOfWeek.getDisplayName(TextStyle.FULL, locale), formatMoneyDisplay(typical, currency))
            pace.inProgress -> stringResource(R.string.pace_month_to_date, spent, pace.elapsed.toString(), formatMoneyDisplay(typical, currency))
            week -> stringResource(R.string.pace_week_done, spent, formatMoneyDisplay(typical, currency))
            else -> stringResource(R.string.pace_month_done, spent, formatMoneyDisplay(typical, currency))
        }
        Text(sentence, style = MaterialTheme.typography.bodyLarge)
        // 2. La diferencia en dinero: más gasto que de costumbre es la mala noticia.
        if (typical != null) DifferencePill(pace.spent - typical, currency)
        else Text(stringResource(if (week) R.string.pace_no_reference_week else R.string.pace_no_reference_month),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        // 3. Gráfica con ejes y su explicación.
        val shortDate = DateTimeFormatter.ofPattern("d MMM", locale)
        PaceChart(
            pace, currency,
            dayLabel = { day ->
                when {
                    week -> pace.start.plusDays(day.toLong()).dayOfWeek.getDisplayName(TextStyle.NARROW, locale)
                    day == pace.days - 1 -> pace.start.plusDays(day.toLong()).format(shortDate)
                    day % 7 == 0 && pace.days - 1 - day >= 4 -> (day + 1).toString()
                    else -> null
                }
            },
            selectedText = { day ->
                val date = pace.start.plusDays(day.toLong()).format(shortDate)
                val amount = formatMoneyDisplay(pace.current.getOrElse(day) { 0 }, currency)
                pace.typical.getOrNull(day)?.let { stringResource(R.string.pace_selected, date, amount, formatMoneyDisplay(it, currency)) }
                    ?: stringResource(R.string.pace_selected_only, date, amount)
            },
            description = typical?.let { stringResource(R.string.pace_chart_description, spent, formatMoneyDisplay(it, currency)) }
                ?: stringResource(R.string.pace_chart_description_only, spent),
            modifier = Modifier.padding(top = 4.dp),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            ChartLegend(MaterialTheme.colorScheme.primary, false, stringResource(if (week) R.string.pace_this_week else R.string.pace_this_month))
            if (typical != null) ChartLegend(MaterialTheme.colorScheme.onSurfaceVariant, true, stringResource(R.string.pace_usual))
        }
        if (typical != null) Text(referenceText(pace), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/**
 * Explica de qué periodos sale «lo habitual».
 *
 * Entrada: ritmo con al menos un periodo de referencia.
 * Salida: «la media de tus 3 meses anteriores de 2026…» o «…de tus últimos 2 meses…».
 */
@Composable
private fun referenceText(pace: SpendingPace): String {
    val count = pace.referencePeriods
    val week = pace.period == StatisticsPeriod.WEEK
    return when {
        pace.sameYear && week -> pluralStringResource(R.plurals.pace_reference_weeks_year, count, count, pace.start.year)
        pace.sameYear -> pluralStringResource(R.plurals.pace_reference_months_year, count, count, pace.start.year)
        week -> pluralStringResource(R.plurals.pace_reference_weeks_recent, count, count)
        else -> pluralStringResource(R.plurals.pace_reference_months_recent, count, count)
    }
}

/**
 * Píldora con la diferencia frente a lo habitual en dinero: «171,48 € más que de costumbre».
 *
 * Entradas: diferencia (positiva si se gasta más) y moneda. Rojo si se gasta más, verde si menos;
 * el texto lo dice igualmente.
 */
@Composable
private fun DifferencePill(difference: Long, currency: String) {
    val finance = LumaThemeTokens.financeColors
    val amount = formatMoneyDisplay(kotlin.math.abs(difference), currency)
    val (container, content, text) = when {
        difference > 0 -> Triple(finance.expenseContainer, MaterialTheme.colorScheme.onSurface, stringResource(R.string.pace_more, amount))
        difference < 0 -> Triple(finance.incomeContainer, MaterialTheme.colorScheme.onSurface, stringResource(R.string.pace_less, amount))
        else -> Triple(MaterialTheme.colorScheme.surfaceContainerHigh, MaterialTheme.colorScheme.onSurface, stringResource(R.string.pace_same))
    }
    Surface(shape = CircleShape, color = container, contentColor = content) {
        Text(text, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
    }
}

/**
 * Gasto por meses (año visible o todo el histórico) con su media; tocar una barra la explica.
 *
 * Entradas: gasto agrupado, moneda y acción para abrir el mes (o año) de una barra.
 * Pasos: 1) media en una frase; 2) barra elegida con su importe y acceso a ese periodo; 3) gráfica.
 */
@Composable
private fun HistoryCard(history: SpendingHistory, currency: String, onOpen: (LocalDate) -> Unit) {
    val locale = Locale.getDefault()
    var selected by rememberSaveable(history.bars.size) { mutableIntStateOf(history.bars.lastIndex) }
    val nameOf = { date: LocalDate ->
        if (history.byYear) date.year.toString()
        else date.month.getDisplayName(TextStyle.FULL_STANDALONE, locale).replaceFirstChar { it.titlecase(locale) } + " " + date.year
    }
    LumaCard(Modifier.fillMaxWidth(), contentPadding = PaddingValues(20.dp)) {
        Text(stringResource(if (history.byYear) R.string.history_title_years else R.string.history_title_months),
            style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
        // 1. La media, en una frase y con cuántos periodos se calcula.
        Text(history.average?.let {
            val amount = formatMoneyDisplay(it, currency)
            if (history.byYear) pluralStringResource(R.plurals.history_average_years, history.averagePeriods, amount, history.averagePeriods)
            else pluralStringResource(R.plurals.history_average_months, history.averagePeriods, amount, history.averagePeriods)
        } ?: stringResource(R.string.history_no_average), style = MaterialTheme.typography.bodyLarge)
        // 2. La barra elegida, con su importe y el acceso a su detalle.
        history.bars.getOrNull(selected)?.let { bar ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.history_selected, nameOf(bar.start), formatMoneyDisplay(bar.expense, currency)),
                    style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                TextButton(onClick = { onOpen(bar.start) }) { Text(stringResource(R.string.history_open)) }
            }
        }
        // 3. Barras con ejes y la media discontinua.
        val shortMonth = DateTimeFormatter.ofPattern("MMM", locale)
        SpendingBarsChart(history, currency,
            barLabel = { date -> if (history.byYear) date.year.toString() else date.format(shortMonth).trimEnd('.') },
            selectedIndex = selected, onSelect = { selected = it },
            description = history.bars.joinToString { "${nameOf(it.start)} ${formatMoneyDisplay(it.expense, currency)}" })
        if (history.average != null) ChartLegend(MaterialTheme.colorScheme.onSurfaceVariant, true, stringResource(R.string.history_legend_average))
    }
}

/**
 * En qué se ha ido el dinero: categorías de mayor a menor con una barra proporcional.
 *
 * Entradas: panel, resolución de categorías y acción al tocar una (abre sus movimientos).
 * Pasos: 1) ordena; 2) muestra las tres mayores y agrupa el resto, salvo si se despliega; 3) cada
 * fila es pulsable y su barra es solo visual (el importe exacto va al lado).
 */
@Composable
private fun CategoriesCard(data: ExplorerDashboard, categoryOf: (String?) -> Category?, onCategory: (String?) -> Unit) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val uncategorized = stringResource(R.string.explore_uncategorized)
    // 1. De mayor a menor gasto.
    val slices = data.categoryExpenses.entries.sortedByDescending { it.value }
    val top = slices.firstOrNull()?.value ?: 1L
    val collapsible = slices.size > HOME_PREVIEW_ROWS + 1
    LumaCard(Modifier.fillMaxWidth(), contentPadding = PaddingValues(20.dp)) {
        SectionHeader(stringResource(R.string.home_where_money_goes),
            actionLabel = if (collapsible) stringResource(if (expanded) R.string.home_show_less else R.string.home_show_all) else null,
            onAction = if (collapsible) ({ expanded = !expanded }) else null)
        // 2-3. Filas pulsables; el resto agrupado no lo es.
        val shown = if (expanded || !collapsible) slices else slices.take(HOME_PREVIEW_ROWS)
        shown.forEach { (id, amount) ->
            val category = categoryOf(id)
            CategoryBar(category?.let { "${it.emoji} ${it.name}" } ?: uncategorized, formatMoneyDisplay(amount, data.currency),
                chartFraction(amount, 0, top), MaterialTheme.colorScheme.primary) { onCategory(id) }
        }
        if (!expanded && collapsible) {
            val rest = slices.drop(HOME_PREVIEW_ROWS)
            val restAmount = rest.fold(0L) { sum, entry -> Math.addExact(sum, entry.value) }
            CategoryBar(pluralStringResource(R.plurals.home_other_categories, rest.size, rest.size), formatMoneyDisplay(restAmount, data.currency),
                chartFraction(restAmount, 0, maxOf(top, restAmount)), LumaThemeTokens.financeColors.chartRest) { expanded = true }
        }
    }
}

/**
 * Fila de categoría: nombre e importe, y debajo una barra de longitud proporcional.
 *
 * Entradas: etiqueta, importe formateado, fracción visual 0..1, color y acción.
 */
@Composable
private fun CategoryBar(label: String, amount: String, fraction: Float, color: Color, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(MaterialTheme.shapes.small).clickable(onClick = onClick).padding(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text(amount, style = MaterialTheme.typography.titleSmall)
        }
        ProportionBar(fraction, color)
    }
}

/** Barra horizontal decorativa; entradas: fracción 0..1, con un mínimo visible, y color. */
@Composable
private fun ProportionBar(fraction: Float, color: Color) {
    Box(Modifier.fillMaxWidth().height(8.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
        Box(Modifier.fillMaxWidth(fraction.coerceIn(0.02f, 1f)).fillMaxHeight().clip(CircleShape).background(color))
    }
}

/**
 * Próximos pagos mensuales activos, con su fecha, cuánto falta y acceso a gestionarlos.
 *
 * Entradas: reglas con su próxima fecha, resolución de categorías, hoy y acción de gestión.
 */
@Composable
private fun UpcomingCard(upcoming: List<Pair<RecurringExpense, LocalDate>>, categoryOf: (String?) -> Category?, today: LocalDate,
    onManage: () -> Unit) {
    val locale = Locale.getDefault()
    // Un solo formateador para todas las filas.
    val shortDate = remember(locale) { DateTimeFormatter.ofPattern("d MMM", locale) }
    LumaCard(Modifier.fillMaxWidth(), contentPadding = PaddingValues(20.dp)) {
        SectionHeader(stringResource(R.string.home_upcoming), actionLabel = stringResource(R.string.home_manage), onAction = onManage)
        upcoming.forEach { (rule, date) ->
            val category = categoryOf(rule.categoryId)
            val days = ChronoUnit.DAYS.between(today, date).toInt()
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(rule.description ?: category?.name ?: stringResource(if (rule.type == TransactionType.INCOME) R.string.monthly_income_label else R.string.monthly_expense_label),
                        style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${pluralStringResource(R.plurals.home_in_days, days, days)} · ${date.format(shortDate)}",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(formatMoneyDisplay(if (rule.type == TransactionType.INCOME) rule.money.amountMinor else -rule.money.amountMinor, rule.money.currencyCode), style = MaterialTheme.typography.titleSmall)
            }
        }
    }
}

/**
 * Estado vacío de Inicio: propone empezar por el dinero que ya se tiene, para que el saldo sea real.
 *
 * Entrada: acción que abre el formulario de un movimiento nuevo.
 */
@Composable
private fun EmptyHome(onAdd: () -> Unit) {
    LumaCard(Modifier.fillMaxWidth(), contentPadding = PaddingValues(24.dp)) {
        Text(stringResource(R.string.empty_transactions_title), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.empty_transactions_message), color = MaterialTheme.colorScheme.onSurfaceVariant)
        Button(onClick = onAdd, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.empty_transactions_add)) }
    }
}

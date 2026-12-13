package dev.okami.luma.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.compose.collectAsLazyPagingItems
import dev.okami.luma.R
import dev.okami.luma.domain.model.Category
import dev.okami.luma.domain.model.ExplorerDashboard
import dev.okami.luma.domain.model.RecurringExpense
import dev.okami.luma.domain.model.nextOccurrenceDate
import dev.okami.luma.ui.common.LumaCard
import dev.okami.luma.ui.common.SectionHeader
import dev.okami.luma.ui.common.formatMoneyDisplay
import dev.okami.luma.ui.common.formatPercentDisplay
import dev.okami.luma.ui.common.formatSignedMoney
import dev.okami.luma.ui.explorer.ActiveFilterChips
import dev.okami.luma.ui.explorer.CategoryShareRow
import dev.okami.luma.ui.explorer.ComparisonPill
import dev.okami.luma.ui.explorer.CurrencySelector
import dev.okami.luma.ui.explorer.DONUT_SERIES
import dev.okami.luma.ui.explorer.ExplorerViewModel
import dev.okami.luma.ui.explorer.PeriodHeader
import dev.okami.luma.ui.explorer.Sparkline
import dev.okami.luma.ui.explorer.chartFraction
import dev.okami.luma.ui.recurring.RecurringExpensesViewModel
import dev.okami.luma.ui.theme.LumaThemeTokens
import dev.okami.luma.ui.transactions.TransactionListItem
import dev.okami.luma.ui.transactions.TransactionsViewModel
import java.math.BigDecimal
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale

/** Número máximo de filas en las tarjetas de resumen de Inicio. */
private const val HOME_PREVIEW_ROWS = 3

/** Acciones de navegación y de apariencia que la app entrega a Inicio. */
class HomeActions(
    val onToggleTheme: () -> Unit,
    val onOpenSecurity: (() -> Unit)?,
    val onOpenFilters: () -> Unit,
    val onOpenTransactions: () -> Unit,
    val onOpenAnalysis: () -> Unit,
)

/**
 * Pantalla de inicio: el periodo de un vistazo, con acceso directo al detalle.
 *
 * Entradas: explorador (periodo, panel y páginas), editor (alta y catálogo), mensualidades, tema
 * aplicado, acciones de navegación y modificador.
 * Salida: lista de tarjetas: balance, ingresos y gastos, reparto, próximas mensualidades y recientes.
 * Pasos: 1) cabecera con tema y seguridad; 2) periodo y moneda; 3) tarjetas del panel elegido;
 * 4) mensualidades activas y últimos movimientos de la selección.
 */
@Composable
fun HomeScreen(
    explorer: ExplorerViewModel,
    editor: TransactionsViewModel,
    recurring: RecurringExpensesViewModel,
    darkTheme: Boolean,
    actions: HomeActions,
    modifier: Modifier = Modifier,
) {
    val summary by explorer.summary.collectAsStateWithLifecycle()
    val categories by explorer.catalog.collectAsStateWithLifecycle()
    val editorState by editor.uiState.collectAsStateWithLifecycle()
    val recurringState by recurring.uiState.collectAsStateWithLifecycle()
    val rows = explorer.pages.collectAsLazyPagingItems()
    var currency by remember { mutableStateOf<String?>(null) }
    val dashboard = summary.dashboards.firstOrNull { it.currency == currency } ?: summary.dashboards.firstOrNull()
    val today = explorer.today
    val upcoming = remember(recurringState.rules, today) {
        recurringState.rules.mapNotNull { rule -> nextOccurrenceDate(rule, today)?.let { rule to it } }
            .sortedBy { it.second }.take(HOME_PREVIEW_ROWS)
    }
    val categoryOf = { id: String? -> categories.firstOrNull { it.id == id } }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = editor::showAddForm,
                icon = { Icon(painterResource(R.drawable.ic_add), contentDescription = null) },
                text = { Text(stringResource(R.string.add_short)) },
            )
        },
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // 1-2. Identidad, apariencia, seguridad y periodo compartido.
            item { HomeTopBar(darkTheme, actions.onToggleTheme, actions.onOpenSecurity) }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    PeriodHeader(explorer, actions.onOpenFilters)
                    ActiveFilterChips(explorer)
                }
            }
            if (summary.dashboards.size > 1) item {
                CurrencySelector(summary.dashboards.map { it.currency }, dashboard?.currency) { currency = it }
            }
            if (summary.loading) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            if (summary.error) item { Text(stringResource(R.string.explore_error), color = MaterialTheme.colorScheme.error) }
            if (!summary.loading && dashboard == null) item { EmptyHome() }
            // 3. El panel de la moneda elegida.
            if (dashboard != null) {
                item { BalanceHero(dashboard) }
                item { IncomeExpenseTiles(dashboard) }
                if (dashboard.categoryExpenses.isNotEmpty()) item {
                    SpendingBreakdownCard(dashboard, categoryOf, onCategory = { id ->
                        explorer.drillDownToCategory(dashboard.currency, id)
                        actions.onOpenTransactions()
                    }, onSeeAnalysis = actions.onOpenAnalysis)
                }
            }
            // 4. Lo que viene y lo último registrado.
            if (upcoming.isNotEmpty()) item { UpcomingCard(upcoming, categoryOf, today) }
            if (rows.itemCount > 0) item {
                Column {
                    SectionHeader(stringResource(R.string.home_recent), actionLabel = stringResource(R.string.home_see_all),
                        onAction = actions.onOpenTransactions)
                    LumaCard(Modifier.fillMaxWidth(), contentPadding = PaddingValues(vertical = 4.dp), verticalArrangement = Arrangement.Top) {
                        val activeRules = editorState.recurringRules.filter { it.active }.map { it.id }.toSet()
                        (0 until minOf(rows.itemCount, HOME_PREVIEW_ROWS)).forEach { index ->
                            rows[index]?.transaction?.let { transaction ->
                                if (index > 0) HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh)
                                TransactionListItem(transaction, categoryOf(transaction.categoryId), null,
                                    transaction.recurringExpenseId in activeRules, onClick = actions.onOpenTransactions, showDate = true)
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Cabecera de Inicio: nombre de la app, alternancia de tema y acceso a seguridad.
 *
 * Entradas: tema aplicado, acción para alternarlo y acceso opcional a seguridad y copias.
 * Salida: fila con botones de icono de 48 dp y descripciones que dicen qué harán.
 */
@Composable
private fun HomeTopBar(darkTheme: Boolean, onToggleTheme: () -> Unit, onOpenSecurity: (() -> Unit)?) {
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f).semantics { heading() })
        IconButton(onClick = onToggleTheme) {
            Icon(
                painterResource(if (darkTheme) R.drawable.ic_light_mode else R.drawable.ic_dark_mode),
                contentDescription = stringResource(if (darkTheme) R.string.theme_switch_to_light else R.string.theme_switch_to_dark),
            )
        }
        if (onOpenSecurity != null) IconButton(onClick = onOpenSecurity) {
            Icon(painterResource(R.drawable.ic_lock), contentDescription = stringResource(R.string.explore_security))
        }
    }
}

/**
 * Tarjeta principal: balance del periodo, variación y curva del saldo real.
 *
 * Entrada: panel de una moneda.
 */
@Composable
private fun BalanceHero(data: ExplorerDashboard) {
    LumaCard(Modifier.fillMaxWidth(), contentPadding = PaddingValues(20.dp)) {
        Text(stringResource(R.string.home_balance_label, data.currency), style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(formatSignedMoney(data.net, data.currency), style = MaterialTheme.typography.displaySmall,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        ComparisonPill(data)
        data.realPoints.lastOrNull()?.let {
            Text(stringResource(R.string.home_total_balance, formatMoneyDisplay(it.balanceMinor, data.currency)),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Sparkline(data.realPoints, stringResource(R.string.home_balance_chart), Modifier.fillMaxWidth().height(72.dp).padding(top = 4.dp))
    }
}

/**
 * Ingresos y gastos lado a lado, cada uno con una barra relativa al mayor de los dos.
 *
 * Entrada: panel de una moneda.
 */
@Composable
private fun IncomeExpenseTiles(data: ExplorerDashboard) {
    val finance = LumaThemeTokens.financeColors
    val top = maxOf(data.income, data.expense).coerceAtLeast(1)
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        AmountTile(stringResource(R.string.income), data.income, data.currency, R.drawable.ic_arrow_down,
            finance.income, finance.incomeContainer, chartFraction(data.income, 0, top), Modifier.weight(1f))
        AmountTile(stringResource(R.string.expenses), data.expense, data.currency, R.drawable.ic_arrow_up,
            finance.expense, finance.expenseContainer, chartFraction(data.expense, 0, top), Modifier.weight(1f))
    }
}

/**
 * Mosaico con icono, etiqueta, importe exacto y barra de proporción.
 *
 * Entradas: textos, importe, moneda, icono, colores y fracción solo visual.
 */
@Composable
private fun AmountTile(label: String, amount: Long, currency: String, icon: Int, color: Color, container: Color,
    fraction: Float, modifier: Modifier = Modifier) {
    LumaCard(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.size(28.dp).clip(CircleShape).background(container), contentAlignment = Alignment.Center) {
                Icon(painterResource(icon), contentDescription = null, tint = color, modifier = Modifier.size(16.dp))
            }
            Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(formatMoneyDisplay(amount, currency), style = MaterialTheme.typography.titleLarge, color = color,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth(), color = color,
            trackColor = MaterialTheme.colorScheme.surfaceContainerHigh, drawStopIndicator = {})
    }
}

/**
 * Reparto del gasto: barra apilada por categoría y las tres mayores, pulsables.
 *
 * Entradas: panel, resolución de categorías y acciones de detalle y de análisis.
 * Pasos: 1) ordena de mayor a menor; 2) la barra agrupa a partir de la sexta; 3) lista las tres mayores.
 */
@Composable
private fun SpendingBreakdownCard(data: ExplorerDashboard, categoryOf: (String?) -> Category?,
    onCategory: (String?) -> Unit, onSeeAnalysis: () -> Unit) {
    val finance = LumaThemeTokens.financeColors
    val uncategorized = stringResource(R.string.explore_uncategorized)
    // 1. Mismo orden y colores que el anillo de Análisis.
    val slices = data.categoryExpenses.entries.sortedByDescending { it.value }
    val total = data.expense.coerceAtLeast(1)
    val description = slices.joinToString { (id, _) ->
        val percent = data.categoryPercentages[id] ?: BigDecimal.ZERO
        "${categoryOf(id)?.name ?: uncategorized} ${formatPercentDisplay(percent)}"
    }
    LumaCard(Modifier.fillMaxWidth()) {
        SectionHeader(stringResource(R.string.home_where_money_goes), actionLabel = stringResource(R.string.home_see_analysis), onAction = onSeeAnalysis)
        // 2. Barra apilada: proporciones solo visuales; los importes exactos van debajo.
        Row(Modifier.fillMaxWidth().height(14.dp).clip(CircleShape).semantics { contentDescription = description },
            horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            val main = slices.take(DONUT_SERIES)
            val rest = slices.drop(DONUT_SERIES).sumOf { it.value }
            main.forEachIndexed { index, (_, amount) ->
                val weight = chartFraction(amount, 0, total)
                if (weight > 0f) Box(Modifier.weight(weight).fillMaxSize().background(finance.series(index)))
            }
            val restWeight = chartFraction(rest, 0, total)
            if (restWeight > 0f) Box(Modifier.weight(restWeight).fillMaxSize().background(finance.chartRest))
        }
        // 3. Las tres categorías principales con importe y porcentaje.
        slices.take(HOME_PREVIEW_ROWS).forEachIndexed { index, (id, amount) ->
            val category = categoryOf(id)
            CategoryShareRow(finance.series(index), category?.let { "${it.emoji} ${it.name}" } ?: uncategorized,
                data.categoryPercentages[id] ?: BigDecimal.ZERO, amount, data.currency) { onCategory(id) }
        }
    }
}

/**
 * Próximas mensualidades activas, con su fecha y cuánto falta.
 *
 * Entradas: reglas con su próxima fecha, resolución de categorías y hoy.
 */
@Composable
private fun UpcomingCard(upcoming: List<Pair<RecurringExpense, LocalDate>>, categoryOf: (String?) -> Category?, today: LocalDate) {
    val locale = Locale.getDefault()
    LumaCard(Modifier.fillMaxWidth()) {
        SectionHeader(stringResource(R.string.home_upcoming))
        upcoming.forEach { (rule, date) ->
            val category = categoryOf(rule.categoryId)
            val days = ChronoUnit.DAYS.between(today, date).toInt()
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.size(44.dp).clip(MaterialTheme.shapes.small).background(MaterialTheme.colorScheme.surfaceContainerHighest),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Text(date.dayOfMonth.toString(), style = MaterialTheme.typography.titleSmall)
                    Text(date.month.getDisplayName(TextStyle.SHORT, locale).uppercase(locale).trimEnd('.'),
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Column(Modifier.weight(1f)) {
                    Text(rule.description ?: category?.name ?: stringResource(R.string.monthly_expense),
                        style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(listOfNotNull(category?.let { "${it.emoji} ${it.name}" }, pluralStringResource(R.plurals.home_in_days, days, days),
                        date.format(DateTimeFormatter.ofPattern("dd/MM/uuuu"))).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text(formatMoneyDisplay(-rule.money.amountMinor, rule.money.currencyCode), style = MaterialTheme.typography.titleSmall)
            }
        }
    }
}

/** Estado vacío de Inicio: invita a registrar el primer movimiento. */
@Composable
private fun EmptyHome() {
    LumaCard(Modifier.fillMaxWidth(), contentPadding = PaddingValues(24.dp)) {
        Text(stringResource(R.string.empty_transactions_title), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.empty_transactions_message), color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

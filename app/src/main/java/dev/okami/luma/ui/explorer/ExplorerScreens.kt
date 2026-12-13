@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
package dev.okami.luma.ui.explorer

import android.content.res.Configuration
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.LoadState
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemKey
import dev.okami.luma.R
import dev.okami.luma.domain.model.*
import dev.okami.luma.ui.common.LumaCard
import dev.okami.luma.ui.common.Trend
import dev.okami.luma.ui.common.TrendPill
import dev.okami.luma.ui.common.formatMoneyDisplay
import dev.okami.luma.ui.common.formatPercentDisplay
import dev.okami.luma.ui.common.formatSignedMoney
import dev.okami.luma.ui.common.lumaCardColor
import dev.okami.luma.ui.theme.LumaTheme
import dev.okami.luma.ui.theme.LumaThemeTokens
import dev.okami.luma.ui.transactions.DayHeader
import dev.okami.luma.ui.transactions.TransactionDetailSheet
import dev.okami.luma.ui.transactions.TransactionListItem
import dev.okami.luma.ui.transactions.TransactionsViewModel
import dev.okami.luma.ui.transactions.groupItemShape
import java.time.LocalDate
import java.time.ZoneId

/**
 * Lista paginada reutilizada en movimientos y en el detalle de categoría, agrupada por día.
 *
 * Entradas: explorador (filtro y páginas), editor de movimientos y modificador.
 * Salida: resumen de resultados por moneda, grupos por día y hoja de detalle al tocar una fila.
 * Pasos: 1) resumen y estados de carga/error/vacío; 2) cada fila consulta a su vecina ya cargada
 * (sin forzar cargas) para abrir o cerrar su grupo; 3) las acciones conservan sus confirmaciones.
 */
@Composable
fun ExplorerMovements(explorer: ExplorerViewModel, editor: TransactionsViewModel, modifier: Modifier = Modifier) {
    val rows = explorer.pages.collectAsLazyPagingItems()
    val state by editor.uiState.collectAsStateWithLifecycle()
    val summary by explorer.summary.collectAsStateWithLifecycle()
    // Solo el id vive en memoria: el movimiento se busca en la página cargada al mostrar la hoja.
    var detailId by remember { mutableStateOf<String?>(null) }
    val zone = remember { ZoneId.systemDefault() }
    val activeRules = remember(state.recurringRules) { state.recurringRules.filter { it.active }.mapTo(mutableSetOf()) { it.id } }
    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 96.dp)) {
        // 1. Resumen exacto de todos los resultados, no solo de lo cargado.
        if (summary.error) item { Text(stringResource(R.string.explore_error), color = MaterialTheme.colorScheme.error) }
        items(summary.dashboards.size, key = { "summary-${summary.dashboards[it].currency}" }) { index ->
            ResultsStrip(summary.dashboards[index], Modifier.padding(bottom = 8.dp))
        }
        if (rows.loadState.refresh is LoadState.Loading) item { LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 8.dp)) }
        if (rows.loadState.refresh is LoadState.Error || rows.loadState.append is LoadState.Error) item {
            Text(stringResource(R.string.explore_error))
            TextButton(onClick = rows::retry) { Text(stringResource(R.string.explore_retry)) }
        }
        if (rows.loadState.refresh is LoadState.NotLoading && rows.itemCount == 0) item {
            Text(stringResource(R.string.explore_no_results), style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 24.dp))
        }
        // 2. peek no dispara cargas: los vecinos solo deciden la forma del grupo.
        items(rows.itemCount, key = rows.itemKey { it.transaction.id }) { index ->
            rows[index]?.let { row ->
                val transaction = row.transaction
                val day = transaction.occurredAt.atZone(zone).toLocalDate()
                val previousDay = if (index > 0) rows.peek(index - 1)?.transaction?.occurredAt?.atZone(zone)?.toLocalDate() else null
                val nextDay = if (index + 1 < rows.itemCount) rows.peek(index + 1)?.transaction?.occurredAt?.atZone(zone)?.toLocalDate() else null
                Column {
                    if (day != previousDay) DayHeader(day, explorer.today)
                    Surface(shape = groupItemShape(day != previousDay, day != nextDay), color = lumaCardColor()) {
                        TransactionListItem(transaction, state.categories.firstOrNull { it.id == transaction.categoryId },
                            row.runningBalance, transaction.recurringExpenseId in activeRules, onClick = { detailId = transaction.id })
                    }
                }
            }
        }
        if (rows.loadState.append is LoadState.Loading) item { LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 8.dp)) }
    }
    // 3. Cada acción cierra la hoja antes de pasar por la confirmación del editor.
    rows.itemSnapshotList.items.firstOrNull { it.transaction.id == detailId }?.transaction?.let { transaction ->
        TransactionDetailSheet(transaction, state.categories.firstOrNull { it.id == transaction.categoryId },
            transaction.recurringExpenseId in activeRules,
            onDismiss = { detailId = null },
            onEdit = { detailId = null; editor.edit(transaction) },
            onDelete = { detailId = null; editor.requestDelete(transaction.id) },
            onRecurrenceChange = { detailId = null; editor.requestRecurrenceChange(transaction, it) })
    }
}

/**
 * Franja con el número de resultados y su variación neta en una moneda.
 *
 * Entradas: panel de la moneda y modificador.
 * Salida: tarjeta compacta; la variación filtrada no se etiqueta como saldo de cuenta.
 */
@Composable
private fun ResultsStrip(data: ExplorerDashboard, modifier: Modifier = Modifier) {
    Surface(modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(pluralStringResource(R.plurals.explore_results, if (data.count == 1L) 1 else 0, data.count),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
            Text(formatSignedMoney(data.net, data.currency), style = MaterialTheme.typography.titleSmall)
        }
    }
}

/**
 * Pantalla de análisis: escala, periodo, comparación, saldo, flujo y reparto por categoría.
 *
 * Entradas: explorador compartido, acción tras acotar (abre Movimientos), apertura de filtros y modificador.
 * Salida: lista desplazable de tarjetas; tocar barras o categorías acota la selección común.
 * Pasos: 1) escala y periodo; 2) moneda si hay varias; 3) tarjetas del panel elegido.
 */
@Composable
fun ExplorerStatistics(explorer: ExplorerViewModel, onDrillDown: () -> Unit, onOpenFilters: () -> Unit, modifier: Modifier = Modifier) {
    val summary by explorer.summary.collectAsStateWithLifecycle()
    val filter by explorer.filter.collectAsStateWithLifecycle()
    val categories by explorer.catalog.collectAsStateWithLifecycle()
    var currency by remember { mutableStateOf<String?>(null) }
    val selected = summary.dashboards.firstOrNull { it.currency == currency } ?: summary.dashboards.firstOrNull()
    val uncategorized = stringResource(R.string.explore_uncategorized)
    LazyColumn(modifier.fillMaxSize().padding(horizontal = 16.dp), contentPadding = PaddingValues(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        // 1. La escala cambia la longitud del periodo; la cabecera lo desplaza.
        item {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.analysis_title), style = MaterialTheme.typography.headlineMedium,
                    modifier = Modifier.padding(top = 16.dp).semantics { heading() })
                ScaleSelector(filter, explorer::selectScale)
                PeriodHeader(explorer, onOpenFilters)
                ActiveFilterChips(explorer)
            }
        }
        // 2. Nunca se mezclan monedas: se elige cuál mostrar.
        if (summary.dashboards.size > 1) item {
            CurrencySelector(summary.dashboards.map { it.currency }, selected?.currency) { currency = it }
        }
        if (summary.loading) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        if (summary.error) item { Text(stringResource(R.string.explore_error), color = MaterialTheme.colorScheme.error) }
        if (!summary.loading && selected == null) item {
            Text(stringResource(R.string.explore_no_results), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        // 3. Tarjetas del panel.
        if (selected != null) {
            item { PeriodBalanceCard(selected) }
            if (filter.isSelection) item {
                BalanceChartCard(selected.points, selected.currency, stringResource(R.string.explore_selection_curve), null, explorer::shift)
            }
            item {
                BalanceChartCard(selected.realPoints, selected.currency, stringResource(R.string.explore_real_balance),
                    stringResource(R.string.explore_balance_hint), explorer::shift)
            }
            item {
                FlowBarsCard(selected) { date ->
                    explorer.drillDownToInterval(selected, date)
                    onDrillDown()
                }
            }
            item {
                CategoryDonutCard(selected, labelOf = { id ->
                    categories.firstOrNull { it.id == id }?.let { "${it.emoji} ${it.name}" } ?: uncategorized
                }) { id ->
                    explorer.drillDownToCategory(selected.currency, id)
                    onDrillDown()
                }
            }
        }
    }
}

/**
 * Botones segmentados Semana · Mes · Año · Todo para la escala del periodo.
 *
 * Entradas: filtro vigente (para marcar la escala) y acción de cambio.
 * Salida: fila accesible; un rango personalizado no marca ninguna opción.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScaleSelector(filter: TransactionFilter, onSelect: (StatisticsPeriod?) -> Unit, modifier: Modifier = Modifier) {
    val options = listOf(StatisticsPeriod.WEEK to R.string.explore_week, StatisticsPeriod.MONTH to R.string.explore_month,
        StatisticsPeriod.YEAR to R.string.explore_year, null to R.string.analysis_all)
    SingleChoiceSegmentedButtonRow(modifier.fillMaxWidth()) {
        options.forEachIndexed { index, (period, label) ->
            val isSelected = if (period == null) filter.start == null else filter.start != null && filter.period == period
            SegmentedButton(selected = isSelected, onClick = { onSelect(period) },
                shape = SegmentedButtonDefaults.itemShape(index, options.size)) { Text(stringResource(label)) }
        }
    }
}

/**
 * Chips para elegir la moneda mostrada cuando hay movimientos en varias.
 *
 * Entradas: monedas disponibles, la elegida y acción de cambio.
 */
@Composable
fun CurrencySelector(currencies: List<String>, selected: String?, onSelect: (String) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        currencies.forEach { code -> FilterChip(code == selected, { onSelect(code) }, label = { Text(code) }) }
    }
}

/**
 * Balance del periodo frente al anterior, con ingresos, gastos y número de movimientos.
 *
 * Entrada: panel de una moneda.
 * Salida: tarjeta con la cifra principal y la variación en una píldora con flecha.
 */
@Composable
private fun PeriodBalanceCard(data: ExplorerDashboard) {
    val finance = LumaThemeTokens.financeColors
    LumaCard(Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.analysis_balance_title), style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(formatSignedMoney(data.net, data.currency), style = MaterialTheme.typography.headlineMedium)
        ComparisonPill(data)
        HorizontalDivider(Modifier.padding(vertical = 4.dp), color = MaterialTheme.colorScheme.outlineVariant)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            LabeledAmount(stringResource(R.string.income), formatMoneyDisplay(data.income, data.currency), finance.income)
            LabeledAmount(stringResource(R.string.expenses), formatMoneyDisplay(data.expense, data.currency), MaterialTheme.colorScheme.onSurface)
            LabeledAmount(stringResource(R.string.movements), data.count.toString(), MaterialTheme.colorScheme.onSurface)
        }
    }
}

/**
 * Píldora con la diferencia frente al periodo anterior; sin porcentaje si el anterior es cero.
 *
 * Entrada: panel con diferencia y porcentaje exactos.
 */
@Composable
fun ComparisonPill(data: ExplorerDashboard) {
    val trend = when { data.difference > 0 -> Trend.UP; data.difference < 0 -> Trend.DOWN; else -> Trend.FLAT }
    val change = data.percentage?.let { "${formatPercentDisplay(it.abs())} · ${formatSignedMoney(data.difference, data.currency)}" }
        ?: formatSignedMoney(data.difference, data.currency)
    TrendPill(stringResource(R.string.home_vs_previous, change), trend)
}

/** Etiqueta pequeña sobre un valor destacado. */
@Composable
private fun LabeledAmount(label: String, value: String, color: Color) {
    Column {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.titleSmall, color = color)
    }
}

/** Preview ficticia con saldos negativos y grandes para revisar ejes, tema oscuro y texto ampliado. */
@Preview(name = "Gráfica clara", widthDp = 360)
@Preview(name = "Gráfica estrecha", widthDp = 320, fontScale = 1.5f)
@Preview(name = "Gráfica oscura", widthDp = 360, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun BalanceChartPreview() {
    LumaTheme {
        BalanceChartCard(listOf(BalancePoint(LocalDate.of(2026, 9, 1), -120_000),
            BalancePoint(LocalDate.of(2026, 9, 2), 240_000),
            BalancePoint(LocalDate.of(2026, 9, 3), 180_000)), "EUR", "Saldo ficticio", null, {})
    }
}

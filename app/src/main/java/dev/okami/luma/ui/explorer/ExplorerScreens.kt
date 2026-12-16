@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
package dev.okami.luma.ui.explorer

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.LoadState
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemKey
import dev.okami.luma.R
import dev.okami.luma.domain.model.*
import dev.okami.luma.ui.common.formatMoneyDisplay
import dev.okami.luma.ui.common.lumaCardColor
import dev.okami.luma.ui.theme.LumaThemeTokens
import dev.okami.luma.ui.transactions.DayHeader
import dev.okami.luma.ui.transactions.TransactionDetailSheet
import dev.okami.luma.ui.transactions.TransactionListItem
import dev.okami.luma.ui.transactions.TransactionsViewModel
import dev.okami.luma.ui.transactions.groupItemShape
import java.time.ZoneId

/**
 * Lista paginada reutilizada en movimientos y en el detalle de categoría, agrupada por día.
 *
 * Entradas: explorador (filtro y páginas), editor de movimientos y modificador.
 * Salida: resumen de resultados por moneda, grupos por día y hoja de detalle al tocar una fila; las
 * filas no repiten el saldo (está en Inicio).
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
            ResultsStrip(summary.dashboards[index], Modifier.padding(bottom = 4.dp))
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
                            null, transaction.recurringExpenseId in activeRules, onClick = { detailId = transaction.id })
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
 * Franja con el número de resultados y lo que entró y salió en una moneda.
 *
 * Entradas: panel de la moneda y modificador.
 * Salida: «10 movimientos · entró 180,00 € · salió 888,03 €»; no se llama saldo porque depende de
 * los filtros.
 */
@Composable
private fun ResultsStrip(data: ExplorerDashboard, modifier: Modifier = Modifier) {
    val finance = LumaThemeTokens.financeColors
    Text(
        buildAnnotatedString {
            append(pluralStringResource(R.plurals.explore_results, if (data.count == 1L) 1 else 0, data.count))
            append(" · ")
            val incomeText = formatMoneyDisplay(data.income, data.currency)
            val expenseText = formatMoneyDisplay(data.expense, data.currency)
            val sentence = stringResource(R.string.movements_summary, incomeText, expenseText)
            val incomeAt = sentence.indexOf(incomeText)
            val expenseAt = sentence.lastIndexOf(expenseText)
            append(sentence)
            if (incomeAt >= 0) addStyle(SpanStyle(color = finance.income), length - sentence.length + incomeAt, length - sentence.length + incomeAt + incomeText.length)
            if (expenseAt >= 0) addStyle(SpanStyle(color = finance.expense), length - sentence.length + expenseAt, length - sentence.length + expenseAt + expenseText.length)
        },
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = modifier,
    )
}

/**
 * Campo de búsqueda de Movimientos: filtra por concepto mientras se escribe.
 *
 * Entradas: explorador compartido y modificador.
 * Efectos: publica el texto (máximo 200 caracteres) en el filtro común; vaciarlo lo quita.
 */
@Composable
fun MovementsSearchField(explorer: ExplorerViewModel, modifier: Modifier = Modifier) {
    val filter by explorer.filter.collectAsStateWithLifecycle()
    OutlinedTextField(
        value = filter.text,
        onValueChange = { explorer.apply(filter.copy(text = it.take(200))) },
        placeholder = { Text(stringResource(R.string.movements_search)) },
        leadingIcon = { Icon(painterResource(R.drawable.ic_search), contentDescription = null) },
        trailingIcon = {
            if (filter.text.isNotEmpty()) IconButton(onClick = { explorer.apply(filter.copy(text = "")) }) {
                Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.filters_remove, filter.text))
            }
        },
        singleLine = true,
        shape = MaterialTheme.shapes.extraLarge,
        modifier = modifier.fillMaxWidth(),
    )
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

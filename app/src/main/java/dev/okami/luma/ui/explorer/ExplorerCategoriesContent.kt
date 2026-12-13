package dev.okami.luma.ui.explorer

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.okami.luma.R
import dev.okami.luma.ui.categories.CategoriesUiState
import dev.okami.luma.ui.categories.CategoryContentActions
import dev.okami.luma.ui.common.CategoryAvatar
import dev.okami.luma.ui.common.LumaCard
import dev.okami.luma.ui.common.formatMoneyDisplay
import dev.okami.luma.ui.transactions.TransactionsViewModel

/**
 * Resúmenes de categorías derivados del mismo conjunto filtrado; gestión solo en el detalle.
 *
 * Entradas: explorador, editor, estado de categorías y sus acciones.
 * Salida: en el detalle, acciones y movimientos de la categoría; en el resumen, una tarjeta compacta
 * y pulsable por categoría con su gasto en el periodo y, si lo hay, en el mes y año actuales.
 */
@Composable
fun ExplorerCategoriesContent(explorer: ExplorerViewModel, editor: TransactionsViewModel, state: CategoriesUiState,
    actions: CategoryContentActions) {
    val summary by explorer.summary.collectAsStateWithLifecycle()
    val selected = state.categories.firstOrNull { it.id == state.selectedCategoryId }
    if (selected != null) {
        Column {
            Row {
                TextButton(onClick = { actions.onEdit(selected) }) { Text(stringResource(R.string.edit)) }
                TextButton(onClick = { actions.onDelete(selected) }) { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) }
            }
            ExplorerMovements(explorer, editor)
        }
    } else {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(bottom = 96.dp)) {
            if (summary.loading) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            if (summary.error) item { Text(stringResource(R.string.explore_error), color = MaterialTheme.colorScheme.error) }
            items(state.categories, key = { it.id }) { category ->
                val totals = summary.dashboards.filter { category.id in it.categoryExpenses }
                LumaCard(Modifier.fillMaxWidth(), onClick = { actions.onSelect(category) }) {
                    // 1. Fila compacta: icono, nombre con su contexto y el gasto del periodo.
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        CategoryAvatar(category, isIncome = false, size = 44.dp)
                        Column(Modifier.weight(1f)) {
                            Text(category.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                if (totals.isEmpty()) stringResource(R.string.no_expenses) else stringResource(R.string.view_breakdown),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            totals.forEach { data ->
                                Text(formatMoneyDisplay(data.categoryExpenses.getValue(category.id), data.currency),
                                    style = MaterialTheme.typography.titleMedium)
                            }
                        }
                    }
                    // 2. Contexto de mes y año solo cuando hay gasto que comparar.
                    totals.forEach { data ->
                        Text(
                            "${stringResource(R.string.this_month_amount, formatMoneyDisplay(data.categoryMonthExpenses[category.id] ?: 0, data.currency))} · " +
                                stringResource(R.string.this_year_amount, formatMoneyDisplay(data.categoryYearExpenses[category.id] ?: 0, data.currency)),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

package dev.okami.luma.ui.recurring

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.okami.luma.R
import dev.okami.luma.domain.model.MonthlySuggestion
import dev.okami.luma.ui.common.LumaCard
import dev.okami.luma.ui.common.formatMoneyDisplay
import dev.okami.luma.ui.common.textLocale
import java.time.format.DateTimeFormatter

/** Respuestas posibles a una propuesta de gasto mensual. */
class SuggestionActions(
    val onAccept: (MonthlySuggestion) -> Unit,
    val onEdit: (MonthlySuggestion) -> Unit,
    val onDismiss: (MonthlySuggestion) -> Unit,
)

/**
 * Pregunta si un gasto repetido debe apuntarse solo cada mes.
 *
 * Entradas: propuesta, nombre de su categoría, si hay una escritura en curso y acciones.
 * Salida: tarjeta que dice qué ha visto Luma (importe y fechas) y qué hará si se acepta.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SuggestionCard(suggestion: MonthlySuggestion, categoryLabel: String?, busy: Boolean, actions: SuggestionActions, modifier: Modifier = Modifier) {
    val date = DateTimeFormatter.ofPattern("d MMM", textLocale())
    LumaCard(modifier.fillMaxWidth()) {
        Text(stringResource(R.string.suggestion_title, suggestion.description.orEmpty()),
            style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
        Text(stringResource(R.string.suggestion_seen, suggestion.charges.joinToString { it.format(date) }),
            style = MaterialTheme.typography.bodyMedium)
        Text(listOfNotNull(stringResource(R.string.suggestion_effect, formatMoneyDisplay(suggestion.money.amountMinor, suggestion.money.currencyCode),
            suggestion.dayOfMonth, suggestion.nextDate.format(date)), categoryLabel).joinToString(" · "),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Button(onClick = { actions.onAccept(suggestion) }, enabled = !busy) { Text(stringResource(R.string.suggestion_accept)) }
            TextButton(onClick = { actions.onEdit(suggestion) }, enabled = !busy) { Text(stringResource(R.string.suggestion_edit)) }
            TextButton(onClick = { actions.onDismiss(suggestion) }, enabled = !busy) { Text(stringResource(R.string.suggestion_dismiss)) }
        }
    }
}

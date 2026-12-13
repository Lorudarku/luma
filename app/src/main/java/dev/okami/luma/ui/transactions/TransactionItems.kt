@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package dev.okami.luma.ui.transactions

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.okami.luma.R
import dev.okami.luma.domain.model.Category
import dev.okami.luma.domain.model.Transaction
import dev.okami.luma.domain.model.TransactionType
import dev.okami.luma.ui.common.CategoryAvatar
import dev.okami.luma.ui.common.formatDateDisplay
import dev.okami.luma.ui.common.formatDayHeader
import dev.okami.luma.ui.common.formatMoneyDisplay
import dev.okami.luma.ui.common.formatSignedMoney
import dev.okami.luma.ui.theme.LumaThemeTokens
import java.time.LocalDate

/**
 * Importe firmado de un movimiento: positivo para ingresos y negativo para gastos.
 *
 * Entrada: movimiento validado.
 * Salida: unidades mínimas con signo; el importe almacenado nunca es negativo, así que no desborda.
 */
internal fun Transaction.signedAmountMinor(): Long =
    if (type == TransactionType.INCOME) money.amountMinor else -money.amountMinor

/**
 * Fila de un movimiento: avatar de categoría, descripción, categoría y su importe con signo.
 *
 * Entradas: movimiento, categoría resuelta, saldo posterior opcional, si su regla mensual está
 * activa, si debe mostrar la fecha y acción al pulsar.
 * Salida: fila pulsable de al menos 64 dp; el signo y el tipo se anuncian además del color.
 * Pasos: 1) el título es la descripción, o la categoría, o el tipo; 2) el subtítulo completa lo que
 * falte y marca las mensualidades; 3) el importe de ingresos va en verde y el de gastos en tinta.
 */
@Composable
fun TransactionListItem(
    transaction: Transaction,
    category: Category?,
    runningBalance: Long?,
    isMonthlyActive: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    showDate: Boolean = false,
) {
    val isIncome = transaction.type == TransactionType.INCOME
    val typeLabel = stringResource(if (isIncome) R.string.income_singular else R.string.expense)
    val amountText = formatSignedMoney(transaction.signedAmountMinor(), transaction.money.currencyCode)
    // 1-2. Título y subtítulo nunca repiten el mismo dato.
    val title = transaction.description ?: category?.name ?: typeLabel
    val subtitle = listOfNotNull(
        if (transaction.description != null) category?.name ?: typeLabel else typeLabel.takeIf { category != null },
        formatDateDisplay(transaction.occurredAt).takeIf { showDate },
    ).joinToString(" · ")
    val amountDescription = "$typeLabel $amountText"
    Row(
        modifier.fillMaxWidth().heightIn(min = 64.dp)
            .clickable(onClickLabel = stringResource(R.string.transaction_details), onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        CategoryAvatar(category, isIncome)
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (subtitle.isNotEmpty()) Text(subtitle, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (transaction.recurringExpenseId != null && isMonthlyActive) {
                    Icon(painterResource(R.drawable.ic_repeat), contentDescription = null, modifier = Modifier.size(14.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(stringResource(R.string.monthly_short), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        // 3. El color refuerza, pero el signo y la descripción accesible ya informan del tipo.
        Column(horizontalAlignment = Alignment.End, modifier = Modifier.semantics { contentDescription = amountDescription }) {
            Text(amountText, style = MaterialTheme.typography.titleSmall,
                color = if (isIncome) LumaThemeTokens.financeColors.income else MaterialTheme.colorScheme.onSurface)
            runningBalance?.let {
                Text(stringResource(R.string.balance_after, formatMoneyDisplay(it, transaction.money.currencyCode)),
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/**
 * Cabecera de un día dentro de la lista de movimientos.
 *
 * Entradas: fecha del grupo y hoy.
 * Salida: texto marcado como encabezado («Hoy · sábado 12», «lunes 1 dic»…).
 */
@Composable
fun DayHeader(date: LocalDate, today: LocalDate, modifier: Modifier = Modifier) {
    Text(
        formatDayHeader(date, today, stringResource(R.string.today), stringResource(R.string.yesterday)),
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.padding(start = 4.dp, top = 12.dp, bottom = 6.dp).semantics { heading() },
    )
}

/**
 * Hoja de detalle de un movimiento con sus acciones: editar, eliminar y regla mensual.
 *
 * Entradas: movimiento, categoría, estado de su regla y callbacks; cada acción cierra la hoja y
 * delega en el ViewModel, que sigue pidiendo confirmación antes de escribir.
 * Salida: [ModalBottomSheet] con el importe destacado.
 */
@Composable
fun TransactionDetailSheet(
    transaction: Transaction,
    category: Category?,
    isMonthlyActive: Boolean,
    onDismiss: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onRecurrenceChange: (Boolean) -> Unit,
) {
    val isIncome = transaction.type == TransactionType.INCOME
    val typeLabel = stringResource(if (isIncome) R.string.income_singular else R.string.expense)
    val monthlyDescription = stringResource(R.string.monthly_expense)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                CategoryAvatar(category, isIncome, size = 48.dp)
                Column(Modifier.weight(1f)) {
                    Text(transaction.description ?: category?.name ?: typeLabel, style = MaterialTheme.typography.titleLarge)
                    Text(listOfNotNull(category?.let { "${it.emoji} ${it.name}" } ?: typeLabel, formatDateDisplay(transaction.occurredAt)).joinToString(" · "),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Text(formatSignedMoney(transaction.signedAmountMinor(), transaction.money.currencyCode),
                style = MaterialTheme.typography.displaySmall,
                color = if (isIncome) LumaThemeTokens.financeColors.income else MaterialTheme.colorScheme.onSurface)
            if (!isIncome) {
                // Solo los gastos pueden convertirse en mensualidad; el cambio requiere confirmación.
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.monthly_expense), style = MaterialTheme.typography.bodyLarge)
                        if (transaction.recurringExpenseId != null) Text(
                            stringResource(if (isMonthlyActive) R.string.monthly_rule_active else R.string.monthly_rule_inactive),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = isMonthlyActive, onCheckedChange = onRecurrenceChange,
                        modifier = Modifier.semantics { contentDescription = monthlyDescription })
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onEdit, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text(stringResource(R.string.edit)) }
                OutlinedButton(onClick = onDelete, modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)) {
                    Text(stringResource(R.string.delete))
                }
            }
        }
    }
}

@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package dev.okami.luma.ui.recurring

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.okami.luma.R
import dev.okami.luma.domain.model.Category
import dev.okami.luma.domain.model.RecurringExpense
import dev.okami.luma.domain.validation.AmountInputError
import dev.okami.luma.ui.common.CategorySelector
import dev.okami.luma.ui.common.LumaCard
import dev.okami.luma.ui.common.PastDatePickerField
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.semantics.Role
import dev.okami.luma.domain.model.TransactionType
import dev.okami.luma.ui.common.formatSignedMoney
import dev.okami.luma.ui.theme.LumaThemeTokens
import java.time.LocalDate

/**
 * Recoge el estado de reglas mensuales y conecta sus acciones con Compose.
 *
 * Entrada: ViewModel de recurrencias.
 * Salida: pantalla lifecycle-aware.
 */
@Composable
fun RecurringExpensesRoute(
    viewModel: RecurringExpensesViewModel,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    RecurringExpensesScreen(
        state = state,
        onAdd = viewModel::showAddForm,
        onEdit = viewModel::edit,
        onDeactivate = { viewModel.requestDeactivate(it.id) },
        onDelete = viewModel::requestDelete,
        onTypeChange = viewModel::updateType,
        onDismissForm = viewModel::dismissForm,
        onAmountChange = viewModel::updateAmount,
        onDateChange = viewModel::updateStartDate,
        onDescriptionChange = viewModel::updateDescription,
        onCategoryChange = viewModel::updateCategory,
        onSave = viewModel::save,
        onDismissDeactivate = viewModel::dismissDeactivate,
        onConfirmDeactivate = viewModel::confirmDeactivate,
        onDeleteMovementsChange = viewModel::updateDeleteMovements,
        onDismissDelete = viewModel::dismissDelete,
        onConfirmDelete = viewModel::confirmDelete,
        onDismissError = viewModel::dismissError,
        modifier = modifier,
    )
}

/**
 * Renderiza reglas activas/inactivas y sus diálogos de gestión.
 *
 * Entradas: estado inmutable y callbacks.
 * Salida: superficie Material 3 sin acceso directo a Room.
 */
@Composable
fun RecurringExpensesScreen(
    state: RecurringExpensesUiState,
    onAdd: () -> Unit,
    onEdit: (RecurringExpense) -> Unit,
    onDeactivate: (RecurringExpense) -> Unit,
    onDelete: (RecurringExpense) -> Unit,
    onTypeChange: (TransactionType) -> Unit,
    onDismissForm: () -> Unit,
    onAmountChange: (String) -> Unit,
    onDateChange: (String) -> Unit,
    onDescriptionChange: (String) -> Unit,
    onCategoryChange: (String?) -> Unit,
    onSave: () -> Unit,
    onDismissDeactivate: () -> Unit,
    onConfirmDeactivate: () -> Unit,
    onDeleteMovementsChange: (Boolean) -> Unit,
    onDismissDelete: () -> Unit,
    onConfirmDelete: () -> Unit,
    onDismissError: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Scaffold(
        modifier = modifier.fillMaxSize(),
        // El título lo aporta la pestaña de Planificar; los márgenes de sistema, la app.
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = onAdd,
                icon = { Icon(painterResource(R.drawable.ic_add), contentDescription = null) },
                text = { Text(stringResource(R.string.new_rule)) },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp).padding(top = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (state.error) {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(stringResource(R.string.recurring_save_error), modifier = Modifier.weight(1f))
                        TextButton(onClick = onDismissError) { Text(stringResource(R.string.dismiss)) }
                    }
                }
            }
            when {
                state.isLoading -> CircularProgressIndicator()
                state.rules.isEmpty() -> Text(stringResource(R.string.recurring_empty))
                else -> LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 96.dp)) {
                    items(state.rules, key = RecurringExpense::id) { rule ->
                        RecurringRuleRow(
                            rule = rule,
                            category = state.categories.firstOrNull { it.id == rule.categoryId },
                            onEdit = { onEdit(rule) },
                            onDeactivate = { onDeactivate(rule) },
                            onDelete = { onDelete(rule) },
                        )
                    }
                }
            }
        }
    }

    if (state.isFormVisible) {
        RecurringRuleFormDialog(
            form = state.form,
            categories = state.categories,
            today = state.today,
            isSaving = state.isSaving,
            onDismiss = onDismissForm,
            onTypeChange = onTypeChange,
            onAmountChange = onAmountChange,
            onDateChange = onDateChange,
            onDescriptionChange = onDescriptionChange,
            onCategoryChange = onCategoryChange,
            onSave = onSave,
        )
    }
    if (state.pendingDeactivateId != null) {
        AlertDialog(
            onDismissRequest = onDismissDeactivate,
            title = { Text(stringResource(R.string.deactivate_monthly_expense)) },
            text = { Text(stringResource(R.string.deactivate_rule_message)) },
            confirmButton = {
                TextButton(onClick = onConfirmDeactivate) { Text(stringResource(R.string.deactivate)) }
            },
            dismissButton = {
                TextButton(onClick = onDismissDeactivate) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
    state.pendingDelete?.let { pending ->
        DeleteRuleDialog(pending, onDeleteMovementsChange, onDismissDelete, onConfirmDelete)
    }
}

/**
 * Confirma el borrado de una regla mensual.
 *
 * Entradas: borrado pendiente y acciones. Si la regla ya creó movimientos, deja elegir si se
 * borran también (marcado por defecto, pensado para reglas creadas por error).
 */
@Composable
private fun DeleteRuleDialog(
    pending: PendingRuleDelete,
    onDeleteMovementsChange: (Boolean) -> Unit,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.delete_rule_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.delete_rule_message))
                if (pending.movementCount > 0) {
                    Row(
                        Modifier.fillMaxWidth().toggleable(
                            value = pending.deleteMovements, role = Role.Checkbox,
                            onValueChange = onDeleteMovementsChange,
                        ),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = pending.deleteMovements, onCheckedChange = null)
                        Text(
                            pluralStringResource(R.plurals.delete_rule_movements, pending.movementCount, pending.movementCount),
                            modifier = Modifier.padding(start = 8.dp),
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm) { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/**
 * Resume una regla mensual y expone sus acciones seguras.
 *
 * Entradas: regla, categoría resuelta y callbacks.
 * Salida: tarjeta con el día del mes destacado, importe, categoría, estado y acciones.
 */
@Composable
private fun RecurringRuleRow(
    rule: RecurringExpense,
    category: Category?,
    onEdit: () -> Unit,
    onDeactivate: () -> Unit,
    onDelete: () -> Unit,
) {
    val isIncome = rule.type == TransactionType.INCOME
    LumaCard(modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(
                Modifier.size(44.dp).clip(MaterialTheme.shapes.small).background(MaterialTheme.colorScheme.surfaceContainerHighest),
                contentAlignment = Alignment.Center,
            ) { Text(rule.dayOfMonth.toString(), style = MaterialTheme.typography.titleMedium) }
            Column(Modifier.weight(1f)) {
                Text(rule.description ?: stringResource(if (isIncome) R.string.monthly_income_label else R.string.monthly_expense_label),
                    style = MaterialTheme.typography.bodyLarge)
                Text(
                    listOfNotNull(category?.let { "${it.emoji} ${it.name}" }, stringResource(R.string.monthly_day, rule.dayOfMonth),
                        stringResource(if (rule.active) R.string.active else R.string.inactive)).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                formatSignedMoney(if (isIncome) rule.money.amountMinor else -rule.money.amountMinor, rule.money.currencyCode),
                style = MaterialTheme.typography.titleSmall,
                color = if (isIncome) LumaThemeTokens.financeColors.income else MaterialTheme.colorScheme.onSurface,
            )
        }
        Row(modifier = Modifier.align(Alignment.End)) {
            if (rule.active) {
                TextButton(onClick = onEdit) { Text(stringResource(R.string.edit)) }
                TextButton(onClick = onDeactivate) { Text(stringResource(R.string.deactivate)) }
            }
            TextButton(onClick = onDelete) { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) }
        }
    }
}

/**
 * Edita una regla mensual (gasto o ingreso) con fecha, categoría y validación visibles; el
 * tipo solo se elige al crearla.
 *
 * Entradas: formulario, catálogo y callbacks.
 * Salida: diálogo desplazable que delega el guardado al ViewModel.
 */
@Composable
private fun RecurringRuleFormDialog(
    form: RecurringExpenseFormState,
    categories: List<Category>,
    today: LocalDate,
    isSaving: Boolean,
    onDismiss: () -> Unit,
    onTypeChange: (TransactionType) -> Unit,
    onAmountChange: (String) -> Unit,
    onDateChange: (String) -> Unit,
    onDescriptionChange: (String) -> Unit,
    onCategoryChange: (String?) -> Unit,
    onSave: () -> Unit,
) {
    val dateError = when {
        form.futureDate -> stringResource(R.string.future_date)
        form.invalidDate -> stringResource(R.string.invalid_date)
        else -> null
    }
    AlertDialog(
        onDismissRequest = { if (!isSaving) onDismiss() },
        title = {
            Text(
                stringResource(
                    if (form.editingId == null) R.string.new_monthly_expense
                    else R.string.edit_monthly_expense
                )
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (form.editingId == null) {
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        listOf(TransactionType.EXPENSE to R.string.expense, TransactionType.INCOME to R.string.income_singular)
                            .forEachIndexed { index, (type, label) ->
                                SegmentedButton(
                                    selected = form.type == type,
                                    onClick = { onTypeChange(type) },
                                    shape = SegmentedButtonDefaults.itemShape(index, 2),
                                ) { Text(stringResource(label)) }
                            }
                    }
                }
                OutlinedTextField(
                    value = form.amountText,
                    onValueChange = onAmountChange,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.amount)) },
                    suffix = { Text(form.currencyCode) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    isError = form.amountError != null,
                    supportingText = form.amountError?.let { error ->
                        { Text(recurringAmountError(error)) }
                    },
                    singleLine = true,
                )
                PastDatePickerField(
                    value = form.startDateText,
                    today = today,
                    label = stringResource(R.string.first_date),
                    errorText = dateError,
                    onDateSelected = onDateChange,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(stringResource(R.string.optional_category), style = MaterialTheme.typography.labelLarge)
                CategorySelector(categories, form.categoryId, onCategoryChange)
                OutlinedTextField(
                    value = form.descriptionText,
                    onValueChange = onDescriptionChange,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.description_optional)) },
                    isError = form.descriptionTooLong,
                    supportingText = if (form.descriptionTooLong) {
                        { Text(stringResource(R.string.description_too_long)) }
                    } else null,
                )
            }
        },
        confirmButton = { TextButton(onClick = onSave, enabled = !isSaving) { Text(stringResource(if (isSaving) R.string.saving else R.string.save)) } },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !isSaving) { Text(stringResource(R.string.cancel)) } },
    )
}

/**
 * Traduce un error monetario de dominio a texto breve del formulario recurrente.
 *
 * Entrada: error tipado.
 * Salida: mensaje en español.
 */
@Composable
private fun recurringAmountError(error: AmountInputError): String = when (error) {
    AmountInputError.EMPTY -> stringResource(R.string.amount_empty)
    AmountInputError.INVALID_FORMAT -> stringResource(R.string.amount_invalid)
    AmountInputError.INVALID_CURRENCY -> stringResource(R.string.currency_invalid)
    AmountInputError.TOO_MANY_DECIMALS -> stringResource(R.string.amount_too_many_decimals)
    AmountInputError.NON_POSITIVE -> stringResource(R.string.amount_non_positive)
    AmountInputError.OVERFLOW -> stringResource(R.string.amount_too_large)
}

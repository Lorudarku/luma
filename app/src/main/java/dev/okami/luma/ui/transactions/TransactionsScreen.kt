@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package dev.okami.luma.ui.transactions

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.okami.luma.R
import dev.okami.luma.domain.model.Category
import dev.okami.luma.domain.model.TransactionType
import dev.okami.luma.domain.validation.AmountInputError
import dev.okami.luma.domain.validation.AmountParseResult
import dev.okami.luma.domain.validation.MoneyInputParser
import dev.okami.luma.ui.common.CategorySelector
import dev.okami.luma.ui.common.PastDatePickerField
import dev.okami.luma.ui.common.formatMoneyDisplay
import java.time.LocalDate

/**
 * Recoge el estado del ViewModel respetando el ciclo de vida y conecta cada acción de usuario.
 *
 * Entradas: ViewModel de movimientos, modificador, cabecera y lista que aporta quien compone la app
 * (periodo, búsqueda y lista paginada del explorador). Sin lista solo se componen los diálogos, para
 * que otras pantallas puedan abrir el formulario de alta.
 * Salida: árbol Compose reactivo sin acceso directo a Room ni dependencia de otras pantallas.
 */
@Composable
fun TransactionsRoute(viewModel: TransactionsViewModel, modifier: Modifier = Modifier,
    headerContent: @Composable () -> Unit = {}, listContent: (@Composable () -> Unit)? = null) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    TransactionsScreen(
        state = state,
        onDismissForm = viewModel::dismissForm,
        onTypeChange = viewModel::updateType,
        onAmountChange = viewModel::updateAmount,
        onDateChange = viewModel::updateDate,
        onDescriptionChange = viewModel::updateDescription,
        onCategoryChange = viewModel::updateCategory,
        onRepeatMonthlyChange = viewModel::updateRepeatMonthly,
        onReview = viewModel::reviewTransaction,
        onDismissSave = viewModel::dismissSaveConfirmation,
        onConfirmSave = viewModel::confirmSave,
        onDismissDelete = viewModel::dismissDeleteConfirmation,
        onConfirmDelete = viewModel::confirmDelete,
        onDismissRecurrence = viewModel::dismissRecurrenceConfirmation,
        onConfirmRecurrence = viewModel::confirmRecurrenceChange,
        onDismissError = viewModel::dismissError,
        modifier = modifier,
        headerContent = headerContent,
        listContent = listContent,
    )
}

/**
 * Renderiza la pantalla de movimientos (si hay lista) y el formulario y las confirmaciones.
 *
 * Entradas: estado inmutable, callbacks explícitos, cabecera y lista opcional.
 * Salida: superficie Material 3; la persistencia permanece en capas inferiores.
 * Pasos: 1) título y cabecera aportada; 2) error y lista; 3) hojas y diálogos de alta, revisión,
 * borrado y regla mensual, que se componen también sin lista.
 */
@Composable
fun TransactionsScreen(
    state: TransactionsUiState,
    onDismissForm: () -> Unit,
    onTypeChange: (TransactionType) -> Unit,
    onAmountChange: (String) -> Unit,
    onDateChange: (String) -> Unit,
    onDescriptionChange: (String) -> Unit,
    onCategoryChange: (String?) -> Unit,
    onRepeatMonthlyChange: (Boolean) -> Unit,
    onReview: () -> Unit,
    onDismissSave: () -> Unit,
    onConfirmSave: () -> Unit,
    onDismissDelete: () -> Unit,
    onConfirmDelete: () -> Unit,
    onDismissRecurrence: () -> Unit,
    onConfirmRecurrence: () -> Unit,
    onDismissError: () -> Unit,
    modifier: Modifier = Modifier,
    headerContent: @Composable () -> Unit = {},
    listContent: (@Composable () -> Unit)? = null,
) {
    if (listContent != null) Column(
        modifier = modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 1. Título grande con el periodo y los filtros compartidos.
        Text(stringResource(R.string.nav_transactions), style = MaterialTheme.typography.headlineMedium,
            modifier = Modifier.padding(top = 16.dp).semantics { heading() })
        headerContent()
        // 2. Contenido principal.
        state.error?.let { error -> ErrorCard(error, onDismissError) }
        Box(Modifier.weight(1f)) { listContent() }
    }

    // 3. Las hojas y diálogos también se usan cuando otra pantalla aloja solo los diálogos.
    if (state.isFormVisible && !state.showSaveConfirmation) {
        TransactionFormSheet(
            form = state.form,
            categories = state.categories,
            today = state.today,
            onDismiss = onDismissForm,
            onTypeChange = onTypeChange,
            onAmountChange = onAmountChange,
            onDateChange = onDateChange,
            onDescriptionChange = onDescriptionChange,
            onCategoryChange = onCategoryChange,
            onRepeatMonthlyChange = onRepeatMonthlyChange,
            onReview = onReview,
        )
    }
    if (state.showSaveConfirmation) {
        SaveConfirmationDialog(state.form, state.categories, state.isSaving, onDismissSave, onConfirmSave)
    }
    if (state.pendingDeleteId != null) {
        DeleteConfirmationDialog(onDismissDelete, onConfirmDelete)
    }
    if (state.pendingRecurrenceTransactionId != null && state.pendingRecurrenceEnabled != null) {
        RecurrenceConfirmationDialog(
            enabled = state.pendingRecurrenceEnabled,
            isSaving = state.isUpdatingRecurrence,
            onDismiss = onDismissRecurrence,
            onConfirm = onConfirmRecurrence,
        )
    }
}

/**
 * Presenta un fallo recuperable sin mostrar información financiera interna.
 *
 * Entradas: tipo de error, callback y modificador.
 */
@Composable
private fun ErrorCard(
    error: TransactionsUiError,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val message = when (error) {
        TransactionsUiError.LOAD_FAILED -> stringResource(R.string.error_load)
        TransactionsUiError.SAVE_FAILED -> stringResource(R.string.error_save)
        TransactionsUiError.DELETE_FAILED -> stringResource(R.string.error_delete)
        TransactionsUiError.RECURRENCE_FAILED -> stringResource(R.string.recurrence_error)
    }
    Surface(modifier = modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.errorContainer) {
        Row(modifier = Modifier.padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(message, modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.onErrorContainer)
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.dismiss)) }
        }
    }
}

/**
 * Forma de una fila dentro de su grupo de día: solo el primero y el último llevan esquinas amplias.
 *
 * Entradas: si la fila abre y si cierra el grupo.
 * Salida: forma redondeada adecuada para que el grupo parezca una única tarjeta.
 */
fun groupItemShape(isFirst: Boolean, isLast: Boolean): RoundedCornerShape {
    val outer = 24.dp
    val inner = 4.dp
    return RoundedCornerShape(
        topStart = if (isFirst) outer else inner, topEnd = if (isFirst) outer else inner,
        bottomStart = if (isLast) outer else inner, bottomEnd = if (isLast) outer else inner,
    )
}

/**
 * Confirma un cambio que afecta a toda una regla mensual y no solo a la fila pulsada.
 *
 * Entradas: estado deseado, progreso y callbacks.
 * Salida: explicación explícita sobre generación futura y conservación del histórico.
 */
@Composable
private fun RecurrenceConfirmationDialog(
    enabled: Boolean,
    isSaving: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = { if (!isSaving) onDismiss() },
        title = {
            Text(
                stringResource(
                    if (enabled) R.string.activate_monthly_expense
                    else R.string.deactivate_monthly_expense
                )
            )
        },
        text = {
            Text(
                if (enabled) {
                    stringResource(R.string.activate_monthly_message)
                } else {
                    stringResource(R.string.deactivate_monthly_message)
                }
            )
        },
        confirmButton = {
            TextButton(onClick = onConfirm, enabled = !isSaving) {
                Text(
                    if (isSaving) stringResource(R.string.saving)
                    else stringResource(if (enabled) R.string.activate else R.string.deactivate)
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isSaving) { Text(stringResource(R.string.cancel)) }
        },
    )
}

/**
 * Hoja inferior con todos los campos de un movimiento, sin persistir durante la edición.
 *
 * Entradas: borrador, catálogo, fecha máxima y callbacks.
 * Salida: hoja con tipo, importe destacado, fecha, categoría, descripción y regla mensual; el
 * botón «Revisar» queda fijo bajo el contenido desplazable.
 * Pasos: 1) tipo con botones segmentados; 2) importe grande con su error; 3) resto de campos;
 * 4) revisar abre la confirmación del ViewModel.
 */
@Composable
private fun TransactionFormSheet(
    form: TransactionFormState,
    categories: List<Category>,
    today: LocalDate,
    onDismiss: () -> Unit,
    onTypeChange: (TransactionType) -> Unit,
    onAmountChange: (String) -> Unit,
    onDateChange: (String) -> Unit,
    onDescriptionChange: (String) -> Unit,
    onCategoryChange: (String?) -> Unit,
    onRepeatMonthlyChange: (Boolean) -> Unit,
    onReview: () -> Unit,
) {
    val dateError = when {
        form.futureDate -> stringResource(R.string.future_date)
        form.invalidDate -> stringResource(R.string.invalid_date)
        else -> null
    }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
            Text(
                stringResource(if (form.editingId == null) R.string.new_transaction else R.string.edit_transaction),
                style = MaterialTheme.typography.titleLarge,
            )
            Column(
                modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // 1. Gasto o ingreso, con el gasto primero por ser el caso habitual.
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
                // 2. El importe es el dato principal: tipografía grande y teclado decimal.
                OutlinedTextField(
                    value = form.amountText,
                    onValueChange = onAmountChange,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.amount)) },
                    suffix = { Text(form.currencyCode, style = MaterialTheme.typography.titleMedium) },
                    textStyle = MaterialTheme.typography.headlineMedium,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    isError = form.amountError != null,
                    supportingText = form.amountError?.let { error -> { Text(amountErrorMessage(error)) } },
                    singleLine = true,
                )
                // 3. Campos secundarios.
                Text(stringResource(R.string.optional_category), style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                CategorySelector(categories, form.categoryId, onCategoryChange)
                PastDatePickerField(
                    value = form.dateText,
                    today = today,
                    label = stringResource(R.string.date_iso),
                    errorText = dateError,
                    onDateSelected = onDateChange,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = form.descriptionText,
                    onValueChange = onDescriptionChange,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.description_optional)) },
                    maxLines = 3,
                    isError = form.descriptionTooLong,
                    supportingText = if (form.descriptionTooLong) {
                        { Text(stringResource(R.string.description_too_long)) }
                    } else null,
                )
                if (form.editingId == null) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(stringResource(R.string.monthly_expense))
                            Text(stringResource(R.string.monthly_same_day_hint), style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(checked = form.repeatMonthly, onCheckedChange = onRepeatMonthlyChange)
                    }
                }
            }
            // 4. Acciones fijas: cancelar o revisar antes de guardar.
            Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onDismiss, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.cancel))
                }
                Button(onClick = onReview, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.review))
                }
            }
        }
    }
}

/**
 * Muestra una previsualización antes de crear el movimiento o la regla mensual.
 *
 * Entradas: formulario ya validado, catálogo, progreso y callbacks.
 * Salida: confirmación explícita que evita escrituras accidentales, con el importe y la categoría
 * tal como se verán después.
 */
@Composable
private fun SaveConfirmationDialog(
    form: TransactionFormState,
    categories: List<Category>,
    isSaving: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    // El formulario ya es válido al llegar aquí; si no lo fuera, se muestra lo escrito sin inventar.
    val amount = when (val parsed = MoneyInputParser.parse(form.amountText, form.currencyCode)) {
        is AmountParseResult.Valid -> formatMoneyDisplay(parsed.money.amountMinor, parsed.money.currencyCode)
        is AmountParseResult.Invalid -> "${form.amountText} ${form.currencyCode}"
    }
    val category = categories.firstOrNull { it.id == form.categoryId }
    AlertDialog(
        onDismissRequest = { if (!isSaving) onDismiss() },
        title = {
            Text(
                stringResource(
                    if (form.repeatMonthly) R.string.confirm_monthly_expense
                    else R.string.confirm_transaction_title
                )
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(stringResource(R.string.confirm_amount, amount))
                Text(stringResource(R.string.confirm_category,
                    category?.let { "${it.emoji} ${it.name}" } ?: stringResource(R.string.no_category)))
                Text(stringResource(R.string.confirm_date, form.dateText))
                form.descriptionText.trim().takeIf { it.isNotEmpty() }?.let {
                    Text(stringResource(R.string.confirm_description, it))
                }
                if (form.repeatMonthly) Text(stringResource(R.string.monthly_no_future_hint))
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm, enabled = !isSaving) {
                Text(if (isSaving) stringResource(R.string.saving) else stringResource(R.string.save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isSaving) { Text(stringResource(R.string.back)) }
        },
    )
}

/**
 * Solicita confirmación antes de retirar un movimiento local.
 *
 * Entradas: callbacks de cancelación y confirmación.
 */
@Composable
private fun DeleteConfirmationDialog(onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.delete_transaction_title)) },
        text = { Text(stringResource(R.string.delete_transaction_message)) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(stringResource(R.string.delete)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/**
 * Traduce un error monetario tipado a un mensaje del formulario.
 *
 * Entrada: error del parser exacto.
 * Salida: texto en español.
 */
@Composable
private fun amountErrorMessage(error: AmountInputError): String = when (error) {
    AmountInputError.EMPTY -> stringResource(R.string.amount_empty)
    AmountInputError.INVALID_FORMAT -> stringResource(R.string.amount_invalid)
    AmountInputError.INVALID_CURRENCY -> stringResource(R.string.currency_invalid)
    AmountInputError.TOO_MANY_DECIMALS -> stringResource(R.string.amount_too_many_decimals)
    AmountInputError.NON_POSITIVE -> stringResource(R.string.amount_non_positive)
    AmountInputError.OVERFLOW -> stringResource(R.string.amount_too_large)
}

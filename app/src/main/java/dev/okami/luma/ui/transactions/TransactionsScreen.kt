@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package dev.okami.luma.ui.transactions

import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.okami.luma.R
import dev.okami.luma.domain.model.Category
import dev.okami.luma.domain.model.CurrencyTotals
import dev.okami.luma.domain.model.Money
import dev.okami.luma.domain.model.Transaction
import dev.okami.luma.domain.model.TransactionType
import dev.okami.luma.domain.validation.AmountInputError
import dev.okami.luma.ui.common.CategorySelector
import dev.okami.luma.ui.common.LumaCard
import dev.okami.luma.ui.common.PastDatePickerField
import dev.okami.luma.ui.common.formatMoneyDisplay
import dev.okami.luma.ui.common.lumaCardColor
import dev.okami.luma.ui.theme.LumaTheme
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Recoge el estado del ViewModel respetando el ciclo de vida y conecta cada acción de usuario.
 *
 * Entradas: ViewModel de movimientos, modificador, cabecera y lista alternativas opcionales que
 * aporta quien compone la app (p. ej. periodo y lista paginada del explorador), si solo deben
 * mostrarse los diálogos y si la pantalla lleva su propio botón de añadir.
 * Salida: árbol Compose reactivo sin acceso directo a Room ni dependencia de otras pantallas.
 */
@Composable
fun TransactionsRoute(viewModel: TransactionsViewModel, modifier: Modifier = Modifier,
    headerContent: (@Composable () -> Unit)? = null,
    listContent: (@Composable () -> Unit)? = null, dialogsOnly: Boolean = false, showAddButton: Boolean = true) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    TransactionsScreen(
        state = state,
        onAdd = viewModel::showAddForm,
        onEdit = viewModel::edit,
        onDelete = { viewModel.requestDelete(it.id) },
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
        onRecurrenceChange = viewModel::requestRecurrenceChange,
        onDismissRecurrence = viewModel::dismissRecurrenceConfirmation,
        onConfirmRecurrence = viewModel::confirmRecurrenceChange,
        onDismissError = viewModel::dismissError,
        modifier = modifier,
        headerContent = headerContent,
        listContent = listContent,
        showContent = !dialogsOnly,
        showAddButton = showAddButton,
    )
}

/**
 * Renderiza cabecera, lista agrupada por días, formulario y confirmaciones de movimientos.
 *
 * Entradas: estado inmutable, callbacks explícitos, ranuras opcionales de cabecera y lista, y si se
 * muestran el contenido y el botón flotante de añadir.
 * Salida: superficie Material 3; la persistencia permanece en capas inferiores.
 * Pasos: 1) título y cabecera aportada; 2) error, resumen y lista o estados de carga/vacío;
 * 3) hojas y diálogos de alta, revisión, borrado y regla mensual.
 */
@Composable
fun TransactionsScreen(
    state: TransactionsUiState,
    onAdd: () -> Unit,
    onEdit: (Transaction) -> Unit,
    onDelete: (Transaction) -> Unit,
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
    onRecurrenceChange: (Transaction, Boolean) -> Unit,
    onDismissRecurrence: () -> Unit,
    onConfirmRecurrence: () -> Unit,
    onDismissError: () -> Unit,
    modifier: Modifier = Modifier,
    headerContent: (@Composable () -> Unit)? = null,
    listContent: (@Composable () -> Unit)? = null,
    showContent: Boolean = true,
    showAddButton: Boolean = true,
) {
    if (showContent) Scaffold(
        modifier = modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        floatingActionButton = {
            // La barra inferior de la app ya ofrece «Añadir»; aquí solo si nadie más lo hace.
            if (showAddButton && !state.isFormVisible) {
                ExtendedFloatingActionButton(
                    onClick = onAdd,
                    icon = { Icon(painterResource(R.drawable.ic_add), contentDescription = null) },
                    text = { Text(stringResource(R.string.add_transaction)) },
                )
            }
        },
    ) { contentPadding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(contentPadding).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 1. Título grande y, si la app lo aporta, periodo y filtros compartidos.
            Text(stringResource(R.string.nav_transactions), style = MaterialTheme.typography.headlineMedium,
                modifier = Modifier.padding(top = 16.dp).semantics { heading() })
            headerContent?.invoke()
            // 2. Contenido principal.
            state.error?.let { error -> ErrorCard(error, onDismissError) }
            if (listContent == null) state.totals.forEach { totals -> SummaryCard(totals) }
            when {
                listContent != null -> Box(Modifier.weight(1f)) { listContent() }
                state.isLoading -> LoadingContent()
                state.transactions.isEmpty() -> EmptyContent()
                else -> TransactionList(
                    transactions = state.transactions,
                    runningBalances = state.runningBalances,
                    categories = state.categories,
                    activeRecurringRuleIds = state.recurringRules
                        .filter { it.active }
                        .mapTo(mutableSetOf()) { it.id },
                    today = state.today,
                    onEdit = onEdit,
                    onDelete = onDelete,
                    onRecurrenceChange = onRecurrenceChange,
                    modifier = Modifier.weight(1f),
                )
            }
        }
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
        SaveConfirmationDialog(state.form, state.isSaving, onDismissSave, onConfirmSave)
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
 * Muestra ingresos, gastos y balance de una moneda.
 *
 * Entrada: totales exactos y modificador.
 * Salida: tarjeta compacta de resumen.
 */
@Composable
private fun SummaryCard(totals: CurrencyTotals, modifier: Modifier = Modifier) {
    LumaCard(modifier = modifier.fillMaxWidth()) {
        Text(stringResource(R.string.summary_currency, totals.currencyCode), style = MaterialTheme.typography.titleSmall)
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            SummaryValue(stringResource(R.string.income), formatMoneyDisplay(totals.incomeMinor, totals.currencyCode))
            SummaryValue(stringResource(R.string.expenses), formatMoneyDisplay(totals.expenseMinor, totals.currencyCode))
            SummaryValue(stringResource(R.string.balance), formatMoneyDisplay(totals.balanceMinor, totals.currencyCode))
        }
    }
}

/**
 * Presenta una etiqueta y un valor del resumen alineados verticalmente.
 *
 * Entradas: etiqueta y dinero ya formateado.
 */
@Composable
private fun SummaryValue(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.titleSmall)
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
        TransactionsUiError.TOTALS_OVERFLOW -> stringResource(R.string.error_totals)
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
 * Muestra el estado de carga inicial centrado.
 *
 * Salida: indicador y descripción textual.
 */
@Composable
private fun LoadingContent() {
    Column(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        CircularProgressIndicator()
        Spacer(Modifier.height(12.dp))
        Text(stringResource(R.string.loading_transactions))
    }
}

/**
 * Explica el estado vacío y orienta hacia la acción flotante.
 *
 * Salida: mensaje puramente presentacional.
 */
@Composable
private fun EmptyContent() {
    Column(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(stringResource(R.string.empty_transactions_title), style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(8.dp))
        Text(stringResource(R.string.empty_transactions_message))
    }
}

/**
 * Renderiza movimientos agrupados por día dentro de tarjetas, con detalle al tocar.
 *
 * Entradas: lista, balances, catálogo, reglas activas, hoy y callbacks.
 * Salida: LazyColumn eficiente con claves estables y una hoja de detalle por movimiento.
 * Pasos: 1) inserta una cabecera cuando cambia el día; 2) redondea solo los extremos de cada grupo;
 * 3) la hoja de detalle reenvía edición, borrado y regla mensual a sus confirmaciones.
 */
@Composable
private fun TransactionList(
    transactions: List<Transaction>,
    runningBalances: Map<String, Long>,
    categories: List<Category>,
    activeRecurringRuleIds: Set<String>,
    today: LocalDate,
    onEdit: (Transaction) -> Unit,
    onDelete: (Transaction) -> Unit,
    onRecurrenceChange: (Transaction, Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    // El detalle guarda solo el id en memoria: ningún dato financiero entra en SavedState.
    var detailId by remember { mutableStateOf<String?>(null) }
    val zone = remember { ZoneId.systemDefault() }
    LazyColumn(modifier = modifier, contentPadding = PaddingValues(bottom = 96.dp)) {
        itemsIndexed(transactions, key = { _, transaction -> transaction.id }) { index, transaction ->
            // 1-2. El día se compara con el vecino para abrir y cerrar cada grupo.
            val day = transaction.occurredAt.atZone(zone).toLocalDate()
            val previousDay = transactions.getOrNull(index - 1)?.occurredAt?.atZone(zone)?.toLocalDate()
            val nextDay = transactions.getOrNull(index + 1)?.occurredAt?.atZone(zone)?.toLocalDate()
            Column {
                if (day != previousDay) DayHeader(day, today)
                Surface(shape = groupItemShape(day != previousDay, day != nextDay), color = lumaCardColor()) {
                    TransactionListItem(
                        transaction = transaction,
                        category = categories.firstOrNull { it.id == transaction.categoryId },
                        runningBalance = runningBalances[transaction.id],
                        isMonthlyActive = transaction.recurringExpenseId in activeRecurringRuleIds,
                        onClick = { detailId = transaction.id },
                    )
                }
            }
        }
    }
    // 3. Cada acción cierra la hoja antes de abrir su confirmación.
    transactions.firstOrNull { it.id == detailId }?.let { transaction ->
        TransactionDetailSheet(
            transaction = transaction,
            category = categories.firstOrNull { it.id == transaction.categoryId },
            isMonthlyActive = transaction.recurringExpenseId in activeRecurringRuleIds,
            onDismiss = { detailId = null },
            onEdit = { detailId = null; onEdit(transaction) },
            onDelete = { detailId = null; onDelete(transaction) },
            onRecurrenceChange = { enabled -> detailId = null; onRecurrenceChange(transaction, enabled) },
        )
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
                if (form.editingId == null && form.type == TransactionType.EXPENSE) {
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
 * Entradas: formulario, progreso y callbacks.
 * Salida: confirmación explícita que evita escrituras accidentales.
 */
@Composable
private fun SaveConfirmationDialog(
    form: TransactionFormState,
    isSaving: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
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
                Text(stringResource(R.string.confirm_amount, form.amountText, form.currencyCode))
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

/**
 * Proporciona datos ficticios para inspeccionar la nueva fila monetaria.
 *
 * Salida: preview sin repositorios ni datos reales.
 */
@Preview(name = "Claro", showBackground = true)
@Preview(name = "Oscuro", showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun TransactionsScreenPreview() {
    LumaTheme {
        TransactionsScreen(
            state = TransactionsUiState(
                transactions = listOf(
                    Transaction(
                        id = "preview-1",
                        type = TransactionType.EXPENSE,
                        money = Money(1_250, "EUR"),
                        occurredAt = Instant.parse("2026-08-30T10:00:00Z"),
                        description = "Compra ficticia",
                    )
                ),
                totals = listOf(CurrencyTotals("EUR", 0, 1_250, -1_250)),
                runningBalances = mapOf("preview-1" to -1_250),
                form = TransactionFormState(dateText = "30/08/2026"),
                isLoading = false,
            ),
            onAdd = {}, onEdit = {}, onDelete = {}, onDismissForm = {},
            onTypeChange = {}, onAmountChange = {}, onDateChange = {},
            onDescriptionChange = {}, onCategoryChange = {},
            onRepeatMonthlyChange = {}, onReview = {}, onDismissSave = {},
            onConfirmSave = {}, onDismissDelete = {}, onConfirmDelete = {},
            onRecurrenceChange = { _, _ -> }, onDismissRecurrence = {},
            onConfirmRecurrence = {},
            onDismissError = {},
        )
    }
}

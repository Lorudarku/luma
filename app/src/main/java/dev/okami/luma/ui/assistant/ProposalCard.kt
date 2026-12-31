@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package dev.okami.luma.ui.assistant

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.material3.Checkbox
import androidx.compose.foundation.selection.toggleable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.okami.luma.R
import dev.okami.luma.assistant.AssistantProposal
import dev.okami.luma.assistant.BalanceAdjustment
import dev.okami.luma.assistant.MovementChanges
import dev.okami.luma.assistant.MovementDraft
import dev.okami.luma.domain.model.Category
import dev.okami.luma.domain.model.Transaction
import dev.okami.luma.domain.model.TransactionType
import dev.okami.luma.domain.validation.AmountParseResult
import dev.okami.luma.domain.validation.MoneyInputParser
import dev.okami.luma.ui.common.CategoryAvatar
import dev.okami.luma.ui.common.CategorySelector
import dev.okami.luma.ui.common.LumaCard
import dev.okami.luma.ui.common.PastDatePickerField
import dev.okami.luma.ui.common.dateFormatter
import dev.okami.luma.ui.common.formatDateDisplay
import dev.okami.luma.ui.common.formatMoneyDisplay
import dev.okami.luma.ui.common.formatSignedMoney
import dev.okami.luma.ui.common.readableDate
import dev.okami.luma.ui.theme.LumaThemeTokens
import java.time.LocalDate

/** Acciones de la tarjeta de confirmación; todas pasan por el ViewModel. */
class ProposalActions(
    val onDraftChange: (Int, MovementDraft) -> Unit,
    val onRemoveDraft: (Int) -> Unit,
    val onMonthlyDay: (Int) -> Unit,
    val onSelectCandidate: (String) -> Unit,
    val onChanges: (MovementChanges) -> Unit,
    val onDeleteMovements: (Boolean) -> Unit,
    val onCategoryChange: (name: String, emoji: String) -> Unit,
    val onLimitChange: (categoryId: String?, amountText: String) -> Unit,
    val onConfirm: () -> Unit,
    val onDiscard: () -> Unit,
)

/**
 * Tarjeta con lo que el asistente ha entendido, editable antes de guardar.
 *
 * Entradas: propuesta, errores de validación, categorías, hoy, si está guardando y acciones.
 * Salida: tarjeta con el contenido propio de cada acción y los botones Descartar y Guardar.
 */
@Composable
fun ProposalCard(
    proposal: AssistantProposal,
    errors: Map<Int, Set<DraftError>>,
    categories: List<Category>,
    today: LocalDate,
    saving: Boolean,
    actions: ProposalActions,
    modifier: Modifier = Modifier,
) {
    LumaCard(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // 1. El contenido depende de la acción; los botones son comunes.
        val confirmLabel = when (proposal) {
            is AssistantProposal.CreateMovements -> {
                CreateMovementsContent(proposal, errors, categories, today, actions)
                pluralStringResource(R.plurals.assistant_save_count, proposal.drafts.size, proposal.drafts.size)
            }
            is AssistantProposal.CreateMonthly -> {
                MonthlyContent(proposal, errors[0].orEmpty(), categories, today, actions)
                stringResource(R.string.save)
            }
            is AssistantProposal.EditMovement -> {
                EditContent(proposal, errors[0].orEmpty(), categories, today, actions)
                stringResource(R.string.assistant_save_changes)
            }
            is AssistantProposal.DeleteMovement -> {
                if (proposal.multiple) {
                    Text(pluralStringResource(R.plurals.assistant_delete_many_title, proposal.candidates.size, proposal.candidates.size),
                        style = MaterialTheme.typography.titleMedium)
                    CandidateChecklist(proposal.candidates, proposal.selectedIds, categories, actions.onSelectCandidate)
                    pluralStringResource(R.plurals.assistant_delete_count, proposal.selectedIds.size, proposal.selectedIds.size)
                } else {
                    Text(stringResource(R.string.assistant_delete_title), style = MaterialTheme.typography.titleMedium)
                    CandidateList(proposal.candidates, proposal.selectedIds.firstOrNull(), categories, actions.onSelectCandidate)
                    stringResource(R.string.assistant_delete_confirm)
                }
            }
            is AssistantProposal.DeleteMonthly -> {
                DeleteMonthlyContent(proposal, categories, actions)
                stringResource(R.string.assistant_delete_confirm)
            }
            is AssistantProposal.CreateCategory -> {
                CreateCategoryContent(proposal, errors[0].orEmpty(), actions.onCategoryChange)
                stringResource(R.string.assistant_category_create)
            }
            is AssistantProposal.DeleteCategory -> {
                DeleteCategoryContent(proposal, actions.onSelectCandidate)
                stringResource(R.string.assistant_delete_confirm)
            }
            is AssistantProposal.SetLimit -> {
                SetLimitContent(proposal, errors[0].orEmpty(), categories, actions.onLimitChange)
                stringResource(R.string.assistant_limit_save)
            }
            is AssistantProposal.RemoveLimit -> {
                RemoveLimitContent(proposal, actions.onSelectCandidate)
                stringResource(R.string.assistant_limit_remove_confirm)
            }
        }
        if (errors.isNotEmpty()) {
            Text(stringResource(R.string.assistant_errors), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        // 2. Guardar es la única forma de escribir; descartar no deja rastro.
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = actions.onDiscard, enabled = !saving) { Text(stringResource(R.string.assistant_discard)) }
            val destructive = proposal is AssistantProposal.DeleteMovement || proposal is AssistantProposal.DeleteMonthly ||
                proposal is AssistantProposal.DeleteCategory
            val nothingSelected = proposal is AssistantProposal.DeleteMovement && proposal.selectedIds.isEmpty() ||
                proposal is AssistantProposal.DeleteMonthly && proposal.selectedId == null ||
                proposal is AssistantProposal.RemoveLimit && proposal.selectedId == null
            Button(
                onClick = actions.onConfirm,
                enabled = !saving && !nothingSelected,
                colors = if (destructive) ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error) else ButtonDefaults.buttonColors(),
            ) { Text(confirmLabel) }
        }
    }
}

/**
 * Lista de movimientos nuevos: cada fila se resume y se abre para corregirla.
 *
 * Las filas con errores se abren solas para que se vea qué corregir.
 */
@Composable
private fun CreateMovementsContent(
    proposal: AssistantProposal.CreateMovements,
    errors: Map<Int, Set<DraftError>>,
    categories: List<Category>,
    today: LocalDate,
    actions: ProposalActions,
) {
    var expanded by remember(proposal.drafts.size) { mutableIntStateOf(if (proposal.drafts.size == 1) 0 else -1) }
    if (proposal.adjustment == null) {
        Text(pluralStringResource(R.plurals.assistant_create_title, proposal.drafts.size, proposal.drafts.size),
            style = MaterialTheme.typography.titleMedium)
    } else {
        AdjustmentExplanation(proposal.adjustment)
    }
    proposal.drafts.forEachIndexed { index, draft ->
        if (index > 0) HorizontalDivider()
        val rowErrors = errors[index].orEmpty()
        DraftSummary(draft, categories, rowErrors.isNotEmpty()) { expanded = if (expanded == index) -1 else index }
        if (expanded == index || rowErrors.isNotEmpty() || draft.amountNeedsReview) {
            DraftEditor(draft, rowErrors, categories, today, showDate = true, showType = true,
                onChange = { actions.onDraftChange(index, it) },
                onRemove = { actions.onRemoveDraft(index) },
                onDone = { expanded = -1 })
        }
    }
}

/**
 * Explica de dónde sale el importe de un ajuste: lo que cuenta Luma frente a lo que hay de verdad.
 *
 * Entrada: cálculo del ajuste en unidades mínimas.
 */
@Composable
private fun AdjustmentExplanation(adjustment: BalanceAdjustment) {
    Text(stringResource(R.string.assistant_adjust_title), style = MaterialTheme.typography.titleMedium)
    Text(
        stringResource(
            R.string.assistant_adjust_explanation,
            formatMoneyDisplay(adjustment.currentMinor, ASSISTANT_CURRENCY),
            formatMoneyDisplay(adjustment.targetMinor, ASSISTANT_CURRENCY),
        ),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/**
 * Resumen de un movimiento propuesto: icono, concepto, fecha e importe con signo.
 *
 * Entradas: borrador, catálogo, si tiene errores (el concepto se pinta en rojo) y acción al tocar.
 */
@Composable
private fun DraftSummary(draft: MovementDraft, categories: List<Category>, hasErrors: Boolean, onClick: () -> Unit) {
    val category = categories.firstOrNull { it.id == draft.categoryId }
    val isIncome = draft.type == TransactionType.INCOME
    val amount = (MoneyInputParser.parse(draft.amountText, ASSISTANT_CURRENCY) as? AmountParseResult.Valid)?.money
    val title = draft.description.ifEmpty { category?.name ?: stringResource(if (isIncome) R.string.income_singular else R.string.expense) }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(onClickLabel = stringResource(R.string.assistant_edit_row), onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        CategoryAvatar(category, isIncome)
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = if (hasErrors) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
            Text(listOfNotNull(readableDate(draft.dateText).ifEmpty { null }, category?.name).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        when {
            amount != null -> Column(horizontalAlignment = Alignment.End) {
                Text(
                    formatSignedMoney(if (isIncome) amount.amountMinor else -amount.amountMinor, amount.currencyCode),
                    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                    color = when {
                        draft.amountNeedsReview -> MaterialTheme.colorScheme.error
                        isIncome -> LumaThemeTokens.financeColors.income
                        else -> MaterialTheme.colorScheme.onSurface
                    },
                )
                // Un importe que no estaba en el mensaje puede ser un error del modelo.
                if (draft.amountNeedsReview) Text(stringResource(R.string.assistant_check_amount),
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
            }
            else -> Text(stringResource(R.string.assistant_missing_amount), color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.labelLarge)
        }
    }
}

/**
 * Campos editables de un borrador: tipo, importe, fecha, concepto y categoría.
 *
 * Entradas: borrador, errores, catálogo, hoy, qué campos mostrar y acciones.
 */
@Composable
private fun DraftEditor(
    draft: MovementDraft,
    errors: Set<DraftError>,
    categories: List<Category>,
    today: LocalDate,
    showDate: Boolean,
    showType: Boolean,
    onChange: (MovementDraft) -> Unit,
    onRemove: (() -> Unit)?,
    onDone: (() -> Unit)?,
) {
    Column(Modifier.fillMaxWidth().padding(bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (showType) TypeSelector(draft.type) { onChange(draft.copy(type = it)) }
        AmountField(draft.amountText, DraftError.AMOUNT in errors) { onChange(draft.copy(amountText = it, amountNeedsReview = false)) }
        if (showDate) {
            PastDatePickerField(
                value = draft.dateText, today = today, label = stringResource(R.string.date_iso),
                errorText = when {
                    DraftError.FUTURE_DATE in errors -> stringResource(R.string.future_date)
                    DraftError.DATE in errors -> stringResource(R.string.invalid_date)
                    else -> null
                },
                onDateSelected = { onChange(draft.copy(dateText = it)) }, modifier = Modifier.fillMaxWidth(),
            )
        }
        OutlinedTextField(
            value = draft.description, onValueChange = { onChange(draft.copy(description = it)) },
            label = { Text(stringResource(R.string.assistant_note_label)) }, singleLine = true,
            isError = DraftError.DESCRIPTION in errors,
            supportingText = if (DraftError.DESCRIPTION in errors) { { Text(stringResource(R.string.description_too_long)) } } else null,
            modifier = Modifier.fillMaxWidth(),
        )
        CategorySelector(categories, draft.categoryId) { onChange(draft.copy(categoryId = it)) }
        if (onRemove != null || onDone != null) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                if (onRemove != null) TextButton(onClick = onRemove) {
                    Text(stringResource(R.string.assistant_remove_row), color = MaterialTheme.colorScheme.error)
                }
                if (onDone != null) TextButton(onClick = onDone) { Text(stringResource(R.string.assistant_done_editing)) }
            }
        }
    }
}

/** Selector Gasto / Ingreso. */
@Composable
private fun TypeSelector(selected: TransactionType, onSelected: (TransactionType) -> Unit) {
    val options = listOf(TransactionType.EXPENSE to R.string.expense, TransactionType.INCOME to R.string.income_singular)
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        options.forEachIndexed { index, (type, label) ->
            SegmentedButton(
                selected = selected == type, onClick = { onSelected(type) },
                shape = SegmentedButtonDefaults.itemShape(index, options.size),
            ) { Text(stringResource(label)) }
        }
    }
}

/** Campo de importe con teclado numérico y error visible. */
@Composable
private fun AmountField(value: String, isError: Boolean, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value, onValueChange = onChange, label = { Text(stringResource(R.string.amount)) },
        singleLine = true, isError = isError,
        supportingText = if (isError) { { Text(stringResource(R.string.amount_invalid)) } } else null,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        suffix = { Text("€") }, modifier = Modifier.fillMaxWidth(),
    )
}

/**
 * Gasto mensual: importe, día del mes y primer cargo calculado.
 *
 * Entradas: propuesta, errores, catálogo, hoy y acciones.
 */
@Composable
private fun MonthlyContent(
    proposal: AssistantProposal.CreateMonthly,
    errors: Set<DraftError>,
    categories: List<Category>,
    today: LocalDate,
    actions: ProposalActions,
) {
    val isIncome = proposal.draft.type == TransactionType.INCOME
    Text(stringResource(if (isIncome) R.string.assistant_monthly_title_income else R.string.assistant_monthly_title),
        style = MaterialTheme.typography.titleMedium)
    DraftSummary(proposal.draft, categories, errors.isNotEmpty()) {}
    Text(stringResource(R.string.assistant_monthly_every, proposal.dayOfMonth), style = MaterialTheme.typography.bodyMedium)
    Text(
        stringResource(if (isIncome) R.string.assistant_monthly_first_income else R.string.assistant_monthly_first,
            AssistantViewModel.firstMonthlyDate(proposal.dayOfMonth, today).format(dateFormatter())),
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    OutlinedTextField(
        value = proposal.dayOfMonth.toString(),
        onValueChange = { text -> text.toIntOrNull()?.let(actions.onMonthlyDay) },
        label = { Text(stringResource(R.string.assistant_monthly_day)) }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth(),
    )
    DraftEditor(proposal.draft, errors, categories, today, showDate = false, showType = true,
        onChange = { actions.onDraftChange(0, it) }, onRemove = null, onDone = null)
}

/**
 * Corrección: elegir el movimiento y revisar los valores nuevos.
 *
 * Entradas: propuesta, errores, catálogo, hoy y acciones.
 * Pasos: 1) candidatos; 2) solo los campos que cambian, editables.
 */
@Composable
private fun EditContent(
    proposal: AssistantProposal.EditMovement,
    errors: Set<DraftError>,
    categories: List<Category>,
    today: LocalDate,
    actions: ProposalActions,
) {
    Text(stringResource(R.string.assistant_edit_title), style = MaterialTheme.typography.titleMedium)
    // 1. El usuario elige; por defecto, el que mejor encaja.
    CandidateList(proposal.candidates, proposal.selectedId, categories, actions.onSelectCandidate)
    HorizontalDivider()
    Text(stringResource(R.string.assistant_changes), style = MaterialTheme.typography.titleSmall)
    // 2. Solo se muestra lo que cambia; lo demás se conserva.
    val changes = proposal.changes
    changes.type?.let { type -> TypeSelector(type) { actions.onChanges(changes.copy(type = it)) } }
    changes.amountText?.let { amount -> AmountField(amount, DraftError.AMOUNT in errors) { actions.onChanges(changes.copy(amountText = it)) } }
    changes.dateText?.let { date ->
        PastDatePickerField(
            value = date, today = today, label = stringResource(R.string.date_iso),
            errorText = if (DraftError.DATE in errors || DraftError.FUTURE_DATE in errors) stringResource(R.string.invalid_date) else null,
            onDateSelected = { actions.onChanges(changes.copy(dateText = it)) }, modifier = Modifier.fillMaxWidth(),
        )
    }
    changes.description?.let { note ->
        OutlinedTextField(
            value = note, onValueChange = { actions.onChanges(changes.copy(description = it)) },
            label = { Text(stringResource(R.string.assistant_note_label)) }, singleLine = true,
            isError = DraftError.DESCRIPTION in errors, modifier = Modifier.fillMaxWidth(),
        )
    }
    if (changes.changeCategory) {
        CategorySelector(categories, changes.categoryId) { actions.onChanges(changes.copy(categoryId = it)) }
    }
}

/**
 * Movimientos encontrados, para elegir uno con un botón de opción.
 *
 * Entradas: candidatos, elegido, catálogo y acción de elegir.
 */
/**
 * Elegir qué gasto o ingreso mensual se borra y si se llevan también sus movimientos.
 *
 * Entradas: propuesta, catálogo y acciones de la tarjeta.
 */
@Composable
private fun DeleteMonthlyContent(proposal: AssistantProposal.DeleteMonthly, categories: List<Category>, actions: ProposalActions) {
    Text(stringResource(R.string.assistant_delete_monthly_title), style = MaterialTheme.typography.titleMedium)
    if (proposal.candidates.size > 1 || proposal.selectedId == null) {
        Text(stringResource(R.string.assistant_which), style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    proposal.candidates.forEach { rule ->
        val category = categories.firstOrNull { it.id == rule.categoryId }
        val isIncome = rule.type == TransactionType.INCOME
        val selected = rule.id == proposal.selectedId
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .selectable(selected = selected, role = Role.RadioButton, onClick = { actions.onSelectCandidate(rule.id) }),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            RadioButton(selected = selected, onClick = null)
            CategoryAvatar(category, isIncome, size = 32.dp)
            Column(Modifier.weight(1f)) {
                Text(rule.description ?: category?.name ?: stringResource(if (isIncome) R.string.monthly_income_label else R.string.monthly_expense_label),
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(stringResource(R.string.monthly_day, rule.dayOfMonth), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(formatSignedMoney(if (isIncome) rule.money.amountMinor else -rule.money.amountMinor, rule.money.currencyCode),
                style = MaterialTheme.typography.bodyLarge)
        }
    }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .toggleable(value = proposal.deleteMovements, role = Role.Checkbox, onValueChange = actions.onDeleteMovements),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Checkbox(checked = proposal.deleteMovements, onCheckedChange = null)
        Text(stringResource(R.string.assistant_delete_monthly_movements))
    }
}

/**
 * Lista de movimientos para borrar varios: todos empiezan marcados y se pueden desmarcar.
 *
 * Entradas: candidatos, marcados, catálogo y acción al tocar una fila.
 */
@Composable
private fun CandidateChecklist(candidates: List<Transaction>, selectedIds: Set<String>, categories: List<Category>, onToggle: (String) -> Unit) {
    candidates.forEach { transaction ->
        val category = categories.firstOrNull { it.id == transaction.categoryId }
        val isIncome = transaction.type == TransactionType.INCOME
        val checked = transaction.id in selectedIds
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .toggleable(value = checked, role = Role.Checkbox, onValueChange = { onToggle(transaction.id) }),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Checkbox(checked = checked, onCheckedChange = null)
            CategoryAvatar(category, isIncome, size = 32.dp)
            Column(Modifier.weight(1f)) {
                Text(transaction.description ?: category?.name ?: stringResource(if (isIncome) R.string.income_singular else R.string.expense),
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(formatDateDisplay(transaction.occurredAt, dateFormatter()), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(formatSignedMoney(if (isIncome) transaction.money.amountMinor else -transaction.money.amountMinor, transaction.money.currencyCode),
                style = MaterialTheme.typography.bodyLarge)
        }
    }
}

@Composable
private fun CandidateList(candidates: List<Transaction>, selectedId: String?, categories: List<Category>, onSelect: (String) -> Unit) {
    if (candidates.size > 1) {
        Text(stringResource(R.string.assistant_which), style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    candidates.forEach { transaction ->
        val category = categories.firstOrNull { it.id == transaction.categoryId }
        val isIncome = transaction.type == TransactionType.INCOME
        val selected = transaction.id == selectedId
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .selectable(selected = selected, role = Role.RadioButton, onClick = { onSelect(transaction.id) }),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            RadioButton(selected = selected, onClick = null)
            CategoryAvatar(category, isIncome, size = 32.dp)
            Column(Modifier.weight(1f)) {
                Text(transaction.description ?: category?.name ?: stringResource(if (isIncome) R.string.income_singular else R.string.expense),
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(formatDateDisplay(transaction.occurredAt, dateFormatter()), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(formatMoneyDisplay(transaction.money.amountMinor, transaction.money.currencyCode),
                style = MaterialTheme.typography.bodyLarge)
        }
    }
}

/**
 * Categoría nueva: vista previa y campos de nombre y emoji, editables antes de crearla.
 *
 * Entradas: propuesta, errores de la fila 0 y acción al cambiar cualquiera de los dos campos.
 */
@Composable
private fun CreateCategoryContent(
    proposal: AssistantProposal.CreateCategory,
    errors: Set<DraftError>,
    onChange: (String, String) -> Unit,
) {
    Text(stringResource(R.string.new_category_title), style = MaterialTheme.typography.titleMedium)
    // Vista previa tal y como aparecerá en los selectores de categoría.
    Text("${proposal.emoji} ${proposal.name}".trim(), style = MaterialTheme.typography.headlineSmall)
    OutlinedTextField(
        value = proposal.name, onValueChange = { onChange(it, proposal.emoji) },
        label = { Text(stringResource(R.string.category_name)) }, singleLine = true,
        isError = DraftError.CATEGORY_NAME in errors || DraftError.CATEGORY_DUPLICATE in errors,
        supportingText = when {
            DraftError.CATEGORY_DUPLICATE in errors -> { { Text(stringResource(R.string.assistant_category_duplicate)) } }
            DraftError.CATEGORY_NAME in errors -> { { Text(stringResource(R.string.category_name_error)) } }
            else -> null
        },
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
        value = proposal.emoji, onValueChange = { onChange(proposal.name, it) },
        label = { Text(stringResource(R.string.category_emoji)) }, singleLine = true,
        isError = DraftError.CATEGORY_EMOJI in errors,
        supportingText = { Text(stringResource(if (DraftError.CATEGORY_EMOJI in errors) R.string.category_emoji_error else R.string.category_emoji_hint)) },
        modifier = Modifier.fillMaxWidth(),
    )
}

/**
 * Elegir qué categoría se elimina, con el aviso de que sus movimientos se conservan sin categoría.
 *
 * Entradas: propuesta y acción al elegir otra.
 */
@Composable
private fun DeleteCategoryContent(proposal: AssistantProposal.DeleteCategory, onSelect: (String) -> Unit) {
    Text(stringResource(R.string.delete_category_title), style = MaterialTheme.typography.titleMedium)
    if (proposal.candidates.size > 1) {
        Text(stringResource(R.string.assistant_which), style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    CategoryChoices(proposal.candidates, proposal.selectedId, onSelect)
    Text(stringResource(R.string.delete_category_message), style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/**
 * Categorías para elegir una con un botón de opción.
 *
 * Entradas: candidatas, elegida (`null` si ninguna) y acción de elegir.
 */
@Composable
private fun CategoryChoices(candidates: List<Category>, selectedId: String?, onSelect: (String) -> Unit) {
    candidates.forEach { category ->
        val selected = category.id == selectedId
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .selectable(selected = selected, role = Role.RadioButton, onClick = { onSelect(category.id) }),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            RadioButton(selected = selected, onClick = null)
            CategoryAvatar(category, isIncome = false, size = 32.dp)
            Text(category.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/**
 * Límite mensual: de qué categoría es, para qué sirve, el que ya había, el importe y la categoría, ambos editables.
 *
 * Entradas: propuesta, errores, catálogo y acción al cambiar categoría o importe.
 */
@Composable
private fun SetLimitContent(
    proposal: AssistantProposal.SetLimit,
    errors: Set<DraftError>,
    categories: List<Category>,
    onChange: (String?, String) -> Unit,
) {
    // La fila de categorías se desplaza y puede no enseñar la elegida: el título siempre la dice.
    val category = categories.firstOrNull { it.id == proposal.categoryId }
    Text(if (category == null) stringResource(R.string.assistant_limit_title) else stringResource(R.string.assistant_limit_title_for, "${category.emoji} ${category.name}"),
        style = MaterialTheme.typography.titleMedium)
    // Que no parezca un gasto: el importe también podría serlo.
    Text(stringResource(R.string.assistant_limit_explanation), style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
    proposal.previous?.let {
        Text(stringResource(R.string.assistant_limit_previous, formatMoneyDisplay(it.amountMinor, it.currencyCode)), style = MaterialTheme.typography.bodyMedium)
    }
    AmountField(proposal.amountText, DraftError.AMOUNT in errors) { onChange(proposal.categoryId, it) }
    if (proposal.amountNeedsReview) Text(stringResource(R.string.assistant_check_amount),
        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
    CategorySelector(categories, proposal.categoryId) { onChange(it, proposal.amountText) }
    if (proposal.categoryId == null) Text(
        stringResource(R.string.assistant_limit_choose_category), style = MaterialTheme.typography.bodySmall,
        color = if (DraftError.CATEGORY_MISSING in errors) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/**
 * Elegir de qué categoría se quita el límite, con el aviso de que lo demás no cambia.
 *
 * Entradas: propuesta y acción al elegir otra.
 */
@Composable
private fun RemoveLimitContent(proposal: AssistantProposal.RemoveLimit, onSelect: (String) -> Unit) {
    Text(stringResource(R.string.assistant_limit_remove_title), style = MaterialTheme.typography.titleMedium)
    if (proposal.candidates.size > 1) {
        Text(stringResource(R.string.assistant_which), style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    CategoryChoices(proposal.candidates, proposal.selectedId, onSelect)
    proposal.candidates.singleOrNull()?.monthlyLimit?.let {
        Text(stringResource(R.string.assistant_limit_previous, formatMoneyDisplay(it.amountMinor, it.currencyCode)), style = MaterialTheme.typography.bodyMedium)
    }
    Text(stringResource(R.string.assistant_limit_remove_message), style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
}

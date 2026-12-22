@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package dev.okami.luma.ui.categories

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.okami.luma.R
import dev.okami.luma.domain.model.Category
import dev.okami.luma.ui.common.CategoryAvatar
import dev.okami.luma.ui.common.LumaCard
import dev.okami.luma.ui.common.amountErrorText
import dev.okami.luma.ui.common.formatMoneyDisplay

private val COMMON_EMOJIS = listOf("🍎", "💻", "🍽️", "⛽", "🏠", "🚗", "💊", "🎮", "📦")

/**
 * Recoge el estado de categorías y conecta la lista con sus operaciones de gestión.
 *
 * Entradas: ViewModel retenido por la sesión y modificador.
 * Salida: superficie Compose reactiva y lifecycle-aware sin dependencia de otras pantallas.
 */
@Composable
fun CategoriesRoute(viewModel: CategoriesViewModel, modifier: Modifier = Modifier) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    CategoriesScreen(
        state = state,
        onAdd = viewModel::showAddForm,
        onEdit = viewModel::edit,
        onDelete = { viewModel.requestDelete(it.id) },
        onDismissForm = viewModel::dismissForm,
        onNameChange = viewModel::updateName,
        onEmojiChange = viewModel::updateEmoji,
        onLimitChange = viewModel::updateLimit,
        onSave = viewModel::save,
        onDismissDelete = viewModel::dismissDelete,
        onConfirmDelete = viewModel::confirmDelete,
        onDismissError = viewModel::dismissError,
        modifier = modifier,
    )
}

/**
 * Gestión de categorías: lista con editar y borrar, botón de nueva categoría y sus diálogos.
 *
 * Entradas: estado inmutable y callbacks explícitos. El gasto por categoría se consulta en Inicio
 * («En qué se ha ido»), así que aquí no se repite.
 * Salida: pantalla Material 3 sin acceso directo a repositorios.
 * Pasos: 1) error recuperable; 2) carga, vacío o lista; 3) formulario y confirmación de borrado.
 */
@Composable
fun CategoriesScreen(
    state: CategoriesUiState,
    onAdd: () -> Unit,
    onEdit: (Category) -> Unit,
    onDelete: (Category) -> Unit,
    onDismissForm: () -> Unit,
    onNameChange: (String) -> Unit,
    onEmojiChange: (String) -> Unit,
    onLimitChange: (String) -> Unit,
    onSave: () -> Unit,
    onDismissDelete: () -> Unit,
    onConfirmDelete: () -> Unit,
    onDismissError: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Scaffold(
        modifier = modifier.fillMaxSize(),
        // El título y «volver» los aporta la página de Ajustes que aloja la lista.
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = onAdd,
                icon = { Icon(painterResource(R.drawable.ic_add), contentDescription = null) },
                text = { Text(stringResource(R.string.new_category)) },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp).padding(top = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 1-2. Error arriba y, debajo, el contenido según su estado.
            if (state.error) CategoryErrorCard(onDismissError)
            when {
                state.isLoading -> CircularProgressIndicator()
                state.categories.isEmpty() -> Text(stringResource(R.string.categories_empty))
                else -> CategoryList(state.categories, onEdit, onDelete)
            }
        }
    }

    // 3. Diálogos de alta/edición y de borrado.
    if (state.isFormVisible) {
        CategoryFormDialog(state.form, onDismissForm, onNameChange, onEmojiChange, onLimitChange, onSave)
    }
    if (state.pendingDeleteId != null) {
        CategoryDeleteDialog(onDismissDelete, onConfirmDelete)
    }
}

/** Muestra un fallo genérico sin exponer nombres internos de Room o datos financieros. */
@Composable
private fun CategoryErrorCard(onDismiss: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.categories_error),
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.dismiss)) }
        }
    }
}

/**
 * Lista de categorías: nombre con su icono, su límite mensual si lo tiene y las acciones de editar y borrar.
 *
 * Entradas: catálogo y acciones de editar y borrar.
 * Salida: lista desplazable con un margen final para no quedar bajo el botón de nueva categoría.
 */
@Composable
private fun CategoryList(categories: List<Category>, onEdit: (Category) -> Unit, onDelete: (Category) -> Unit) {
    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 96.dp)) {
        items(categories, key = { it.id }) { category ->
            LumaCard(Modifier.fillMaxWidth(), contentPadding = PaddingValues(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    CategoryAvatar(category, isIncome = false)
                    Column(Modifier.weight(1f)) {
                        Text(category.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        category.monthlyLimit?.let {
                            Text(stringResource(R.string.category_limit_summary, formatMoneyDisplay(it.amountMinor, it.currencyCode)),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    TextButton(onClick = { onEdit(category) }) { Text(stringResource(R.string.edit)) }
                    TextButton(onClick = { onDelete(category) }) {
                        Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }
}

/** Edita nombre, emoji (con accesos rápidos Unicode del sistema) y límite mensual opcional. */
@Composable
private fun CategoryFormDialog(
    form: CategoryFormState,
    onDismiss: () -> Unit,
    onNameChange: (String) -> Unit,
    onEmojiChange: (String) -> Unit,
    onLimitChange: (String) -> Unit,
    onSave: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                stringResource(
                    if (form.editingId == null) R.string.new_category_title
                    else R.string.edit_category_title
                )
            )
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = form.name,
                    onValueChange = onNameChange,
                    label = { Text(stringResource(R.string.category_name)) },
                    isError = form.invalidName,
                    supportingText = if (form.invalidName) {
                        { Text(stringResource(R.string.category_name_error)) }
                    } else null,
                    singleLine = true,
                )
                OutlinedTextField(
                    value = form.emoji,
                    onValueChange = onEmojiChange,
                    label = { Text(stringResource(R.string.category_emoji)) },
                    isError = form.invalidEmoji,
                    supportingText = if (form.invalidEmoji) {
                        { Text(stringResource(R.string.category_emoji_error)) }
                    } else {
                        { Text(stringResource(R.string.category_emoji_hint)) }
                    },
                    singleLine = true,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    COMMON_EMOJIS.take(6).forEach { emoji ->
                        TextButton(onClick = { onEmojiChange(emoji) }) { Text(emoji) }
                    }
                }
                OutlinedTextField(
                    value = form.limitText,
                    onValueChange = onLimitChange,
                    label = { Text(stringResource(R.string.category_limit)) },
                    suffix = { Text(form.limitCurrency) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    isError = form.limitError != null,
                    supportingText = {
                        Text(form.limitError?.let { amountErrorText(it) } ?: stringResource(R.string.category_limit_hint))
                    },
                    singleLine = true,
                )
            }
        },
        confirmButton = { TextButton(onClick = onSave) { Text(stringResource(R.string.save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** Solicita confirmación antes de retirar una categoría y limpiar referencias. */
@Composable
private fun CategoryDeleteDialog(onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.delete_category_title)) },
        text = { Text(stringResource(R.string.delete_category_message)) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(stringResource(R.string.delete)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

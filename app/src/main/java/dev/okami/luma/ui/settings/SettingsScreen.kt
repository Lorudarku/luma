@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
package dev.okami.luma.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.okami.luma.R
import dev.okami.luma.ui.categories.CategoriesUiState
import dev.okami.luma.ui.categories.CategoryContentActions
import dev.okami.luma.ui.common.CategoryAvatar
import dev.okami.luma.ui.common.LumaCard

/** Páginas de Ajustes: el menú y las pantallas que cuelgan de él. */
enum class SettingsPage { MENU, RECURRING, CATEGORIES, ASSISTANT, LICENSES }

/**
 * Pantalla de una página de Ajustes con su barra superior y botón para volver.
 *
 * Entradas: título, acción de volver, modificador y contenido.
 * Salida: columna a pantalla completa; el contenido ocupa el resto.
 */
@Composable
fun SettingsFrame(title: String, onBack: () -> Unit, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Column(modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text(title) },
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(painterResource(R.drawable.ic_chevron_left), contentDescription = stringResource(R.string.settings_back))
                }
            },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
        )
        content()
    }
}

/**
 * Menú de Ajustes: lo que se configura una vez y no se consulta a diario.
 *
 * Entradas: tema aplicado y su alternancia, apertura de cada página y de seguridad (opcional).
 * Salida: tarjeta con gastos mensuales, categorías, asistente, tema oscuro, seguridad y copias (si
 * existe) y licencias.
 */
@Composable
fun SettingsMenu(darkTheme: Boolean, onToggleTheme: () -> Unit, onOpen: (SettingsPage) -> Unit, onOpenSecurity: (() -> Unit)?) {
    val colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
    LumaCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.Top) {
        ListItem(headlineContent = { Text(stringResource(R.string.recurring_title)) },
            supportingContent = { Text(stringResource(R.string.settings_recurring_hint)) },
            leadingContent = { Icon(painterResource(R.drawable.ic_nav_recurring), contentDescription = null) },
            colors = colors, modifier = Modifier.clickableRow { onOpen(SettingsPage.RECURRING) })
        ListItem(headlineContent = { Text(stringResource(R.string.categories_title)) },
            supportingContent = { Text(stringResource(R.string.settings_categories_hint)) },
            leadingContent = { Icon(painterResource(R.drawable.ic_nav_statistics), contentDescription = null) },
            colors = colors, modifier = Modifier.clickableRow { onOpen(SettingsPage.CATEGORIES) })
        ListItem(headlineContent = { Text(stringResource(R.string.settings_assistant)) },
            supportingContent = { Text(stringResource(R.string.assistant_setup_title)) },
            leadingContent = { Icon(painterResource(R.drawable.ic_assistant), contentDescription = null) },
            colors = colors, modifier = Modifier.clickableRow { onOpen(SettingsPage.ASSISTANT) })
        ListItem(headlineContent = { Text(stringResource(R.string.settings_dark_theme)) },
            leadingContent = { Icon(painterResource(R.drawable.ic_dark_mode), contentDescription = null) },
            trailingContent = { Switch(checked = darkTheme, onCheckedChange = { onToggleTheme() }) },
            colors = colors, modifier = Modifier.clickableRow(onToggleTheme))
        if (onOpenSecurity != null) ListItem(headlineContent = { Text(stringResource(R.string.settings_security)) },
            supportingContent = { Text(stringResource(R.string.settings_security_hint)) },
            leadingContent = { Icon(painterResource(R.drawable.ic_lock), contentDescription = null) },
            colors = colors, modifier = Modifier.clickableRow(onOpenSecurity))
        ListItem(headlineContent = { Text(stringResource(R.string.settings_licenses)) },
            supportingContent = { Text(stringResource(R.string.settings_licenses_hint)) },
            colors = colors, modifier = Modifier.clickableRow { onOpen(SettingsPage.LICENSES) })
    }
}

/** Fila pulsable con área táctil completa. */
private fun Modifier.clickableRow(onClick: () -> Unit): Modifier = fillMaxWidth().clickable(onClick = onClick)

/**
 * Lista de gestión de categorías: nombre con su icono y las acciones de editar y borrar.
 *
 * Entradas: estado de categorías y sus acciones. El gasto por categoría se consulta en Inicio
 * («En qué se ha ido»), así que aquí no se repite.
 * Salida: lista desplazable con un margen final para no quedar bajo el botón de nueva categoría.
 */
@Composable
fun CategoryManagementList(state: CategoriesUiState, actions: CategoryContentActions) {
    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 96.dp)) {
        items(state.categories, key = { it.id }) { category ->
            LumaCard(Modifier.fillMaxWidth(), contentPadding = PaddingValues(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    CategoryAvatar(category, isIncome = false)
                    Text(category.name, style = MaterialTheme.typography.titleMedium, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    TextButton(onClick = { actions.onEdit(category) }) { Text(stringResource(R.string.edit)) }
                    TextButton(onClick = { actions.onDelete(category) }) {
                        Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }
}

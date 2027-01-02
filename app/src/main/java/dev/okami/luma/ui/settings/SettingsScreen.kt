@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
package dev.okami.luma.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.okami.luma.R
import dev.okami.luma.ui.common.LumaCard
import dev.okami.luma.ui.reminder.reminderSummary

/** Páginas de Ajustes: el menú y las pantallas que cuelgan de él. */
enum class SettingsPage { MENU, RECURRING, CATEGORIES, ASSISTANT, REMINDER, EXPORT, WELCOME, PRIVACY, LICENSES }

/**
 * Pantalla de una página de Ajustes con su barra superior y botón para volver.
 *
 * Entradas: título, acción de volver, modificador del contenido (p. ej. márgenes de las barras del sistema,
 * que quedan dentro del fondo) y contenido.
 * Salida: columna a pantalla completa sobre el fondo del tema; el contenido ocupa el resto.
 */
@Composable
fun SettingsFrame(title: String, onBack: () -> Unit, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    // La superficie da el fondo y el color de texto del tema: sin ella el texto sale negro sobre el fondo de Android.
    Surface(color = MaterialTheme.colorScheme.background) {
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
}

/**
 * Menú de Ajustes: lo que se configura una vez y no se consulta a diario.
 *
 * Entradas: tema aplicado y su alternancia, apertura de cada página y de seguridad (opcional), y si
 * el asistente puede funcionar en este móvil.
 * Salida: tarjeta con gastos mensuales, categorías, asistente (si puede funcionar), recordatorio, tema oscuro, seguridad y
 * copias (si existe), exportación a CSV, guía de inicio, política de privacidad y licencias; se desplaza si no cabe entera.
 */
@Composable
fun SettingsMenu(darkTheme: Boolean, onToggleTheme: () -> Unit, onOpen: (SettingsPage) -> Unit, onOpenSecurity: (() -> Unit)?,
    showAssistant: Boolean = true) {
    val colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
    // Con el móvil en horizontal o letra grande no caben todas las filas.
    LumaCard(Modifier.verticalScroll(rememberScrollState()).fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.Top) {
        ListItem(headlineContent = { Text(stringResource(R.string.recurring_title)) },
            supportingContent = { Text(stringResource(R.string.settings_recurring_hint)) },
            leadingContent = { Icon(painterResource(R.drawable.ic_nav_recurring), contentDescription = null) },
            colors = colors, modifier = Modifier.clickableRow { onOpen(SettingsPage.RECURRING) })
        ListItem(headlineContent = { Text(stringResource(R.string.categories_title)) },
            supportingContent = { Text(stringResource(R.string.settings_categories_hint)) },
            leadingContent = { Icon(painterResource(R.drawable.ic_nav_statistics), contentDescription = null) },
            colors = colors, modifier = Modifier.clickableRow { onOpen(SettingsPage.CATEGORIES) })
        if (showAssistant) ListItem(headlineContent = { Text(stringResource(R.string.settings_assistant)) },
            supportingContent = { Text(stringResource(R.string.settings_assistant_hint)) },
            leadingContent = { Icon(painterResource(R.drawable.ic_assistant), contentDescription = null) },
            colors = colors, modifier = Modifier.clickableRow { onOpen(SettingsPage.ASSISTANT) })
        ListItem(headlineContent = { Text(stringResource(R.string.reminder_title)) },
            supportingContent = { Text(reminderSummary()) },
            leadingContent = { Icon(painterResource(R.drawable.ic_calendar), contentDescription = null) },
            colors = colors, modifier = Modifier.clickableRow { onOpen(SettingsPage.REMINDER) })
        ListItem(headlineContent = { Text(stringResource(R.string.settings_dark_theme)) },
            leadingContent = { Icon(painterResource(R.drawable.ic_dark_mode), contentDescription = null) },
            trailingContent = { Switch(checked = darkTheme, onCheckedChange = { onToggleTheme() }) },
            colors = colors, modifier = Modifier.clickableRow(onToggleTheme))
        if (onOpenSecurity != null) ListItem(headlineContent = { Text(stringResource(R.string.settings_security)) },
            supportingContent = { Text(stringResource(R.string.settings_security_hint)) },
            leadingContent = { Icon(painterResource(R.drawable.ic_lock), contentDescription = null) },
            colors = colors, modifier = Modifier.clickableRow(onOpenSecurity))
        ListItem(headlineContent = { Text(stringResource(R.string.export_title)) },
            supportingContent = { Text(stringResource(R.string.settings_export_hint)) },
            leadingContent = { Icon(painterResource(R.drawable.ic_arrow_up), contentDescription = null) },
            colors = colors, modifier = Modifier.clickableRow { onOpen(SettingsPage.EXPORT) })
        ListItem(headlineContent = { Text(stringResource(R.string.settings_welcome)) },
            supportingContent = { Text(stringResource(R.string.settings_welcome_hint)) },
            leadingContent = { Icon(painterResource(R.drawable.ic_nav_home), contentDescription = null) },
            colors = colors, modifier = Modifier.clickableRow { onOpen(SettingsPage.WELCOME) })
        ListItem(headlineContent = { Text(stringResource(R.string.settings_privacy)) },
            supportingContent = { Text(stringResource(R.string.settings_privacy_hint)) },
            colors = colors, modifier = Modifier.clickableRow { onOpen(SettingsPage.PRIVACY) })
        ListItem(headlineContent = { Text(stringResource(R.string.settings_licenses)) },
            supportingContent = { Text(stringResource(R.string.settings_licenses_hint)) },
            colors = colors, modifier = Modifier.clickableRow { onOpen(SettingsPage.LICENSES) })
    }
}

/** Fila pulsable con área táctil completa. */
private fun Modifier.clickableRow(onClick: () -> Unit): Modifier = fillMaxWidth().clickable(onClick = onClick)


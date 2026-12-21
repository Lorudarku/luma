@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package dev.okami.luma.ui.reminder

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.text.format.DateFormat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimeInput
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import dev.okami.luma.R
import dev.okami.luma.reminder.DailyReminder
import dev.okami.luma.reminder.ReminderSettings
import dev.okami.luma.ui.common.LumaCard
import java.time.LocalTime
import java.time.format.DateTimeFormatter

/**
 * Página del recordatorio diario: activarlo y elegir la hora.
 *
 * Efectos: guarda y programa cada cambio al momento.
 * Pasos: 1) el permiso de notificaciones se pide solo al activarlo; 2) la hora se elige en un
 * diálogo; 3) si Android bloquea las notificaciones, se explica y se abre su pantalla de ajustes.
 */
@Composable
fun ReminderScreen() {
    val context = LocalContext.current
    val reminder = remember { DailyReminder(context) }
    var settings by remember { mutableStateOf(reminder.read()) }
    var blocked by remember { mutableStateOf(settings.enabled && !notificationsAllowed(context)) }
    var choosingTime by remember { mutableStateOf(false) }
    val save = { next: ReminderSettings ->
        reminder.update(next)
        settings = next
    }
    // 1. Sin permiso no se activa: un interruptor encendido que nunca avisa engañaría.
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        blocked = !granted
        if (granted) save(settings.copy(enabled = true))
    }
    val toggle = { enable: Boolean ->
        when {
            !enable -> { blocked = false; save(settings.copy(enabled = false)) }
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED ->
                permission.launch(Manifest.permission.POST_NOTIFICATIONS)
            !notificationsAllowed(context) -> blocked = true
            else -> { blocked = false; save(settings.copy(enabled = true)) }
        }
    }
    val colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        LumaCard(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.Top) {
            ListItem(
                headlineContent = { Text(stringResource(R.string.reminder_enable)) },
                supportingContent = { Text(stringResource(R.string.reminder_enable_hint)) },
                trailingContent = { Switch(checked = settings.enabled, onCheckedChange = null) },
                colors = colors,
                modifier = Modifier.toggleable(settings.enabled, role = Role.Switch, onValueChange = toggle),
            )
            // 2. La hora solo importa con el recordatorio activo.
            if (settings.enabled) ListItem(
                headlineContent = { Text(stringResource(R.string.reminder_time)) },
                trailingContent = { Text(formatTime(settings.time, context), style = MaterialTheme.typography.titleMedium) },
                colors = colors, modifier = Modifier.clickable { choosingTime = true },
            )
        }
        // 3. Una vez denegado, Android ya no vuelve a preguntar: hay que ir a sus ajustes.
        if (blocked) {
            Text(stringResource(R.string.reminder_blocked), color = MaterialTheme.colorScheme.error)
            OutlinedButton(onClick = {
                context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
            }) { Text(stringResource(R.string.reminder_open_settings)) }
        }
        Text(stringResource(R.string.reminder_privacy), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (choosingTime) TimeDialog(settings.time, onDismiss = { choosingTime = false }) {
        choosingTime = false
        save(settings.copy(time = it))
    }
}

/** Diálogo para escribir la hora, en el formato de 12 o 24 horas del teléfono. */
@Composable
private fun TimeDialog(current: LocalTime, onDismiss: () -> Unit, onChoose: (LocalTime) -> Unit) {
    val state = rememberTimePickerState(current.hour, current.minute, DateFormat.is24HourFormat(LocalContext.current))
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.reminder_time)) },
        text = { TimeInput(state) },
        confirmButton = { TextButton(onClick = { onChoose(LocalTime.of(state.hour, state.minute)) }) { Text(stringResource(R.string.reminder_save_time)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** Resumen para el menú de Ajustes: «Desactivado» o «Cada día a las 21:00». */
@Composable
fun reminderSummary(): String {
    val context = LocalContext.current
    val settings = remember { DailyReminder(context).read() }
    return if (settings.enabled) stringResource(R.string.reminder_summary_on, formatTime(settings.time, context))
    else stringResource(R.string.reminder_summary_off)
}

/** Hora con el formato de 12 o 24 horas del teléfono. */
private fun formatTime(time: LocalTime, context: Context): String =
    time.format(DateTimeFormatter.ofPattern(if (DateFormat.is24HourFormat(context)) "H:mm" else "h:mm a"))

/** Indica si Android deja mostrar notificaciones de Luma. */
private fun notificationsAllowed(context: Context): Boolean = NotificationManagerCompat.from(context).areNotificationsEnabled()

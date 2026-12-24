package dev.okami.luma.ui.security

import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import dev.okami.luma.R
import dev.okami.luma.security.BackupDelivery
import dev.okami.luma.security.EncryptedBackupRepository.Companion.MIN_PASSWORD_CHARACTERS
import dev.okami.luma.ui.settings.SettingsFrame
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.activity.compose.BackHandler

/**
 * Ajustes privados: crear y restaurar copias cifradas y borrar los datos.
 *
 * Entradas: ViewModel de la sesión, copia elegida para restaurar (o `null`), guardado en curso de una
 * copia nueva y acciones; [onChooseDestination] abre el selector cuando la copia ya está cifrada.
 * Pasos: 1) recoge los resultados pendientes; 2) la contraseña se pide aquí, antes de elegir dónde
 * guardar, y no pasa por SavedState; 3) avance y resultado.
 * Volver cierra primero el formulario de copia nueva; mientras se cifra o se restaura no hace nada,
 * para no dejar la operación a medias.
 */
@Composable
fun SecurityScreen(viewModel: SecurityViewModel, document: Uri?, onConsumed: () -> Unit,
    onChooseDestination: () -> Unit, onImport: () -> Unit, onBack: () -> Unit, onErase: () -> Unit,
    delivery: BackupDelivery? = null, onDeliveryShown: () -> Unit = {},
    recoveryOnly: Boolean = false, onRestored: () -> Unit = {}) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val busy = state.busy
    val saving = delivery == BackupDelivery.SAVING
    var creating by remember { mutableStateOf(false) }
    var erase by remember { mutableStateOf(false) }
    val back = {
        if (!busy) {
            viewModel.cancelPreview()
            if (creating) creating = false else onBack()
        }
    }
    BackHandler(onBack = back)
    // 1. Cada resultado se recoge una vez; el aviso queda en el ViewModel y se olvida al bloquear.
    LaunchedEffect(state.completion) {
        when (viewModel.consumeCompletion()) {
            SecurityCompletion.BACKUP_READY -> { creating = false; onChooseDestination() }
            SecurityCompletion.RESTORED -> { onConsumed(); onRestored() }
            null -> Unit
        }
    }
    LaunchedEffect(delivery) {
        val message = when (delivery) {
            BackupDelivery.SAVED -> R.string.security_exported
            BackupDelivery.FAILED -> R.string.security_export_failed
            BackupDelivery.CANCELLED -> R.string.security_export_cancelled
            BackupDelivery.SAVING, null -> null
        }
        if (message != null) { viewModel.showMessage(message); onDeliveryShown() }
    }
    // Misma barra con «volver» que el resto de páginas de Ajustes.
    SettingsFrame(stringResource(R.string.explore_security), back, Modifier.safeDrawingPadding()) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(stringResource(R.string.security_description))
            Text(stringResource(R.string.security_limits), style = MaterialTheme.typography.bodySmall)
            // 2. El formulario ocupa el sitio de los botones: es lo único que falta por hacer.
            when {
                document != null -> PasswordForm(isNew = false, busy, onInvalid = viewModel::showMessage,
                    onSubmit = { viewModel.verify(document, it) }, onCancel = { viewModel.cancelPreview(); onConsumed() })
                creating -> PasswordForm(isNew = true, busy, onInvalid = viewModel::showMessage,
                    onSubmit = viewModel::createBackup, onCancel = { viewModel.showMessage(null); creating = false })
                else -> {
                    if (!recoveryOnly) Button(onClick = { viewModel.showMessage(null); creating = true }, enabled = !busy && !saving) {
                        Text(stringResource(R.string.security_export))
                    }
                    OutlinedButton(onClick = onImport, enabled = !busy && !saving) { Text(stringResource(R.string.security_import)) }
                }
            }
            // 3. Junto a los botones, para que se vea sin desplazarse; TalkBack también lo anuncia.
            Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
                if (busy || saving) CircularProgressIndicator()
                if (saving) Text(stringResource(R.string.security_saving))
                state.message?.let { Text(stringResource(it)) }
            }
            Text(stringResource(R.string.security_backup_warning))
            HorizontalDivider()
            Text(stringResource(R.string.security_privacy_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.security_privacy))
            if (!recoveryOnly) TextButton(onClick = { erase = true }, enabled = !busy && !saving) { Text(stringResource(R.string.security_erase), color = MaterialTheme.colorScheme.error) }
        }
    }
    state.summary?.let { checked -> AlertDialog(onDismissRequest = viewModel::cancelPreview,
        title = { Text(stringResource(R.string.security_replace)) },
        text = { Text(stringResource(R.string.security_replace_counts, checked.transactions, checked.categories, checked.rules)) },
        confirmButton = { TextButton(enabled = !busy, onClick = viewModel::confirmRestore) { Text(stringResource(R.string.security_replace)) } },
        dismissButton = { TextButton(enabled = !busy, onClick = viewModel::cancelPreview) { Text(stringResource(R.string.cancel)) } }) }
    if (erase) AlertDialog(onDismissRequest = { erase = false }, title = { Text(stringResource(R.string.security_erase)) },
        text = { Text(stringResource(R.string.security_erase_warning)) },
        confirmButton = { TextButton(onClick = { erase = false; onErase() }) { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = { erase = false }) { Text(stringResource(R.string.cancel)) } })
}

/**
 * Pide la contraseña de una copia y la entrega como array que limpia quien la recibe.
 *
 * Entradas: si la copia es nueva (entonces se repite y se exige longitud), operación en curso, aviso de
 * contraseña no válida, envío y cancelación. Efectos: vacía los campos al enviar y al desaparecer.
 */
@Composable
private fun PasswordForm(isNew: Boolean, busy: Boolean, onInvalid: (Int) -> Unit, onSubmit: (CharArray) -> Unit, onCancel: () -> Unit) {
    var password by remember { mutableStateOf("") }
    var confirmation by remember { mutableStateOf("") }
    DisposableEffect(Unit) { onDispose { password = ""; confirmation = "" } }
    Text(stringResource(if (isNew) R.string.security_password_new else R.string.security_password_existing))
    PasswordField(password, { password = it }, R.string.security_password, busy)
    if (isNew) PasswordField(confirmation, { confirmation = it }, R.string.security_confirm_password, busy)
    Button(enabled = !busy && password.isNotEmpty(), onClick = {
        if (isNew && (password.length < MIN_PASSWORD_CHARACTERS || password != confirmation)) {
            onInvalid(R.string.security_password_error)
        } else {
            val secret = password.toCharArray()
            password = ""; confirmation = ""
            onSubmit(secret)
        }
    }) { Text(stringResource(if (isNew) R.string.security_choose_destination else R.string.security_verify)) }
    TextButton(onClick = onCancel, enabled = !busy) { Text(stringResource(R.string.cancel)) }
}

/** Campo de contraseña oculto y sin autocorrección; entradas valor, cambio, etiqueta y operación en curso. */
@Composable
private fun PasswordField(value: String, onChange: (String) -> Unit, label: Int, busy: Boolean) =
    OutlinedTextField(value, onChange, label = { Text(stringResource(label)) },
        visualTransformation = PasswordVisualTransformation(), singleLine = true, enabled = !busy,
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password))

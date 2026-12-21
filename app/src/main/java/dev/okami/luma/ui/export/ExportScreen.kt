package dev.okami.luma.ui.export

import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.okami.luma.R

/**
 * Página para exportar los movimientos a CSV.
 *
 * Entradas: ViewModel, documento recién elegido (o `null`), aviso de que ya se ha recogido y apertura
 * del selector de Android.
 * Pasos: 1) antes de elegir destino se avisa de que el archivo no va cifrado; 2) abrir el selector
 * bloquea Luma, así que la escritura empieza al volver y desbloquear; 3) se dice cuántos movimientos
 * se han escrito.
 */
@Composable
fun ExportScreen(viewModel: ExportViewModel, document: Uri?, onConsumed: () -> Unit, onChooseFile: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var warning by remember { mutableStateOf(false) }
    // 2. El usuario ya confirmó antes de elegir el archivo: no se le vuelve a preguntar.
    LaunchedEffect(document) {
        if (document != null) {
            viewModel.export(document)
            onConsumed()
        }
    }
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(stringResource(R.string.export_description))
        Text(stringResource(R.string.export_columns), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Button(onClick = { warning = true }, enabled = state != ExportState.Writing) { Text(stringResource(R.string.export_action)) }
        // 3. Resultado, anunciado también por TalkBack.
        Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
            when (val current = state) {
                ExportState.Idle -> Unit
                ExportState.Writing -> CircularProgressIndicator()
                is ExportState.Done -> Text(pluralStringResource(R.plurals.export_done, current.movements, current.movements))
                ExportState.Failed -> Text(stringResource(R.string.export_failed), color = MaterialTheme.colorScheme.error)
            }
        }
    }
    // 1. Es la única salida de datos legibles de Luma: se confirma cada vez.
    if (warning) AlertDialog(
        onDismissRequest = { warning = false },
        title = { Text(stringResource(R.string.export_warning_title)) },
        text = { Text(stringResource(R.string.export_warning_body)) },
        confirmButton = { TextButton(onClick = { warning = false; onChooseFile() }) { Text(stringResource(R.string.export_choose_file)) } },
        dismissButton = { TextButton(onClick = { warning = false }) { Text(stringResource(R.string.cancel)) } },
    )
}

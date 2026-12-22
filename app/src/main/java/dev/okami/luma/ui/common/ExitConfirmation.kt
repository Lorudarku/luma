package dev.okami.luma.ui.common

import androidx.activity.compose.BackHandler
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import dev.okami.luma.R

/**
 * Último eslabón de «atrás»: cuando ninguna pantalla puede retroceder, pregunta antes de salir.
 *
 * Debe componerse antes que el resto de la interfaz: los `BackHandler` registrados después tienen
 * prioridad, así que este solo recibe el gesto cuando nadie más lo atiende.
 * Entrada: acción de salir. Efectos: muestra un diálogo; «Salir» ejecuta [onExit] y «Cancelar»,
 * atrás o tocar fuera lo cierran sin más.
 */
@Composable
fun ExitConfirmation(onExit: () -> Unit) {
    var asking by rememberSaveable { mutableStateOf(false) }
    BackHandler { asking = true }
    if (asking) AlertDialog(
        onDismissRequest = { asking = false },
        title = { Text(stringResource(R.string.exit_title)) },
        confirmButton = { TextButton(onClick = { asking = false; onExit() }) { Text(stringResource(R.string.exit_confirm)) } },
        dismissButton = { TextButton(onClick = { asking = false }) { Text(stringResource(R.string.cancel)) } },
    )
}

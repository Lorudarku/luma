package dev.okami.luma.ui.assistant

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.okami.luma.R
import dev.okami.luma.assistant.DownloadStatus
import dev.okami.luma.assistant.InternetStatus
import dev.okami.luma.assistant.ModelChoice
import dev.okami.luma.assistant.ModelImportResult
import dev.okami.luma.ui.common.LumaCard
import kotlinx.coroutines.delay

/** Cada cuánto se comprueba la conexión en el paso de internet. */
private const val PROBE_INTERVAL_MILLIS = 3_000L

/** Pasos de la guía de descarga, en orden. */
private enum class GuideStep { INTRO, INTERNET, CHOOSE, PROGRESS, DONE }

/**
 * Acciones de la guía de descarga.
 *
 * [onDownload] recibe los modelos elegidos y si se aceptan datos móviles; [onClose] la cierra
 * (también «Ahora no»); [onPick] abre el selector para quien ya tiene el archivo.
 */
class GuideActions(
    val onDownload: (List<ModelChoice>, Boolean) -> Unit,
    val onCancelDownloads: () -> Unit,
    val onPick: () -> Unit,
    val onClose: () -> Unit,
    val onProbeInternet: suspend () -> Unit = {},
)

/** Paso guardado de la guía, su cambio y sus acciones, para incrustarla en otra pantalla. */
class GuideHost(val step: String, val onStep: (String) -> Unit, val actions: GuideActions)

/** Nombre visible de cada modelo. */
internal fun ModelChoice.label(): Int = when (this) {
    ModelChoice.GEMMA_4_E2B -> R.string.model_gemma_name
    ModelChoice.LFM3_1_7B -> R.string.model_lfm3_name
}

/** Para qué sirve cada modelo, en una línea. */
private fun ModelChoice.summary(): Int = when (this) {
    ModelChoice.GEMMA_4_E2B -> R.string.guide_model_gemma
    ModelChoice.LFM3_1_7B -> R.string.guide_model_lfm3
}

/**
 * Nombre de un modelo con la etiqueta «Recomendado» si es el que Luma aconseja.
 *
 * Entradas: modelo y texto con su nombre. Salida: fila que pasa la etiqueta debajo si no cabe.
 */
@Composable
private fun ModelName(choice: ModelChoice, text: String) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        Text(text, style = MaterialTheme.typography.bodyLarge)
        if (choice == ModelChoice.DEFAULT) {
            Surface(shape = MaterialTheme.shapes.extraSmall, color = MaterialTheme.colorScheme.primaryContainer) {
                Text(stringResource(R.string.model_recommended), style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp))
            }
        }
    }
}

/** Tamaño legible de un número de bytes. */
private fun Context.size(bytes: Long): String = Formatter.formatShortFileSize(this, bytes)

/** Abre la ficha de Luma en Ajustes de Android, donde se permite o se quita el uso de datos. */
private fun Context.openAppSettings() {
    startActivity(
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    )
}

/**
 * Guía paso a paso para descargar el asistente: qué es, internet un momento, qué modelos, descarga
 * y cierre.
 *
 * Entradas: estado de instalación (modelos, descarga y red), paso guardado y su cambio (fuera de
 * la composición, para sobrevivir a la ida a Ajustes), acciones y modificador.
 * Pasos: 1) con una descarga pedida, la guía salta a su avance; 2) al vaciarse la cola con algún
 * modelo instalado, muestra el final; 3) atrás vuelve al paso anterior si lo hay; 4) cada paso es
 * una tarjeta con su botón para seguir.
 */
@Composable
fun ModelDownloadGuide(
    state: ModelInstallState,
    stepName: String,
    onStep: (String) -> Unit,
    actions: GuideActions,
    modifier: Modifier = Modifier,
) {
    val download = state.download
    val busy = download.queued.isNotEmpty() || download.status == DownloadStatus.DOWNLOADING
    // 1-2. La descarga manda sobre el paso elegido a mano.
    val step = when {
        busy -> GuideStep.PROGRESS
        GuideStep.valueOf(stepName) == GuideStep.PROGRESS && state.installed.isNotEmpty() -> GuideStep.DONE
        // Cancelada sin nada instalado: se vuelve a elegir.
        GuideStep.valueOf(stepName) == GuideStep.PROGRESS -> GuideStep.CHOOSE
        else -> GuideStep.valueOf(stepName)
    }
    LaunchedEffect(step) { onStep(step.name) }
    // 3. Atrás retrocede un paso; desde el primero, el avance o el final, lo atiende quien muestra la guía.
    val previous = when (step) {
        GuideStep.INTERNET -> GuideStep.INTRO
        GuideStep.CHOOSE -> GuideStep.INTERNET
        else -> null
    }
    BackHandler(previous != null) { previous?.let { onStep(it.name) } }
    Column(
        modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (step != GuideStep.DONE) {
            Text(stringResource(R.string.guide_step, step.ordinal + 1, GuideStep.PROGRESS.ordinal + 1),
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        // 4. Un paso cada vez.
        LumaCard(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            when (step) {
                GuideStep.INTRO -> IntroStep(onNext = { onStep(GuideStep.INTERNET.name) }, onLater = actions.onClose)
                GuideStep.INTERNET -> InternetStep(state.internet, actions.onProbeInternet, onNext = { onStep(GuideStep.CHOOSE.name) })
                GuideStep.CHOOSE -> ChooseStep(state, actions, onBack = { onStep(GuideStep.INTERNET.name) })
                GuideStep.PROGRESS -> ProgressStep(state, actions)
                GuideStep.DONE -> DoneStep(state, actions.onClose)
            }
        }
    }
}

/**
 * Paso 1: qué es el asistente y por qué hay que descargarlo.
 *
 * Entradas: seguir y dejarlo para más tarde.
 */
@Composable
private fun IntroStep(onNext: () -> Unit, onLater: () -> Unit) {
    Text(stringResource(R.string.assistant_setup_title), style = MaterialTheme.typography.titleLarge)
    Text(stringResource(R.string.guide_intro_body), style = MaterialTheme.typography.bodyMedium)
    Text(stringResource(R.string.guide_intro_privacy), style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
    Button(onClick = onNext, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.guide_start)) }
    TextButton(onClick = onLater, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.guide_later)) }
}

/**
 * Paso 2: Luma necesita internet solo para la descarga; si está bloqueado, se activa un momento.
 *
 * Entradas: conectividad actual de Luma, comprobación real de la conexión y seguir.
 */
@Composable
private fun InternetStep(internet: InternetStatus, probe: suspend () -> Unit, onNext: () -> Unit) {
    val context = LocalContext.current
    // Mientras se ve este paso, se comprueba cada pocos segundos: así cambia al activarlo en Ajustes.
    LaunchedEffect(Unit) {
        while (true) {
            probe()
            delay(PROBE_INTERVAL_MILLIS)
        }
    }
    Text(stringResource(R.string.guide_internet_title), style = MaterialTheme.typography.titleLarge)
    Text(stringResource(R.string.guide_internet_body), style = MaterialTheme.typography.bodyMedium)
    val (status, color) = when (internet) {
        InternetStatus.UNMETERED -> R.string.guide_internet_wifi to MaterialTheme.colorScheme.primary
        InternetStatus.METERED -> R.string.guide_internet_metered to MaterialTheme.colorScheme.tertiary
        InternetStatus.NONE -> R.string.guide_internet_none to MaterialTheme.colorScheme.error
    }
    Text(stringResource(status), color = color, style = MaterialTheme.typography.titleSmall,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    if (internet == InternetStatus.NONE) {
        Text(stringResource(R.string.guide_internet_how), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    OutlinedButton(onClick = context::openAppSettings, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.guide_open_app_settings))
    }
    Button(onClick = onNext, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(if (internet == InternetStatus.NONE) R.string.guide_continue_anyway else R.string.guide_continue))
    }
}

/**
 * Paso 3: elegir uno o los dos modelos, ver cuánto ocupan y descargar.
 *
 * Entradas: estado (modelos ya instalados y red), acciones y volver al paso anterior.
 * Pasos: 1) marca por defecto el recomendado que falte; 2) con datos móviles, pide aceptarlo de
 * forma explícita; 3) descarga lo marcado o, como alternativa, copia un archivo propio.
 */
@Composable
private fun ChooseStep(state: ModelInstallState, actions: GuideActions, onBack: () -> Unit) {
    val context = LocalContext.current
    // 1. Gemma por defecto, salvo que ya esté.
    var chosen by rememberSaveable {
        mutableStateOf(listOf(ModelChoice.DEFAULT).filterNot { it in state.installed }.map { it.id })
    }
    var useMobileData by rememberSaveable { mutableStateOf(false) }
    val selected = ModelChoice.entries.filter { it.id in chosen }
    Text(stringResource(R.string.guide_choose_title), style = MaterialTheme.typography.titleLarge)
    Text(stringResource(R.string.guide_choose_body), style = MaterialTheme.typography.bodyMedium)
    ModelChoice.entries.forEach { choice ->
        val installed = choice in state.installed
        val checked = installed || choice.id in chosen
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp).toggleable(value = checked, enabled = !installed, role = Role.Checkbox) {
                chosen = if (it) chosen + choice.id else chosen - choice.id
            },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Checkbox(checked = checked, onCheckedChange = null, enabled = !installed)
            Column(Modifier.weight(1f)) {
                ModelName(choice, stringResource(choice.label()) + " · " + context.size(choice.sizeBytes))
                Text(stringResource(if (installed) R.string.guide_already_installed else choice.summary()),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
    // 2. Varios GB por datos móviles solo si el usuario lo marca.
    if (state.internet == InternetStatus.METERED) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(value = useMobileData, role = Role.Checkbox) { useMobileData = it },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Checkbox(checked = useMobileData, onCheckedChange = null)
            Text(stringResource(R.string.guide_use_mobile_data))
        }
    }
    // 3. Descargar lo marcado; si ya está todo, solo queda cerrar.
    val total = selected.sumOf { it.sizeBytes }
    if (state.installed.size == ModelChoice.entries.size) {
        Button(onClick = actions.onClose, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.guide_all_installed)) }
    } else Button(onClick = { actions.onDownload(selected, useMobileData) }, enabled = selected.isNotEmpty(), modifier = Modifier.fillMaxWidth()) {
        Text(if (selected.isEmpty()) stringResource(R.string.guide_choose_none) else stringResource(R.string.guide_download, context.size(total)))
    }
    TextButton(onClick = actions.onPick, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.assistant_setup_pick)) }
    ImportResult(state)
    TextButton(onClick = onBack) { Text(stringResource(R.string.guide_back)) }
}

/**
 * Paso 4: avance de la cola, esperas y errores.
 *
 * Entradas: estado de instalación, acciones y si se ofrece salir de la guía (no en Ajustes).
 * Pasos: 1) qué modelo se baja y cuántos quedan; 2) barra y bytes; 3) espera de Wi-Fi o error con
 * su salida; 4) se puede salir o cancelar.
 */
@Composable
private fun ProgressStep(state: ModelInstallState, actions: GuideActions, showLeave: Boolean = true) {
    val context = LocalContext.current
    val download = state.download
    val current = download.current ?: download.queued.firstOrNull() ?: ModelChoice.DEFAULT
    val copying = state.progress
    // 1. Modelo actual de la cola.
    val done = (state.installed - download.queued.toSet()).size
    val total = done + download.queued.size
    Text(stringResource(R.string.guide_progress_title, stringResource(current.label())), style = MaterialTheme.typography.titleLarge)
    if (total > 1) Text(stringResource(R.string.guide_progress_count, (done + 1).coerceAtMost(total), total), style = MaterialTheme.typography.bodySmall)
    // 2. Avance.
    if (copying != null) {
        LinearProgressIndicator(progress = { copying }, modifier = Modifier.fillMaxWidth())
        Text(stringResource(R.string.assistant_setup_copying, (copying * 100).toInt()), style = MaterialTheme.typography.bodySmall)
    } else {
        val fraction = (download.downloadedBytes.toFloat() / download.totalBytes).coerceIn(0f, 1f)
        LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
        Text(stringResource(R.string.assistant_download_progress, context.size(download.downloadedBytes), context.size(download.totalBytes)),
            style = MaterialTheme.typography.bodySmall, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    }
    // 3. Situaciones que necesitan al usuario.
    when (download.status) {
        DownloadStatus.WAITING_FOR_WIFI -> {
            Text(stringResource(if (state.internet == InternetStatus.NONE) R.string.guide_waiting_internet else R.string.guide_waiting_wifi),
                style = MaterialTheme.typography.bodyMedium)
            if (state.internet == InternetStatus.NONE) {
                OutlinedButton(onClick = context::openAppSettings, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.guide_open_app_settings))
                }
            } else {
                OutlinedButton(onClick = { actions.onDownload(download.queued, true) }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.assistant_download_metered))
                }
            }
        }
        DownloadStatus.NO_SPACE, DownloadStatus.FAILED, DownloadStatus.NOT_STARTED -> {
            val error = if (download.status == DownloadStatus.NO_SPACE) R.string.assistant_download_no_space else R.string.assistant_download_failed
            if (download.status != DownloadStatus.NOT_STARTED) {
                Text(stringResource(error), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
            }
            Button(onClick = { actions.onDownload(download.queued, false) }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.guide_retry))
            }
        }
        DownloadStatus.DOWNLOADING, DownloadStatus.INSTALLED -> Text(stringResource(R.string.assistant_download_background),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    // 4. Salir no detiene la descarga; cancelar sí.
    if (showLeave) Button(onClick = actions.onClose, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.guide_keep_using)) }
    TextButton(onClick = actions.onCancelDownloads, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.guide_cancel_download), color = MaterialTheme.colorScheme.error)
    }
}

/**
 * Paso 5: listo; recuerda que internet ya se puede volver a quitar.
 *
 * Entradas: estado (modelos instalados) y cerrar.
 */
@Composable
private fun DoneStep(state: ModelInstallState, onClose: () -> Unit) {
    val context = LocalContext.current
    Text(stringResource(R.string.guide_done_title), style = MaterialTheme.typography.titleLarge)
    val names = state.installed.map { stringResource(it.label()) }
    Text(stringResource(R.string.guide_done_body, names.joinToString(", ")),
        style = MaterialTheme.typography.bodyMedium)
    Text(stringResource(R.string.guide_done_internet), style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
    OutlinedButton(onClick = context::openAppSettings, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.guide_open_app_settings))
    }
    Button(onClick = onClose, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.guide_finish)) }
}

/** Error de una copia manual del archivo, si la hubo. */
@Composable
private fun ImportResult(state: ModelInstallState) {
    val importError = when (state.result) {
        ModelImportResult.NOT_A_MODEL -> R.string.assistant_setup_not_model
        ModelImportResult.NO_SPACE -> R.string.assistant_setup_no_space
        ModelImportResult.FAILED -> R.string.assistant_setup_failed
        ModelImportResult.OK, null -> null
    }
    if (importError != null) Text(stringResource(importError), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
}

/**
 * Ajustes del asistente: qué modelo se usa, descargar el otro, borrar y abrir la guía.
 *
 * Entradas: ViewModel del asistente (para liberar el motor antes de cambiar o borrar), instalador,
 * selector de archivo y acción para abrir la guía.
 * Pasos: 1) refresca lo instalado; 2) una fila por modelo con su estado y acciones; 3) avance si
 * hay descarga; 4) confirmación antes de borrar.
 */
@Composable
fun AssistantModelSettings(assistant: AssistantViewModel, installer: ModelInstallerViewModel, onOpenGuide: () -> Unit) {
    val state by installer.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    // 1. Los archivos pueden haber cambiado desde la última vez.
    LaunchedEffect(installer) { installer.refresh() }
    var deleting by remember { mutableStateOf<ModelChoice?>(null) }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        LumaCard(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.settings_model_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.settings_model_hint), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            // 2. Cada modelo: en uso, descargado o por descargar.
            ModelChoice.entries.forEach { choice ->
                val installed = choice in state.installed
                val inUse = installed && choice == state.selected
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 56.dp)
                        .selectable(selected = inUse, enabled = installed, role = Role.RadioButton) {
                            // El motor deja de usar el archivo antes de cambiar de modelo.
                            if (!inUse) { assistant.release(); installer.select(choice) }
                        },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    RadioButton(selected = inUse, onClick = null, enabled = installed)
                    Column(Modifier.weight(1f)) {
                        ModelName(choice, stringResource(choice.label()))
                        Text(
                            stringResource(if (choice.supportsVoice) R.string.model_with_voice else R.string.model_text_only, context.size(choice.sizeBytes)) +
                                " · " + stringResource(when {
                                    inUse -> R.string.settings_model_in_use
                                    installed -> R.string.settings_model_installed
                                    choice in state.download.queued -> R.string.settings_model_queued
                                    else -> R.string.settings_model_missing
                                }),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (installed) {
                        TextButton(onClick = { deleting = choice }) {
                            Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error)
                        }
                    } else if (choice !in state.download.queued) {
                        TextButton(onClick = { installer.download(listOf(choice), false) }) { Text(stringResource(R.string.settings_model_download)) }
                    }
                }
            }
        }
        // 3. Una descarga en curso se sigue en la guía.
        if (state.download.queued.isNotEmpty()) {
            LumaCard(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                ProgressStep(state, GuideActions(installer::download, installer::cancelDownloads, {}, {}), showLeave = false)
            }
        }
        OutlinedButton(onClick = onOpenGuide, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.settings_open_guide)) }
        Text(stringResource(R.string.assistant_setup_body), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    // 4. Borrar libera varios GB; se confirma.
    deleting?.let { choice ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.settings_model_delete_title, stringResource(choice.label()))) },
            text = { Text(stringResource(R.string.settings_assistant_delete_message)) },
            confirmButton = {
                TextButton(onClick = {
                    deleting = null
                    // El motor deja de usar el archivo antes de borrarlo.
                    assistant.release()
                    installer.delete(choice)
                }) { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

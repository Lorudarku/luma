@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package dev.okami.luma.ui.assistant

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.semantics.Role
import androidx.compose.material3.RadioButton
import androidx.compose.foundation.selection.selectable
import dev.okami.luma.assistant.ModelChoice
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.okami.luma.R
import dev.okami.luma.assistant.AssistantLanguage
import dev.okami.luma.assistant.DownloadStatus
import dev.okami.luma.assistant.ModelImportResult
import dev.okami.luma.assistant.VoiceRecorder
import dev.okami.luma.ui.common.LumaCard
import java.time.LocalDate
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Frases de ejemplo que se ofrecen con el chat vacío. */
private val EXAMPLES = listOf(
    R.string.assistant_example_1, R.string.assistant_example_2, R.string.assistant_example_3,
    R.string.assistant_example_4, R.string.assistant_example_5, R.string.assistant_example_6,
    R.string.assistant_example_limit, R.string.assistant_example_question,
)

/**
 * Pantalla del asistente: chat con texto o voz y tarjeta de confirmación.
 *
 * Entradas: ViewModel de la sesión, estado de instalación del modelo, acciones de la guía de
 * descarga y acción de volver.
 * Efectos: carga el modelo al entrar (o al terminar de instalarlo) y lo libera al salir.
 * Pasos: 1) ciclo de vida del modelo; 2) sin modelo, la guía de descarga; 3) con modelo, chat y barra de entrada.
 */
@Composable
fun AssistantScreen(
    viewModel: AssistantViewModel,
    install: ModelInstallState,
    guide: GuideHost,
    onBack: () -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    // 1. El modelo ocupa memoria: solo está cargado mientras esta pantalla existe.
    DisposableEffect(viewModel) {
        onDispose { viewModel.release() }
    }
    // El asistente habla el idioma de los textos que se ven.
    val language = AssistantLanguage.fromTag(stringResource(R.string.language_tag))
    LaunchedEffect(viewModel, install.installedBytes, install.selected, language) { viewModel.open(language) }
    BackHandler(onBack = onBack)
    // La superficie da el fondo y el color de texto del tema a lo que va fuera de tarjetas y burbujas.
    Surface(color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().systemBarsPadding().imePadding()) {
            TopAppBar(
                title = { Text(stringResource(R.string.assistant_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painterResource(R.drawable.ic_chevron_left), contentDescription = stringResource(R.string.settings_back))
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
            when (state.modelStatus) {
                // 2. Sin modelo no hay chat: se muestra la descarga.
                ModelStatus.MISSING -> ModelDownloadGuide(install, guide.step, guide.onStep, guide.actions, Modifier.weight(1f))
                // 3. Con modelo, el chat ocupa el espacio y la entrada queda abajo.
                else -> {
                    ChatList(state, viewModel, language, Modifier.weight(1f))
                    InputBar(state, viewModel)
                }
            }
        }
    }
}

/**
 * Lista del chat: ejemplos si está vacío, mensajes, estado del modelo y la tarjeta pendiente.
 *
 * Entradas: estado, ViewModel, idioma y modificador. Efectos: baja al último elemento cuando llega algo nuevo.
 */
@Composable
private fun ChatList(state: AssistantUiState, viewModel: AssistantViewModel, language: AssistantLanguage, modifier: Modifier) {
    val listState = rememberLazyListState()
    val today = remember { LocalDate.now() }
    // Banner + (ejemplos o mensajes) + «pensando» + tarjeta: se baja al último al cambiar cualquiera.
    val itemCount = 1 + state.entries.size.coerceAtLeast(1) + (if (state.thinking) 1 else 0) + (if (state.proposal != null) 1 else 0)
    LaunchedEffect(state.entries.size, state.thinking, state.proposal != null) {
        if (state.entries.isNotEmpty()) listState.animateScrollToItem(itemCount - 1)
    }
    LazyColumn(
        modifier.fillMaxWidth(), state = listState,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item { ModelBanner(state.modelStatus) { viewModel.open(language) } }
        if (state.entries.isEmpty()) item { EmptyChat(viewModel::sendText, state.modelStatus == ModelStatus.READY) }
        items(state.entries, key = { it.id }) { entry -> ChatBubble(entry, viewModel::undo) }
        if (state.thinking) item { ThinkingRow(viewModel::cancel) }
        state.proposal?.let { proposal ->
            item(key = "proposal") {
                ProposalCard(
                    proposal, state.draftErrors, state.categories, today, state.saving,
                    ProposalActions(
                        onDraftChange = viewModel::updateDraft, onRemoveDraft = viewModel::removeDraft,
                        onMonthlyDay = viewModel::updateMonthlyDay, onSelectCandidate = viewModel::selectCandidate,
                        onChanges = viewModel::updateChanges, onDeleteMovements = viewModel::updateDeleteMovements, onLimitChange = viewModel::updateLimit, onCategoryChange = viewModel::updateCategory,
                        onConfirm = viewModel::confirm, onDiscard = viewModel::discard,
                    ),
                )
            }
        }
    }
}

/** Aviso de carga o de error del modelo; listo no muestra nada. */
@Composable
private fun ModelBanner(status: ModelStatus, onRetry: () -> Unit) {
    when (status) {
        ModelStatus.LOADING, ModelStatus.IDLE -> Column(Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.assistant_loading), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        ModelStatus.ERROR -> LumaCard(Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.assistant_load_error), color = MaterialTheme.colorScheme.error)
            TextButton(onClick = onRetry) { Text(stringResource(R.string.assistant_retry)) }
        }
        ModelStatus.READY, ModelStatus.MISSING -> Unit
    }
}

/**
 * Chat vacío: qué se puede pedir, con ejemplos que se envían al tocarlos.
 *
 * Entradas: acción de enviar y si el modelo ya está listo.
 */
@Composable
private fun EmptyChat(onSend: (String) -> Unit, enabled: Boolean) {
    Column(Modifier.fillMaxWidth().padding(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.assistant_empty_title), style = MaterialTheme.typography.titleLarge)
        Text(stringResource(R.string.assistant_empty_body), style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        EXAMPLES.forEach { example ->
            val text = stringResource(example)
            SuggestionChip(onClick = { onSend(text) }, label = { Text(text) }, enabled = enabled)
        }
    }
}

/**
 * Burbuja de una entrada: el usuario a la derecha, el asistente a la izquierda.
 *
 * Entradas: entrada y acción de deshacer.
 * Pasos: 1) elige el texto (transcripción, aviso de voz, texto o frase fija); 2) lo muestra dentro de
 * un [SelectionContainer] para poder seleccionarlo y copiarlo con una pulsación larga; el icono de voz
 * y el botón de deshacer quedan fuera para que no se copien.
 */
@Composable
private fun ChatBubble(entry: ChatEntry, onUndo: (Long) -> Unit) {
    val mine = entry.role == ChatRole.USER
    // 1. Una nota de voz muestra lo que se ha oído en cuanto está transcrita.
    val transcribedVoice = entry.voiceSeconds != null && entry.text != null
    val text = when {
        transcribedVoice -> entry.text
        entry.voiceSeconds != null -> stringResource(R.string.assistant_voice_message, entry.voiceSeconds)
        entry.text != null -> entry.text
        else -> noteText(entry)
    }
    Box(Modifier.fillMaxWidth(), contentAlignment = if (mine) Alignment.CenterEnd else Alignment.CenterStart) {
        Surface(
            shape = MaterialTheme.shapes.large,
            color = if (mine) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = if (mine) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.widthIn(max = 320.dp),
        ) {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                // 2. Solo el mensaje es seleccionable, para reenviarlo tal cual al modelo.
                if (entry.answer != null) SelectionContainer { AnswerContent(entry.answer) }
                else Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (transcribedVoice) Text("🎤", style = MaterialTheme.typography.bodyLarge)
                    SelectionContainer { Text(text, style = MaterialTheme.typography.bodyLarge) }
                }
                if (entry.canUndo) TextButton(onClick = { onUndo(entry.id) }, contentPadding = PaddingValues(0.dp)) {
                    Text(stringResource(R.string.assistant_undo))
                }
            }
        }
    }
}

/** Traduce una frase fija del asistente. */
@Composable
private fun noteText(entry: ChatEntry): String = when (entry.note) {
    AssistantNote.PROPOSAL -> stringResource(R.string.assistant_note_proposal)
    AssistantNote.NOT_UNDERSTOOD, null -> stringResource(R.string.assistant_note_not_understood)
    AssistantNote.NEEDS_DETAIL -> stringResource(R.string.assistant_note_needs_detail)
    AssistantNote.NOT_FOUND -> stringResource(R.string.assistant_note_not_found)
    AssistantNote.BALANCE_MATCHES -> stringResource(R.string.assistant_note_balance_matches)
    AssistantNote.MONTHLY_DELETED -> stringResource(R.string.assistant_note_monthly_deleted)
    AssistantNote.NOT_HEARD -> stringResource(R.string.assistant_note_not_heard)
    AssistantNote.SAVED -> pluralStringResource(R.plurals.assistant_note_saved, entry.count, entry.count)
    AssistantNote.MONTHLY_SAVED -> stringResource(R.string.assistant_note_monthly_saved)
    AssistantNote.EDITED -> stringResource(R.string.assistant_note_edited)
    AssistantNote.DELETED -> pluralStringResource(R.plurals.assistant_note_deleted, entry.count, entry.count)
    AssistantNote.DISCARDED -> stringResource(R.string.assistant_note_discarded)
    AssistantNote.FAILED -> stringResource(R.string.assistant_note_failed)
    AssistantNote.UNDONE -> stringResource(R.string.assistant_note_undone)
    AssistantNote.CATEGORY_NOT_FOUND -> stringResource(R.string.assistant_note_category_not_found)
    AssistantNote.MISSING_AMOUNT -> stringResource(R.string.assistant_note_missing_amount)
    AssistantNote.LIMIT_SAVED -> stringResource(R.string.assistant_note_limit_saved)
    AssistantNote.LIMIT_REMOVED -> stringResource(R.string.assistant_note_limit_removed)
    AssistantNote.LIMIT_NOT_FOUND -> stringResource(R.string.assistant_note_limit_not_found)
    AssistantNote.CATEGORY_SAVED -> stringResource(R.string.assistant_note_category_saved)
    AssistantNote.CATEGORY_DELETED -> stringResource(R.string.assistant_note_category_deleted)
}

/** Indicador mientras el modelo responde, con opción de detenerlo. */
@Composable
private fun ThinkingRow(onCancel: () -> Unit) {
    Row(Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }, verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        Text(stringResource(R.string.assistant_thinking), modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
        TextButton(onClick = onCancel) { Text(stringResource(R.string.assistant_cancel)) }
    }
}

/**
 * Barra de entrada: texto con botón de enviar o, con el campo vacío y un modelo con voz, micrófono.
 *
 * Entradas: estado y ViewModel.
 * Pasos: 1) el micrófono pide permiso la primera vez que se pulsa; 2) graba en memoria hasta pulsar
 * de nuevo y envía; 3) la grabación se puede descartar sin enviar.
 */
@Composable
private fun InputBar(state: AssistantUiState, viewModel: AssistantViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val recorder = remember { VoiceRecorder() }
    var text by rememberSaveable { mutableStateOf("") }
    var recording by remember { mutableStateOf(false) }
    var discardRecording by remember { mutableStateOf(false) }
    var elapsed by remember { mutableIntStateOf(0) }
    var micDenied by remember { mutableStateOf(false) }
    val ready = state.modelStatus == ModelStatus.READY && !state.thinking && !state.saving

    // 2. Graba hasta que se pide parar; si no se descartó, envía la nota de voz.
    val startRecording = {
        recording = true
        discardRecording = false
        elapsed = 0
        scope.launch {
            val wav = recorder.record()
            recording = false
            if (!discardRecording && wav != null) viewModel.sendVoice(wav, VoiceRecorder.seconds(wav))
        }
    }
    // 1. El permiso se pide en el momento de usarlo, nunca al abrir la app.
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        micDenied = !granted
        if (granted) startRecording()
    }
    LaunchedEffect(recording) {
        while (recording) {
            delay(1000)
            elapsed++
        }
    }

    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer).padding(horizontal = 12.dp, vertical = 8.dp)) {
        if (micDenied) Text(stringResource(R.string.assistant_mic_denied), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(bottom = 4.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (recording) {
                // 3. Descartar para la grabación sin enviar nada.
                IconButton(onClick = { discardRecording = true; recorder.stop() }) {
                    Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.assistant_cancel_recording))
                }
                Text(stringResource(R.string.assistant_recording, "%d:%02d".format(elapsed / 60, elapsed % 60)),
                    modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite })
                FilledIconButton(onClick = recorder::stop) {
                    Icon(painterResource(R.drawable.ic_stop), contentDescription = stringResource(R.string.assistant_stop_recording))
                }
            } else {
                OutlinedTextField(
                    value = text, onValueChange = { text = it }, modifier = Modifier.weight(1f),
                    placeholder = { Text(stringResource(R.string.assistant_input_hint)) }, maxLines = 4,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { if (ready) { viewModel.sendText(text); text = "" } }),
                )
                // Sin voz (modelos solo de texto) el botón de enviar ocupa el sitio del micrófono.
                if (text.isNotBlank() || !state.voiceAvailable) {
                    FilledIconButton(onClick = { viewModel.sendText(text); text = "" }, enabled = ready && text.isNotBlank()) {
                        Icon(painterResource(R.drawable.ic_send), contentDescription = stringResource(R.string.assistant_send))
                    }
                } else {
                    FilledIconButton(
                        onClick = {
                            val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                                PackageManager.PERMISSION_GRANTED
                            if (granted) startRecording() else permission.launch(Manifest.permission.RECORD_AUDIO)
                        },
                        enabled = ready,
                    ) {
                        Icon(painterResource(R.drawable.ic_mic), contentDescription = stringResource(R.string.assistant_record))
                    }
                }
            }
        }
    }
}

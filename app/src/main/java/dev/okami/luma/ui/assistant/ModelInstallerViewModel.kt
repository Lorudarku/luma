package dev.okami.luma.ui.assistant

import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import dev.okami.luma.assistant.InternetStatus
import dev.okami.luma.assistant.ModelChoice
import dev.okami.luma.assistant.ModelFileStore
import dev.okami.luma.assistant.ModelDownloadController
import dev.okami.luma.assistant.ModelDownloadState
import dev.okami.luma.assistant.ModelImportResult
import dev.okami.luma.assistant.isAssistantSupported
import dev.okami.luma.ui.welcome.WelcomeAssistant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Estado de la instalación del modelo: tamaño instalado, avance de una copia manual, su resultado
 * y la descarga automática.
 */
data class ModelInstallState(
    val installedBytes: Long = 0L,
    val progress: Float? = null,
    val result: ModelImportResult? = null,
    val download: ModelDownloadState = ModelDownloadState(),
    val selected: ModelChoice = ModelChoice.DEFAULT,
    val installed: Set<ModelChoice> = emptySet(),
    val internet: InternetStatus = InternetStatus.NONE,
)

/**
 * Instala y borra el archivo del modelo, y refleja su descarga automática.
 *
 * Vive con la Activity y no con la sesión cifrada: abrir el selector de archivos deja la app en
 * segundo plano y la bóveda se bloquea, pero la copia del modelo (que no contiene datos del
 * usuario) debe poder terminar.
 *
 * Entradas: acceso al almacenamiento del modelo, controlador de la descarga y si el asistente puede
 * funcionar en este móvil; si no puede, ni la guía ni sus accesos se ofrecen.
 */
class ModelInstallerViewModel(
    private val model: ModelFileStore,
    private val downloads: ModelDownloadController,
    val supported: Boolean = isAssistantSupported(),
) : ViewModel() {
    private val _state = MutableStateFlow(snapshot(ModelInstallState()))
    val state: StateFlow<ModelInstallState> = _state.asStateFlow()

    /**
     * Guía de descarga abierta a pantalla completa y su paso. Viven aquí, con la Activity, porque
     * la guía manda a Ajustes de Android para activar internet y al volver la bóveda se bloquea y
     * recompone la app: sin esto, el usuario volvería a Inicio a mitad de la guía.
     */
    var guideOpen by mutableStateOf(supported && !downloads.tutorialSeen && model.installedModels().isEmpty())
        private set
    var guideStep by mutableStateOf("INTRO")

    /** Lo que la guía de inicio puede contar del asistente; con un modelo descargado o en cola ya no lo ofrece. */
    val welcomeAssistant: WelcomeAssistant get() = when {
        !supported -> WelcomeAssistant.UNSUPPORTED
        _state.value.installed.isNotEmpty() || _state.value.download.queued.isNotEmpty() -> WelcomeAssistant.INSTALLED
        else -> WelcomeAssistant.AVAILABLE
    }

    /**
     * Abre la guía desde el principio.
     *
     * Entrada: [explained] salta la presentación si el usuario acaba de leerla en la guía de inicio.
     */
    fun openGuide(explained: Boolean = false) {
        guideStep = if (explained) "INTERNET" else "INTRO"
        guideOpen = true
    }

    /** Cierra la guía y recuerda que ya se vio, para no abrirla sola otra vez. */
    fun closeGuide() {
        downloads.markTutorialSeen()
        guideOpen = false
    }

    init {
        // Al terminar una descarga cambia lo instalado y el asistente se carga solo.
        viewModelScope.launch {
            downloads.state.collect { download -> _state.update { snapshot(it.copy(download = download)) } }
        }
        viewModelScope.launch {
            downloads.internet.collect { internet -> _state.update { it.copy(internet = internet) } }
        }
    }

    /** Relee del disco qué modelos hay y cuál se usa. */
    private fun snapshot(state: ModelInstallState) = state.copy(
        installedBytes = model.installedBytes(), selected = model.selected(), installed = model.installedModels(),
    )

    /**
     * Descarga a petición del usuario los modelos elegidos.
     *
     * Entradas: modelos y si acepta gastar datos móviles en lugar de esperar a una Wi-Fi.
     */
    fun download(choices: List<ModelChoice>, allowMetered: Boolean) = downloads.download(choices, allowMetered)

    /** Descarga el modelo elegido (atajo para la pantalla del asistente). */
    fun download(allowMetered: Boolean) = download(listOf(model.selected()), allowMetered)

    /** Comprueba si Luma llega de verdad a internet; ver [ModelDownloadController.probeInternet]. */
    suspend fun probeInternet() = downloads.probeInternet()

    /**
     * Elige qué modelo descargado usa el asistente.
     *
     * Entrada: modelo instalado. Efectos: quien use el motor debe haberlo liberado antes.
     */
    fun select(choice: ModelChoice) {
        if (choice !in model.installedModels()) return
        model.select(choice)
        refresh()
    }

    /** Vuelve a leer el tamaño instalado. */
    fun refresh() = _state.update(::snapshot)

    /**
     * Copia el modelo elegido con avance; ignora una segunda copia simultánea.
     *
     * Entrada: documento del selector del sistema. Efectos: sustituye el modelo al terminar bien.
     */
    fun import(uri: Uri) {
        if (_state.value.progress != null) return
        _state.update { it.copy(progress = 0f, result = null) }
        viewModelScope.launch {
            val result = try {
                model.import(uri) { progress -> _state.update { it.copy(progress = progress) } }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                ModelImportResult.FAILED
            }
            _state.update { snapshot(it.copy(progress = null, result = result)) }
            // Si había una descarga pendiente, ya no hace falta.
            downloads.startIfWanted()
        }
    }

    /**
     * Borra un modelo descargado; quien lo use debe haberlo liberado antes.
     *
     * Entrada: modelo. Efectos: si era el del asistente y hay otro, pasa a usarse ese.
     */
    fun delete(choice: ModelChoice) {
        model.delete(choice)
        _state.update { snapshot(it.copy(progress = null, result = null)) }
    }

    /** Cancela las descargas pendientes. */
    fun cancelDownloads() = downloads.cancel()

    companion object {
        /** Factory con el almacenamiento y la descarga del modelo de la app. */
        fun factory(model: ModelFileStore, downloads: ModelDownloadController): ViewModelProvider.Factory = viewModelFactory {
            initializer { ModelInstallerViewModel(model, downloads) }
        }
    }
}

package dev.okami.luma.ui.assistant

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import dev.okami.luma.assistant.AssistantModel
import dev.okami.luma.assistant.ModelChoice
import dev.okami.luma.assistant.ModelDownloadController
import dev.okami.luma.assistant.ModelDownloadState
import dev.okami.luma.assistant.ModelImportResult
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
)

/**
 * Instala y borra el archivo del modelo, y refleja su descarga automática.
 *
 * Vive con la Activity y no con la sesión cifrada: abrir el selector de archivos deja la app en
 * segundo plano y la bóveda se bloquea, pero la copia del modelo (que no contiene datos del
 * usuario) debe poder terminar.
 *
 * Entradas: acceso al almacenamiento del modelo y controlador de la descarga.
 */
class ModelInstallerViewModel(
    private val model: AssistantModel,
    private val downloads: ModelDownloadController,
) : ViewModel() {
    private val _state = MutableStateFlow(ModelInstallState(installedBytes = model.installedBytes(), selected = model.selected()))
    val state: StateFlow<ModelInstallState> = _state.asStateFlow()

    init {
        // Al terminar la descarga el tamaño instalado cambia y el asistente se carga solo.
        viewModelScope.launch {
            downloads.state.collect { download ->
                _state.update { it.copy(download = download, installedBytes = model.installedBytes()) }
            }
        }
    }

    /**
     * Descarga a petición del usuario.
     *
     * Entrada: si acepta gastar datos móviles en lugar de esperar a una Wi-Fi.
     */
    fun download(allowMetered: Boolean) = downloads.downloadNow(allowMetered)

    /**
     * Cambia el modelo del asistente: borra el actual y empieza a bajar el elegido.
     *
     * Entrada: modelo nuevo. Efectos: quien use el motor debe haberlo liberado antes; con una
     * descarga en curso no cambia nada.
     */
    fun switchTo(choice: ModelChoice) {
        if (downloads.switchTo(choice)) {
            _state.update { it.copy(installedBytes = model.installedBytes(), selected = model.selected(), progress = null, result = null) }
        }
    }

    /** Vuelve a leer el tamaño instalado. */
    fun refresh() = _state.update { it.copy(installedBytes = model.installedBytes()) }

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
            _state.update { it.copy(installedBytes = model.installedBytes(), progress = null, result = result) }
            // Si había una descarga pendiente, ya no hace falta.
            downloads.startIfWanted()
        }
    }

    /**
     * Borra el modelo; quien lo use debe haberlo liberado antes.
     *
     * Efectos: desactiva la descarga automática para no volver a bajarlo sin que el usuario lo pida.
     */
    fun delete() {
        downloads.disableAutomaticDownload()
        model.delete()
        _state.update { it.copy(installedBytes = model.installedBytes(), progress = null, result = null) }
    }

    companion object {
        /** Factory con el almacenamiento y la descarga del modelo de la app. */
        fun factory(model: AssistantModel, downloads: ModelDownloadController): ViewModelProvider.Factory = viewModelFactory {
            initializer { ModelInstallerViewModel(model, downloads) }
        }
    }
}

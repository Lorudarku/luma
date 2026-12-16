package dev.okami.luma.assistant

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.StatFs
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Situación de la descarga del modelo, tal y como la ve el usuario. */
enum class DownloadStatus { NOT_STARTED, WAITING_FOR_WIFI, DOWNLOADING, INSTALLED, NO_SPACE, FAILED }

/** Estado observable de la descarga: situación y bytes ya descargados de [totalBytes]. */
data class ModelDownloadState(
    val status: DownloadStatus = DownloadStatus.NOT_STARTED,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = ModelChoice.DEFAULT.sizeBytes,
)

/**
 * Decide cuándo descargar el modelo y publica el avance.
 *
 * Vive con la aplicación (no con la sesión cifrada) porque no maneja datos del usuario. Por
 * defecto descarga sola al abrir Luma, pero solo con una red sin límite de datos (Wi-Fi): 2,6 GB
 * por datos móviles necesitan que el usuario lo pida. Si el usuario borra el modelo, deja de
 * descargarlo hasta que lo vuelva a pedir.
 *
 * Entradas: contexto de la aplicación y almacenamiento del modelo.
 */
class ModelDownloadController(context: Context, private val store: ModelFileStore) {
    private val appContext = context.applicationContext
    private val preferences = appContext.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
    private val connectivity = appContext.getSystemService(ConnectivityManager::class.java)
    private val _state = MutableStateFlow(ModelDownloadState(totalBytes = store.selected().sizeBytes))
    val state: StateFlow<ModelDownloadState> = _state.asStateFlow()
    private var waitingForNetwork = false

    /**
     * Arranca la descarga automática si procede; se llama cada vez que la app pasa a primer plano.
     *
     * Pasos: 1) con el modelo instalado no hace nada; 2) si el usuario la desactivó, solo informa
     * de lo ya descargado; 3) si no, la pide.
     */
    fun startIfWanted() {
        // 1. Instalado, por descarga o por archivo.
        if (store.isInstalled()) {
            _state.update { ModelDownloadState(DownloadStatus.INSTALLED, it.totalBytes, it.totalBytes) }
            return
        }
        if (_state.value.status == DownloadStatus.DOWNLOADING) return
        // 2. El usuario borró el modelo: no se vuelve a bajar por su cuenta.
        if (!preferences.getBoolean(KEY_AUTOMATIC, true)) {
            _state.update { ModelDownloadState(DownloadStatus.NOT_STARTED, store.partialDownload.length(), store.selected().sizeBytes) }
            return
        }
        // 3. Descarga automática.
        request()
    }

    /**
     * Descarga a petición del usuario.
     *
     * Entrada: si acepta usar datos móviles. Efectos: reactiva la descarga automática.
     */
    fun downloadNow(allowMetered: Boolean) {
        preferences.edit {
            putBoolean(KEY_AUTOMATIC, true)
            if (allowMetered) putBoolean(KEY_METERED, true)
        }
        if (_state.value.status != DownloadStatus.DOWNLOADING) request()
    }

    /**
     * Se llama al borrar el modelo: no se vuelve a descargar solo y se descarta lo parcial.
     *
     * Efectos: detiene el servicio si estaba descargando.
     */
    fun disableAutomaticDownload() {
        preferences.edit {
            putBoolean(KEY_AUTOMATIC, false)
            putBoolean(KEY_METERED, false)
        }
        appContext.stopService(Intent(appContext, ModelDownloadService::class.java))
        store.partialDownload.delete()
        _state.value = ModelDownloadState(DownloadStatus.NOT_STARTED, totalBytes = store.selected().sizeBytes)
    }

    /**
     * Cambia de modelo: borra el anterior y descarga el nuevo.
     *
     * Entrada: modelo elegido. Salida: `false` si hay una descarga en curso (se cambia al
     * terminar, para que el servicio no escriba en archivos que se están borrando).
     * Efectos: el nuevo se baja con las mismas reglas (Wi-Fi salvo que el usuario ya aceptara datos
     * móviles). Quien use el motor debe haberlo liberado antes.
     */
    fun switchTo(choice: ModelChoice): Boolean {
        if (choice == store.selected()) return true
        if (_state.value.status == DownloadStatus.DOWNLOADING) return false
        store.select(choice)
        _state.value = ModelDownloadState(DownloadStatus.NOT_STARTED, totalBytes = choice.sizeBytes)
        preferences.edit { putBoolean(KEY_AUTOMATIC, true) }
        request()
        return true
    }

    /**
     * Ejecuta la descarga; la llama [ModelDownloadService] mientras está en primer plano.
     *
     * Entrada: aviso de avance para la notificación. Salida: estado final.
     * Pasos: 1) publica el avance solo cada [PROGRESS_STEP_BYTES]; 2) traduce el resultado.
     */
    suspend fun run(onProgress: (Long) -> Unit): DownloadStatus {
        val choice = store.selected()
        _state.update { it.copy(status = DownloadStatus.DOWNLOADING, downloadedBytes = store.partialDownload.length(), totalBytes = choice.sizeBytes) }
        val downloader = ModelDownloader(
            choice.url, choice.sizeBytes, choice.sha256,
            store.partialDownload, store.modelFile,
            freeBytes = { StatFs(appContext.noBackupFilesDir.path).availableBytes },
        )
        // 1. Miles de bloques por descarga: la interfaz no necesita verlos todos.
        var published = 0L
        val result = downloader.download { bytes ->
            if (bytes - published >= PROGRESS_STEP_BYTES || bytes == choice.sizeBytes) {
                published = bytes
                _state.update { it.copy(downloadedBytes = bytes) }
                onProgress(bytes)
            }
        }
        // 2. Un archivo corrupto ya se borró; se puede reintentar desde cero.
        val status = when (result) {
            DownloadResult.DONE -> DownloadStatus.INSTALLED
            DownloadResult.NO_SPACE -> DownloadStatus.NO_SPACE
            DownloadResult.FAILED, DownloadResult.CORRUPT -> DownloadStatus.FAILED
        }
        _state.update { it.copy(status = status, downloadedBytes = if (status == DownloadStatus.INSTALLED) it.totalBytes else store.partialDownload.length()) }
        return status
    }

    /** Marca la descarga como detenida sin error (servicio cancelado por el sistema o el usuario). */
    fun onStopped() {
        if (_state.value.status == DownloadStatus.DOWNLOADING) {
            _state.update { it.copy(status = DownloadStatus.FAILED, downloadedBytes = store.partialDownload.length()) }
        }
    }

    /**
     * Arranca el servicio si la red lo permite o espera a una Wi-Fi.
     *
     * Pasos: 1) con red adecuada, servicio en primer plano; 2) sin ella, se espera y se avisa;
     * 3) Android puede negar el arranque si la app ya no está visible: se reintenta al volver.
     */
    private fun request() {
        val allowMetered = preferences.getBoolean(KEY_METERED, false)
        // 2. Sin red o solo con datos móviles no pedidos.
        if (!hasUsableNetwork(allowMetered)) {
            _state.update { ModelDownloadState(DownloadStatus.WAITING_FOR_WIFI, store.partialDownload.length(), store.selected().sizeBytes) }
            waitForNetwork()
            return
        }
        // 1. El servicio mantiene viva la descarga aunque el usuario salga de Luma.
        try {
            ContextCompat.startForegroundService(appContext, Intent(appContext, ModelDownloadService::class.java))
            _state.update { it.copy(status = DownloadStatus.DOWNLOADING, downloadedBytes = store.partialDownload.length()) }
        } catch (_: IllegalStateException) {
            // 3. Arranque en segundo plano denegado (ForegroundServiceStartNotAllowedException en API 31+).
            _state.update { it.copy(status = DownloadStatus.WAITING_FOR_WIFI) }
        }
    }

    /** Indica si hay Internet y, salvo permiso del usuario, sin límite de datos. */
    private fun hasUsableNetwork(allowMetered: Boolean): Boolean {
        val capabilities = connectivity.getNetworkCapabilities(connectivity.activeNetwork) ?: return false
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            (allowMetered || capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED))
    }

    /** Escucha una sola vez la llegada de una red sin límite para retomar la descarga. */
    private fun waitForNetwork() {
        if (waitingForNetwork) return
        waitingForNetwork = true
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
            .build()
        connectivity.registerNetworkCallback(request, object : ConnectivityManager.NetworkCallback() {
            /** Con Wi-Fi se intenta de nuevo, salvo si ya está hecho o el usuario la desactivó. */
            override fun onAvailable(network: Network) {
                val status = _state.value.status
                if (status == DownloadStatus.WAITING_FOR_WIFI || status == DownloadStatus.FAILED) {
                    if (preferences.getBoolean(KEY_AUTOMATIC, true)) request()
                }
            }
        })
    }

    private companion object {
        const val PREFERENCES = "luma_assistant"
        const val KEY_AUTOMATIC = "automatic_download"
        const val KEY_METERED = "allow_metered"
        const val PROGRESS_STEP_BYTES = 8L * 1024 * 1024
    }
}

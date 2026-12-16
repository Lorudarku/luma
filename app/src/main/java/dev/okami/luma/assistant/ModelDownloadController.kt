package dev.okami.luma.assistant

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.StatFs
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Situación de la descarga, tal y como la ve el usuario. */
enum class DownloadStatus { NOT_STARTED, WAITING_FOR_WIFI, DOWNLOADING, INSTALLED, NO_SPACE, FAILED }

/** Si Luma puede salir a internet ahora mismo, y por qué tipo de red. */
enum class InternetStatus { UNMETERED, METERED, NONE }

/**
 * Estado observable de la descarga.
 *
 * [current] es el modelo que se baja (o el último pedido), [downloadedBytes] de [totalBytes] su
 * avance, y [queued] los que aún faltan por bajar, incluido el actual.
 */
data class ModelDownloadState(
    val status: DownloadStatus = DownloadStatus.NOT_STARTED,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = ModelChoice.DEFAULT.sizeBytes,
    val current: ModelChoice? = null,
    val queued: List<ModelChoice> = emptyList(),
)

/**
 * Descarga los modelos que el usuario pide en el tutorial o en Ajustes y publica el avance.
 *
 * Vive con la aplicación (no con la sesión cifrada) porque no maneja datos del usuario. Nada se
 * descarga hasta que el usuario elige un modelo; después, la cola se guarda y se retoma al volver
 * a Luma, por defecto solo con una red sin límite de datos (Wi-Fi). También vigila si Luma tiene
 * internet, para que el tutorial pueda pedir activarlo un momento.
 *
 * Entradas: contexto de la aplicación y almacenamiento de los modelos.
 */
class ModelDownloadController(context: Context, private val store: ModelFileStore) {
    private val appContext = context.applicationContext
    private val preferences = appContext.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
    private val connectivity = appContext.getSystemService(ConnectivityManager::class.java)
    private val _state = MutableStateFlow(idleState())
    val state: StateFlow<ModelDownloadState> = _state.asStateFlow()
    private val _internet = MutableStateFlow(InternetStatus.NONE)

    /** Conectividad de Luma; incluye el bloqueo por app que ofrecen algunas capas (MIUI, GrapheneOS). */
    val internet: StateFlow<InternetStatus> = _internet.asStateFlow()
    private var waitingForNetwork = false
    private var capabilities: NetworkCapabilities? = null
    private var blocked = false
    private var reachable = true

    init {
        watchInternet()
    }

    /**
     * Comprueba de verdad si Luma llega al servidor del modelo y actualiza [internet].
     *
     * Efectos: una petición `HEAD` al archivo público del modelo, sin datos del usuario; solo la
     * usa la guía mientras pide activar internet.
     */
    suspend fun probeInternet() {
        reachable = capabilities != null && isModelHostReachable(ModelChoice.DEFAULT.url)
        publishInternet()
    }

    /** Traduce red, bloqueo y comprobación real a [InternetStatus]. */
    private fun publishInternet() {
        val caps = capabilities
        _internet.value = when {
            caps == null || blocked || !reachable || !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) -> InternetStatus.NONE
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) -> InternetStatus.UNMETERED
            else -> InternetStatus.METERED
        }
    }

    /** Indica si el usuario ya vio el tutorial (lo terminara o no). */
    val tutorialSeen: Boolean get() = preferences.getBoolean(KEY_TUTORIAL_SEEN, false)

    /** Recuerda que el tutorial ya se mostró, para no abrirlo solo otra vez. */
    fun markTutorialSeen() = preferences.edit { putBoolean(KEY_TUTORIAL_SEEN, true) }

    /**
     * Retoma la cola pendiente; se llama cada vez que la app pasa a primer plano.
     *
     * Pasos: 1) sin nada pendiente solo refleja lo instalado; 2) con cola, la pide de nuevo.
     */
    fun startIfWanted() {
        // 1. Nada pedido: no se descarga nada por su cuenta.
        if (queue().isEmpty()) {
            if (_state.value.status != DownloadStatus.DOWNLOADING) _state.value = idleState()
            return
        }
        if (_state.value.status == DownloadStatus.DOWNLOADING) return
        // 2. El usuario lo pidió y la descarga quedó a medias.
        request()
    }

    /**
     * Descarga a petición del usuario los modelos indicados que aún no están instalados.
     *
     * Entradas: modelos elegidos, en orden, y si acepta usar datos móviles.
     * Efectos: los añade a la cola guardada y arranca la descarga si hay red adecuada.
     */
    fun download(choices: List<ModelChoice>, allowMetered: Boolean) {
        val pending = (queue() + choices).distinct().filterNot(store::isInstalled)
        preferences.edit {
            putString(KEY_QUEUE, pending.joinToString(SEPARATOR) { it.id })
            if (allowMetered) putBoolean(KEY_METERED, true)
        }
        if (pending.isEmpty()) {
            _state.value = idleState()
            return
        }
        // El primer modelo que llega pasa a ser el del asistente si aún no había ninguno.
        if (!store.isInstalled()) store.select(pending.first())
        if (_state.value.status != DownloadStatus.DOWNLOADING) request()
        else _state.update { it.copy(queued = pending) }
    }

    /**
     * Cancela las descargas pendientes y borra lo descargado a medias.
     *
     * Efectos: detiene el servicio; los modelos ya instalados no se tocan.
     */
    fun cancel() {
        val pending = queue()
        preferences.edit {
            remove(KEY_QUEUE)
            putBoolean(KEY_METERED, false)
        }
        appContext.stopService(Intent(appContext, ModelDownloadService::class.java))
        pending.forEach { store.partialDownload(it).delete() }
        _state.value = idleState()
    }

    /**
     * Ejecuta la cola; la llama [ModelDownloadService] mientras está en primer plano.
     *
     * Entrada: aviso de avance para la notificación. Salida: estado final.
     * Pasos: 1) baja cada modelo pendiente por orden; 2) publica el avance solo cada
     * [PROGRESS_STEP_BYTES]; 3) al terminar uno lo saca de la cola; 4) un fallo detiene la cola.
     */
    suspend fun run(onProgress: (Long) -> Unit): DownloadStatus {
        while (true) {
            // 1. Siguiente modelo; la cola puede haber cambiado desde el tutorial.
            val pending = queue()
            val choice = pending.firstOrNull() ?: break
            if (store.isInstalled(choice)) {
                saveQueue(pending - choice)
                continue
            }
            val part = store.partialDownload(choice)
            _state.value = ModelDownloadState(DownloadStatus.DOWNLOADING, part.length(), choice.sizeBytes, choice, pending)
            val downloader = ModelDownloader(
                choice.url, choice.sizeBytes, choice.sha256, part, store.modelFile(choice),
                freeBytes = { StatFs(appContext.noBackupFilesDir.path).availableBytes },
            )
            // 2. Miles de bloques por descarga: la interfaz no necesita verlos todos.
            var published = 0L
            val result = downloader.download { bytes ->
                if (bytes - published >= PROGRESS_STEP_BYTES || bytes == choice.sizeBytes) {
                    published = bytes
                    _state.update { it.copy(downloadedBytes = bytes) }
                    onProgress(bytes)
                }
            }
            // 4. Un archivo corrupto ya se borró; se puede reintentar desde cero.
            val failure = when (result) {
                DownloadResult.DONE -> null
                DownloadResult.NO_SPACE -> DownloadStatus.NO_SPACE
                DownloadResult.FAILED, DownloadResult.CORRUPT -> DownloadStatus.FAILED
            }
            if (failure != null) {
                _state.update { it.copy(status = failure, downloadedBytes = part.length()) }
                return failure
            }
            // 3. Instalado: si el asistente no tenía modelo, usa este.
            if (!store.isInstalled()) store.select(choice)
            saveQueue(queue() - choice)
        }
        _state.value = idleState()
        return _state.value.status
    }

    /** Marca la descarga como detenida sin error (servicio cancelado por el sistema o el usuario). */
    fun onStopped() {
        if (_state.value.status == DownloadStatus.DOWNLOADING) {
            _state.update { it.copy(status = DownloadStatus.FAILED, downloadedBytes = it.current?.let(store::partialDownload)?.length() ?: 0L) }
        }
    }

    /** Estado sin descarga activa: instalado si el modelo elegido existe; si no, por empezar. */
    private fun idleState(): ModelDownloadState {
        val selected = store.selected()
        val pending = queue()
        val next = pending.firstOrNull() ?: selected
        return if (pending.isEmpty() && store.isInstalled()) {
            ModelDownloadState(DownloadStatus.INSTALLED, selected.sizeBytes, selected.sizeBytes, selected)
        } else {
            ModelDownloadState(DownloadStatus.NOT_STARTED, store.partialDownload(next).length(), next.sizeBytes, next, pending)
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
        val waiting = idleState().copy(status = DownloadStatus.WAITING_FOR_WIFI)
        // 2. Sin red o solo con datos móviles no pedidos.
        if (!hasUsableNetwork(allowMetered)) {
            _state.value = waiting
            waitForNetwork()
            return
        }
        // 1. El servicio mantiene viva la descarga aunque el usuario salga de Luma.
        try {
            ContextCompat.startForegroundService(appContext, Intent(appContext, ModelDownloadService::class.java))
            _state.value = waiting.copy(status = DownloadStatus.DOWNLOADING)
        } catch (_: IllegalStateException) {
            // 3. Arranque en segundo plano denegado (ForegroundServiceStartNotAllowedException en API 31+).
            _state.value = waiting
        }
    }

    /** Indica si hay Internet y, salvo permiso del usuario, sin límite de datos. */
    private fun hasUsableNetwork(allowMetered: Boolean): Boolean {
        // La comprobación real no cuenta aquí: si falla, la descarga lo dirá y se podrá reintentar.
        val caps = capabilities ?: return false
        if (blocked || !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return false
        return allowMetered || caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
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
            /** Con Wi-Fi se intenta de nuevo si queda algo pendiente. */
            override fun onAvailable(network: Network) {
                val status = _state.value.status
                if (status == DownloadStatus.WAITING_FOR_WIFI || status == DownloadStatus.FAILED) {
                    if (queue().isNotEmpty()) request()
                }
            }
        })
    }

    /**
     * Sigue la red por defecto de Luma y si está bloqueada para la app.
     *
     * Pasos: 1) capacidades de la red (internet y si es de pago); 2) bloqueo por app (Android 10+,
     * cuando el usuario o el sistema quitan la red a Luma); 3) sin red, [InternetStatus.NONE]. Un
 * cortafuegos por app que no se anuncia solo lo detecta [probeInternet].
     */
    private fun watchInternet() {
        val publish = ::publishInternet
        capabilities = connectivity.getNetworkCapabilities(connectivity.activeNetwork)
        publish()
        connectivity.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            /** 1. La red cambió de tipo o ganó o perdió internet. */
            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                capabilities = networkCapabilities
                reachable = true
                publish()
            }

            /** 2. El sistema bloquea o desbloquea la red solo para Luma. */
            override fun onBlockedStatusChanged(network: Network, isBlocked: Boolean) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    blocked = isBlocked
                    publish()
                }
            }

            /** 3. Sin red por defecto. */
            override fun onLost(network: Network) {
                capabilities = null
                publish()
            }
        })
    }

    /**
     * Modelos pendientes de descarga, en orden.
     *
     * Una instalación anterior al tutorial dejó solo `download.part` de Gemma: se retoma igual.
     */
    private fun queue(): List<ModelChoice> {
        val saved = preferences.getString(KEY_QUEUE, null)
        if (saved == null) {
            val legacy = store.partialDownload(ModelChoice.GEMMA_4_E2B)
            return if (legacy.length() > 0 && !store.isInstalled(ModelChoice.GEMMA_4_E2B)) listOf(ModelChoice.GEMMA_4_E2B) else emptyList()
        }
        return saved.split(SEPARATOR).filter { it.isNotBlank() }.map(ModelChoice::fromId).distinct()
    }

    /** Guarda la cola; vacía se borra. */
    private fun saveQueue(pending: List<ModelChoice>) = preferences.edit {
        if (pending.isEmpty()) remove(KEY_QUEUE) else putString(KEY_QUEUE, pending.joinToString(SEPARATOR) { it.id })
    }

    private companion object {
        const val PREFERENCES = "luma_assistant"
        const val KEY_QUEUE = "download_queue"
        const val KEY_METERED = "allow_metered"
        const val KEY_TUTORIAL_SEEN = "tutorial_seen"
        const val SEPARATOR = ","
        const val PROGRESS_STEP_BYTES = 8L * 1024 * 1024
    }
}

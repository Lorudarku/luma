package dev.okami.luma.assistant

import android.content.Context
import android.net.Uri
import android.os.StatFs
import android.provider.OpenableColumns
import androidx.core.content.edit
import java.io.File
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

/** Cabecera con la que empiezan todos los modelos `.litertlm`. */
private val LITERTLM_MAGIC = "LITERTLM".toByteArray(Charsets.US_ASCII)

/** Un modelo útil pesa cientos de megas; algo menor no es un modelo de lenguaje. */
private const val MIN_MODEL_BYTES = 100L * 1024 * 1024

/** Margen libre que se deja en el dispositivo tras copiar el modelo. */
private const val FREE_SPACE_MARGIN_BYTES = 200L * 1024 * 1024

private const val COPY_BUFFER_BYTES = 1024 * 1024

/** Resultado de importar el archivo del modelo elegido por el usuario. */
enum class ModelImportResult { OK, NOT_A_MODEL, NO_SPACE, FAILED }

/** Acceso al modelo local: instalarlo, borrarlo y crear su motor. Separado para poder probar la UI. */
interface AssistantModel {
    /** Indica si hay un modelo utilizable. */
    fun isInstalled(): Boolean

    /** Tamaño del modelo instalado en bytes, o 0. */
    fun installedBytes(): Long

    /** Copia el modelo elegido por el usuario; ver [ModelFileStore.import]. */
    suspend fun import(uri: Uri, onProgress: (Float) -> Unit): ModelImportResult

    /** Borra el modelo y su caché. */
    fun delete()

    /** Modelo elegido; la instalación y el motor se refieren siempre a él. */
    fun selected(): ModelChoice = ModelChoice.DEFAULT

    /** Modelos ya descargados, para elegir entre ellos sin volver a bajarlos. */
    fun installedModels(): Set<ModelChoice> = if (isInstalled()) setOf(selected()) else emptySet()

    /** Crea un motor sin cargarlo, o `null` si no hay modelo. */
    fun createEngine(): AssistantEngine?
}

/**
 * Guarda el modelo del asistente en el almacenamiento privado de la app.
 *
 * El modelo no es un dato financiero: vive fuera de la base cifrada, en `noBackupFilesDir`, y las
 * reglas de copia de seguridad ya excluyen todos los archivos. Llega por la descarga automática
 * ([ModelDownloadController]) o, si el usuario ya tiene el archivo `.litertlm`, copiándolo.
 */
class ModelFileStore(context: Context) : AssistantModel {
    private val appContext = context.applicationContext
    private val directory = File(appContext.noBackupFilesDir, "assistant")
    private val preferences = appContext.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)

    /**
     * Modelos con los que la GPU de este dispositivo carga pero no responde.
     *
     * Solo en memoria: evita repetir el intento fallido cada vez que se abre el asistente, y una
     * actualización del sistema o de Luma vuelve a probar la GPU.
     */
    @Volatile private var gpuUnusableFor: Set<ModelChoice> = emptySet()

    /** Modelo elegido en Ajustes (no es un dato del usuario: vive fuera de la base cifrada). */
    override fun selected(): ModelChoice = ModelChoice.fromId(preferences.getString(KEY_MODEL, null))

    /**
     * Cambia el modelo que usa el asistente; los demás descargados se conservan.
     *
     * Entrada: modelo nuevo. Efectos: quien use el motor debe haberlo liberado antes.
     */
    fun select(choice: ModelChoice) {
        preferences.edit { putString(KEY_MODEL, choice.id) }
    }

    /** Ruta del modelo elegido; Gemma conserva el nombre de versiones anteriores. */
    val modelFile: File get() = modelFile(selected())

    /** Ruta del archivo de un modelo concreto. */
    fun modelFile(choice: ModelChoice): File = fileFor(choice, "litertlm")

    /** Descarga a medias de un modelo; se conserva para reanudarla. */
    fun partialDownload(choice: ModelChoice): File = fileFor(choice, "part")

    /** Indica si un modelo concreto está descargado y completo. */
    fun isInstalled(choice: ModelChoice): Boolean = modelFile(choice).length() >= MIN_MODEL_BYTES

    /** Modelos descargados, en el orden del catálogo. */
    override fun installedModels(): Set<ModelChoice> = ModelChoice.entries.filter(::isInstalled).toSet()

    /** Archivo de un modelo; Gemma usa los nombres antiguos para no perder lo ya descargado. */
    private fun fileFor(choice: ModelChoice, extension: String): File = when {
        choice == ModelChoice.GEMMA_4_E2B && extension == "litertlm" -> File(directory, "model.litertlm")
        choice == ModelChoice.GEMMA_4_E2B -> File(directory, "download.part")
        else -> File(directory, "${choice.id}.$extension")
    }

    /** Carpeta de caché privada que el runtime usa para acelerar cargas posteriores. */
    val cacheDir: File get() = File(appContext.cacheDir, "assistant").apply { mkdirs() }

    /** Indica si hay un modelo instalado y con un tamaño plausible. */
    override fun isInstalled(): Boolean = isInstalled(selected())

    /** Tamaño en bytes del modelo instalado, o 0. */
    override fun installedBytes(): Long = if (isInstalled()) modelFile.length() else 0L

    /**
     * Copia el modelo elegido por el usuario tras comprobar que lo parece y que cabe.
     *
     * Entradas: URI del selector de documentos y avance (0..1).
     * Salida: resultado de la importación. Efectos: sustituye el modelo anterior solo si la copia termina.
     * Pasos: 1) mide el archivo y el espacio libre; 2) lee la cabecera `.litertlm`; 3) copia a un
     * temporal con cancelación, avisando del avance una vez por punto porcentual; 4) renombra de
     * forma atómica.
     */
    override suspend fun import(uri: Uri, onProgress: (Float) -> Unit): ModelImportResult = withContext(Dispatchers.IO) {
        val resolver = appContext.contentResolver
        val temp = File(directory, "model.litertlm.part")
        try {
            directory.mkdirs()
            // 1. Si no cabe con margen, no se empieza: una copia a medias llenaría el móvil.
            val size = resolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getLong(0) else null
            } ?: -1L
            if (size in 0 until MIN_MODEL_BYTES) return@withContext ModelImportResult.NOT_A_MODEL
            val free = StatFs(directory.path).availableBytes + modelFile.length()
            if (size > 0 && size + FREE_SPACE_MARGIN_BYTES > free) return@withContext ModelImportResult.NO_SPACE

            val input = resolver.openInputStream(uri) ?: return@withContext ModelImportResult.FAILED
            input.use { stream ->
                // 2. Un archivo cualquiera (una foto, un PDF) se rechaza antes de copiar nada.
                if (!stream.hasLiteRtHeader()) return@withContext ModelImportResult.NOT_A_MODEL
                // 3. Se copia la cabecera ya leída y después el resto, informando del avance.
                temp.outputStream().use { output ->
                    output.write(LITERTLM_MAGIC)
                    val buffer = ByteArray(COPY_BUFFER_BYTES)
                    var copied = LITERTLM_MAGIC.size.toLong()
                    var reportedPercent = -1L
                    while (true) {
                        coroutineContext.ensureActive()
                        val read = stream.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        copied += read
                        // Miles de bloques por modelo: la interfaz solo se entera de cada punto porcentual.
                        val percent = if (size > 0) (copied * 100 / size).coerceAtMost(100) else -1L
                        if (percent > reportedPercent) {
                            reportedPercent = percent
                            onProgress(percent / 100f)
                        }
                    }
                }
            }
            if (temp.length() < MIN_MODEL_BYTES) return@withContext ModelImportResult.NOT_A_MODEL
            // 4. El modelo anterior solo desaparece cuando el nuevo está completo.
            if (!temp.renameTo(modelFile)) return@withContext ModelImportResult.FAILED
            ModelImportResult.OK
        } catch (_: IOException) {
            ModelImportResult.FAILED
        } catch (_: SecurityException) {
            ModelImportResult.FAILED
        } finally {
            temp.delete()
        }
    }

    /**
     * Crea el motor LiteRT-LM sobre el modelo instalado; la carga real ocurre al prepararlo.
     *
     * Salida: motor, o `null` sin modelo. Empieza en CPU si la GPU ya falló con este modelo.
     */
    override fun createEngine(): AssistantEngine? {
        if (!isInstalled()) return null
        val choice = selected()
        return LiteRtAssistantEngine(
            modelFile.path, cacheDir.path, thinking = choice.thinking, withAudio = choice.supportsVoice,
            freshEngineEachTopic = choice.freshEngineEachTopic,
            backend = if (choice in gpuUnusableFor) EngineBackend.CPU else EngineBackend.AUTO,
            onGpuUnusable = { gpuUnusableFor = gpuUnusableFor + choice },
        )
    }

    /** Borra el modelo elegido; si queda otro descargado, el asistente pasa a usarlo. */
    override fun delete() = delete(selected())

    /**
     * Borra un modelo, su descarga a medias y la caché de compilación para liberar espacio.
     *
     * Entrada: modelo. Efectos: si era el elegido y hay otro descargado, se elige ese; quien use el
     * motor debe haberlo liberado antes.
     */
    fun delete(choice: ModelChoice) {
        modelFile(choice).delete()
        partialDownload(choice).delete()
        File(appContext.cacheDir, "assistant").deleteRecursively()
        if (choice == selected()) installedModels().firstOrNull()?.let(::select)
    }

    private companion object {
        const val PREFERENCES = "luma_assistant"
        const val KEY_MODEL = "model"
    }

    /** Lee los primeros bytes y comprueba la firma de LiteRT-LM. */
    private fun InputStream.hasLiteRtHeader(): Boolean {
        val header = ByteArray(LITERTLM_MAGIC.size)
        var offset = 0
        while (offset < header.size) {
            val read = read(header, offset, header.size - offset)
            if (read < 0) return false
            offset += read
        }
        return header.contentEquals(LITERTLM_MAGIC)
    }
}

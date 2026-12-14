package dev.okami.luma.assistant

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Archivo exacto del modelo que Luma descarga.
 *
 * La URL fija una revisión concreta del repositorio público de Hugging Face y el SHA-256 del
 * archivo: si el servidor entregase otra cosa, Luma la descarta sin cargarla. Para cambiar de
 * modelo hay que actualizar los tres valores juntos.
 */
object GemmaModelSource {
    const val URL =
        "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/" +
            "0cf3bf1bda4b23e529296ca85ea8ba97807e027c/gemma-4-E2B-it.litertlm"
    const val SIZE_BYTES = 2_588_147_712L
    const val SHA256 = "181938105e0eefd105961417e8da75903eacda102c4fce9ce90f50b97139a63c"
}

/** Resultado de un intento de descarga. */
enum class DownloadResult { DONE, NO_SPACE, FAILED, CORRUPT }

/**
 * Descarga el modelo a un archivo parcial, reanudable, y solo lo instala si coincide byte a byte.
 *
 * No envía nada más que la petición HTTPS del archivo (sin cookies, identificadores ni datos del
 * usuario). Es JVM puro para poder probarlo con un servidor local.
 *
 * Entradas: origen, tamaño y huella esperados, archivo parcial, destino final y espacio libre.
 */
class ModelDownloader(
    private val url: String,
    private val expectedBytes: Long,
    private val expectedSha256: String,
    private val partFile: File,
    private val targetFile: File,
    private val freeBytes: () -> Long,
) {
    /**
     * Descarga lo que falta, comprueba la huella y mueve el archivo a su sitio.
     *
     * Entrada: avance en bytes descargados. Salida: [DownloadResult].
     * Pasos: 1) retoma lo ya descargado y su huella; 2) comprueba el espacio que falta; 3) pide el
     * resto con `Range` (si el servidor lo ignora, empieza de cero); 4) copia con cancelación;
     * 5) instala solo si tamaño y SHA-256 coinciden; si no, borra el parcial.
     */
    suspend fun download(onProgress: (Long) -> Unit): DownloadResult = withContext(Dispatchers.IO) {
        partFile.parentFile?.mkdirs()
        // 1. Un parcial más grande de lo esperado no es de este archivo.
        if (partFile.length() > expectedBytes) partFile.delete()
        val digest = MessageDigest.getInstance("SHA-256")
        var offset = partFile.length()
        if (offset > 0) partFile.inputStream().use { digest.update(it) }
        // 2. Solo hace falta sitio para lo que queda, con margen para el sistema.
        if (expectedBytes - offset + FREE_SPACE_MARGIN_BYTES > freeBytes()) return@withContext DownloadResult.NO_SPACE
        try {
            if (offset < expectedBytes) {
                val connection = (URL(url).openConnection() as HttpURLConnection).apply {
                    connectTimeout = TIMEOUT_MILLIS
                    readTimeout = TIMEOUT_MILLIS
                    useCaches = false
                    if (offset > 0) setRequestProperty("Range", "bytes=$offset-")
                }
                try {
                    // 3. 206 continúa donde se quedó; 200 entrega el archivo entero desde el principio.
                    val append = when (connection.responseCode) {
                        HttpURLConnection.HTTP_PARTIAL -> offset > 0
                        HttpURLConnection.HTTP_OK -> false
                        else -> return@withContext DownloadResult.FAILED
                    }
                    if (!append) {
                        offset = 0
                        digest.reset()
                    }
                    // 4. Cada bloque se escribe y entra en la huella; cancelar deja el parcial para reanudar.
                    connection.inputStream.use { input ->
                        FileOutputStream(partFile, append).use { output ->
                            offset = copy(input, output, digest, offset, onProgress)
                        }
                    }
                } finally {
                    connection.disconnect()
                }
            }
            // 5. Un archivo distinto del esperado nunca llega a cargarse.
            val hash = digest.digest().joinToString("") { "%02x".format(it) }
            if (offset != expectedBytes || hash != expectedSha256) {
                partFile.delete()
                return@withContext DownloadResult.CORRUPT
            }
            targetFile.parentFile?.mkdirs()
            if (!partFile.renameTo(targetFile)) return@withContext DownloadResult.FAILED
            DownloadResult.DONE
        } catch (_: IOException) {
            DownloadResult.FAILED
        }
    }

    /**
     * Copia el cuerpo de la respuesta sin pasarse del tamaño esperado.
     *
     * Entradas: flujos, huella en curso, bytes ya escritos y avance. Salida: bytes totales escritos.
     */
    private suspend fun copy(
        input: InputStream,
        output: FileOutputStream,
        digest: MessageDigest,
        start: Long,
        onProgress: (Long) -> Unit,
    ): Long {
        val buffer = ByteArray(BUFFER_BYTES)
        var written = start
        while (true) {
            coroutineContext.ensureActive()
            val read = input.read(buffer)
            if (read < 0) break
            // Un servidor que envía de más no puede llenar el almacenamiento.
            if (written + read > expectedBytes) throw IOException("Response larger than expected")
            output.write(buffer, 0, read)
            digest.update(buffer, 0, read)
            written += read
            onProgress(written)
        }
        return written
    }

    private companion object {
        const val BUFFER_BYTES = 256 * 1024
        const val TIMEOUT_MILLIS = 30_000
        const val FREE_SPACE_MARGIN_BYTES = 200L * 1024 * 1024
    }
}

/** Actualiza la huella con todo el flujo. */
private fun MessageDigest.update(input: InputStream) {
    val buffer = ByteArray(256 * 1024)
    while (true) {
        val read = input.read(buffer)
        if (read < 0) return
        update(buffer, 0, read)
    }
}

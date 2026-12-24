package dev.okami.luma.security

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import java.io.File
import java.io.OutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Guardado de una copia ya cifrada en el destino elegido por el usuario. */
enum class BackupDelivery { SAVING, SAVED, FAILED, CANCELLED }

/**
 * Copia ya cifrada que espera en el almacenamiento privado a que el usuario elija dónde guardarla.
 *
 * Abrir el selector de Android bloquea Luma y destruye la contraseña. Con la copia terminada de
 * antemano, al elegir destino solo hay que escribir bytes cifrados: no hacen falta ni la sesión ni la
 * contraseña, y el archivo elegido nunca se queda vacío a la espera de otro paso.
 */
class PendingBackup(private val context: Context) {
    /** Archivo único: una copia nueva sustituye a la anterior y sobrevive a que Android cierre el proceso. */
    val file: File get() = File(context.noBackupFilesDir, FILE_NAME)

    /** Borra la copia en espera, si la hay. */
    fun discard() { file.delete() }

    /**
     * Escribe la copia en el destino y borra la privada, haya ido bien o no.
     *
     * Entrada: documento creado por el selector. Salida: `true` solo si se escribió entera.
     * Efectos: si falla, borra el documento incompleto; ver [copyOrDiscard].
     */
    suspend fun deliver(uri: Uri): Boolean = withContext(Dispatchers.IO) {
        try {
            copyOrDiscard(file, { context.contentResolver.openOutputStream(uri, "wt") }) { opened ->
                // Sin haberlo abierto podría ser un archivo anterior del usuario: solo se borra si está vacío.
                if (opened || isEmpty(uri)) DocumentsContract.deleteDocument(context.contentResolver, uri)
            }
        } finally { discard() }
    }

    /** Indica si el proveedor asegura que el documento ocupa 0 bytes; ante la duda, `false`. */
    private fun isEmpty(uri: Uri): Boolean =
        context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            cursor.moveToFirst() && !cursor.isNull(0) && cursor.getLong(0) == 0L
        } ?: false

    companion object {
        /** Lo borra también [DatabaseKeyManager.eraseLocalVaults]. */
        const val FILE_NAME = "pending-backup.lumabackup"
    }
}

/**
 * Copia un archivo completo o descarta el destino.
 *
 * Entradas: origen, apertura del destino y descarte, que recibe si el destino llegó a abrirse (y por
 * tanto a vaciarse). Salida: `true` si se escribieron todos los bytes del origen.
 * Pasos: 1) sin origen no se toca el destino; 2) escribe y comprueba la cuenta; 3) cualquier fallo
 * descarta el destino; no todos los proveedores permiten borrar, y el resultado sigue siendo `false`.
 */
internal fun copyOrDiscard(source: File, open: () -> OutputStream?, discard: (opened: Boolean) -> Unit): Boolean {
    var opened = false
    return try {
        // 1. Un origen vacío o ausente nunca puede acabar pareciendo una copia.
        val size = source.length()
        check(size > 0)
        val output = checkNotNull(open())
        opened = true
        // 2. Cerrar el destino forma parte de la escritura: ahí avisan algunos proveedores.
        val written = output.use { out -> source.inputStream().use { it.copyTo(out) } }
        check(written == size)
        true
    } catch (_: Exception) {
        // 3. El usuario recibe un fallo, no un archivo que no sirve.
        runCatching { discard(opened) }
        false
    }
}

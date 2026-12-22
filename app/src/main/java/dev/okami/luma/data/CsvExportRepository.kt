package dev.okami.luma.data

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import dev.okami.luma.data.local.LumaDatabase
import dev.okami.luma.domain.model.TransactionType
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Exportación legible elegida por el usuario; permite probar su pantalla sin Room. */
fun interface MovementExporter {
    /**
     * Escribe todos los movimientos en el documento elegido.
     *
     * Entrada: URI del selector de Android. Salida: número de movimientos escritos.
     * Errores: propaga los de lectura o escritura; no deja un archivo a medias.
     */
    suspend fun export(uri: Uri): Int
}

/** Escribe los movimientos en CSV directamente en el destino: Luma no guarda ninguna copia sin cifrar. */
class CsvExportRepository(
    private val context: Context,
    private val database: LumaDatabase,
    private val zone: ZoneId = ZoneId.systemDefault(),
) : MovementExporter {
    /**
     * Exporta en orden cronológico.
     *
     * Pasos: 1) una transacción da una vista coherente: Android lee las consultas largas por partes y sin
     * ella un cambio a mitad repetiría o perdería filas; 2) escribe
     * fila a fila, sin cargar el histórico en memoria; 3) ante un fallo o un bloqueo borra el
     * archivo incompleto, para que nadie lo tome por bueno.
     */
    override suspend fun export(uri: Uri): Int = try {
        withContext(Dispatchers.IO) {
            var written = 0
            val source = database.openHelper.writableDatabase
            source.beginTransaction()
            try {
                // 1. La categoría se une por nombre: los identificadores no significan nada fuera de Luma.
                source.query(QUERY).use { cursor ->
                    requireNotNull(context.contentResolver.openOutputStream(uri, "wt")).bufferedWriter().use { out ->
                        out.write(MovementCsv.BYTE_ORDER_MARK + MovementCsv.header)
                        // 2. Se comprueba en cada fila si la sesión se ha bloqueado.
                        while (cursor.moveToNext()) {
                            currentCoroutineContext().ensureActive()
                            out.write(MovementCsv.row(CsvMovement(
                                date = Instant.ofEpochMilli(cursor.getLong(0)).atZone(zone).toLocalDate(),
                                type = TransactionType.valueOf(cursor.getString(1)),
                                amountMinor = cursor.getLong(2),
                                currencyCode = cursor.getString(3),
                                category = cursor.getString(4),
                                description = cursor.getString(5),
                                monthly = !cursor.isNull(6),
                            )))
                            written++
                        }
                    }
                }
            } finally { source.endTransaction() }
            written
        }
    } catch (error: Exception) {
        // 3. No todos los proveedores permiten borrar; el error original es el que cuenta.
        withContext(NonCancellable + Dispatchers.IO) {
            runCatching { DocumentsContract.deleteDocument(context.contentResolver, uri) }
        }
        throw error
    }

    private companion object {
        const val QUERY = "SELECT t.occurredAtEpochMillis, t.type, t.amountMinor, t.currencyCode, c.name, t.description, t.recurringExpenseId " +
            "FROM transactions t LEFT JOIN categories c ON c.id = t.categoryId ORDER BY t.occurredAtEpochMillis, t.id"
    }
}

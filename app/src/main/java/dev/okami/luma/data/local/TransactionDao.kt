package dev.okami.luma.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import androidx.room.Transaction
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow

@Dao
interface TransactionDao {
    /** Inserta un mes tratado; devuelve -1 si ya estaba contabilizado u omitido, sin sobrescribirlo. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertOccurrence(occurrence: RecurringOccurrenceEntity): Long

    /**
     * Actualiza una fila preservando la mensualidad anterior aunque cambie tipo, fecha o vínculo.
     * Entrada: entidad editada. Salida: filas actualizadas; ambas escrituras son atómicas.
     */
    @Transaction
    suspend fun updatePreservingOccurrence(transaction: TransactionEntity): Int {
        findById(transaction.id)?.let { rememberOccurrence(it) }
        return update(withExistingReferences(transaction))
    }

    /**
     * Inserta un lote sin referencias a reglas o categorías que ya no existen.
     * Entrada: entidades validadas. Efectos: se guardan todas o ninguna.
     */
    @Transaction
    suspend fun insertAllWithExistingReferences(transactions: List<TransactionEntity>) =
        insertAll(transactions.map { withExistingReferences(it) })

    /**
     * Retira de una fila los vínculos que han dejado de ser válidos.
     *
     * Deshacer un borrado o guardar una tarjeta abierta puede llegar después de que el usuario borre la
     * regla o la categoría; una referencia huérfana impediría hacer copias de seguridad.
     * Entrada: entidad por escribir. Salida: la misma, sin regla si no existe o es de otro tipo y sin
     * categoría si se borró.
     */
    suspend fun withExistingReferences(transaction: TransactionEntity): TransactionEntity {
        val linked = transaction.recurringExpenseId?.let { ruleType(it) } == transaction.type
        return transaction.copy(
            categoryId = transaction.categoryId?.takeIf { categoryExists(it) },
            recurringExpenseId = transaction.recurringExpenseId.takeIf { linked },
            recurrenceDateEpochDay = transaction.recurrenceDateEpochDay.takeIf { linked },
        )
    }

    /** Tipo de los movimientos de una regla, o `null` si ya no existe. */
    @Query("SELECT type FROM recurring_expenses WHERE id = :ruleId")
    suspend fun ruleType(ruleId: String): String?

    /** Indica si una categoría sigue en el catálogo. */
    @Query("SELECT EXISTS(SELECT 1 FROM categories WHERE id = :categoryId)")
    suspend fun categoryExists(categoryId: String): Boolean

    /** Identificadores que empiezan por un texto literal; entrada: prefijo sin comodines. */
    @Query("SELECT id FROM transactions WHERE substr(id, 1, length(:prefix)) = :prefix")
    suspend fun idsStartingWith(prefix: String): List<String>

    /** Elimina por ID y registra primero su mensualidad; salida: filas borradas dentro de una transacción. */
    @Transaction
    suspend fun deletePreservingOccurrence(id: String): Int {
        findById(id)?.let { rememberOccurrence(it) }
        return deleteById(id)
    }

    /**
     * Elimina varias filas a la vez, registrando sus mensualidades, en una sola transacción.
     * Entrada: identificadores. Salida: filas borradas; si falta alguna se revierte todo.
     */
    @Transaction
    suspend fun deleteAllPreservingOccurrence(ids: List<String>): Int {
        val deleted = ids.sumOf { deletePreservingOccurrence(it) }
        check(deleted == ids.size) { "Some transactions no longer exist." }
        return deleted
    }

    /** Registra la cuota asociada a una entidad, si existe; efecto: impide su regeneración futura. */
    suspend fun rememberOccurrence(transaction: TransactionEntity) {
        val ruleId = transaction.recurringExpenseId ?: return
        val date = transaction.recurrenceDateEpochDay ?: return
        insertOccurrence(RecurringOccurrenceEntity(ruleId, recurrenceMonth(LocalDate.ofEpochDay(date))))
    }
    /**
     * Observa todas las entidades ordenadas de la más reciente a la más antigua.
     *
     * Salida: un [Flow] que emite cada cambio de la tabla y usa el identificador como desempate.
     * Efectos: Room mantiene la observación; la consulta no debe ejecutarse en el hilo principal.
     */
    @Query("SELECT * FROM transactions ORDER BY occurredAtEpochMillis DESC, id DESC")
    fun observeAll(): Flow<List<TransactionEntity>>

    /**
     * Inserta una entidad nueva y aborta ante un identificador duplicado.
     *
     * Entrada: entidad ya validada por el dominio y convertida por el repositorio.
     * Efectos: escribe una fila mediante Room y puede lanzar una excepción de integridad.
     */
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(transaction: TransactionEntity)

    /**
     * Inserta varias entidades en una única transacción: o se guardan todas o ninguna.
     *
     * Entrada: entidades ya validadas. Efectos: aborta todo el lote ante un identificador duplicado.
     */
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAll(transactions: List<TransactionEntity>)

    /**
     * Lee los movimientos de un intervalo, del más reciente al más antiguo, con un límite.
     *
     * Entradas: instantes inclusivos en milisegundos y número máximo de filas.
     * Salida: entidades del intervalo; usada para buscar candidatos sin cargar todo el histórico.
     */
    @Query(
        "SELECT * FROM transactions WHERE occurredAtEpochMillis BETWEEN :fromMillis AND :toMillis " +
            "ORDER BY occurredAtEpochMillis DESC, id DESC LIMIT :limit"
    )
    suspend fun findBetween(fromMillis: Long, toMillis: Long, limit: Int): List<TransactionEntity>

    /**
     * Suma los importes de una moneda por tipo anteriores a un instante.
     *
     * Entradas: código de moneda e instante exclusivo en milisegundos.
     * Salida: una fila por tipo presente; SQLite lanza error ante overflow en vez de truncar.
     */
    @Query(
        "SELECT type, SUM(amountMinor) AS total FROM transactions " +
            "WHERE currencyCode = :currency AND occurredAtEpochMillis < :beforeMillis GROUP BY type"
    )
    suspend fun totalsBefore(currency: String, beforeMillis: Long): List<TypeTotal>

    /**
     * Cuenta los movimientos creados por una regla mensual.
     *
     * Entrada: identificador de la regla. Salida: número de movimientos vinculados.
     */
    @Query("SELECT COUNT(*) FROM transactions WHERE recurringExpenseId = :ruleId")
    suspend fun countByRule(ruleId: String): Int

    /**
     * Borra los movimientos creados por una regla mensual.
     *
     * Entrada: identificador de la regla. Salida: filas borradas.
     */
    @Query("DELETE FROM transactions WHERE recurringExpenseId = :ruleId")
    suspend fun deleteByRule(ruleId: String): Int

    /**
     * Conserva los movimientos de una regla que se elimina, ya como movimientos normales.
     *
     * Entrada: identificador de la regla. Salida: filas desvinculadas.
     */
    @Query("UPDATE transactions SET recurringExpenseId = NULL, recurrenceDateEpochDay = NULL WHERE recurringExpenseId = :ruleId")
    suspend fun unlinkRule(ruleId: String): Int

    /**
     * Actualiza una entidad existente.
     *
     * Entrada: entidad con identificador persistido.
     * Salida: número de filas afectadas, usado para detectar registros inexistentes.
     */
    @Update
    suspend fun update(transaction: TransactionEntity): Int

    /**
     * Elimina una entidad por su identificador.
     *
     * Entrada: identificador de la transacción que se quiere eliminar.
     * Salida: número de filas eliminadas para distinguir éxito de ausencia.
     */
    @Query("DELETE FROM transactions WHERE id = :id")
    suspend fun deleteById(id: String): Int

    /**
     * Desvincula una categoría antes de eliminarla.
     *
     * Entrada: identificador de categoría.
     * Salida: número de movimientos que pasan a quedar sin categoría.
     */
    @Query("UPDATE transactions SET categoryId = NULL WHERE categoryId = :categoryId")
    suspend fun clearCategory(categoryId: String): Int

    /**
     * Busca la fila actual antes de asociarla a una regla mensual.
     *
     * Entrada: identificador estable del movimiento.
     * Salida: entidad persistida o `null` cuando todavía es un alta nueva.
     */
    @Query("SELECT * FROM transactions WHERE id = :id LIMIT 1")
    suspend fun findById(id: String): TransactionEntity?
}

/** Total de una moneda para un tipo de movimiento, en unidades mínimas. */
data class TypeTotal(val type: String, val total: Long)

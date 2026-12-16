package dev.okami.luma.data

import dev.okami.luma.data.local.TransactionDao
import dev.okami.luma.data.mapper.toDomain
import dev.okami.luma.data.mapper.toEntity
import dev.okami.luma.domain.model.Transaction
import dev.okami.luma.domain.model.TransactionType
import dev.okami.luma.domain.repository.TransactionRepository
import java.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class TransactionRepositoryImpl(
    private val transactionDao: TransactionDao,
) : TransactionRepository {
    /**
     * Expone entidades observadas como modelos de dominio sin filtrar tipos de Room hacia UI.
     *
     * Salida: [Flow] de transacciones ordenadas por el DAO.
     * Efectos: mantiene una observación activa mientras el consumidor esté suscrito.
     */
    override fun observeTransactions(): Flow<List<Transaction>> =
        transactionDao.observeAll().map { entities -> entities.map { it.toDomain() } }

    /**
     * Convierte y persiste una transacción nueva.
     *
     * Entrada: transacción de dominio validada.
     * Efectos: inserta exactamente una fila; propaga errores de integridad de Room.
     */
    override suspend fun add(transaction: Transaction) {
        // Convertir antes de escribir mantiene aislado el modelo de persistencia.
        transactionDao.insert(transaction.toEntity())
    }

    /**
     * Actualiza una transacción existente y verifica que la fila siga presente.
     *
     * Entrada: transacción con identificador existente.
     * Efectos: actualiza una fila o lanza si el usuario intentó editar un registro ausente.
     */
    override suspend fun update(transaction: Transaction) {
        // El recuento de Room evita informar éxito cuando no se modificó ninguna fila.
        check(transactionDao.updatePreservingOccurrence(transaction.toEntity()) == 1) {
            "Transaction '${transaction.id}' does not exist."
        }
    }

    /**
     * Elimina una transacción y verifica que la operación haya afectado a una fila.
     *
     * Entrada: identificador de dominio.
     * Efectos: elimina localmente una fila o lanza si ya no existe.
     */
    override suspend fun delete(id: String) {
        // La comprobación protege la confirmación de UI frente a estados desactualizados.
        check(transactionDao.deletePreservingOccurrence(id) == 1) {
            "Transaction '$id' does not exist."
        }
    }

    /** Borra el lote en una transacción, conservando el registro de mensualidades. */
    override suspend fun deleteAll(ids: List<String>) {
        transactionDao.deleteAllPreservingOccurrence(ids)
    }

    /**
     * Convierte y persiste un lote en una única transacción de Room.
     *
     * Entrada: transacciones validadas. Efectos: inserta todas o ninguna.
     */
    override suspend fun addAll(transactions: List<Transaction>) {
        transactionDao.insertAll(transactions.map { it.toEntity() })
    }

    /**
     * Lee un intervalo acotado y lo convierte al dominio.
     *
     * Entradas: instantes inclusivos y límite. Salida: transacciones ordenadas por fecha descendente.
     */
    override suspend fun findBetween(from: Instant, to: Instant, limit: Int): List<Transaction> =
        transactionDao.findBetween(from.toEpochMilli(), to.toEpochMilli(), limit).map { it.toDomain() }

    /**
     * Resta gastos a ingresos a partir de los totales por tipo de Room.
     *
     * Pasos: 1) SQLite suma por tipo; 2) la resta se comprueba para no desbordar.
     */
    override suspend fun balanceBefore(currency: String, before: Instant): Long {
        val totals = transactionDao.totalsBefore(currency, before.toEpochMilli()).associate { it.type to it.total }
        return Math.subtractExact(totals[TransactionType.INCOME.name] ?: 0L, totals[TransactionType.EXPENSE.name] ?: 0L)
    }
}

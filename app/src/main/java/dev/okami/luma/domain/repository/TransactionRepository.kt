package dev.okami.luma.domain.repository

import dev.okami.luma.domain.model.Transaction
import java.time.Instant
import kotlinx.coroutines.flow.Flow

interface TransactionRepository {
    /**
     * Expone el flujo local de transacciones para que la UI reaccione a cambios.
     *
     * Entrada: ninguna.
     * Salida: flujo que emite la lista ordenada por fecha.
     */
    fun observeTransactions(): Flow<List<Transaction>>

    /**
     * Persiste una transacción previamente validada.
     *
     * Entrada: transacción de dominio completa.
     * Efectos: inserta el registro en el almacenamiento local.
     */
    suspend fun add(transaction: Transaction)

    /**
     * Reemplaza una transacción existente conservando su identidad.
     *
     * Entrada: transacción de dominio con un identificador existente.
     * Efectos: actualiza el registro local o informa si no existe.
     */
    suspend fun update(transaction: Transaction)

    /**
     * Elimina una transacción concreta del almacenamiento local.
     *
     * Entrada: identificador estable de la transacción.
     * Efectos: borra el registro o informa si no existe.
     */
    suspend fun delete(id: String)

    /**
     * Persiste varias transacciones validadas de forma atómica.
     *
     * Entrada: lista de transacciones nuevas.
     * Efectos: inserta todas o ninguna.
     */
    suspend fun addAll(transactions: List<Transaction>)

    /**
     * Elimina varias transacciones de una vez: todas o ninguna.
     *
     * Entrada: identificadores existentes. Errores: falla si alguna ya no existe.
     */
    suspend fun deleteAll(ids: List<String>)

    /**
     * Busca transacciones de un intervalo para localizar una que el usuario quiere cambiar.
     *
     * Entradas: instantes inclusivos y número máximo de resultados.
     * Salida: transacciones del intervalo, de la más reciente a la más antigua.
     */
    suspend fun findBetween(from: Instant, to: Instant, limit: Int): List<Transaction>

    /**
     * Calcula el dinero acumulado en una moneda con todos los movimientos anteriores a [before].
     *
     * Entradas: moneda e instante exclusivo. Salida: ingresos menos gastos en unidades mínimas.
     * Errores: [ArithmeticException] si el resultado no cabe en [Long].
     */
    suspend fun balanceBefore(currency: String, before: Instant): Long
}

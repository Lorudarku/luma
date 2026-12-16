package dev.okami.luma.domain.model

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.TemporalAdjusters

enum class StatisticsPeriod {
    WEEK,
    MONTH,
    YEAR,
}

data class BalancePoint(
    val date: LocalDate,
    val balanceMinor: Long,
)

/**
 * Calcula el saldo que queda inmediatamente después de cada movimiento.
 *
 * Entrada: transacciones de una o varias monedas.
 * Salida: mapa de identificador a saldo acumulado dentro de su propia moneda.
 * Errores: lanza [ArithmeticException] si una suma o resta excede [Long].
 * Pasos: ordena cronológicamente, mantiene un acumulador por moneda y registra cada resultado.
 */
fun calculateRunningBalances(transactions: List<Transaction>): Map<String, Long> {
    val balancesByCurrency = mutableMapOf<String, Long>()
    val balancesByTransaction = mutableMapOf<String, Long>()

    // 1. El identificador resuelve de forma determinista operaciones con el mismo instante.
    transactions.sortedWith(compareBy<Transaction> { it.occurredAt }.thenBy { it.id })
        .forEach { transaction ->
            // 2. Cada divisa mantiene su propia cuenta y nunca se convierte implícitamente.
            val current = balancesByCurrency[transaction.money.currencyCode] ?: 0L
            val updated = when (transaction.type) {
                TransactionType.INCOME -> Math.addExact(current, transaction.money.amountMinor)
                TransactionType.EXPENSE -> Math.subtractExact(current, transaction.money.amountMinor)
            }
            balancesByCurrency[transaction.money.currencyCode] = updated
            balancesByTransaction[transaction.id] = updated
        }
    return balancesByTransaction
}

/**
 * Devuelve los límites naturales del periodo que contiene la fecha indicada.
 *
 * Entrada: granularidad y fecha de referencia.
 * Salida: par inclusivo inicio-fin; las semanas empiezan en lunes.
 */
fun periodRange(period: StatisticsPeriod, anchorDate: LocalDate): Pair<LocalDate, LocalDate> =
    when (period) {
        StatisticsPeriod.WEEK -> {
            val start = anchorDate.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            start to start.plusDays(6)
        }

        StatisticsPeriod.MONTH -> {
            val month = YearMonth.from(anchorDate)
            month.atDay(1) to month.atEndOfMonth()
        }

        StatisticsPeriod.YEAR ->
            LocalDate.of(anchorDate.year, 1, 1) to LocalDate.of(anchorDate.year, 12, 31)
    }

package dev.okami.luma.domain.model

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

/** Regresiones de filtros compartidos, dinero actual, ritmo de gasto y dinero exacto con fixtures ficticios. */
class ExplorerAnalyticsTest {
    private val today = LocalDate.of(2026, 9, 5)
    private val filter = TransactionFilter(start = today.withDayOfMonth(1), end = today, period = StatisticsPeriod.MONTH)

    /** Entrada: monedas mezcladas. Salida: ni límites ni orden monetario ambiguos se aceptan. */
    @Test fun amountCriteriaRequireOneCurrency() {
        assertThrows(IllegalArgumentException::class.java) { TransactionFilter(minimum = 1) }
        assertThrows(IllegalArgumentException::class.java) { TransactionFilter(currencies = setOf("EUR", "USD"), order = TransactionOrder.LARGEST) }
        assertThrows(IllegalArgumentException::class.java) { TransactionFilter(currencies = setOf("EUR"), minimum = 2, maximum = 1) }
        assertEquals(0L, TransactionFilter(currencies = setOf("EUR"), minimum = 0).minimum)
    }

    /** Entrada: mes natural. Salida: los desplazamientos respetan meses cortos y bisiestos. */
    @Test fun shiftingNaturalPeriodsRespectsMonthLengths() {
        assertEquals(LocalDate.of(2026, 10, 1), shiftedRange(filter, 1, today).first)
        val march = filter.copy(start = LocalDate.of(2024, 3, 1), end = LocalDate.of(2024, 3, 31))
        assertEquals(LocalDate.of(2024, 2, 1) to LocalDate.of(2024, 2, 29), shiftedRange(march, -1, today))
    }

    /** Entrada: saldo previo y selección parcial. Salida: el dinero actual usa todo el histórico; la selección no. */
    @Test fun historyAndSelectionStaySeparateByCurrency() {
        val selected = listOf(row("2026-09-02", "EXPENSE", 250, "EUR", "food"), row("2026-09-02", "EXPENSE", 900, "USD"))
        val history = listOf(row("2026-08-01", "INCOME", 1000)) + selected
        val data = calculateExplorerDashboard(selected, history, history, filter, "EUR", today)
        assertEquals(250L, data.expense)
        assertEquals(-250L, data.net)
        assertEquals(750L, data.balanceNow)
        assertEquals(mapOf("food" to 250L), data.categoryExpenses)
        assertEquals(1L, data.count)
        assertEquals(1, data.pace?.referencePeriods)
        assertEquals(0L, data.pace?.typicalToDate)
        assertNull(data.history)
    }

    /** Entrada: ingreso categorizado y agosto previo. Salida: no cuenta como gasto y lo habitual usa el histórico filtrado. */
    @Test fun categoriesExcludeIncomeAndPaceUsesFilteredHistory() {
        val rows = listOf(row("2026-09-01", "INCOME", 100, category = "food"), row("2026-09-02", "EXPENSE", 50, category = "food"))
        val prior = listOf(row("2026-08-01", "EXPENSE", 100), row("2026-08-30", "EXPENSE", 7))
        val data = calculateExplorerDashboard(rows, prior + rows, prior + rows, filter, "EUR", today)
        assertEquals(50L, data.categoryExpenses["food"])
        assertEquals(50L, data.net)
        assertEquals(100L, data.pace?.typicalToDate)
        assertEquals(50L, data.pace?.spent)
    }

    /** Entrada: todo el histórico. Salida: gasto por meses en lugar de ritmo diario. */
    @Test fun wholeHistoryUsesMonthlyBars() {
        val rows = listOf(row("2026-08-01", "EXPENSE", 100), row("2026-09-02", "EXPENSE", 50))
        val data = calculateExplorerDashboard(rows, rows, rows, TransactionFilter(end = today), "EUR", today)
        assertNull(data.pace)
        assertEquals(listOf(100L, 50L), data.history?.bars?.map { it.expense })
        assertEquals(100L, data.history?.average)
    }

    /** Entrada: sumas fuera de Long. Efecto: error explícito, nunca un saldo envuelto. */
    @Test fun overflowingTotalsAreRejected() {
        val rows = listOf(row("2026-09-01", "INCOME", Long.MAX_VALUE), row("2026-09-02", "INCOME", 1))
        assertThrows(ArithmeticException::class.java) { calculateExplorerDashboard(rows, rows, emptyList(), filter, "EUR", today) }
    }

    /** Entrada: cien mil agregados. Salida: totales completos sin depender del paginado. */
    @Test fun hundredThousandRowsProduceCompleteTotals() {
        val rows = List(100_000) { row("2026-09-02", "EXPENSE", 1) }
        val data = calculateExplorerDashboard(rows, rows, rows, filter, "EUR", today)
        assertEquals(100_000L, data.expense)
        assertEquals(100_000L, data.count)
        assertEquals(-100_000L, data.balanceNow)
    }

    /** Entrada: ningún movimiento. Salida: ceros sin divisiones por cero ni referencias inventadas. */
    @Test fun emptySelectionProducesZeros() {
        val data = calculateExplorerDashboard(emptyList(), emptyList(), emptyList(), filter, "EUR", today)
        assertEquals(0L, data.net)
        assertEquals(0L, data.balanceNow)
        assertNull(data.pace?.typicalToDate)
        assertNull(data.history)
    }

    /** Construye únicamente agregados ficticios; entradas explícitas y ninguna dependencia Android. */
    private fun row(day: String, type: String, amount: Long, currency: String = "EUR", category: String? = null) =
        AggregateRow(day, currency, type, category, amount, 1)
}

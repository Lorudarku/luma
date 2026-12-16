package dev.okami.luma.domain.model

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

/** Ritmo de gasto y gasto por meses con importes exactos y datos ficticios. */
class SpendingPaceTest {
    private val today = LocalDate.of(2026, 12, 13)
    private val december = TransactionFilter(start = LocalDate.of(2026, 12, 1), end = today, period = StatisticsPeriod.MONTH)

    /** Entrada: diciembre en curso y tres meses previos. Salida: lo habitual a día 13 promedia solo hasta ese día. */
    @Test fun inProgressMonthComparesSameDay() {
        val rows = listOf(
            row("2026-09-01", 600), row("2026-09-20", 900),
            row("2026-10-05", 300), row("2026-10-13", 100), row("2026-10-14", 5000),
            row("2026-11-02", 200),
            row("2026-12-01", 650), row("2026-12-12", 50),
            row("2026-12-12", 999, type = "INCOME"),
        )
        val pace = requireNotNull(spendingPace(rows, "EUR", december, LocalDate.of(2026, 9, 1), today))
        assertEquals(31, pace.days)
        assertEquals(13, pace.elapsed)
        assertTrue(pace.inProgress)
        assertEquals(700L, pace.spent)
        assertEquals(650L, pace.current.first())
        // (600 + 400 + 200) / 3 = 400 a día 13; al final del mes (1500 + 5400 + 200) / 3 = 2366,67 → 2367.
        assertEquals(400L, pace.typicalToDate)
        assertEquals(2367L, pace.typical.last())
        assertEquals(3, pace.referencePeriods)
        assertTrue(pace.sameYear)
    }

    /** Entrada: enero sin meses previos del año. Salida: usa los últimos meses y lo indica. */
    @Test fun januaryFallsBackToRecentMonths() {
        val january = TransactionFilter(start = LocalDate.of(2027, 1, 1), end = LocalDate.of(2027, 1, 31), period = StatisticsPeriod.MONTH)
        val rows = listOf(row("2026-11-03", 100), row("2026-12-03", 300))
        val pace = requireNotNull(spendingPace(rows, "EUR", january, LocalDate.of(2026, 11, 1), LocalDate.of(2027, 2, 2)))
        assertFalse(pace.inProgress)
        assertFalse(pace.sameYear)
        assertEquals(2, pace.referencePeriods)
        assertEquals(200L, pace.typicalToDate)
    }

    /** Entrada: primer movimiento a mitad de un mes. Salida: ese mes incompleto no forma lo habitual. */
    @Test fun partialFirstPeriodIsIgnored() {
        val rows = listOf(row("2026-11-20", 400))
        val pace = requireNotNull(spendingPace(rows, "EUR", december, LocalDate.of(2026, 11, 20), today))
        assertEquals(0, pace.referencePeriods)
        assertNull(pace.typicalToDate)
        assertTrue(pace.typical.isEmpty())
    }

    /** Entrada: escala anual, todo o rango libre. Salida: sin ritmo diario. */
    @Test fun paceOnlyForWeeksAndMonths() {
        assertNull(spendingPace(emptyList(), "EUR", december.copy(period = StatisticsPeriod.YEAR), today, today))
        assertNull(spendingPace(emptyList(), "EUR", TransactionFilter(end = today), today, today))
        assertNull(spendingPace(emptyList(), "EUR", december.copy(period = null), today, today))
    }

    /** Entrada: semana en curso. Salida: siete días y comparación con semanas anteriores del año. */
    @Test fun weeksUseSevenDays() {
        val week = TransactionFilter(start = LocalDate.of(2026, 12, 7), end = today, period = StatisticsPeriod.WEEK)
        val rows = listOf(row("2026-11-30", 70), row("2026-12-08", 10))
        val pace = requireNotNull(spendingPace(rows, "EUR", week, LocalDate.of(2026, 11, 30), today))
        assertEquals(7, pace.days)
        assertEquals(7, pace.elapsed)
        assertEquals(1, pace.referencePeriods)
        assertEquals(70L, pace.typicalToDate)
    }

    /** Entrada: año en curso desde septiembre. Salida: barras desde el primer mes y media de los completos. */
    @Test fun yearHistoryAveragesCompleteMonths() {
        val year = TransactionFilter(start = LocalDate.of(2026, 1, 1), end = today, period = StatisticsPeriod.YEAR)
        val rows = listOf(row("2026-09-10", 100), row("2026-10-10", 200), row("2026-11-10", 301), row("2026-12-01", 50))
        val history = requireNotNull(spendingHistory(rows, "EUR", year, LocalDate.of(2026, 9, 1), today))
        assertFalse(history.byYear)
        assertEquals(listOf(9, 10, 11, 12), history.bars.map { it.start.monthValue })
        assertEquals(listOf(true, true, true, false), history.bars.map { it.complete })
        assertEquals(200L, history.average) // (100 + 200 + 301) / 3 = 200,33 → 200
        assertEquals(3, history.averagePeriods)
    }

    /** Entrada: histórico de varios años. Salida: barras anuales; el primer año a medias no promedia. */
    @Test fun longHistoryGroupsByYear() {
        val rows = listOf(row("2023-06-01", 10), row("2024-03-01", 20), row("2025-03-01", 40), row("2026-03-01", 5))
        val history = requireNotNull(spendingHistory(rows, "EUR", TransactionFilter(end = today), LocalDate.of(2023, 6, 1), today))
        assertTrue(history.byYear)
        assertEquals(4, history.bars.size)
        assertEquals(30L, history.average)
        assertNull(spendingHistory(rows, "EUR", december, LocalDate.of(2023, 6, 1), today))
    }

    /** Entrada: sumas fuera de Long. Efecto: error explícito. */
    @Test fun overflowIsRejected() {
        val rows = listOf(row("2026-12-01", Long.MAX_VALUE), row("2026-12-02", 1))
        assertThrows(ArithmeticException::class.java) { spendingPace(rows, "EUR", december, today, today) }
    }

    /** Construye agregados ficticios de gasto en euros. */
    private fun row(day: String, amount: Long, type: String = "EXPENSE", currency: String = "EUR") =
        AggregateRow(day, currency, type, null, amount, 1)
}

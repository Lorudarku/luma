package dev.okami.luma.domain.model

import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MonthlySuggestionTest {
    private val today = LocalDate.of(2026, 12, 21)

    /** Tres cargos parecidos en meses seguidos se proponen con los datos del último. */
    @Test fun `proposes a charge repeated in three consecutive months`() {
        val found = detect(charge("2026-10-05", 1_299, "Netflix"), charge("2026-11-06", 1_299, " NÉTFLIX "), charge("2026-12-05", 1_399, "Netflix")).single()
        assertEquals(5, found.dayOfMonth)
        assertEquals(Money(1_399, "EUR"), found.money)
        assertEquals("Netflix", found.description)
        assertEquals(LocalDate.of(2027, 1, 5), found.nextDate)
        assertEquals(listOf(YearMonth.of(2026, 10), YearMonth.of(2026, 11), YearMonth.of(2026, 12)), found.coveredMonths)
    }

    /** Si el cargo de este mes aún no toca, bastan los tres anteriores. */
    @Test fun `proposes before this month charge arrives`() {
        val found = detect(charge("2026-09-28"), charge("2026-10-28"), charge("2026-11-28")).single()
        assertEquals(LocalDate.of(2026, 12, 28), found.nextDate)
        assertEquals(YearMonth.of(2026, 11), found.coveredMonths.last())
    }

    /** Un cargo de fin de mes cobrado el día 1 sigue contando para el mes anterior. */
    @Test fun `aligns charges that cross the end of the month`() {
        val found = detect(charge("2026-08-31"), charge("2026-10-01"), charge("2026-10-31"), today = LocalDate.of(2026, 11, 10)).single()
        assertEquals(LocalDate.of(2026, 11, 30), found.nextDate)
        assertEquals(listOf(YearMonth.of(2026, 8), YearMonth.of(2026, 9), YearMonth.of(2026, 10)), found.coveredMonths)
        // Y al revés: el del día 1 que se adelanta a agosto es el de septiembre.
        val early = detect(charge("2026-08-31"), charge("2026-10-01"), charge("2026-11-01"), today = LocalDate.of(2026, 11, 10)).single()
        assertEquals(LocalDate.of(2026, 12, 1), early.nextDate)
        assertEquals(listOf(YearMonth.of(2026, 9), YearMonth.of(2026, 10), YearMonth.of(2026, 11)), early.coveredMonths)
    }

    /** Los días 29–31 se ajustan a febrero sin perder el día original. */
    @Test fun `keeps day thirty one through february`() {
        val found = detect(charge("2027-01-31"), charge("2027-02-28"), charge("2027-03-31"), today = LocalDate.of(2027, 4, 2)).single()
        assertEquals(31, found.dayOfMonth)
        assertEquals(LocalDate.of(2027, 4, 30), found.nextDate)
    }

    /** Un cargo adelantado nunca produce una fecha futura: las copias de seguridad la rechazarían. */
    @Test fun `never expects the last charge after today`() {
        val found = detect(charge("2026-10-23"), charge("2026-11-23"), charge("2026-12-21")).single()
        assertTrue(found.lastDate <= today)
        assertTrue(found.nextDate > today)
        assertEquals(YearMonth.of(2026, 12), found.coveredMonths.last())
    }

    /** Dos meses, un hueco, fechas dispares, compras frecuentes o importes distintos no bastan. */
    @Test fun `ignores anything without a clear monthly rhythm`() {
        assertTrue(detect(charge("2026-11-05"), charge("2026-12-05")).isEmpty())
        assertTrue(detect(charge("2026-09-05"), charge("2026-10-05"), charge("2026-12-05")).isEmpty())
        assertTrue(detect(charge("2026-10-02"), charge("2026-11-12"), charge("2026-12-20")).isEmpty())
        assertTrue(detect(charge("2026-10-05"), charge("2026-11-05"), charge("2026-11-19"), charge("2026-12-05")).isEmpty())
        assertTrue(detect(charge("2026-10-05", 1_000), charge("2026-11-05", 1_000), charge("2026-12-05", 1_112)).isEmpty())
        assertTrue(detect(charge("2026-10-05", 1_000), charge("2026-11-05", 1_000), charge("2026-12-05", 1_111)).size == 1)
    }

    /** Un gasto cuyo siguiente cargo ya debería estar apuntado se da por terminado. */
    @Test fun `ignores charges that have stopped`() {
        assertTrue(detect(charge("2026-09-05"), charge("2026-10-05"), charge("2026-11-05")).isEmpty())
        assertTrue(detect(charge("2026-09-21"), charge("2026-10-21"), charge("2026-11-21")).isEmpty())
    }

    /** Ni ingresos, ni cuotas de una regla, ni gastos sin nota, ni categorías o monedas mezcladas. */
    @Test fun `only looks at expenses of the same kind without a rule`() {
        val dates = listOf("2026-10-05", "2026-11-05", "2026-12-05")
        assertTrue(detect(*dates.map { charge(it).copy(type = TransactionType.INCOME) }.toTypedArray()).isEmpty())
        assertTrue(detect(*dates.map { charge(it).copy(recurringExpenseId = "r", recurrenceDate = LocalDate.parse(it)) }.toTypedArray()).isEmpty())
        assertTrue(detect(*dates.map { charge(it, note = null) }.toTypedArray()).isEmpty())
        assertTrue(detect(*dates.mapIndexed { i, it -> charge(it).copy(categoryId = "c$i") }.toTypedArray()).isEmpty())
        assertTrue(detect(charge(dates[0]), charge(dates[1]), charge(dates[2]).copy(money = Money(1_299, "USD"))).isEmpty())
    }

    /** Una regla, aunque esté desactivada, o una respuesta anterior silencian la propuesta. */
    @Test fun `skips known rules and answered suggestions`() {
        val charges = arrayOf(charge("2026-10-05"), charge("2026-11-05"), charge("2026-12-05"))
        val found = detect(*charges).single()
        assertTrue(detect(*charges, answered = setOf(found.patternKey)).isEmpty())
        val rule = found.toRule("rule").copy(description = "FICTICIO", categoryId = "other", active = false)
        assertTrue(detect(*charges, rules = listOf(rule)).isEmpty())
    }

    /** La clave no crece con escrituras que se descomponen: una copia de seguridad la rechazaría. */
    @Test fun `pattern key stays as short as the note`() {
        assertEquals("EUR|cafe con leche", monthlyPatternKey("EUR", "  Café  con LECHE "))
        val korean = "한".repeat(MAX_TRANSACTION_DESCRIPTION_LENGTH)
        assertEquals("EUR|$korean", monthlyPatternKey("EUR", korean))
    }

    /** La ventana de consulta incluye el primer cargo de cualquier propuesta posible. */
    @Test fun `window covers the oldest useful charge`() {
        assertTrue(suggestionWindowStart(today) <= LocalDate.of(2026, 9, 18))
    }

    /** Ejecuta la detección con fechas UTC. */
    private fun detect(vararg movements: Transaction, rules: List<RecurringExpense> = emptyList(), answered: Set<String> = emptySet(),
        today: LocalDate = this.today) = detectMonthlySuggestions(movements.toList(), rules, answered, today, ZoneOffset.UTC)

    /** Gasto ficticio con identificador derivado de su fecha. */
    private fun charge(date: String, amount: Long = 1_299, note: String? = "Ficticio") = Transaction("id-$date", TransactionType.EXPENSE,
        Money(amount, "EUR"), LocalDate.parse(date).atTime(12, 0).toInstant(ZoneOffset.UTC), note?.trim())
}

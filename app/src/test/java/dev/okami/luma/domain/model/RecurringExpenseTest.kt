package dev.okami.luma.domain.model

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RecurringExpenseTest {
    /**
     * Comprueba que el día 31 se adapta a meses cortos y años bisiestos.
     *
     * Verificación: enero, febrero y abril producen días válidos sin saltarse meses.
     */
    @Test
    fun `clamps monthly occurrences to the last valid day`() {
        val rule = rule(startDate = LocalDate.of(2024, 1, 31), day = 31)

        assertEquals(
            listOf(
                LocalDate.of(2024, 1, 31),
                LocalDate.of(2024, 2, 29),
                LocalDate.of(2024, 3, 31),
                LocalDate.of(2024, 4, 30),
            ),
            calculateDueOccurrenceDates(rule, LocalDate.of(2024, 4, 30)),
        )
    }

    /**
     * Comprueba que nunca se generan fechas posteriores al límite ni para reglas inactivas.
     *
     * Verificación: el límite intermedio y la desactivación devuelven solo fechas vencidas.
     */
    @Test
    fun `generates only due dates for active rules`() {
        val active = rule(startDate = LocalDate.of(2026, 1, 15), day = 15)

        assertEquals(
            listOf(LocalDate.of(2026, 1, 15), LocalDate.of(2026, 2, 15)),
            calculateDueOccurrenceDates(active, LocalDate.of(2026, 3, 10)),
        )
        assertTrue(
            calculateDueOccurrenceDates(active.copy(active = false), LocalDate.of(2026, 12, 31))
                .isEmpty()
        )
    }

    /**
     * Construye una regla EUR mínima para los escenarios puros de calendario.
     *
     * Entradas: fecha inicial y día mensual.
     * Salida: regla activa sin datos personales.
     */
    /**
     * Comprueba la próxima mensualidad que se muestra en Inicio.
     *
     * Verificación: hoy no cuenta como «próxima», los días 31 se ajustan a meses cortos, una regla
     * futura empieza en su inicio y una regla desactivada no tiene próxima fecha.
     */
    @Test
    fun `next occurrence is strictly after today and clamps short months`() {
        val monthly = rule(startDate = LocalDate.of(2026, 1, 15), day = 15)
        assertEquals(LocalDate.of(2026, 12, 15), nextOccurrenceDate(monthly, LocalDate.of(2026, 12, 12)))
        assertEquals(LocalDate.of(2027, 1, 15), nextOccurrenceDate(monthly, LocalDate.of(2026, 12, 15)))

        val endOfMonth = rule(startDate = LocalDate.of(2026, 1, 31), day = 31)
        assertEquals(LocalDate.of(2027, 2, 28), nextOccurrenceDate(endOfMonth, LocalDate.of(2027, 1, 31)))
        assertEquals(LocalDate.of(2028, 2, 29), nextOccurrenceDate(endOfMonth, LocalDate.of(2028, 2, 1)))

        val future = rule(startDate = LocalDate.of(2027, 3, 20), day = 5)
        assertEquals(LocalDate.of(2027, 4, 5), nextOccurrenceDate(future, LocalDate.of(2026, 12, 12)))

        assertNull(nextOccurrenceDate(monthly.copy(active = false), LocalDate.of(2026, 12, 12)))
    }

    private fun rule(startDate: LocalDate, day: Int) = RecurringExpense(
        id = "rule-1",
        money = Money(1_000, "EUR"),
        dayOfMonth = day,
        startDate = startDate,
        description = null,
        categoryId = null,
        active = true,
    )
}

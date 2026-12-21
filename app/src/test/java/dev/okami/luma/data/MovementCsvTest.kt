package dev.okami.luma.data

import dev.okami.luma.domain.model.TransactionType
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

/** El CSV debe abrirse bien en una hoja de cálculo española y no alterar importes ni ejecutar notas. */
class MovementCsvTest {
    private val expense = CsvMovement(LocalDate.of(2026, 12, 5), TransactionType.EXPENSE, 120050, "EUR", "Ocio", "Cine", false)

    /** Gasto en negativo con coma decimal; ingreso en positivo. */
    @Test fun `amounts are signed and exact`() {
        assertEquals("2026-12-05;Gasto;-1200,50;EUR;Ocio;Cine;No\r\n", MovementCsv.row(expense))
        assertEquals("2026-12-05;Ingreso;0,01;EUR;;;Sí\r\n",
            MovementCsv.row(expense.copy(type = TransactionType.INCOME, amountMinor = 1, category = null, description = null, monthly = true)))
    }

    /** Cada moneda usa su escala, también con importes que no caben en un Double. */
    @Test fun `scale follows the currency`() {
        assertEquals("-500", field(MovementCsv.row(expense.copy(amountMinor = 500, currencyCode = "JPY")), 2))
        assertEquals("-92233720368547758,07", field(MovementCsv.row(expense.copy(amountMinor = Long.MAX_VALUE)), 2))
    }

    /** Separadores, comillas y saltos de línea no rompen las columnas. */
    @Test fun `special characters are quoted`() {
        assertEquals("2026-12-05;Gasto;-1200,50;EUR;Ocio;\"Cena; \"\"Bar\"\"\nLuis\";No\r\n",
            MovementCsv.row(expense.copy(description = "Cena; \"Bar\"\nLuis")))
    }

    /** Una nota con aspecto de fórmula se escribe como texto. */
    @Test fun `formulas are neutralised`() {
        listOf("=1+1", "+34 600", "-10 %", "@SUM(A1)").forEach {
            assertEquals("'$it", field(MovementCsv.row(expense.copy(description = it)), 5))
        }
    }

    private fun field(row: String, index: Int) = row.trimEnd().split(";")[index]
}

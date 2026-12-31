package dev.okami.luma.data

import dev.okami.luma.domain.model.TransactionType
import java.time.LocalDate
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

/** El CSV debe abrirse bien en la hoja de cálculo de cada región y no alterar importes ni ejecutar notas. */
class MovementCsvTest {
    private val csv = MovementCsv(CsvLabels(listOf("Fecha", "Tipo", "Importe", "Moneda", "Categoría", "Nota", "Mensual"), "Gasto", "Ingreso", "Sí", "No"),
        Locale.forLanguageTag("es-ES"))
    private val expense = CsvMovement(LocalDate.of(2026, 12, 5), TransactionType.EXPENSE, 120050, "EUR", "Ocio", "Cine", false)

    /** Gasto en negativo con coma decimal; ingreso en positivo. */
    @Test fun `amounts are signed and exact`() {
        assertEquals("2026-12-05;Gasto;-1200,50;EUR;Ocio;Cine;No\r\n", csv.row(expense))
        assertEquals("2026-12-05;Ingreso;0,01;EUR;;;Sí\r\n",
            csv.row(expense.copy(type = TransactionType.INCOME, amountMinor = 1, category = null, description = null, monthly = true)))
    }

    /** Cada moneda usa su escala, también con importes que no caben en un Double. */
    @Test fun `scale follows the currency`() {
        assertEquals("-500", field(csv.row(expense.copy(amountMinor = 500, currencyCode = "JPY")), 2))
        assertEquals("-92233720368547758,07", field(csv.row(expense.copy(amountMinor = Long.MAX_VALUE)), 2))
    }

    /** Separadores, comillas y saltos de línea no rompen las columnas. */
    @Test fun `special characters are quoted`() {
        assertEquals("2026-12-05;Gasto;-1200,50;EUR;Ocio;\"Cena; \"\"Bar\"\"\nLuis\";No\r\n",
            csv.row(expense.copy(description = "Cena; \"Bar\"\nLuis")))
    }

    /** Con punto decimal las columnas se separan con comas, y una nota con comas va entre comillas. */
    @Test fun `regions with a decimal point use commas between columns`() {
        val english = MovementCsv(CsvLabels(listOf("Date", "Type", "Amount", "Currency", "Category", "Note", "Monthly"), "Expense", "Income", "Yes", "No"), Locale.UK)
        assertEquals("Date,Type,Amount,Currency,Category,Note,Monthly\r\n", english.header)
        assertEquals("2026-12-05,Expense,-1200.50,EUR,Leisure,\"Cinema, two\",No\r\n",
            english.row(expense.copy(category = "Leisure", description = "Cinema, two")))
        assertEquals("2026-12-05,Expense,-1200.50,EUR,Leisure,a; b,No\r\n", english.row(expense.copy(category = "Leisure", description = "a; b")))
    }

    /** Una nota con aspecto de fórmula se escribe como texto. */
    @Test fun `formulas are neutralised`() {
        listOf("=1+1", "+34 600", "-10 %", "@SUM(A1)").forEach {
            assertEquals("'$it", field(csv.row(expense.copy(description = it)), 5))
        }
    }

    private fun field(row: String, index: Int) = row.trimEnd().split(";")[index]
}

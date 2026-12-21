package dev.okami.luma.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class CategoryLimitTest {
    private val food = Category("food", "Comida", "🍎", true, Money(20_000, "EUR"))
    private val fun_ = Category("fun", "Ocio", "🎮", true, Money(3_000, "EUR"))
    private val free = Category("free", "Otros", "📦", true)

    /** Suma varios días, ignora otras monedas, ingresos y categorías, y ordena por margen. */
    @Test fun `computes what is left per category in its own currency`() {
        val rows = listOf(row("food", 5_000), row("food", 3_000), row("food", 99_999, currency = "USD"),
            row("food", 1_000, type = "INCOME"), row("fun", 4_500), row("free", 700), row(null, 800))
        assertEquals(listOf(CategoryLimitStatus(fun_, Money(3_000, "EUR"), 4_500, -1_500),
            CategoryLimitStatus(food, Money(20_000, "EUR"), 8_000, 12_000)), categoryLimitStatuses(rows, listOf(food, fun_, free)))
    }

    /** Sin gasto queda el límite entero y un total imposible falla en vez de truncarse. */
    @Test fun `handles empty months and overflow`() {
        assertEquals(20_000L, categoryLimitStatuses(emptyList(), listOf(food)).single().remaining)
        assertThrows(ArithmeticException::class.java) {
            categoryLimitStatuses(listOf(row("food", Long.MAX_VALUE), row("food", 1)), listOf(food))
        }
    }

    /** Agregado ficticio de un día. */
    private fun row(category: String?, amount: Long, currency: String = "EUR", type: String = "EXPENSE") =
        AggregateRow("2026-12-01", currency, type, category, amount, 1)
}

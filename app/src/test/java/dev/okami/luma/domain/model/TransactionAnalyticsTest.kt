package dev.okami.luma.domain.model

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class TransactionAnalyticsTest {
    /**
     * Comprueba saldos por movimiento con orden determinista y monedas separadas.
     *
     * Verificación: cada ID recibe el saldo inmediatamente posterior dentro de su moneda.
     */
    @Test
    fun `calculates chronological running balances per currency`() {
        val transactions = listOf(
            transaction("b", TransactionType.EXPENSE, 300, "EUR", "2026-01-02T00:00:00Z"),
            transaction("usd", TransactionType.INCOME, 700, "USD", "2026-01-01T00:00:00Z"),
            transaction("a", TransactionType.INCOME, 1_000, "EUR", "2026-01-01T00:00:00Z"),
        )

        assertEquals(
            mapOf("a" to 1_000L, "usd" to 700L, "b" to 700L),
            calculateRunningBalances(transactions),
        )
    }

    /**
     * Comprueba que el saldo acumulado informa overflow en lugar de envolverse.
     *
     * Verificación: dos ingresos incompatibles con Long lanzan ArithmeticException.
     */
    @Test
    fun `running balances fail explicitly on overflow`() {
        val transactions = listOf(
            transaction("a", TransactionType.INCOME, Long.MAX_VALUE, "EUR", "2026-01-01T00:00:00Z"),
            transaction("b", TransactionType.INCOME, 1, "EUR", "2026-01-02T00:00:00Z"),
        )

        assertThrows(ArithmeticException::class.java) {
            calculateRunningBalances(transactions)
        }
    }

    /**
     * Crea una transacción ficticia para escenarios de analítica.
     *
     * Entradas: ID, tipo, importe, moneda e instante ISO.
     * Salida: modelo válido sin descripción.
     */
    private fun transaction(
        id: String,
        type: TransactionType,
        amount: Long,
        currency: String,
        instant: String,
    ) = Transaction(id, type, Money(amount, currency), Instant.parse(instant), null)
}

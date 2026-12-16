package dev.okami.luma.ui.common

import dev.okami.luma.domain.validation.AmountParseResult
import dev.okami.luma.domain.validation.MoneyInputParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class MoneyInputFormatterTest {
    /** Cada moneda conserva todos sus decimales con coma, sin redondeos ni separador de miles. */
    @Test fun formatsEveryCurrencyScaleWithComma() {
        assertEquals("1234", formatMinorForInput(1234, "JPY"))
        assertEquals("12,34", formatMinorForInput(1234, "EUR"))
        assertEquals("0,05", formatMinorForInput(5, "EUR"))
        assertEquals("0,00", formatMinorForInput(0, "EUR"))
        assertEquals("1,234", formatMinorForInput(1234, "BHD"))
    }

    /** Lo que se muestra en el campo vuelve a leerse como el mismo importe exacto. */
    @Test fun roundTripsThroughTheInputParser() {
        for ((amount, code) in listOf(1L to "EUR", 12050L to "EUR", 999_999_99L to "EUR", 7L to "JPY", 1001L to "BHD")) {
            val parsed = MoneyInputParser.parse(formatMinorForInput(amount, code), code) as AmountParseResult.Valid
            assertEquals(amount, parsed.money.amountMinor)
        }
    }

    /** Un campo editable nunca muestra importes negativos: el signo lo da el tipo. */
    @Test fun rejectsNegativeAmounts() {
        assertThrows(IllegalArgumentException::class.java) { formatMinorForInput(-1, "EUR") }
    }
}

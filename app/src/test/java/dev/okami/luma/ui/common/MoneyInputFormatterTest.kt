package dev.okami.luma.ui.common

import dev.okami.luma.domain.validation.AmountParseResult
import dev.okami.luma.domain.validation.MoneyInputParser
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class MoneyInputFormatterTest {
    private val es = Locale.forLanguageTag("es-ES")

    /** Cada moneda conserva todos sus decimales con coma, sin redondeos ni separador de miles. */
    @Test fun formatsEveryCurrencyScaleWithComma() {
        assertEquals("1234", formatMinorForInput(1234, "JPY", es))
        assertEquals("12,34", formatMinorForInput(1234, "EUR", es))
        assertEquals("0,05", formatMinorForInput(5, "EUR", es))
        assertEquals("0,00", formatMinorForInput(0, "EUR", es))
        assertEquals("1,234", formatMinorForInput(1234, "BHD", es))
    }

    /** Donde los decimales llevan punto, el campo también; tampoco aquí hay separador de miles. */
    @Test fun usesThePointWhereTheRegionDoes() {
        assertEquals("1234.50", formatMinorForInput(123_450, "EUR", Locale.UK))
        assertEquals("1234", formatMinorForInput(1234, "JPY", Locale.US))
    }

    /** Lo que se muestra en el campo vuelve a leerse como el mismo importe exacto. */
    @Test fun roundTripsThroughTheInputParser() {
        for ((amount, code) in listOf(1L to "EUR", 12050L to "EUR", 999_999_99L to "EUR", 7L to "JPY", 1001L to "BHD")) {
            for (locale in listOf(es, Locale.UK)) {
                val parsed = MoneyInputParser.parse(formatMinorForInput(amount, code, locale), code) as AmountParseResult.Valid
                assertEquals(amount, parsed.money.amountMinor)
            }
        }
    }

    /** Un campo editable nunca muestra importes negativos: el signo lo da el tipo. */
    @Test fun rejectsNegativeAmounts() {
        assertThrows(IllegalArgumentException::class.java) { formatMinorForInput(-1, "EUR") }
    }
}

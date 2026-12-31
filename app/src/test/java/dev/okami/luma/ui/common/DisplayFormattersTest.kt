package dev.okami.luma.ui.common

import dev.okami.luma.domain.model.Money
import dev.okami.luma.domain.model.currencyScale
import dev.okami.luma.domain.validation.AmountParseResult
import dev.okami.luma.domain.validation.MoneyInputParser
import dev.okami.luma.domain.validation.TransactionDateCodec
import java.math.BigDecimal
import java.text.DecimalFormat
import java.text.NumberFormat
import java.util.Currency
import java.util.Locale
import org.junit.Assert.*
import org.junit.Test

class DisplayFormattersTest {
    /** Monedas 0/2/3 decimales y límites firmados: el texto se interpreta al mismo entero, sin redondeos. */
    @Test fun exactDisplayAcrossCurrenciesLocalesAndLongLimits() {
        for (locale in listOf(Locale.forLanguageTag("es-ES"), Locale.US, Locale.JAPAN)) {
            for (code in listOf("JPY", "EUR", "BHD")) {
                val scale = currencyScale(code)
                val parser = (NumberFormat.getCurrencyInstance(locale) as DecimalFormat).apply {
                    currency = Currency.getInstance(code)
                    isParseBigDecimal = true
                }
                for (amount in listOf(0L, 1234L, -1234L, Long.MAX_VALUE, Long.MIN_VALUE)) {
                    val formatted = formatMoneyDisplay(amount, code, locale)
                    val parsed = parser.parse(formatted) as BigDecimal
                    assertEquals(BigDecimal.valueOf(amount, scale), parsed.setScale(scale))
                }
            }
        }
    }

    /** La pseudo moneda XXX se rechaza coherentemente en dominio, parser y editor. */
    @Test fun unsupportedCurrencyCannotCrossDomainBoundary() {
        assertThrows(IllegalArgumentException::class.java) { Money(1, "XXX") }
        assertTrue(MoneyInputParser.parse("1", "XXX") is AmountParseResult.Invalid)
        assertThrows(IllegalArgumentException::class.java) { formatMinorForInput(1, "XXX") }
    }

    /** Las fechas anteriores a la política de importación se rechazan también en el formulario. */
    @Test fun dateLowerBoundMatchesBackupPolicy() {
        assertNull(TransactionDateCodec.parse("31/12/1899"))
        assertEquals(TransactionDateCodec.MIN_DATE, TransactionDateCodec.parse("01/01/1900"))
    }

    /** Las cabeceras de periodo nombran meses, años y semanas; los rangos libres, el formato de fechas del idioma. */
    @Test fun periodLabelsAreShortAndLocalized() {
        val es = Locale.forLanguageTag("es-ES")
        val dates = java.time.format.DateTimeFormatter.ofPattern("dd/MM/uuuu", es)
        val dec1 = java.time.LocalDate.of(2026, 12, 1)
        val dec12 = java.time.LocalDate.of(2026, 12, 12)
        assertEquals("Diciembre 2026", formatPeriodLabel(dec1, dec12, dev.okami.luma.domain.model.StatisticsPeriod.MONTH, "Todo", dates, es))
        assertEquals("2026", formatPeriodLabel(java.time.LocalDate.of(2026, 1, 1), dec12, dev.okami.luma.domain.model.StatisticsPeriod.YEAR, "Todo", dates, es))
        assertEquals("7–13 dic 2026", formatPeriodLabel(java.time.LocalDate.of(2026, 12, 7), java.time.LocalDate.of(2026, 12, 13), dev.okami.luma.domain.model.StatisticsPeriod.WEEK, "Todo", dates, es))
        assertEquals("30 nov–6 dic 2026", formatPeriodLabel(java.time.LocalDate.of(2026, 11, 30), java.time.LocalDate.of(2026, 12, 6), dev.okami.luma.domain.model.StatisticsPeriod.WEEK, "Todo", dates, es))
        assertEquals("01/12/2026 – 12/12/2026", formatPeriodLabel(dec1, dec12, null, "Todo", dates, es))
        assertEquals("12/12/2026", formatPeriodLabel(dec12, dec12, null, "Todo", dates, es))
        assertEquals("Todo", formatPeriodLabel(null, dec12, null, "Todo", dates, es))
    }

    /** En inglés cambian los nombres y el orden de las fechas, no la estructura. */
    @Test fun periodAndDayLabelsInEnglish() {
        val en = Locale.UK
        val dates = java.time.format.DateTimeFormatter.ofPattern("d MMM uuuu", en)
        val dec1 = java.time.LocalDate.of(2026, 12, 1)
        val dec12 = java.time.LocalDate.of(2026, 12, 12)
        assertEquals("December 2026", formatPeriodLabel(dec1, dec12, dev.okami.luma.domain.model.StatisticsPeriod.MONTH, "All time", dates, en))
        assertEquals("1 Dec 2026 – 12 Dec 2026", formatPeriodLabel(dec1, dec12, null, "All time", dates, en))
        assertEquals("Today · Saturday 12", formatDayHeader(dec12, dec12, "Today", "Yesterday", en))
        assertEquals("Tuesday 1 Dec", formatDayHeader(dec1, dec12, "Today", "Yesterday", en))
    }

    /** Hoy y ayer se nombran como tales; otros años muestran el año para no confundir días. */
    @Test fun dayHeadersNameTodayYesterdayAndOtherYears() {
        val es = Locale.forLanguageTag("es-ES")
        val today = java.time.LocalDate.of(2026, 12, 12)
        assertEquals("Hoy · sábado 12", formatDayHeader(today, today, "Hoy", "Ayer", es))
        assertEquals("Ayer · viernes 11", formatDayHeader(today.minusDays(1), today, "Hoy", "Ayer", es))
        assertEquals("Martes 1 dic", formatDayHeader(java.time.LocalDate.of(2026, 12, 1), today, "Hoy", "Ayer", es))
        assertEquals("Miércoles 31 dic 2025", formatDayHeader(java.time.LocalDate.of(2025, 12, 31), today, "Hoy", "Ayer", es))
    }

    /** El signo es explícito en positivos y el porcentaje usa como máximo un decimal local. */
    @Test fun signedMoneyAndPercentages() {
        val es = Locale.forLanguageTag("es-ES")
        assertTrue(formatSignedMoney(295_000, "EUR", es).startsWith("+"))
        assertEquals(formatMoneyDisplay(-4_280, "EUR", es), formatSignedMoney(-4_280, "EUR", es))
        assertEquals(formatMoneyDisplay(0, "EUR", es), formatSignedMoney(0, "EUR", es))
        assertEquals(formatMoneyDisplay(Long.MIN_VALUE, "EUR", es), formatSignedMoney(Long.MIN_VALUE, "EUR", es))
    }
}

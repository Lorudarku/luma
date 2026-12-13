package dev.okami.luma.ui.common

import dev.okami.luma.domain.validation.TransactionDateCodec
import java.math.BigDecimal
import java.math.RoundingMode
import dev.okami.luma.domain.model.StatisticsPeriod
import dev.okami.luma.domain.model.currencyScale
import java.text.NumberFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Currency
import java.util.Locale

/**
 * Formatea unidades monetarias mínimas sin usar coma flotante.
 *
 * Entradas: cantidad firmada y código ISO.
 * Salida: texto localizado con símbolo y escala de la moneda.
 */
fun formatMoneyDisplay(amountMinor: Long, currencyCode: String, locale: Locale = Locale.getDefault()): String {
    val currency = Currency.getInstance(currencyCode)
    val scale = currencyScale(currencyCode)
    val formatter = NumberFormat.getCurrencyInstance(locale).apply {
        this.currency = currency
        minimumFractionDigits = scale
        maximumFractionDigits = scale
        roundingMode = RoundingMode.UNNECESSARY
    }
    return formatter.format(BigDecimal.valueOf(amountMinor, scale))
}

/**
 * Convierte un instante persistido al formato fijo visible de Luma.
 *
 * Entradas: instante UTC y zona del dispositivo.
 * Salida: fecha `dd/MM/aaaa`.
 */
fun formatDateDisplay(
    instant: Instant,
    zoneId: ZoneId = ZoneId.systemDefault(),
): String = TransactionDateCodec.format(instant.atZone(zoneId).toLocalDate())

/**
 * Convierte una fecha local al convenio UTC usado por Material DatePicker.
 *
 * Entrada: fecha sin hora.
 * Salida: milisegundos del inicio de ese día en UTC.
 */
fun localDateToPickerMillis(date: LocalDate): Long =
    date.atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli()

/**
 * Convierte la selección UTC de Material DatePicker a fecha local sin desplazamiento horario.
 *
 * Entrada: milisegundos UTC del selector.
 * Salida: fecha civil seleccionada.
 */
fun pickerMillisToLocalDate(millis: Long): LocalDate =
    Instant.ofEpochMilli(millis).atZone(java.time.ZoneOffset.UTC).toLocalDate()

/**
 * Resume el periodo visible en una etiqueta corta para la cabecera de periodo.
 *
 * Entradas: inicio y fin inclusivos (inicio `null` = todo el histórico), escala natural si la hay,
 * texto para «todo el histórico» y configuración regional.
 * Salida: «Diciembre 2026» para un mes, «2026» para un año, «8–14 dic 2026» para una semana o
 * un rango «01/12/2026 – 12/12/2026» en cualquier otro caso.
 * Pasos: 1) sin inicio devuelve la etiqueta de histórico; 2) las escalas naturales usan nombres
 * localizados; 3) los rangos libres usan el formato fijo de fechas de Luma.
 */
fun formatPeriodLabel(
    start: LocalDate?,
    end: LocalDate,
    period: StatisticsPeriod?,
    allHistoryLabel: String,
    locale: Locale = Locale.getDefault(),
): String {
    // 1. Sin fecha inicial se muestra todo lo registrado hasta el final indicado.
    if (start == null) return allHistoryLabel
    // 2. Meses y años se nombran como en un calendario; las semanas muestran sus días.
    return when (period) {
        StatisticsPeriod.MONTH -> start.month.getDisplayName(TextStyle.FULL_STANDALONE, locale)
            .replaceFirstChar { it.titlecase(locale) } + " " + start.year
        StatisticsPeriod.YEAR -> start.year.toString()
        StatisticsPeriod.WEEK -> {
            val shortMonth = DateTimeFormatter.ofPattern("d MMM", locale)
            val startText = if (start.month == end.month) start.dayOfMonth.toString() else start.format(shortMonth)
            "$startText–${end.format(shortMonth)} ${end.year}"
        }
        // 3. Un rango personalizado conserva el formato dd/MM/aaaa del resto de la app.
        null -> if (start == end) TransactionDateCodec.format(start)
        else "${TransactionDateCodec.format(start)} – ${TransactionDateCodec.format(end)}"
    }
}

/**
 * Nombra un día para las cabeceras de la lista de movimientos.
 *
 * Entradas: fecha del grupo, hoy, textos para «hoy» y «ayer» y configuración regional.
 * Salida: «Hoy · sábado 12», «Ayer · viernes 11», «lunes 1 dic» o, en otro año, «lunes 1 dic 2025».
 */
fun formatDayHeader(
    date: LocalDate,
    today: LocalDate,
    todayLabel: String,
    yesterdayLabel: String,
    locale: Locale = Locale.getDefault(),
): String {
    val weekday = date.dayOfWeek.getDisplayName(TextStyle.FULL, locale)
    return when (date) {
        today -> "$todayLabel · $weekday ${date.dayOfMonth}"
        today.minusDays(1) -> "$yesterdayLabel · $weekday ${date.dayOfMonth}"
        else -> {
            val pattern = if (date.year == today.year) "d MMM" else "d MMM uuuu"
            "$weekday ${date.format(DateTimeFormatter.ofPattern(pattern, locale))}"
        }
    }.replaceFirstChar { it.titlecase(locale) }
}

/**
 * Formatea un importe firmado mostrando siempre su signo: «+2.950,00 €» o «-42,80 €».
 *
 * Entradas: cantidad firmada en unidades mínimas, moneda y configuración regional.
 * Salida: texto exacto de [formatMoneyDisplay] con «+» delante de los positivos; el cero no lleva signo.
 */
fun formatSignedMoney(amountMinor: Long, currencyCode: String, locale: Locale = Locale.getDefault()): String {
    val text = formatMoneyDisplay(amountMinor, currencyCode, locale)
    return if (amountMinor > 0) "+$text" else text
}

/**
 * Formatea un porcentaje ya calculado con un decimal como máximo: «39 %», «12,5 %».
 *
 * Entradas: porcentaje exacto (puede ser negativo) y configuración regional.
 * Salida: texto con separador decimal local; se redondea a una cifra decimal (mitad hacia arriba)
 * porque es una proporción de presentación, no un importe.
 */
fun formatPercentDisplay(value: BigDecimal, locale: Locale = Locale.getDefault()): String {
    val formatter = NumberFormat.getNumberInstance(locale).apply {
        minimumFractionDigits = 0
        maximumFractionDigits = 1
        roundingMode = RoundingMode.HALF_UP
    }
    return "${formatter.format(value)} %"
}

/**
 * Formatea una marca del eje de una gráfica en unidades enteras: «1.000 €», «500 €».
 *
 * Entradas: cantidad en unidades mínimas, moneda y configuración regional.
 * Salida: texto sin decimales; las marcas se eligen en unidades enteras, así que el redondeo
 * (mitad hacia arriba) solo afecta a ejes de importes menores que una unidad.
 */
fun formatAxisMoney(amountMinor: Long, currencyCode: String, locale: Locale = Locale.getDefault()): String {
    val formatter = NumberFormat.getCurrencyInstance(locale).apply {
        currency = Currency.getInstance(currencyCode)
        minimumFractionDigits = 0
        maximumFractionDigits = 0
        roundingMode = RoundingMode.HALF_UP
    }
    return formatter.format(BigDecimal.valueOf(amountMinor, currencyScale(currencyCode)))
}

package dev.okami.luma.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import dev.okami.luma.R
import dev.okami.luma.domain.model.StatisticsPeriod
import dev.okami.luma.domain.validation.TransactionDateCodec
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Configuración regional de los textos que se están mostrando, para nombrar meses y días.
 *
 * Salida: la del móvil si Luma está traducida a su idioma; si no, la del idioma que se muestra en su
 * lugar, para no mezclar dos («Dezember 2026, to date»).
 */
@Composable
fun textLocale(): Locale {
    val language = stringResource(R.string.language_tag)
    val device = LocalConfiguration.current.locales[0]
    return remember(language, device) {
        val shown = Locale.forLanguageTag(language)
        if (device.language == shown.language) device else shown
    }
}

/** Formato de una fecha completa para leer; cada idioma elige el suyo en `date_pattern`. */
@Composable
fun dateFormatter(): DateTimeFormatter {
    val pattern = stringResource(R.string.date_pattern)
    val locale = textLocale()
    return remember(pattern, locale) { DateTimeFormatter.ofPattern(pattern, locale) }
}

/** Nombra un periodo en el idioma de los textos; ver [formatPeriodLabel]. */
@Composable
fun periodLabel(start: LocalDate?, end: LocalDate, period: StatisticsPeriod?): String =
    formatPeriodLabel(start, end, period, stringResource(R.string.explore_all), dateFormatter(), textLocale())

/**
 * Fecha de un formulario, que se guarda siempre como `dd/MM/aaaa`, escrita como en el resto de la app.
 *
 * Entrada: texto del formulario. Salida: fecha en el formato del idioma, o el mismo texto si no es una fecha.
 */
@Composable
fun readableDate(formText: String): String = TransactionDateCodec.parse(formText)?.format(dateFormatter()) ?: formText

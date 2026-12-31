package dev.okami.luma.ui.common

import dev.okami.luma.domain.model.currencyScale
import dev.okami.luma.domain.model.usesDecimalComma
import java.math.BigDecimal
import java.util.Locale

/** Moneda inicial de los formularios de alta mientras la app no permite elegir otra. */
const val DEFAULT_CURRENCY_CODE = "EUR"

/**
 * Formatea unidades monetarias mínimas para volver a mostrarlas en un campo editable.
 *
 * Entradas: importe no negativo en unidades mínimas, código ISO de moneda y configuración regional.
 * Salida: texto con coma o punto decimal, según la región, y todos los decimales de la moneda; el
 * formulario admite los dos.
 * Errores: rechaza importes negativos y escalas de moneda no soportadas.
 * Pasos: resuelve la escala y desplaza la coma con aritmética decimal exacta, sin coma flotante.
 */
fun formatMinorForInput(amountMinor: Long, currencyCode: String, locale: Locale = Locale.getDefault()): String {
    require(amountMinor >= 0) { "Editable amount must not be negative." }
    val plain = BigDecimal.valueOf(amountMinor, currencyScale(currencyCode)).toPlainString()
    return if (usesDecimalComma(locale)) plain.replace('.', ',') else plain
}

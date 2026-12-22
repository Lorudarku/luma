package dev.okami.luma.ui.common

import dev.okami.luma.domain.model.currencyScale
import java.math.BigDecimal

/** Moneda inicial de los formularios de alta mientras la app no permite elegir otra. */
const val DEFAULT_CURRENCY_CODE = "EUR"

/**
 * Formatea unidades monetarias mínimas para volver a mostrarlas en un campo editable.
 *
 * Entrada: importe no negativo en unidades mínimas y código ISO de moneda.
 * Salida: texto con separador decimal de formulario (coma) y todos los decimales de la moneda.
 * Errores: rechaza importes negativos y escalas de moneda no soportadas.
 * Pasos: resuelve la escala y desplaza la coma con aritmética decimal exacta, sin coma flotante.
 */
fun formatMinorForInput(amountMinor: Long, currencyCode: String): String {
    require(amountMinor >= 0) { "Editable amount must not be negative." }
    return BigDecimal.valueOf(amountMinor, currencyScale(currencyCode)).toPlainString().replace('.', ',')
}

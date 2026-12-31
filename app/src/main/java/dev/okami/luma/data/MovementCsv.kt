package dev.okami.luma.data

import dev.okami.luma.domain.model.TransactionType
import dev.okami.luma.domain.model.currencyScale
import dev.okami.luma.domain.model.usesDecimalComma
import java.math.BigDecimal
import java.time.LocalDate
import java.util.Locale

/** Movimiento listo para escribir en una fila: fecha local, nombres visibles y unidades mínimas. */
data class CsvMovement(
    val date: LocalDate,
    val type: TransactionType,
    val amountMinor: Long,
    val currencyCode: String,
    val category: String?,
    val description: String?,
    val monthly: Boolean,
)

/** Palabras del CSV en el idioma de la app: nombres de las columnas, en su orden, y valores fijos. */
data class CsvLabels(
    val columns: List<String>,
    val expense: String,
    val income: String,
    val yes: String,
    val no: String,
)

/**
 * Formato del CSV que exporta Luma.
 *
 * Entradas: palabras traducidas y configuración regional. Donde los decimales llevan coma, como en España,
 * usa punto y coma entre columnas; en el resto, coma y punto decimal: es lo que Excel, LibreOffice y Google
 * Sheets esperan en cada región. Las fechas van como `AAAA-MM-DD` y los gastos en negativo, así que sumar
 * la columna de importe da el resultado.
 */
class MovementCsv(private val labels: CsvLabels, locale: Locale) {
    private val decimalComma = usesDecimalComma(locale)
    private val separator = if (decimalComma) ";" else ","

    /** Primera línea del archivo, con los nombres de las columnas. */
    val header: String = line(labels.columns)

    /**
     * Escribe un movimiento.
     *
     * Entrada: movimiento validado. Salida: línea terminada en salto, con el importe exacto en la
     * escala de su moneda (sin coma flotante ni separador de miles).
     */
    fun row(movement: CsvMovement): String {
        val expense = movement.type == TransactionType.EXPENSE
        val signed = if (expense) Math.negateExact(movement.amountMinor) else movement.amountMinor
        val plain = BigDecimal.valueOf(signed, currencyScale(movement.currencyCode)).toPlainString()
        return line(listOf(
            movement.date.toString(), if (expense) labels.expense else labels.income,
            if (decimalComma) plain.replace('.', ',') else plain, movement.currencyCode,
            text(movement.category), text(movement.description), if (movement.monthly) labels.yes else labels.no,
        ))
    }

    /** Une los campos con el separador y el salto de línea del estándar. */
    private fun line(fields: List<String>): String = fields.joinToString(separator, postfix = LINE_END)

    /**
     * Prepara un texto libre para una celda.
     *
     * Entrada: texto del usuario o `null`. Salida: texto seguro para una hoja de cálculo.
     * Pasos: 1) lo que parece una fórmula se marca con un apóstrofo para que la hoja no la ejecute;
     * 2) comillas, separadores y saltos se protegen entre comillas dobles.
     */
    private fun text(value: String?): String {
        if (value.isNullOrEmpty()) return ""
        // 1. Una nota importada o dictada no debe poder ejecutar nada al abrir el archivo.
        val safe = if (value.first() in FORMULA_STARTS) "'$value" else value
        // 2. Reglas habituales de CSV (RFC 4180).
        return if (safe.any { it in "$separator\"\r\n" }) "\"" + safe.replace("\"", "\"\"") + "\"" else safe
    }

    companion object {
        /** Marca de orden de bytes: sin ella, Excel lee mal los acentos de un archivo UTF-8. */
        const val BYTE_ORDER_MARK = "\uFEFF"
        private const val LINE_END = "\r\n"
        private val FORMULA_STARTS = setOf('=', '+', '-', '@', '\t', '\r')
    }
}

package dev.okami.luma.data

import dev.okami.luma.domain.model.TransactionType
import dev.okami.luma.domain.model.currencyScale
import java.math.BigDecimal
import java.time.LocalDate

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

/**
 * Formato del CSV que exporta Luma.
 *
 * Usa punto y coma y coma decimal porque es lo que Excel, LibreOffice y Google Sheets esperan con la
 * configuración regional española. Las fechas van como `AAAA-MM-DD` y los gastos en negativo, así que
 * sumar la columna de importe da el resultado.
 */
object MovementCsv {
    /** Marca de orden de bytes: sin ella, Excel lee mal los acentos de un archivo UTF-8. */
    const val BYTE_ORDER_MARK = "\uFEFF"
    private const val SEPARATOR = ";"
    private const val LINE_END = "\r\n"
    private val FORMULA_STARTS = setOf('=', '+', '-', '@', '\t', '\r')

    /** Primera línea del archivo, con los nombres de las columnas. */
    val header: String = line(listOf("Fecha", "Tipo", "Importe", "Moneda", "Categoría", "Nota", "Mensual"))

    /**
     * Escribe un movimiento.
     *
     * Entrada: movimiento validado. Salida: línea terminada en salto, con el importe exacto en la
     * escala de su moneda (sin coma flotante ni separador de miles).
     */
    fun row(movement: CsvMovement): String {
        val expense = movement.type == TransactionType.EXPENSE
        val signed = if (expense) Math.negateExact(movement.amountMinor) else movement.amountMinor
        val amount = BigDecimal.valueOf(signed, currencyScale(movement.currencyCode)).toPlainString().replace('.', ',')
        return line(listOf(
            movement.date.toString(), if (expense) "Gasto" else "Ingreso", amount, movement.currencyCode,
            text(movement.category), text(movement.description), if (movement.monthly) "Sí" else "No",
        ))
    }

    /** Une los campos con el separador y el salto de línea del estándar. */
    private fun line(fields: List<String>): String = fields.joinToString(SEPARATOR, postfix = LINE_END)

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
        return if (safe.any { it in ";\"\r\n" }) "\"" + safe.replace("\"", "\"\"") + "\"" else safe
    }
}

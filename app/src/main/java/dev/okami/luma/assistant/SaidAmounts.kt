package dev.okami.luma.assistant

/** Importe dicho por el usuario: [text] editable con coma decimal y [range] dentro del texto normalizado. */
data class SaidAmount(val text: String, val range: IntRange, val negative: Boolean = false)

/**
 * Lee los importes que el usuario ha escrito, sin el modelo.
 *
 * Es la referencia con la que se comprueba lo que propone el modelo: un importe que no está aquí no
 * lo ha dicho el usuario. Distingue importes de otros números («el día 3», «2 entradas», «15 de cada mes»).
 */
object SaidAmounts {
    private const val MONTHS = "enero|febrero|marzo|abril|mayo|junio|julio|agosto|septiembre|setiembre|octubre|noviembre|diciembre"
    private const val CURRENCY = """\s*(?:€|euros?\b|eur\b|pavos?\b)"""
    private val NUMBER = Regex("""(?<![\p{L}\d.,])(-?)(\d+(?:[.,]\d+)*)""")
    private val CURRENCY_AFTER = Regex("^$CURRENCY")
    private val NEXT_WORD = Regex("""^\s+(\p{L}+)""")

    /** Números que son fechas, plazos u horas y nunca importes. */
    private val NOT_AMOUNTS = listOf(
        Regex("""\bdias?\s+\d{1,2}\b"""),
        Regex("""\b\d{1,2}\s+de\s+(?:cada|$MONTHS)\b(?:\s+(?:de\s+|del\s+)?20\d{2}\b)?"""),
        Regex("""\b(?:$MONTHS|ano|en)\s+(?:de\s+|del\s+)?20\d{2}\b(?!$CURRENCY)"""),
        Regex("""\b(?:hace|ultim[oa]s)\s+\d{1,3}\s+(?:dias?|semanas?|mes(?:es)?|anos?)\b"""),
        Regex("""\bel\s+\d{1,2}\b(?![.,]\d)(?!$CURRENCY)"""),
        Regex("""\b(?:a las\s+)?\d{1,2}:\d{2}\b"""),
        Regex("""\d+(?:[.,]\d+)?\s*%"""),
    )

    /** Palabras que pueden seguir a un importe sin moneda; cualquier otra lo convierte en cantidad («2 entradas»). */
    private val AFTER_AMOUNT = setOf(
        "de", "del", "en", "por", "para", "y", "e", "o", "al", "a", "el", "la", "los", "las", "un", "una", "con", "mas", "menos",
        "cada", "hoy", "ayer", "anteayer", "anoche", "esta", "este", "todos", "no", "que", "se", "lo", "me", "mi", "mis", "mensual",
        "mensuales", "como", "fue", "fueron", "era", "eran", "sino", "entre", "desde", "hasta",
    )

    private val UNITS = mapOf(
        "un" to 1, "uno" to 1, "una" to 1, "dos" to 2, "tres" to 3, "cuatro" to 4, "cinco" to 5, "seis" to 6, "siete" to 7, "ocho" to 8,
        "nueve" to 9, "diez" to 10, "once" to 11, "doce" to 12, "trece" to 13, "catorce" to 14, "quince" to 15, "dieciseis" to 16,
        "diecisiete" to 17, "dieciocho" to 18, "diecinueve" to 19, "veinte" to 20, "veintiun" to 21, "veintiuno" to 21, "veintidos" to 22,
        "veintitres" to 23, "veinticuatro" to 24, "veinticinco" to 25, "veintiseis" to 26, "veintisiete" to 27, "veintiocho" to 28,
        "veintinueve" to 29, "treinta" to 30, "cuarenta" to 40, "cincuenta" to 50, "sesenta" to 60, "setenta" to 70, "ochenta" to 80,
        "noventa" to 90, "cien" to 100, "ciento" to 100, "doscientos" to 200, "trescientos" to 300, "cuatrocientos" to 400,
        "quinientos" to 500, "seiscientos" to 600, "setecientos" to 700, "ochocientos" to 800, "novecientos" to 900,
    )
    private val NUMBER_WORD = (UNITS.keys + "mil").sortedByDescending { it.length }.joinToString("|", "(?:", ")")

    /** Cantidades con letras; solo cuentan si llevan la moneda detrás («veinte euros»). */
    private val WORDS_AMOUNT = Regex("""\b($NUMBER_WORD(?:\s+(?:y\s+)?$NUMBER_WORD)*)\s+(?:euros?|pavos?)\b""")

    /**
     * Importes del mensaje en el orden en que aparecen.
     *
     * Entrada: texto ya normalizado con [normalize]. Salida: importes sin fechas, plazos ni cantidades.
     * Pasos: 1) números con cifras que no son fechas ni cantidades; 2) si solo hay cantidades sueltas,
     * se toman como importes («gasté 20 ayer mismo»); 3) cantidades escritas con letras.
     */
    fun find(clean: String): List<SaidAmount> {
        // 1. Una cantidad es un entero sin moneda seguido de lo que se cuenta.
        val (quantities, amounts) = numbers(clean).partition { isQuantity(clean, it) }
        // 2-3. Sin ningún importe claro, un número suelto es lo único que puede serlo.
        val spelled = WORDS_AMOUNT.findAll(clean).mapNotNull { match -> spelledValue(match.groupValues[1])?.let { SaidAmount(it.toString(), match.range) } }
        return (amounts + spelled).ifEmpty { quantities }.sortedBy { it.range.first }
    }

    /** Indica si el mensaje cuenta cosas («2 entradas a 9»): el importe puede ser un producto que hizo el modelo. */
    fun hasQuantities(clean: String): Boolean = numbers(clean).any { isQuantity(clean, it) }

    /** Todos los números que no son fechas, plazos u horas. */
    private fun numbers(clean: String): List<SaidAmount> {
        val excluded = NOT_AMOUNTS.flatMap { pattern -> pattern.findAll(clean).map { it.range } }
        return NUMBER.findAll(clean).filter { match -> excluded.none { match.groups[2]!!.range.first in it } }
            .mapNotNull { match ->
                ToolCallParser.normalizeAmount(match.groupValues[2])?.let { SaidAmount(it, match.range, match.groupValues[1] == "-") }
            }.toList()
    }

    /** Entero sin decimales ni moneda, seguido de una palabra que nombra lo que se cuenta. */
    private fun isQuantity(clean: String, amount: SaidAmount): Boolean {
        val rest = clean.substring(amount.range.last + 1)
        if (',' in amount.text || CURRENCY_AFTER.containsMatchIn(rest)) return false
        val next = NEXT_WORD.find(rest)?.groupValues?.get(1) ?: return false
        return next !in AFTER_AMOUNT
    }

    /**
     * Valor de una cantidad escrita con letras.
     *
     * Entrada: p. ej. «mil doscientos treinta y cinco». Salida: 1235, o `null` si no es un número positivo.
     */
    private fun spelledValue(words: String): Int? {
        var total = 0
        var group = 0
        words.split(Regex("\\s+")).filter { it != "y" }.forEach { word ->
            if (word == "mil") {
                total += group.coerceAtLeast(1) * 1000
                group = 0
            } else group += UNITS[word] ?: return null
        }
        return (total + group).takeIf { it > 0 }
    }
}

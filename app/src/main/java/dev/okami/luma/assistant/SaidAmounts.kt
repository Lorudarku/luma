package dev.okami.luma.assistant

import java.math.BigDecimal
import java.math.RoundingMode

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
    private val CURRENCY_END = Regex("(?:$CURRENCY| centimos?)$")
    private val NEXT_WORD = Regex("""^\s+(\p{L}+)""")

    /** Números que son fechas, plazos u horas y nunca importes. */
    private val NOT_AMOUNTS = listOf(
        Regex("""\bdias?\s+\d{1,2}\b"""),
        Regex("""\b\d{1,2}\s+de\s+(?:cada|$MONTHS)\b(?:\s+(?:de\s+|del\s+)?20\d{2}\b)?"""),
        Regex("""\b(?:$MONTHS|ano|en)\s+(?:de\s+|del\s+)?20\d{2}\b(?!$CURRENCY)"""),
        Regex("""\b(?:hace|ultim[oa]s)\s+\d{1,3}\s+(?:dias?|semanas?|mes(?:es)?|anos?)\b"""),
        Regex("""\bel\s+\d{1,2}\b(?![.,]\d)(?!$CURRENCY)"""),
        Regex("""\b(?:a las\s+)?\d{1,2}:\d{2}\b"""),
        Regex("""\d+(?:[.,]\d+)?\s*%|(?:\d+|\p{L}+) por ciento\b"""),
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

    // Números con letras, de menor a mayor: «cuarenta y dos», «ciento cincuenta», «mil doscientos».
    private val WORDS_TO_99 = UNITS.filterValues { it < 100 }
    private val TENS = UNITS.filterValues { it in 20..90 && it % 10 == 0 }.keys.joinToString("|", "(?:", ")")
    private val UP_TO_9 = UNITS.filterValues { it < 10 }.keys.sortedByDescending { it.length }.joinToString("|", "(?:", ")")
    private val UP_TO_99 = "(?:$TENS y $UP_TO_9|${WORDS_TO_99.keys.sortedByDescending { it.length }.joinToString("|")})"
    private val HUNDREDS = UNITS.filterValues { it >= 100 }.keys.sortedByDescending { it.length }.joinToString("|", "(?:", ")")
    private val UP_TO_999 = "(?:$HUNDREDS(?: $UP_TO_99)?|$UP_TO_99)"
    private val WHOLE = "(?:(?:$UP_TO_999 )?mil(?: $UP_TO_999)?|$UP_TO_999)"

    /**
     * Precios dichos en voz alta, con cifras o letras: «veinte euros», «23 euros con 50», «doce con
     * cincuenta», «uno ochenta», «3 euros y 20 céntimos». Grupos: 1 y 2, euros; 3, moneda; 4 a 6, céntimos.
     */
    private val SPOKEN = Regex(
        """(?<![\p{L}\d.,:-])(?:(\d+(?:\.\d{3})*)|($WHOLE))\b(?![.,:]\d)($CURRENCY)?""" +
            """(?: con (\d{2}|$UP_TO_99)\b(?![.,]\d)(?: centimos?\b|$CURRENCY)?| y (\d{1,2}|$UP_TO_99) centimos?\b| ($UP_TO_99)\b(?:$CURRENCY)?)?""",
    )

    /** «50 céntimos» sin euros delante. */
    private val ONLY_CENTS = Regex("""\b(\d{1,2}|$UP_TO_99) centimos?\b""")

    /** «Las cuatro treinta» es una hora. */
    private val CLOCK_BEFORE = Regex("""\blas $""")
    private val DATE_AFTER = Regex("""^ de (?:$MONTHS)\b""")

    /** Con letras y sin moneda, un número menor suele contar cosas o personas («fuimos los dos al cine»). */
    private const val MIN_BARE_WORDS = 10

    private val ANY_AMOUNT = "(?:\\d+(?:[.,]\\d+)?|$WHOLE)\\b(?![.,]\\d)(?:$CURRENCY)?"

    /** «Unos 20 o 30 euros», «entre 10 y 15», «40 y pico»: no se sabe cuánto fue. */
    private val EITHER = Regex("""(?<![\d.,])$ANY_AMOUNT o $ANY_AMOUNT|\bentre $ANY_AMOUNT y $ANY_AMOUNT|(?<![\d.,])$ANY_AMOUNT y (?:pico|algo)\b""")

    /** «Con un 25 % de descuento», detrás de un precio «de 40 euros» o que «costaba 40». */
    private val DISCOUNT = Regex("""\b(\d{1,2}|$UP_TO_99)\s*(?:%|por ciento) (?:de )?(?:descuento|dto|rebaja|menos)\b""")
    private val LIST_PRICE_BEFORE = Regex("""\b(?:de|costaba|costaban|valia|valian) $""")

    /** «Tres entradas a 9 euros»: cuántas y a cuánto cada una. */
    private val EACH = Regex("""(?<!\bdia )(?<!\bel )\b(\d{1,2}|${WORDS_TO_99.keys.joinToString("|")}) \p{L}{2,}s(?: \p{L}+){0,3}? a $""")

    /**
     * Importes del mensaje en el orden en que aparecen.
     *
     * Entrada: texto ya normalizado con [normalize]. Salida: importes sin fechas, plazos ni cantidades.
     * Pasos: 1) precios dichos en voz alta, que juntan euros y céntimos; 2) el resto de números con cifras
     * que no son fechas ni cantidades; 3) si solo hay cantidades sueltas, se toman como importes («gasté 20
     * ayer mismo»); 4) una duda entre dos importes no es ninguno: hay que preguntar.
     */
    fun find(clean: String): List<SaidAmount> {
        // 1. «23 euros con 50» no son 23 y 50.
        val spoken = spokenPrices(clean)
        // 2. Una cantidad es un entero sin moneda seguido de lo que se cuenta.
        val (quantities, amounts) = numbers(clean).filter { number -> spoken.none { overlaps(it.range, number.range) } }.partition { isQuantity(clean, it) }
        // 3. Sin ningún importe claro, un número suelto es lo único que puede serlo.
        val found = (amounts + spoken).ifEmpty { quantities }
        // 4. De «20 o 30» no se elige ninguno.
        val unsure = EITHER.findAll(clean).map { it.range }.toList()
        return found.filter { amount -> unsure.none { overlaps(it, amount.range) } }.sortedBy { it.range.first }
    }

    /**
     * Precio rebajado de algo «de 40 euros con un 25 % de descuento» → 30.
     *
     * Entradas: texto normalizado e importe ya leído. Salida: lo pagado, redondeado al céntimo, o `null` si no
     * hay descuento o el importe no es el precio de antes: en «pagué 30 con un 25 % de descuento» ya son 30.
     */
    fun discounted(clean: String, amount: SaidAmount): String? {
        if (!LIST_PRICE_BEFORE.containsMatchIn(clean.substring(0, amount.range.first))) return null
        val percent = DISCOUNT.find(clean, amount.range.last + 1)?.groupValues?.get(1)?.let { it.toIntOrNull() ?: spelledValue(it) } ?: return null
        val price = UserMessage.decimal(amount.text)?.takeIf { percent in 1..99 } ?: return null
        return price.multiply(BigDecimal(100 - percent)).divide(BigDecimal(100), 2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString().replace('.', ',')
    }

    /**
     * Total de un importe por unidad («tres entradas a 9 euros» → 27).
     *
     * Entradas: texto normalizado e importe ya leído. Salida: el mismo importe multiplicado, o tal cual si
     * no se dice cuántas unidades son.
     */
    fun total(clean: String, amount: SaidAmount): String {
        val count = EACH.find(clean.substring(0, amount.range.first))?.groupValues?.get(1)?.let { it.toIntOrNull() ?: UNITS[it] } ?: return amount.text
        val each = UserMessage.decimal(amount.text) ?: return amount.text
        return (each * BigDecimal(count)).toPlainString().replace('.', ',')
    }

    /** Indica si dos trozos del mensaje se pisan. */
    private fun overlaps(a: IntRange, b: IntRange) = a.first <= b.last && b.first <= a.last

    /**
     * Precios dichos en voz alta, con céntimos o con letras.
     *
     * Entrada: texto normalizado. Salida: importes exactos. Pasos: 1) «50 céntimos»; 2) euros con céntimos;
     * 3) solo letras: valen con moneda o, si no la llevan, a partir de [MIN_BARE_WORDS] y sin contar cosas.
     * Un número con cifras y sin céntimos lo leen las reglas normales.
     */
    private fun spokenPrices(clean: String): List<SaidAmount> {
        val dates = NOT_AMOUNTS.flatMap { pattern -> pattern.findAll(clean).map { it.range } }
        val prices = SPOKEN.findAll(clean).mapNotNull { match ->
            val euros = match.groups[1]?.value?.replace(".", "")?.toIntOrNull() ?: match.groups[2]?.value?.let(::spelledValue) ?: return@mapNotNull null
            val before = clean.substring(0, match.range.first)
            if (CLOCK_BEFORE.containsMatchIn(before) || dates.any { overlaps(it, match.range) }) return@mapNotNull null
            val centsGroup = (4..6).firstNotNullOfOrNull { match.groups[it] }
            // 2. «Con cinco» puede ser 5 o 50 céntimos, y «con 20 amigos» no es dinero.
            val cents = centsGroup?.value?.let { it.toIntOrNull() ?: spelledValue(it) }
                ?.takeIf { it in 10..99 || match.groups[5] != null }
                ?.takeIf { match.groups[6] == null || (euros < 100 && match.groups[2] != null) }
                ?.takeIf { CURRENCY_END.containsMatchIn(match.value) || !countsThings(clean, match.range.last + 1) }
            val end = when {
                cents != null || centsGroup == null -> match.range.last
                else -> (match.groups[3] ?: match.groups[2] ?: match.groups[1])!!.range.last
            }
            val range = match.range.first..end
            when {
                cents != null -> SaidAmount("$euros,${cents.toString().padStart(2, '0')}", range)
                match.groups[2] == null || euros == 0 -> null
                // 3. «Veinte en pan» sí; «dos cafés», «once de marzo» o «fuimos los dos», no.
                match.groups[3] != null || (euros >= MIN_BARE_WORDS && !countsThings(clean, end + 1) && !DATE_AFTER.containsMatchIn(clean.substring(end + 1))) ->
                    SaidAmount(euros.toString(), range)
                else -> null
            }
        }.toList()
        // 1. Los céntimos sueltos que no completan otro precio.
        val cents = ONLY_CENTS.findAll(clean).filter { match -> prices.none { overlaps(it.range, match.range) } }.mapNotNull { match ->
            (match.groupValues[1].toIntOrNull() ?: spelledValue(match.groupValues[1]))?.takeIf { it in 1..99 }?.let { SaidAmount("0," + it.toString().padStart(2, '0'), match.range) }
        }
        return prices + cents
    }

    /** Indica si detrás de un número va una palabra que nombra lo que se cuenta. */
    private fun countsThings(clean: String, from: Int): Boolean = NEXT_WORD.find(clean.substring(from))?.groupValues?.get(1)?.let { it !in AFTER_AMOUNT } ?: false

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
        return countsThings(clean, amount.range.last + 1)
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

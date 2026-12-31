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
 * Entrada: cómo se escriben y se dicen en el idioma del usuario; se obtiene de [AssistantLanguage.amounts].
 */
class SaidAmounts internal constructor(private val words: AmountWords) {
    /**
     * Importes del mensaje en el orden en que aparecen.
     *
     * Entrada: texto ya normalizado con [AssistantLanguage.clean]. Salida: importes sin fechas, plazos ni cantidades.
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
        val unsure = words.either.findAll(clean).map { it.range }.toList()
        return found.filter { amount -> unsure.none { overlaps(it, amount.range) } }.sortedBy { it.range.first }
    }

    /**
     * Precio rebajado de algo «de 40 euros con un 25 % de descuento» → 30.
     *
     * Entradas: texto normalizado e importe ya leído. Salida: lo pagado, redondeado al céntimo, o `null` si no
     * hay descuento o el importe no es el precio de antes: en «pagué 30 con un 25 % de descuento» ya son 30.
     */
    fun discounted(clean: String, amount: SaidAmount): String? {
        if (!words.listPriceBefore.containsMatchIn(clean.substring(0, amount.range.first))) return null
        val percent = words.discount.find(clean, amount.range.last + 1)?.groupValues?.get(1)?.let { it.toIntOrNull() ?: words.valueOf(it) } ?: return null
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
        val after = clean.substring(amount.range.last + 1)
        val count = words.each.firstNotNullOfOrNull { (before, rest) -> before.find(clean.substring(0, amount.range.first)).takeIf { rest.containsMatchIn(after) } }
            ?.groupValues?.get(1)?.let { it.toIntOrNull() ?: words.valueOf(it) } ?: return amount.text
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
        val dates = words.notAmounts.flatMap { pattern -> pattern.findAll(clean).map { it.range } }
        val prices = words.spoken.findAll(clean).mapNotNull { match ->
            val euros = match.groups[1]?.value?.filter(Char::isDigit)?.toIntOrNull() ?: match.groups[2]?.value?.let(words::valueOf) ?: return@mapNotNull null
            val before = clean.substring(0, match.range.first)
            if (words.clockBefore.containsMatchIn(before) || dates.any { overlaps(it, match.range) }) return@mapNotNull null
            val centsGroup = (4..6).firstNotNullOfOrNull { match.groups[it] }
            // 2. «Con cinco» puede ser 5 o 50 céntimos, y «con 20 amigos» no es dinero.
            val cents = centsGroup?.value?.let { it.toIntOrNull() ?: words.valueOf(it) }
                ?.takeIf { it in 10..99 || match.groups[5] != null }
                ?.takeIf { match.groups[6] == null || (euros < 100 && match.groups[2] != null) }
                ?.takeIf { words.currencyEnd.containsMatchIn(match.value) || !countsThings(clean, match.range.last + 1) }
            val end = when {
                cents != null || centsGroup == null -> match.range.last
                else -> (match.groups[3] ?: match.groups[2] ?: match.groups[1])!!.range.last
            }
            val range = match.range.first..end
            when {
                cents != null -> SaidAmount("$euros,${cents.toString().padStart(2, '0')}", range)
                match.groups[2] == null || euros == 0 -> null
                // 3. «Veinte en pan» sí; «dos cafés», «once de marzo» o «fuimos los dos», no.
                match.groups[3] != null || (euros >= MIN_BARE_WORDS && !countsThings(clean, end + 1) && !words.dateAfter.containsMatchIn(clean.substring(end + 1))) ->
                    SaidAmount(euros.toString(), range)
                else -> null
            }
        }.toList()
        // 1. Los céntimos sueltos que no completan otro precio.
        val cents = words.onlyCents.findAll(clean).filter { match -> prices.none { overlaps(it.range, match.range) } }.mapNotNull { match ->
            (match.groupValues[1].toIntOrNull() ?: words.valueOf(match.groupValues[1]))?.takeIf { it in 1..99 }?.let { SaidAmount("0," + it.toString().padStart(2, '0'), match.range) }
        }
        return prices + cents
    }

    /** Indica si detrás de un número va una palabra que nombra lo que se cuenta. */
    private fun countsThings(clean: String, from: Int): Boolean = NEXT_WORD.find(clean.substring(from))?.groupValues?.get(1)?.let { it !in words.afterAmount } ?: false

    /** Indica si el mensaje cuenta cosas («2 entradas a 9»): el importe puede ser un producto que hizo el modelo. */
    fun hasQuantities(clean: String): Boolean = numbers(clean).any { isQuantity(clean, it) }

    /** Todos los números que no son fechas, plazos u horas. */
    private fun numbers(clean: String): List<SaidAmount> {
        val excluded = words.notAmounts.flatMap { pattern -> pattern.findAll(clean).map { it.range } }
        return NUMBER.findAll(clean).filter { match -> excluded.none { match.groups[2]!!.range.first in it } }
            .mapNotNull { match ->
                ToolCallParser.normalizeAmount(match.groupValues[2])?.let { SaidAmount(it, match.range, match.groupValues[1] == "-") }
            }.toList()
    }

    /** Entero sin decimales ni moneda, seguido de una palabra que nombra lo que se cuenta. */
    private fun isQuantity(clean: String, amount: SaidAmount): Boolean {
        val rest = clean.substring(amount.range.last + 1)
        if (',' in amount.text || words.currencyAfter.containsMatchIn(rest)) return false
        return countsThings(clean, amount.range.last + 1)
    }

    private companion object {
        val NUMBER = Regex("""(?<![\p{L}\d.,])(-?)(\d+(?:[.,]\d+)*)""")
        val NEXT_WORD = Regex("""^\s+(\p{L}+)""")

        /** Con letras y sin moneda, un número menor suele contar cosas o personas («fuimos los dos al cine»). */
        const val MIN_BARE_WORDS = 10
    }
}

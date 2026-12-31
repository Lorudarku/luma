package dev.okami.luma.assistant

import dev.okami.luma.domain.model.Category
import dev.okami.luma.domain.model.TransactionType
import java.math.BigDecimal
import java.time.LocalDate

/** Palabra de un texto ya normalizado. */
internal val MESSAGE_WORD = Regex("""[\p{L}\p{N}]+""")

/**
 * Lo que se puede leer de un mensaje sin el modelo: importes, fechas, quién paga y qué nombra.
 *
 * Entradas: texto del usuario, hoy, categorías locales e idioma en el que escribe. No guarda ni registra nada.
 */
class UserMessage(val raw: String, val today: LocalDate, val categories: List<Category>, private val language: AssistantLanguage) {
    private val vocabulary = language.words.messages

    /** Texto en minúsculas y sin acentos; las posiciones de importes y fechas se refieren a él. */
    val clean = language.clean(raw)

    /** Texto con sus letras originales para las notas; solo si coincide posición a posición con [clean]. */
    private val display = raw.trim().takeIf { it.length == clean.length } ?: clean
    val amounts = language.amounts.find(clean)
    val dates = language.dates.mentions(clean, today)

    /** Si habla de un periodo de varios días («la semana pasada») además de los días de [dates]. */
    val widerPeriod = language.dates.mentionsWiderPeriod(clean, dates)
    private val words = MESSAGE_WORD.findAll(clean).map { it.value }.toSet()

    /** Indica si cuenta que alguien paga o cobra. */
    fun hasFlow() = has(vocabulary.flow)

    /** Indica si el mensaje encaja con un patrón. */
    fun has(pattern: Regex) = pattern.containsMatchIn(clean)

    /** Indica si el mensaje tiene todas las palabras con contenido de [text], en singular o plural. */
    fun says(text: String): Boolean {
        val wanted = MESSAGE_WORD.findAll(language.clean(text)).map { it.value }.filter { !isEmptyWord(it) }.toList()
        return wanted.isNotEmpty() && wanted.all { word -> words.any { language.words.singular(it) == language.words.singular(word) } }
    }

    /** Indica si el usuario dijo un importe. */
    fun saysAmount(text: String?) = text != null && amounts.any { sameAmount(it.text, text) }

    /**
     * Último verbo de gasto o de ingreso de un trozo del mensaje; `null` si no hay ninguno.
     *
     * La expresión ve lo que sigue al trozo: en «got 20 back», «back» va detrás del importe.
     */
    fun flowIn(range: IntRange = clean.indices): TransactionType? =
        vocabulary.flow.findAll(clean, range.first).takeWhile { it.range.last <= range.last }.lastOrNull()?.let { if (it.groups[2] != null) TransactionType.INCOME else TransactionType.EXPENSE }

    /** Categoría que sugieren las palabras de un trozo del mensaje. */
    fun hintIn(range: IntRange = clean.indices): String? =
        language.hints.find(MESSAGE_WORD.findAll(clean.substring(range)).map { it.value }.toList(), categories)

    /** Texto original de un trozo del mensaje. */
    fun original(range: IntRange): String = display.substring(range).trim()

    /**
     * Nombra lo que describe un trozo del mensaje («Billete de tren»), con las letras originales.
     *
     * Entradas: trozo y palabras que no cuentan. Salida: texto o `null` si no nombra nada.
     * Pasos: 1) corta el trozo por signos, fechas, importes y conjunciones; 2) en cada parte quita de los
     * extremos las palabras sin contenido; 3) elige la que más palabras con contenido tiene.
     */
    fun nameIn(range: IntRange = clean.indices, ignored: Set<String> = emptySet()): String? {
        val masked = dates.map { it.range } + amounts.map { it.range }
        val parts = mutableListOf(mutableListOf<MatchResult>())
        var previousEnd = -1
        // 1. Las palabras del periodo tampoco nombran nada.
        MESSAGE_WORD.findAll(clean).filter { it.range.first in range }.forEach { token ->
            val word = token.value
            val hidden = masked.any { token.range.first in it } || word in vocabulary.conjunctions || word in ignored || word.all(Char::isDigit) || isPeriodWord(word)
            val broken = previousEnd >= 0 && clean.substring(previousEnd, token.range.first).any { it != ' ' && it !in vocabulary.nameJoiners }
            if (hidden || broken) parts += mutableListOf<MatchResult>()
            if (!hidden) parts.last() += token
            previousEnd = token.range.last + 1
        }
        // 2-3. «lo de la camiseta» → «camiseta».
        return parts.map { part -> part.dropWhile { isEmptyWord(it.value) }.dropLastWhile { isEmptyWord(it.value) } }
            .maxByOrNull { part -> part.count { !isEmptyWord(it.value) } }?.takeIf { it.isNotEmpty() }
            ?.let { part -> original(part.first().range.first..part.last().range.last) }
    }

    /**
     * Palabras de búsqueda: las del modelo si el usuario las dijo; si no, lo que nombra el mensaje.
     *
     * Entradas: texto del modelo y palabras que no describen el movimiento. Salida: texto o `null`.
     */
    fun searchText(model: String?, ignored: Set<String> = emptySet()): String? {
        val fromModel = model?.takeIf(::says)?.let { text ->
            MESSAGE_WORD.findAll(text).map { it.value }.filter { word ->
                val plain = normalize(word)
                !isEmptyWord(plain) && plain !in ignored && !plain.all(Char::isDigit) && !isPeriodWord(plain) &&
                    dates.none { mention -> MESSAGE_WORD.findAll(clean.substring(mention.range)).any { it.value == plain } }
            }.joinToString(" ")
        }?.ifEmpty { null }
        return fromModel ?: nameIn(ignored = ignored)
    }

    /** Palabra que en este mensaje solo describe un periodo. */
    private fun isPeriodWord(word: String) = widerPeriod && language.periods.isPeriodWord(word)

    /** Indica si una palabra normalizada forma parte de la petición y no nombra nada. */
    private fun isEmptyWord(word: String) = word in vocabulary.emptyWords || vocabulary.order.matches(word)

    companion object {
        /** Compara dos importes por su valor exacto; un texto que no es un importe no es igual a nada. */
        fun sameAmount(a: String?, b: String?): Boolean {
            val left = decimal(a) ?: return false
            return decimal(b)?.compareTo(left) == 0
        }

        /** Valor exacto de un importe con coma decimal, o `null`. */
        fun decimal(text: String?): BigDecimal? = text?.replace(',', '.')?.toBigDecimalOrNull()
    }
}

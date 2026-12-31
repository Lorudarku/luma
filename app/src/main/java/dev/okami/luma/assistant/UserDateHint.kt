package dev.okami.luma.assistant

import java.time.DateTimeException
import java.time.LocalDate

/** Fecha dicha en el mensaje y dónde está, dentro del texto normalizado. */
data class DateMention(val date: LocalDate, val range: IntRange)

/**
 * Fechas que el usuario dijo con palabras sencillas, leídas sin el modelo.
 *
 * El modelo pequeño a veces escribe fechas rotas («20266-14»). Cuando eso pasa, Luma no adivina:
 * solo usa lo que el usuario dijo de forma inequívoca («hoy», «ayer», «anteayer», «el día 14»).
 * Entrada: cómo se dicen en el idioma del usuario; se obtiene de [AssistantLanguage.dates].
 */
class UserDateHint internal constructor(private val words: DateWords) {
    /** Día suelto por el que se pregunta, a partir del texto ya normalizado; `null` si no hay ninguno. */
    fun singleDay(clean: String, today: LocalDate): LocalDate? = words.singleDay(clean, today)

    /** Día del mes escrito en cifras o con letras, o `null`. */
    fun dayNumber(text: String): Int? = words.dayNumber(text)

    /**
     * Todos los días concretos que dice el mensaje, en orden.
     *
     * Entradas: texto ya normalizado y hoy. Salida: fechas pasadas o de hoy con su posición; cada trozo
     * de texto cuenta una sola vez, con la expresión más específica.
     */
    fun mentions(clean: String, today: LocalDate): List<DateMention> {
        val found = mutableListOf<DateMention>()
        words.expressions.forEach { (pattern, resolve) ->
            pattern.findAll(clean).forEach { match ->
                val free = found.none { match.range.first <= it.range.last && it.range.first <= match.range.last }
                if (free) resolve(match, today)?.let { found += DateMention(it, match.range) }
            }
        }
        return found.sortedBy { it.range.first }
    }

    /** Indica si el mensaje habla de un periodo más ancho que los días de [mentions]. */
    fun mentionsWiderPeriod(clean: String, mentions: List<DateMention>): Boolean =
        words.widerPeriod.findAll(clean).any { match -> mentions.none { match.range.first in it.range } }
}

/** Ese día de este mes, o del anterior si aún no ha llegado; `null` si no existe. */
internal fun dayBefore(day: Int, today: LocalDate): LocalDate? =
    safeDate { today.withDayOfMonth(day) }?.takeIf { it <= today } ?: safeDate { today.minusMonths(1).withDayOfMonth(day) }

/** Ese día del mes indicado, el más reciente que ya haya pasado; `null` si no existe. */
internal fun pastDay(day: Int, today: LocalDate, month: (LocalDate) -> LocalDate): LocalDate? {
    val first = month(today.withDayOfMonth(1))
    return safeDate { first.withDayOfMonth(day) }?.takeIf { it <= today } ?: safeDate { first.minusYears(1).withDayOfMonth(day) }
}

/** Calcula una fecha y devuelve `null` si ese día no existe en el calendario. */
private fun safeDate(build: () -> LocalDate): LocalDate? = try {
    build()
} catch (_: DateTimeException) {
    null
}

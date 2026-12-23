package dev.okami.luma.assistant

import dev.okami.luma.domain.validation.TransactionDateCodec
import java.time.DateTimeException
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

/** Fecha dicha en el mensaje y dónde está, dentro del texto normalizado. */
data class DateMention(val date: LocalDate, val range: IntRange)

/**
 * Fecha que el usuario dijo con palabras sencillas, leída sin el modelo.
 *
 * El modelo pequeño a veces escribe fechas rotas («20266-14»). Cuando eso pasa, Luma no adivina:
 * solo usa lo que el usuario dijo de forma inequívoca («hoy», «ayer», «anteayer», «el día 14»).
 */
object UserDateHint {
    /** «Ayer» y sus erratas al teclear deprisa. */
    private val YESTERDAY = Regex("ayer|ayr|aier|hayer|ayet")
    private val dayOfMonth = Regex("""\bdia\s+(\d{1,2})\b""")

    /**
     * Busca una fecha dicha en el mensaje.
     *
     * Entradas: texto del usuario y hoy. Salida: fecha en formato visible `dd/MM/aaaa` o `null`.
     * Pasos: 1) «anteayer» antes que «ayer», que lo contiene; 2) «el día N» es ese día de este mes,
     * o del anterior si aún no ha llegado; 3) «hoy».
     */
    fun find(text: String, today: LocalDate): String? = findDate(text, today)?.let(TransactionDateCodec::format)

    /** Igual que [find], pero devuelve la fecha sin formatear. */
    fun findDate(text: String, today: LocalDate): LocalDate? {
        val clean = normalize(text)
        val words = clean.split(Regex("[^\\p{L}\\p{N}]+")).toSet()
        return when {
            // 1. Palabras sueltas, no partes de otras.
            "anteayer" in words -> today.minusDays(2)
            words.any(YESTERDAY::matches) -> today.minusDays(1)
            // 2. Un día que no existe en el mes («día 31» en noviembre) no se ajusta: se descarta.
            dayOfMonth.containsMatchIn(clean) -> dayOfMonth.find(clean)?.groupValues?.get(1)?.toIntOrNull()?.let { day ->
                val thisMonth = runCatching { today.withDayOfMonth(day) }.getOrNull()
                if (thisMonth != null && !thisMonth.isAfter(today)) thisMonth
                else try {
                    today.minusMonths(1).withDayOfMonth(day)
                } catch (_: DateTimeException) {
                    null
                }
            }
            // 3. «hoy» al final: «ayer» o un día concreto mandan sobre él.
            "hoy" in words -> today
            else -> null
        }
    }

    private const val MONTH_NAMES = "enero|febrero|marzo|abril|mayo|junio|julio|agosto|septiembre|octubre|noviembre|diciembre"
    private val SMALL_NUMBERS = listOf("un", "dos", "tres", "cuatro", "cinco", "seis", "siete", "ocho", "nueve", "diez")
    private val NUMBER = "(\\d{1,2}|una|${SMALL_NUMBERS.joinToString("|")})"
    private val WEEKDAYS = listOf("lunes", "martes", "miercoles", "jueves", "viernes", "sabado", "domingo")

    /** Expresiones de un día concreto, de la más específica a la más general, y cómo se calculan. */
    private val EXPRESSIONS: List<Pair<Regex, (MatchResult, LocalDate) -> LocalDate?>> = listOf(
        Regex("\\b(?:anteayer|antes de ayer)\\b") to { _, today -> today.minusDays(2) },
        Regex("\\b(?:$YESTERDAY|anoche)\\b") to { _, today -> today.minusDays(1) },
        Regex("\\b(?:hoy|esta (?:manana|tarde|noche))\\b") to { _, today -> today },
        Regex("\\bhace $NUMBER dias?\\b") to { match, today -> number(match.groupValues[1])?.let { today.minusDays(it) } },
        Regex("\\bhace $NUMBER semanas?\\b") to { match, today -> number(match.groupValues[1])?.let { today.minusWeeks(it) } },
        Regex("\\bhace $NUMBER mes(?:es)?\\b") to { match, today -> number(match.groupValues[1])?.let { today.minusMonths(it) } },
        Regex("\\bhace $NUMBER anos?\\b") to { match, today -> number(match.groupValues[1])?.let { today.minusYears(it) } },
        Regex("\\b(\\d{1,2}) de ($MONTH_NAMES)\\b") to { match, today ->
            pastDay(match.groupValues[1].toInt(), today) { it.withMonth(MONTH_NAMES.split('|').indexOf(match.groupValues[2]) + 1) }
        },
        Regex("\\bdia (\\d{1,2})\\b(?! de cada)") to { match, today -> dayBefore(match.groupValues[1].toInt(), today) },
        Regex("\\bel (\\d{1,2})\\b(?![.,]\\d)(?!\\s*(?:€|eur|pavo|de cada))") to { match, today -> dayBefore(match.groupValues[1].toInt(), today) },
        Regex("\\b(${WEEKDAYS.joinToString("|")})\\b(?: pasado)?(?! que viene| proximo)") to { match, today ->
            today.with(TemporalAdjusters.previous(DayOfWeek.of(WEEKDAYS.indexOf(match.groupValues[1]) + 1)))
        },
    )

    /** Palabras de un periodo que no es un solo día («la semana pasada», «en noviembre»). */
    private val WIDER_PERIOD = Regex("\\b(?:semanas?|mes(?:es)?|finde|fin de semana|puente|anos?|pasad[oa]s?|$MONTH_NAMES)\\b")

    /**
     * Todos los días concretos que dice el mensaje, en orden.
     *
     * Entradas: texto ya normalizado y hoy. Salida: fechas pasadas o de hoy con su posición; cada trozo
     * de texto cuenta una sola vez, con la expresión más específica.
     */
    fun mentions(clean: String, today: LocalDate): List<DateMention> {
        val found = mutableListOf<DateMention>()
        EXPRESSIONS.forEach { (pattern, resolve) ->
            pattern.findAll(clean).forEach { match ->
                val free = found.none { match.range.first <= it.range.last && it.range.first <= match.range.last }
                if (free) resolve(match, today)?.let { found += DateMention(it, match.range) }
            }
        }
        return found.sortedBy { it.range.first }
    }

    /** Indica si el mensaje habla de un periodo más ancho que los días de [mentions]. */
    fun mentionsWiderPeriod(clean: String, mentions: List<DateMention>): Boolean =
        WIDER_PERIOD.findAll(clean).any { match -> mentions.none { match.range.first in it.range } }

    /** Número pequeño en cifras o letras. */
    private fun number(text: String): Long? =
        text.toLongOrNull() ?: if (text == "una") 1L else SMALL_NUMBERS.indexOf(text).takeIf { it >= 0 }?.plus(1L)

    /** Ese día de este mes, o del anterior si aún no ha llegado; `null` si no existe. */
    private fun dayBefore(day: Int, today: LocalDate): LocalDate? =
        safeDate { today.withDayOfMonth(day) }?.takeIf { it <= today } ?: safeDate { today.minusMonths(1).withDayOfMonth(day) }

    /** Ese día del mes indicado, el más reciente que ya haya pasado; `null` si no existe. */
    private fun pastDay(day: Int, today: LocalDate, month: (LocalDate) -> LocalDate): LocalDate? {
        val first = month(today.withDayOfMonth(1))
        return safeDate { first.withDayOfMonth(day) }?.takeIf { it <= today } ?: safeDate { first.minusYears(1).withDayOfMonth(day) }
    }

    /** Calcula una fecha y devuelve `null` si ese día no existe en el calendario. */
    private fun safeDate(build: () -> LocalDate): LocalDate? = try {
        build()
    } catch (_: DateTimeException) {
        null
    }
}

package dev.okami.luma.assistant

import dev.okami.luma.domain.model.StatisticsPeriod
import dev.okami.luma.domain.model.periodRange
import java.time.DateTimeException
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.TemporalAdjusters

/**
 * Intervalo por el que pregunta el usuario, con ambos días incluidos.
 *
 * [start] nulo significa «desde el principio». [scale] es la escala natural (semana, mes o año) si el
 * intervalo coincide con una, para nombrarlo como en el resto de la app.
 */
data class QuestionPeriod(val start: LocalDate?, val end: LocalDate, val scale: StatisticsPeriod? = null)

/**
 * Lee el periodo de una pregunta directamente de lo que escribió el usuario.
 *
 * El modelo pequeño falla al calcular fechas, así que no participa: «el mes pasado» o «en noviembre»
 * se resuelven aquí con reglas fijas. Si no se reconoce ninguno, la respuesta avisa del periodo usado.
 * Entradas: cómo se dicen los periodos y los días sueltos en el idioma del usuario; se obtiene de
 * [AssistantLanguage.periods].
 */
class QuestionPeriodParser internal constructor(private val language: AssistantLanguage) {
    private val words = language.words.periods

    /**
     * Busca un periodo en la pregunta.
     *
     * Entradas: texto del usuario y hoy. Salida: periodo o `null` si no se reconoce ninguno.
     * Pasos: de lo más concreto a lo más general, para que «el 5 de noviembre» no se lea como todo
     * noviembre: 1) rangos y días con mes; 2) meses; 3) «últimos N…»; 4) periodos relativos;
     * 5) días sueltos; 6) la unidad en curso, un año o todo el histórico.
     */
    fun find(text: String, today: LocalDate): QuestionPeriod? {
        val clean = words.arrange(language.clean(text))
        // Un día que no existe («31 de noviembre») no se convierte en todo el mes.
        if (words.dayRange.containsMatchIn(clean) || words.dayOfMonth.containsMatchIn(clean)) return datedDays(clean, today)
        return months(clean, today) ?: lastUnits(clean, today)
            ?: relative(clean, today) ?: singleDay(clean, today) ?: broad(clean, today)
    }

    /** Indica si una palabra ya normalizada solo describe un periodo. */
    fun isPeriodWord(word: String): Boolean = word in words.periodWords

    /** Periodo que se usa si la pregunta no dice ninguno: el mes en curso. */
    fun currentMonth(today: LocalDate): QuestionPeriod = natural(StatisticsPeriod.MONTH, today)

    /** 1. «Del 3 al 10 de noviembre» y «el 5 de noviembre»; un día inexistente no se ajusta. */
    private fun datedDays(clean: String, today: LocalDate): QuestionPeriod? {
        words.dayRange.find(clean)?.groupValues?.let { (_, first, last, month, year) ->
            val target = monthOf(month, year, today)
            val start = dayOf(target, first) ?: return null
            val end = dayOf(target, last)?.takeIf { it >= start } ?: return null
            return QuestionPeriod(start, end)
        }
        return words.dayOfMonth.find(clean)?.groupValues?.let { (_, day, month, year) ->
            dayOf(monthOf(month, year, today), day)?.let { QuestionPeriod(it, it) }
        }
    }

    /** 2. «De enero a marzo», «desde octubre» (hasta hoy) y «en noviembre». */
    private fun months(clean: String, today: LocalDate): QuestionPeriod? {
        words.monthRange.find(clean)?.groupValues?.let { (_, first, last, year) ->
            val end = monthOf(last, year, today)
            // «De noviembre a enero» cruza el año: el inicio es el noviembre anterior a ese enero.
            val start = end.withMonth(monthNumber(first)).let { if (it > end) it.minusYears(1) else it }
            return QuestionPeriod(start.atDay(1), end.atEndOfMonth())
        }
        words.sinceMonth.find(clean)?.groupValues?.let { (_, month, year) ->
            val start = monthOf(month, year, today).atDay(1)
            return if (start <= today) QuestionPeriod(start, today) else null
        }
        return words.singleMonth.find(clean)?.groupValues?.let { (_, month, year) ->
            natural(StatisticsPeriod.MONTH, monthOf(month, year, today).atDay(1))
        }
    }

    /** 3. «Los últimos 30 días» termina hoy e incluye hoy. */
    private fun lastUnits(clean: String, today: LocalDate): QuestionPeriod? =
        words.lastUnits.find(clean)?.groupValues?.let { (_, number, unit) ->
            val amount = (number.toLongOrNull() ?: words.numbers[number]?.toLong())?.takeIf { it > 0 } ?: return null
            QuestionPeriod(today.minus(amount, words.units.getValue(unit)).plusDays(1), today)
        }

    /** 4. Semana, mes, año y fin de semana pasados. */
    private fun relative(clean: String, today: LocalDate): QuestionPeriod? = when {
        words.weekend.containsMatchIn(clean) -> {
            // Entre semana es el último que terminó; en sábado o domingo, el que está en curso.
            val saturday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.SATURDAY))
                .let { if (words.past in clean && today <= it.plusDays(1)) it.minusWeeks(1) else it }
            QuestionPeriod(saturday, saturday.plusDays(1))
        }
        words.lastWeek.containsMatchIn(clean) -> natural(StatisticsPeriod.WEEK, today.minusWeeks(1))
        words.lastMonth.containsMatchIn(clean) -> natural(StatisticsPeriod.MONTH, today.minusMonths(1))
        words.lastYear.containsMatchIn(clean) -> natural(StatisticsPeriod.YEAR, today.minusYears(1))
        else -> null
    }

    /** 5. «Hoy», «ayer», «el día 14» o «el lunes» (el más reciente ya pasado). */
    private fun singleDay(clean: String, today: LocalDate): QuestionPeriod? {
        language.dates.singleDay(clean, today)?.let { return QuestionPeriod(it, it) }
        val spoken = clean.split(' ', ',', '.', '?', '¿')
        return words.weekdays.indexOfFirst { it in spoken }.takeIf { it >= 0 }?.let { index ->
            today.with(TemporalAdjusters.previous(DayOfWeek.of(index + 1))).let { QuestionPeriod(it, it) }
        }
    }

    /** 6. «Esta semana», «este mes», «este año», «en 2025» o «en total». */
    private fun broad(clean: String, today: LocalDate): QuestionPeriod? = when {
        words.thisWeek.containsMatchIn(clean) -> natural(StatisticsPeriod.WEEK, today)
        words.thisMonth.containsMatchIn(clean) -> currentMonth(today)
        words.thisYear.containsMatchIn(clean) -> natural(StatisticsPeriod.YEAR, today)
        else -> YEAR_ONLY.find(clean)?.let { natural(StatisticsPeriod.YEAR, LocalDate.of(it.value.toInt(), 1, 1)) }
            ?: QuestionPeriod(null, today).takeIf { words.everything.containsMatchIn(clean) }
    }

    /** Semana, mes o año natural que contiene un día. */
    private fun natural(scale: StatisticsPeriod, anchor: LocalDate): QuestionPeriod =
        periodRange(scale, anchor).let { (start, end) -> QuestionPeriod(start, end, scale) }

    /** Mes nombrado: el del año dicho o, sin año, el más reciente que ya haya empezado. */
    private fun monthOf(name: String, year: String, today: LocalDate): YearMonth {
        val current = YearMonth.from(today)
        if (year.isNotEmpty()) return YearMonth.of(year.toInt(), monthNumber(name))
        return current.withMonth(monthNumber(name)).let { if (it > current) it.minusYears(1) else it }
    }

    /** Número de mes de un nombre reconocido por las expresiones de este objeto. */
    private fun monthNumber(name: String): Int = words.otherMonths[name] ?: (words.months.indexOf(name) + 1)

    /** Día de un mes o `null` si no existe («31 de noviembre»). */
    private fun dayOf(month: YearMonth, day: String): LocalDate? = try {
        month.atDay(day.toInt())
    } catch (_: DateTimeException) {
        null
    }

    private companion object {
        val YEAR_ONLY = Regex("""\b(20\d{2})\b""")
    }
}

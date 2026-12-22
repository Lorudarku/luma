package dev.okami.luma.domain.model

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.TemporalAdjusters

enum class StatisticsPeriod {
    WEEK,
    MONTH,
    YEAR,
}

/**
 * Devuelve los límites naturales del periodo que contiene la fecha indicada.
 *
 * Entrada: granularidad y fecha de referencia.
 * Salida: par inclusivo inicio-fin; las semanas empiezan en lunes.
 */
fun periodRange(period: StatisticsPeriod, anchorDate: LocalDate): Pair<LocalDate, LocalDate> =
    when (period) {
        StatisticsPeriod.WEEK -> {
            val start = anchorDate.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            start to start.plusDays(6)
        }

        StatisticsPeriod.MONTH -> {
            val month = YearMonth.from(anchorDate)
            month.atDay(1) to month.atEndOfMonth()
        }

        StatisticsPeriod.YEAR ->
            LocalDate.of(anchorDate.year, 1, 1) to LocalDate.of(anchorDate.year, 12, 31)
    }

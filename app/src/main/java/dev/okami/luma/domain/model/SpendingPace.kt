package dev.okami.luma.domain.model

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import java.util.TreeMap

/** Cuántos periodos anteriores, como mucho, forman «lo habitual» cuando no hay del mismo año. */
private const val RECENT_PERIODS = 12

/** Por encima de estos meses, el histórico completo se resume por años en lugar de por meses. */
private const val MONTH_BARS_MAX = 24

/**
 * Ritmo de gasto del periodo visible frente a lo habitual, día a día y en unidades mínimas.
 *
 * [current] tiene un valor por día transcurrido: el gasto acumulado al cerrar ese día. [typical]
 * tiene uno por día del periodo completo: la media, redondeada con HALF_UP, del gasto acumulado
 * hasta el mismo día en los [referencePeriods] periodos anteriores; vacía si no hay ninguno.
 * [sameYear] dice si esos periodos son del mismo año que el visible o, a falta de ellos, los
 * últimos anteriores.
 */
data class SpendingPace(
    val period: StatisticsPeriod,
    val start: LocalDate,
    val days: Int,
    val current: List<Long>,
    val typical: List<Long>,
    val referencePeriods: Int,
    val sameYear: Boolean,
) {
    /** Días contados del periodo visible (hasta hoy si está en curso). */
    val elapsed: Int get() = current.size

    /** Gasto acumulado del periodo visible hasta el último día contado. */
    val spent: Long get() = current.lastOrNull() ?: 0L

    /** Lo habitual hasta el mismo día, o `null` sin periodos con los que comparar. */
    val typicalToDate: Long? get() = typical.getOrNull(elapsed - 1)

    /** Verdadero si el periodo todavía no ha terminado. */
    val inProgress: Boolean get() = elapsed < days
}

/** Gasto de un mes (o un año) en las barras del año o de todo el histórico. */
data class SpendingBar(val start: LocalDate, val expense: Long, val complete: Boolean)

/**
 * Gasto agrupado por meses (o por años en históricos largos) con la media de los grupos completos.
 *
 * [average] solo usa barras completas: ni la que contiene hoy ni la del primer movimiento si empezó
 * a mitad; es `null` si no hay ninguna.
 */
data class SpendingHistory(val byYear: Boolean, val bars: List<SpendingBar>, val average: Long?, val averagePeriods: Int)

/**
 * Calcula el ritmo de gasto de una semana o un mes naturales frente a lo habitual.
 *
 * Entradas: agregados con los filtros de la selección y sin límite de fechas hasta hoy, moneda,
 * filtro visible, primer día con movimientos de la moneda y hoy.
 * Salida: ritmo del periodo, o `null` si la escala no es semana o mes.
 * Pasos: 1) delimita el periodo y los días contados; 2) acumula su gasto día a día; 3) elige como
 * referencia los periodos completos anteriores del mismo año o, si no hay, los últimos; 4) promedia
 * su gasto acumulado día a día.
 */
fun spendingPace(rows: List<AggregateRow>, currency: String, filter: TransactionFilter, firstUse: LocalDate?,
    today: LocalDate): SpendingPace? {
    // 1. Solo semanas y meses tienen un «mismo día» claro con el que comparar.
    val period = filter.period?.takeIf { it != StatisticsPeriod.YEAR } ?: return null
    val anchor = filter.start ?: return null
    val (start, end) = periodRange(period, anchor)
    val days = ChronoUnit.DAYS.between(start, end).toInt() + 1
    val counted = (ChronoUnit.DAYS.between(start, minOf(end, today)).toInt() + 1).coerceIn(0, days)
    // 2. Gasto acumulado del periodo visible.
    val expenses = dailyExpenses(rows, currency)
    val current = cumulative(expenses, start, start.plusDays(counted - 1L), counted)
    // 3. Periodos anteriores que empiezan con datos (el del primer uso a medias no cuenta).
    val previous = if (firstUse == null) emptyList() else generateSequence(periodRange(period, step(period, start, -1))) {
        periodRange(period, step(period, it.first, -1))
    }.takeWhile { it.first >= firstUse }.take(if (period == StatisticsPeriod.WEEK) 53 else RECENT_PERIODS).toList()
    val sameYear = previous.filter { it.first.year == start.year }
    val references = sameYear.ifEmpty { previous.take(RECENT_PERIODS) }
    // 4. Media día a día; un periodo más corto conserva su total en los días que le faltan.
    val typical = if (references.isEmpty()) emptyList() else {
        val curves = references.map { (from, to) -> cumulative(expenses, from, to, days) }
        List(days) { day -> divide(curves.fold(0L) { sum, curve -> Math.addExact(sum, curve[day]) }, curves.size) }
    }
    return SpendingPace(period, start, days, current, typical, references.size, sameYear.isNotEmpty())
}

/**
 * Agrupa el gasto del año visible por meses, o el de todo el histórico por meses o por años.
 *
 * Entradas: agregados de la selección, moneda, filtro visible, primer uso y hoy.
 * Salida: barras con su media, o `null` si la selección es una semana, un mes, un rango
 * personalizado o no hay datos.
 * Pasos: 1) decide el tramo y la granularidad; 2) suma el gasto de cada barra; 3) promedia las completas.
 */
fun spendingHistory(rows: List<AggregateRow>, currency: String, filter: TransactionFilter, firstUse: LocalDate?,
    today: LocalDate): SpendingHistory? {
    // 1. Año visible por meses; todo el histórico por meses o, si es largo, por años.
    val first = firstUse ?: return null
    val firstMonth = YearMonth.from(first)
    val (from, to, byYear) = when {
        filter.period == StatisticsPeriod.YEAR && filter.start != null -> {
            val year = filter.start.year
            Triple(maxOf(YearMonth.of(year, 1), firstMonth), minOf(YearMonth.of(year, 12), YearMonth.from(today)), false)
        }
        filter.start == null -> {
            val months = ChronoUnit.MONTHS.between(firstMonth, YearMonth.from(today)) + 1
            Triple(firstMonth, YearMonth.from(today), months > MONTH_BARS_MAX)
        }
        else -> return null
    }
    if (from > to) return null
    // 2. Una barra por mes o por año, con su gasto exacto.
    val expenses = dailyExpenses(rows, currency)
    val starts = if (byYear) (from.year..to.year).map { LocalDate.of(it, 1, 1) }
    else generateSequence(from) { it.plusMonths(1) }.takeWhile { it <= to }.map { it.atDay(1) }.toList()
    val bars = starts.map { barStart ->
        val barEnd = if (byYear) barStart.withDayOfYear(barStart.lengthOfYear()) else YearMonth.from(barStart).atEndOfMonth()
        val total = expenses.subMap(barStart, true, barEnd, true).values.fold(0L, Math::addExact)
        SpendingBar(barStart, total, complete = barEnd < today && barStart >= first)
    }
    // 3. Solo las completas forman la media.
    val complete = bars.filter { it.complete }
    val average = if (complete.isEmpty()) null else divide(complete.fold(0L) { sum, bar -> Math.addExact(sum, bar.expense) }, complete.size)
    return SpendingHistory(byYear, bars, average, complete.size)
}

/** Avanza o retrocede un periodo natural desde su inicio. */
private fun step(period: StatisticsPeriod, start: LocalDate, direction: Long): LocalDate = when (period) {
    StatisticsPeriod.WEEK -> start.plusWeeks(direction)
    StatisticsPeriod.MONTH -> start.plusMonths(direction)
    StatisticsPeriod.YEAR -> start.plusYears(direction)
}

/** Gasto por día de una moneda, ordenado; las sumas detectan overflow. */
private fun dailyExpenses(rows: List<AggregateRow>, currency: String): TreeMap<LocalDate, Long> {
    val days = TreeMap<LocalDate, Long>()
    rows.filter { it.currencyCode == currency && it.type == TransactionType.EXPENSE.name }.forEach { row ->
        val day = LocalDate.parse(row.day)
        days[day] = Math.addExact(days[day] ?: 0L, row.amountMinor)
    }
    return days
}

/**
 * Gasto acumulado día a día desde [from] durante [size] días, sin pasar de [to].
 *
 * Salida: lista de [size] valores; los días posteriores a [to] repiten el total final.
 */
private fun cumulative(expenses: TreeMap<LocalDate, Long>, from: LocalDate, to: LocalDate, size: Int): List<Long> {
    var total = 0L
    return List(size) { offset ->
        val day = from.plusDays(offset.toLong())
        if (day <= to) expenses[day]?.let { total = Math.addExact(total, it) }
        total
    }
}

/** División exacta redondeada a la unidad mínima con HALF_UP. */
private fun divide(total: Long, count: Int): Long =
    BigDecimal.valueOf(total).divide(BigDecimal.valueOf(count.toLong()), 0, RoundingMode.HALF_UP).longValueExact()

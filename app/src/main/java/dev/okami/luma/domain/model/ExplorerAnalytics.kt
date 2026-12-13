package dev.okami.luma.domain.model

import java.time.LocalDate
import java.time.temporal.ChronoUnit

data class AggregateRow(val day: String, val currencyCode: String, val type: String,
    val categoryId: String?, val amountMinor: Long, val count: Long)

/**
 * Cifras exactas de una moneda para el conjunto filtrado.
 *
 * [net] se calcula una sola vez con aritmética comprobada al construir el panel, de modo que la UI
 * nunca repite la resta ni puede fallar por overflow durante la composición. [balanceNow] es el
 * dinero de la moneda hoy, con todo el histórico y sin filtros. [pace] compara el gasto de una semana
 * o un mes con lo habitual; [history], el de un año o todo el histórico por meses.
 */
data class ExplorerDashboard(val currency: String, val income: Long, val expense: Long, val net: Long,
    val count: Long, val balanceNow: Long, val categoryExpenses: Map<String?, Long>,
    val pace: SpendingPace? = null, val history: SpendingHistory? = null)

/** Desplaza periodos naturales o rangos personalizados; el consumidor aplica la restricción de futuro. */
fun shiftedRange(filter: TransactionFilter, direction: Int, today: LocalDate): Pair<LocalDate, LocalDate> {
    require(direction == -1 || direction == 1)
    val end = filter.end ?: today
    val start = filter.start ?: end.withDayOfMonth(1)
    val anchor = when (filter.period) {
        StatisticsPeriod.WEEK -> start.plusWeeks(direction.toLong())
        StatisticsPeriod.MONTH -> start.plusMonths(direction.toLong())
        StatisticsPeriod.YEAR -> start.plusYears(direction.toLong())
        null -> start.plusDays((ChronoUnit.DAYS.between(start, end) + 1) * direction)
    }
    return filter.period?.let { periodRange(it, anchor) }
        ?: (anchor to anchor.plusDays(ChronoUnit.DAYS.between(start, end)))
}

/**
 * Deriva cifras exactas desde agregados; no mezcla monedas.
 *
 * Entradas: agregados de la selección, histórico completo sin filtros hasta hoy (dinero actual y
 * primer uso), histórico con los filtros de la selección (lo habitual), filtro visible, moneda y hoy.
 * Salida: panel con totales, dinero actual, reparto por categoría, ritmo de gasto y gasto por meses.
 * Pasos: 1) totales de la selección; 2) dinero actual con todo el histórico; 3) comparaciones.
 */
fun calculateExplorerDashboard(rows: List<AggregateRow>, history: List<AggregateRow>, filtered: List<AggregateRow>,
    filter: TransactionFilter, currency: String, today: LocalDate): ExplorerDashboard {
    // 1. Totales exactos de la selección.
    val selected = rows.filter { it.currencyCode == currency }
    val income = sumAmounts(selected.filter { it.type == TransactionType.INCOME.name })
    val expense = sumAmounts(selected.filter { it.type == TransactionType.EXPENSE.name })
    val categoryExpenses = selected.filter { it.type == TransactionType.EXPENSE.name }
        .groupBy { it.categoryId }.mapValues { sumAmounts(it.value) }
    // 2. Lo que hay hoy no depende de filtros ni del periodo visible.
    val real = history.filter { it.currencyCode == currency && LocalDate.parse(it.day) <= today }
    val balanceNow = Math.subtractExact(sumAmounts(real.filter { it.type == TransactionType.INCOME.name }),
        sumAmounts(real.filter { it.type == TransactionType.EXPENSE.name }))
    val firstUse = real.minOfOrNull { LocalDate.parse(it.day) }
    // 3. Semana o mes frente a lo habitual; año o todo por meses.
    return ExplorerDashboard(currency, income, expense, Math.subtractExact(income, expense),
        selected.fold(0L) { total, row -> Math.addExact(total, row.count) }, balanceNow, categoryExpenses,
        spendingPace(filtered, currency, filter, firstUse, today), spendingHistory(selected, currency, filter, firstUse, today))
}

/** Suma enteros comprobados; propaga overflow para impedir cifras truncadas. */
private fun sumAmounts(rows: List<AggregateRow>): Long = rows.fold(0L) { sum, row -> Math.addExact(sum, row.amountMinor) }

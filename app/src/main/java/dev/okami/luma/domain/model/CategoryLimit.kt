package dev.okami.luma.domain.model

/**
 * Cómo va el límite mensual de una categoría.
 *
 * [spent] es el gasto del mes en la moneda del límite y [remaining] lo que queda: negativo si ya
 * se ha pasado.
 */
data class CategoryLimitStatus(val category: Category, val limit: Money, val spent: Long, val remaining: Long)

/**
 * Compara el gasto del mes con el límite de cada categoría que tenga uno.
 *
 * Entradas: agregados del mes en curso, sin más filtros, y catálogo de categorías.
 * Salida: un estado por límite, primero el que menos margen tiene; nunca mezcla monedas.
 * Errores: propaga overflow en lugar de truncar.
 */
fun categoryLimitStatuses(monthRows: List<AggregateRow>, categories: List<Category>): List<CategoryLimitStatus> =
    categories.mapNotNull { category ->
        val limit = category.monthlyLimit ?: return@mapNotNull null
        val spent = monthRows.filter {
            it.categoryId == category.id && it.currencyCode == limit.currencyCode && it.type == TransactionType.EXPENSE.name
        }.fold(0L) { sum, row -> Math.addExact(sum, row.amountMinor) }
        CategoryLimitStatus(category, limit, spent, Math.subtractExact(limit.amountMinor, spent))
    }.sortedBy { it.remaining }

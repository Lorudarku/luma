package dev.okami.luma.data.mapper

import dev.okami.luma.data.local.CategoryEntity
import dev.okami.luma.domain.model.Category
import dev.okami.luma.domain.model.Money
import dev.okami.luma.domain.model.normalizeCategoryName

/**
 * Convierte una categoría de dominio al esquema persistible.
 *
 * Entrada: categoría ya validada.
 * Salida: entidad con nombre normalizado para el índice único.
 */
fun Category.toEntity(): CategoryEntity = CategoryEntity(
    id = id,
    name = name,
    normalizedName = normalizeCategoryName(name),
    emoji = emoji,
    isDefault = isDefault,
    limitMinor = monthlyLimit?.amountMinor,
    limitCurrency = monthlyLimit?.currencyCode,
)

/**
 * Reconstruye una categoría de dominio desde Room.
 *
 * Entrada: fila local.
 * Salida: categoría protegida por las invariantes del dominio.
 */
fun CategoryEntity.toDomain(): Category = Category(
    id = id,
    name = name,
    emoji = emoji,
    isDefault = isDefault,
    monthlyLimit = categoryLimit(limitMinor, limitCurrency),
)

/**
 * Reconstruye el límite mensual desde sus dos columnas.
 *
 * Entradas: importe y moneda. Salida: límite o `null` si faltan ambos; rechaza que falte solo uno.
 */
fun categoryLimit(limitMinor: Long?, limitCurrency: String?): Money? {
    require((limitMinor == null) == (limitCurrency == null)) { "Category limit needs both amount and currency." }
    return if (limitMinor == null || limitCurrency == null) null else Money(limitMinor, limitCurrency)
}

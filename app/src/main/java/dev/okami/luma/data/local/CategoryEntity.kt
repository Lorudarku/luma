package dev.okami.luma.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "categories",
    indices = [Index(value = ["normalizedName"], unique = true)],
)
data class CategoryEntity(
    @PrimaryKey val id: String,
    val name: String,
    val normalizedName: String,
    val emoji: String,
    val isDefault: Boolean,
    /** Límite mensual en unidades mínimas; va siempre junto a [limitCurrency] y ambos faltan si no hay. */
    val limitMinor: Long? = null,
    val limitCurrency: String? = null,
)

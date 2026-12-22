package dev.okami.luma.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

/** Gasto que no debe volver a proponerse como mensual: ya se aceptó, se descartó o se borró su regla. */
@Entity(tableName = "answered_suggestions")
data class AnsweredSuggestionEntity(@PrimaryKey val patternKey: String)

package dev.okami.luma.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface MonthlySuggestionDao {
    /** Observa los gastos sin regla desde un instante; entrada en milisegundos inclusivos. */
    @Query("SELECT * FROM transactions WHERE type = 'EXPENSE' AND recurringExpenseId IS NULL AND occurredAtEpochMillis >= :fromMillis")
    fun observeCandidates(fromMillis: Long): Flow<List<TransactionEntity>>

    /** Observa las claves de los gastos que ya tienen respuesta. */
    @Query("SELECT patternKey FROM answered_suggestions")
    fun observeAnswered(): Flow<List<String>>

    /** Guarda una respuesta; repetirla no tiene efecto. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun answer(suggestion: AnsweredSuggestionEntity)
}

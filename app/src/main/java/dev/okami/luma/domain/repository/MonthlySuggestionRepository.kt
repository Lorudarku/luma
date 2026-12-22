package dev.okami.luma.domain.repository

import dev.okami.luma.domain.model.MonthlySuggestion
import dev.okami.luma.domain.model.RecurringExpense
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.flow.Flow

/** Propuestas de gasto mensual: Luma las calcula y solo el usuario las convierte en regla. */
interface MonthlySuggestionRepository {
    /**
     * Observa los gastos que parecen mensuales y siguen sin respuesta.
     *
     * Entradas: hoy y zona de las fechas. Salida: propuestas al día con movimientos, reglas y respuestas.
     */
    fun observeSuggestions(today: LocalDate, zoneId: ZoneId): Flow<List<MonthlySuggestion>>

    /**
     * Crea la regla que el usuario ha confirmado, tal cual o editada.
     *
     * Entradas: propuesta de origen, regla, límite y zona. Efectos: todo o nada; los meses que ya
     * tienen su cargo quedan tratados para no duplicarlos y la propuesta queda respondida.
     */
    suspend fun accept(suggestion: MonthlySuggestion, rule: RecurringExpense, throughDate: LocalDate, zoneId: ZoneId)

    /** Descarta una propuesta para siempre; no modifica movimientos. */
    suspend fun dismiss(suggestion: MonthlySuggestion)
}

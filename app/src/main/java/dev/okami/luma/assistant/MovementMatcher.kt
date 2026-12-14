package dev.okami.luma.assistant

import dev.okami.luma.domain.model.Category
import dev.okami.luma.domain.model.Transaction
import dev.okami.luma.domain.validation.AmountParseResult
import dev.okami.luma.domain.validation.MoneyInputParser
import dev.okami.luma.domain.validation.TransactionDateCodec
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** Candidatos que se ofrecen como máximo al corregir o borrar. */
const val MAX_MATCH_CANDIDATES = 5

/** Días hacia atrás que se revisan cuando el usuario no dice la fecha del movimiento. */
const val DEFAULT_SEARCH_DAYS = 120L

/** Margen en días alrededor de una fecha aproximada. */
const val DATE_SEARCH_MARGIN_DAYS = 7L

private const val TEXT_WORD_SCORE = 3
private const val AMOUNT_SCORE = 4
private const val SAME_DAY_SCORE = 3
private const val NEAR_DAY_SCORE = 1
private const val NEAR_DAY_LIMIT = 3L
private const val MIN_WORD_LENGTH = 3

/**
 * Ordena movimientos guardados según lo bien que encajan con lo que describe el usuario.
 *
 * La búsqueda la hace siempre Luma sobre sus datos: el modelo solo aporta palabras, fecha e
 * importe aproximados y nunca ve identificadores.
 */
object MovementMatcher {
    /**
     * Calcula la ventana de fechas en la que buscar.
     *
     * Entradas: criterios y hoy. Salida: primer y último día inclusivos.
     */
    fun searchWindow(query: MovementQuery, today: LocalDate): ClosedRange<LocalDate> {
        val date = query.dateText?.let(TransactionDateCodec::parse)
        return if (date != null) date.minusDays(DATE_SEARCH_MARGIN_DAYS)..date.plusDays(DATE_SEARCH_MARGIN_DAYS)
        else today.minusDays(DEFAULT_SEARCH_DAYS)..today
    }

    /**
     * Devuelve los mejores candidatos, del más probable al menos.
     *
     * Entradas: movimientos de la ventana, criterios, categorías, zona y moneda de los importes.
     * Salida: hasta [MAX_MATCH_CANDIDATES] movimientos.
     * Pasos: 1) prepara palabras, importe y fecha; 2) puntúa cada movimiento; 3) si se dieron palabras,
     * descarta los que no contienen ninguna; 4) ordena por puntos y, a igualdad, por más reciente.
     */
    fun rank(
        transactions: List<Transaction>,
        query: MovementQuery,
        categories: List<Category>,
        zoneId: ZoneId,
        currencyCode: String,
    ): List<Transaction> {
        // 1. Palabras significativas, importe exacto en unidades mínimas y fecha local.
        val words = query.text?.let(::normalize)?.split(Regex("\\s+"))?.filter { it.length >= MIN_WORD_LENGTH }.orEmpty()
        val amountMinor = query.amountText?.let { MoneyInputParser.parse(it, currencyCode) }
            .let { (it as? AmountParseResult.Valid)?.money?.amountMinor }
        val date = query.dateText?.let(TransactionDateCodec::parse)
        val categoryNames = categories.associate { it.id to normalize(it.name) }

        val scored = transactions.map { transaction ->
            // 2. Cada señal suma; ninguna basta por sí sola salvo que sea la única dada.
            val haystack = normalize(transaction.description.orEmpty()) + " " + categoryNames[transaction.categoryId].orEmpty()
            val wordHits = words.count { haystack.contains(it) }
            var score = wordHits * TEXT_WORD_SCORE
            if (amountMinor != null && transaction.money.amountMinor == amountMinor) score += AMOUNT_SCORE
            if (date != null) {
                val distance = kotlin.math.abs(ChronoUnit.DAYS.between(date, transaction.occurredAt.atZone(zoneId).toLocalDate()))
                score += when {
                    distance == 0L -> SAME_DAY_SCORE
                    distance <= NEAR_DAY_LIMIT -> NEAR_DAY_SCORE
                    else -> 0
                }
            }
            Triple(transaction, score, wordHits)
        }
        // 3. Si el usuario nombró algo («el cine»), un movimiento sin esas palabras no es candidato.
        val filtered = if (words.isEmpty()) scored else scored.filter { it.third > 0 }
        // 4. Más puntos primero; los empates se resuelven por el más reciente («el último café»).
        return filtered
            .sortedWith(compareByDescending<Triple<Transaction, Int, Int>> { it.second }.thenByDescending { it.first.occurredAt })
            .take(MAX_MATCH_CANDIDATES)
            .map { it.first }
    }
}

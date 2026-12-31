package dev.okami.luma.assistant

import dev.okami.luma.domain.model.Category
import dev.okami.luma.domain.model.RecurringExpense
import dev.okami.luma.domain.model.Transaction
import dev.okami.luma.domain.validation.AmountParseResult
import dev.okami.luma.domain.validation.MoneyInputParser
import dev.okami.luma.domain.validation.TransactionDateCodec
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** Candidatos que se ofrecen como máximo al corregir o borrar. */
const val MAX_MATCH_CANDIDATES = 5

/** Máximo de movimientos que se ofrecen para borrar de una vez. */
const val MAX_BULK_CANDIDATES = 50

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

/** Separa palabras: todo lo que no es letra ni número. */
private val WORD_SEPARATOR = Regex("[^\\p{L}\\p{N}]+")

/**
 * Palabras que describen la petición y no el movimiento («todos los gastos de hoy»): si el modelo
 * las copia en el texto de búsqueda, no deben exigir que aparezcan en la nota.
 */
private val GENERIC_WORDS = setOf(
    "gasto", "gastos", "ingreso", "ingresos", "movimiento", "movimientos", "todo", "todos", "todas",
    "hoy", "ayer", "anteayer", "dia", "dias", "del", "los", "las", "que", "este", "esta", "mes", "semana",
    "ultimo", "ultima", "euros", "eur", "mensual", "mensuales",
    // Inglés: las notas pueden mezclar idiomas, así que la lista es común.
    "expense", "expenses", "income", "transaction", "transactions", "payment", "payments", "all", "every", "everything", "today", "yesterday",
    "day", "days", "the", "from", "for", "and", "this", "that", "month", "week", "last", "latest", "monthly",
)

/** Reglas mensuales encontradas y la que sale marcada; `null` obliga al usuario a elegir. */
data class RuleMatch(val candidates: List<RecurringExpense>, val selectedId: String?)

/**
 * Ordena movimientos guardados según lo bien que encajan con lo que describe el usuario.
 *
 * La búsqueda la hace siempre Luma sobre sus datos: el modelo solo aporta palabras, fecha e
 * importe aproximados y nunca ve identificadores.
 */
object MovementMatcher {
    /**
     * Palabras significativas de un texto de búsqueda.
     *
     * Entrada: texto libre del modelo. Salida: palabras normalizadas de al menos [MIN_WORD_LENGTH]
     * letras, sin las que solo describen la petición ([GENERIC_WORDS]) ni números.
     */
    fun searchWords(text: String?): List<String> =
        text?.let(::normalize)?.split(WORD_SEPARATOR)
            ?.filter { it.length >= MIN_WORD_LENGTH && it !in GENERIC_WORDS && !it.all(Char::isDigit) }
            .orEmpty()

    /**
     * Categorías a las que puede referirse un nombre dicho por el usuario.
     *
     * Entradas: nombre y catálogo. Salida: hasta [MAX_MATCH_CANDIDATES] categorías.
     * Pasos: 1) una coincidencia exacta sin acentos ni mayúsculas es la única candidata; 2) si no,
     * las que contienen el nombre o están contenidas en él; 3) si no, las que comparten una palabra.
     */
    fun matchCategories(name: String, categories: List<Category>): List<Category> {
        val wanted = normalize(name)
        // 1. «Pan» encuentra «pan» y nada más.
        categories.filter { normalize(it.name) == wanted }.takeIf { it.isNotEmpty() }?.let { return it }
        // 2. «comida» encuentra «Comida fuera».
        val partial = categories.filter { normalize(it.name).contains(wanted) || wanted.contains(normalize(it.name)) }
        if (partial.isNotEmpty()) return partial.take(MAX_MATCH_CANDIDATES)
        // 3. «la de comprar pan» encuentra «Pan» por una palabra en común.
        val words = searchWords(name).toSet()
        return categories.filter { category -> searchWords(category.name).any { it in words } }.take(MAX_MATCH_CANDIDATES)
    }

    /**
     * Calcula la ventana de fechas en la que buscar.
     *
     * Entradas: criterios y hoy. Salida: primer y último día inclusivos.
     */
    fun searchWindow(query: MovementQuery, today: LocalDate): ClosedRange<LocalDate> {
        // «Los gastos de noviembre»: exactamente ese periodo, sin margen.
        query.period?.let { return (it.start ?: TransactionDateCodec.MIN_DATE)..it.end }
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
        val words = searchWords(query.text)
        val amountMinor = amountMinor(query, currencyCode)
        val date = query.dateText?.let(TransactionDateCodec::parse)
        val categoryNames = categories.associate { it.id to normalize(it.name) }

        // El tipo dicho («el gasto de…») descarta el resto.
        val scored = transactions.filter { query.type == null || it.type == query.type }.map { transaction ->
            // 2. Cada señal suma; ninguna basta por sí sola salvo que sea la única dada.
            val haystack = haystack(transaction.description, transaction.categoryId, categoryNames)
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

    /**
     * Busca las reglas mensuales a las que se refiere el usuario.
     *
     * Entradas: reglas, criterios (texto e importe; la fecha no aplica), categorías y moneda.
     * Salida: hasta [MAX_MATCH_CANDIDATES] reglas, primero las de más puntos y las activas.
     * Pasos: 1) misma puntuación de palabras e importe que los movimientos; 2) si se dieron
     * palabras, solo cuentan las reglas que contienen alguna.
     */
    fun rankRules(
        rules: List<RecurringExpense>,
        query: MovementQuery,
        categories: List<Category>,
        currencyCode: String,
    ): List<RecurringExpense> = scoreRules(rules, query, categories, currencyCode).map { it.first }

    /**
     * Reglas que se ofrecen para borrar y cuál sale marcada.
     *
     * Entradas: reglas, criterios del modelo, texto del usuario, categorías y moneda.
     * Salida: candidatas y elegida; la elegida es `null` si nada señala a una sola regla, para que
     * la tarjeta obligue a elegir y nunca marque una que el usuario no ha nombrado.
     * Pasos: 1) con palabras o importe del modelo, se puntúan las reglas; 2) si el modelo no dio
     * ninguno, se buscan los nombres que el usuario escribió, por palabras completas; 3) si
     * tampoco los hay, se ofrecen todas sin marcar.
     */
    fun matchRules(
        rules: List<RecurringExpense>,
        query: MovementQuery,
        userText: String,
        categories: List<Category>,
        currencyCode: String,
    ): RuleMatch {
        // 1. Solo se marca la mejor si tiene algún punto y ninguna otra la iguala.
        if (searchWords(query.text).isNotEmpty() || amountMinor(query, currencyCode) != null) {
            val scored = scoreRules(rules, query, categories, currencyCode)
            val best = scored.firstOrNull()
            val clear = best != null && best.second > 0 && scored.count { it.second == best.second } == 1
            return RuleMatch(scored.map { it.first }, best?.first?.id.takeIf { clear })
        }
        // 2. Palabras completas: «una» no debe encontrar «Luna».
        val said = searchWords(userText).toSet()
        val categoryNames = categories.associate { it.id to it.name }
        val named = rules.filter { rule ->
            (searchWords(rule.description) + searchWords(categoryNames[rule.categoryId])).any { it in said }
        }.take(MAX_MATCH_CANDIDATES)
        if (named.isNotEmpty()) return RuleMatch(named, named.singleOrNull()?.id)
        // 3. Sin pistas decide el usuario.
        return RuleMatch(scoreRules(rules, query, categories, currencyCode).map { it.first }, null)
    }

    /** Puntúa las reglas con los pasos de [rankRules] y conserva los puntos de cada candidata. */
    private fun scoreRules(
        rules: List<RecurringExpense>,
        query: MovementQuery,
        categories: List<Category>,
        currencyCode: String,
    ): List<Pair<RecurringExpense, Int>> {
        // 1. Palabras e importe como en [rank].
        val words = searchWords(query.text)
        val amountMinor = amountMinor(query, currencyCode)
        val categoryNames = categories.associate { it.id to normalize(it.name) }
        val scored = rules.map { rule ->
            val haystack = haystack(rule.description, rule.categoryId, categoryNames)
            val wordHits = words.count { haystack.contains(it) }
            var score = wordHits * TEXT_WORD_SCORE
            if (amountMinor != null && rule.money.amountMinor == amountMinor) score += AMOUNT_SCORE
            Triple(rule, score, wordHits)
        }
        // 2. «Borra la nómina» no debe ofrecer el alquiler.
        val filtered = if (words.isEmpty()) scored else scored.filter { it.third > 0 }
        return filtered
            .sortedWith(compareByDescending<Triple<RecurringExpense, Int, Int>> { it.second }.thenByDescending { it.first.active })
            .take(MAX_MATCH_CANDIDATES)
            .map { it.first to it.second }
    }

    /**
     * Todos los movimientos que cumplen los criterios, para borrarlos de una vez.
     *
     * Entradas: movimientos de la ventana, criterios, categorías, zona y moneda.
     * Salida: hasta [MAX_BULK_CANDIDATES] movimientos, del más reciente al más antiguo.
     * Pasos: a diferencia de [rank], cada criterio dado es obligatorio: la fecha es exacta, el
     * tipo y el importe deben coincidir y, si hay palabras, al menos una debe aparecer. Una fecha
     * o un importe ilegibles no devuelven nada.
     */
    fun all(
        transactions: List<Transaction>,
        query: MovementQuery,
        categories: List<Category>,
        zoneId: ZoneId,
        currencyCode: String,
    ): List<Transaction> {
        val words = searchWords(query.text)
        val amountMinor = amountMinor(query, currencyCode)
        val date = query.dateText?.let(TransactionDateCodec::parse)
        // Una fecha dada pero ilegible no se ignora: sin ella, «todos» abarcaría meses.
        if (query.dateText != null && date == null) return emptyList()
        // Lo mismo con el importe: «todos los de 12» no puede acabar en todos.
        if (query.amountText != null && amountMinor == null) return emptyList()
        val categoryNames = categories.associate { it.id to normalize(it.name) }
        return transactions.filter { transaction ->
            (date == null || transaction.occurredAt.atZone(zoneId).toLocalDate() == date) &&
                (query.type == null || transaction.type == query.type) &&
                (amountMinor == null || transaction.money.amountMinor == amountMinor) &&
                (words.isEmpty() || haystack(transaction.description, transaction.categoryId, categoryNames).let { text -> words.any(text::contains) })
        }.sortedByDescending { it.occurredAt }.take(MAX_BULK_CANDIDATES)
    }

    /**
     * Importe exacto de los criterios en unidades mínimas.
     *
     * Entradas: criterios y moneda. Salida: unidades mínimas o `null` si no se dio o no se lee.
     */
    private fun amountMinor(query: MovementQuery, currencyCode: String): Long? =
        query.amountText?.let { (MoneyInputParser.parse(it, currencyCode) as? AmountParseResult.Valid)?.money?.amountMinor }

    /**
     * Texto en el que se buscan las palabras: nota y nombre de la categoría, ya normalizados.
     *
     * Entradas: nota, categoría y nombres normalizados por id. Salida: texto normalizado.
     */
    private fun haystack(description: String?, categoryId: String?, categoryNames: Map<String, String>): String =
        normalize(description.orEmpty()) + " " + categoryNames[categoryId].orEmpty()
}

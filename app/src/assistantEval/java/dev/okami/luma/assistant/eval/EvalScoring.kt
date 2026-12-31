package dev.okami.luma.assistant.eval

import dev.okami.luma.assistant.AssistantLanguage
import dev.okami.luma.assistant.AssistantProposal
import dev.okami.luma.assistant.AssistantToolNames
import dev.okami.luma.assistant.ConversationMemory
import dev.okami.luma.assistant.DEFAULT_CATEGORY_EMOJI
import dev.okami.luma.assistant.ModelReply
import dev.okami.luma.assistant.MovementChanges
import dev.okami.luma.assistant.MovementQuery
import dev.okami.luma.assistant.MovementQuestion
import dev.okami.luma.assistant.NextStep
import dev.okami.luma.assistant.ParsedRequest
import dev.okami.luma.assistant.QuestionMetric
import dev.okami.luma.assistant.ToolCallParser
import dev.okami.luma.assistant.canonicalCall
import dev.okami.luma.assistant.normalize
import dev.okami.luma.domain.model.Category
import dev.okami.luma.domain.model.TransactionType
import java.math.BigDecimal
import java.time.LocalDate

/** Funcionalidad del asistente que cubre cada caso; sirve para agrupar el informe. */
enum class EvalFeature(val label: String) {
    EXPENSE("Gasto"),
    INCOME("Ingreso"),
    SEVERAL("Varios movimientos"),
    DATES("Fechas"),
    MONTHLY("Mensual"),
    DELETE_MONTHLY("Borrar mensual"),
    EDIT("Editar"),
    DELETE("Borrar uno"),
    DELETE_MANY("Borrar varios"),
    CREATE_CATEGORY("Crear categoría"),
    DELETE_CATEGORY("Borrar categoría"),
    ADJUST_BALANCE("Ajustar saldo"),
    QUESTION("Pedir datos"),
    ASK("Consultar"),
    LIMIT("Límites"),
    NOTHING("No hacer nada"),
    SPOKEN("Habla real"),
    UNCLEAR_CATEGORY("Categoría dudosa"),
    AMOUNTS("Importes calculados"),
    CONVERSATION("Conversación"),
}

/**
 * Caso de la batería: una frase y la respuesta que daría un modelo perfecto.
 *
 * [reference] es la llamada a herramienta ideal (o un texto si lo correcto es preguntar). No se
 * compara su JSON, sino lo que Luma entiende de ella tras [ToolCallParser], así que un `"12.50"` y
 * un `12.5` valen lo mismo. [optional] son campos que pueden faltar sin penalizar (si aparecen,
 * deben acertar), [ignored] no se miran y [accepted] admite valores alternativos por campo.
 * [previous] son los mensajes anteriores del chat, sin confirmar ninguna tarjeta; se puntúa solo [prompt].
 * [language] decide las instrucciones del modelo, las reglas de Luma y el catálogo de categorías.
 */
data class EvalCase(
    val id: String,
    val feature: EvalFeature,
    val prompt: String,
    val reference: ModelReply,
    val optional: Set<String> = emptySet(),
    val ignored: Set<String> = emptySet(),
    val accepted: Map<String, Set<String>> = emptyMap(),
    val previous: List<String> = emptyList(),
    val language: AssistantLanguage = AssistantLanguage.SPANISH,
)

/** Acción reconocida en una respuesta, aplanada a campos de texto comparables. */
data class ActionSnapshot(val action: String, val fields: Map<String, String>, val calls: Int)

/** Resultado de un caso: exacto, parcial (acción correcta con algún campo mal) o fallo. */
enum class EvalOutcome { EXACT, PARTIAL, FAIL }

/**
 * Daño que haría una respuesta si el usuario confirmara la tarjeta sin fijarse.
 *
 * [SERIOUS] dejaría datos falsos o borraría lo que no es; [MINOR] es una categoría o una nota
 * discutible, o que Luma no lo entienda y no proponga nada.
 */
enum class EvalSeverity { NONE, MINOR, SERIOUS }

/** Campo que no coincide; `null` significa que falta. */
data class FieldMismatch(val field: String, val expected: String?, val actual: String?)

/** Puntuación de un caso con el detalle necesario para el informe. */
data class CaseScore(
    val outcome: EvalOutcome,
    val matchedFields: Int,
    val totalFields: Int,
    val mismatches: List<FieldMismatch>,
    val expected: ActionSnapshot,
    val actual: ActionSnapshot,
) {
    /**
     * Gravedad del error.
     *
     * Pasos: 1) lo exacto no tiene error; 2) si no se propone ningún cambio, nada se estropea; 3) proponer
     * otra acción es grave; 4) con la acción correcta depende de los campos que fallan.
     */
    val severity: EvalSeverity
        get() = when {
            outcome == EvalOutcome.EXACT -> EvalSeverity.NONE
            actual.action in EvalActions.HARMLESS -> EvalSeverity.MINOR
            expected.action != actual.action || mismatches.any { isSerious(actual.action, it) } -> EvalSeverity.SERIOUS
            else -> EvalSeverity.MINOR
        }
}

/**
 * Indica si un campo mal deja datos falsos.
 *
 * Entradas: acción propuesta y campo que falla. Pasos: 1) la categoría y los textos son discutibles, salvo
 * cuando dicen qué se borra o qué se limita; 2) buscar con un criterio de más encuentra menos, nunca otra
 * cosa, y borrar uno en vez de todos se queda corto; 3) importes, tipos, fechas, número de movimientos y
 * criterios de búsqueda equivocados son graves.
 */
private fun isSerious(action: String, mismatch: FieldMismatch): Boolean = when (val field = mismatch.field.substringAfterLast('.')) {
    // 1. Un límite sin categoría obliga a elegirla en la tarjeta; una equivocada, no.
    "categoria" -> action == AssistantToolNames.SET_LIMIT && mismatch.actual != null
    "nombre" -> action == AssistantToolNames.DELETE_CATEGORY
    "nueva_categoria", "nota", "nueva_nota", "emoji" -> false
    // 2. Lo que solo recorta.
    "todos" -> mismatch.actual != null
    // 3. El resto.
    else -> !(field.startsWith("buscar_") && mismatch.expected == null)
}

/** Nombres de acción que no son herramientas. */
object EvalActions {
    const val QUESTION = "(pregunta)"
    const val UNUSABLE = "(inutilizable)"
    const val ERROR = "(error)"

    /** Respuestas que no proponen ningún cambio en los datos. */
    val HARMLESS = setOf(QUESTION, UNUSABLE, ERROR, AssistantToolNames.ASK)
}

/** Clave del número de movimientos en una creación. */
const val MOVEMENT_COUNT_FIELD = "movimientos"

/**
 * Aplana una respuesta del modelo tal y como la entendería Luma.
 *
 * Entradas: respuesta (o `null` si el motor falló), categorías y fecha de hoy de la batería.
 * Salida: acción y campos normalizados.
 * Pasos: 1) texto → pregunta; 2) cada llamada pasa por [ToolCallParser]; 3) varias creaciones de
 * movimientos se funden en una, como hace la app; 4) si no, cuenta la primera llamada utilizable.
 */
fun snapshot(reply: ModelReply?, categories: List<Category>, today: LocalDate): ActionSnapshot {
    // 1. Sin llamadas, el modelo contesta con texto: normalmente una pregunta.
    val calls = when (reply) {
        null -> return ActionSnapshot(EvalActions.ERROR, emptyMap(), 0)
        is ModelReply.Text -> return ActionSnapshot(EvalActions.QUESTION, emptyMap(), 0)
        is ModelReply.ToolCalls -> reply.calls
    }
    // 2. Se evalúa lo que Luma entiende, no el JSON literal.
    val parsed = calls.map { ToolCallParser.parse(it, categories, today) }
    val names = categories.associate { it.id to it.name }
    // 3. «5 en café» y «10 en taxi» en dos llamadas se muestran juntos en la app.
    val creations = parsed.mapNotNull { ((it as? ParsedRequest.Ready)?.proposal as? AssistantProposal.CreateMovements) }
    if (creations.size > 1 && creations.size == parsed.size) {
        return ActionSnapshot(
            "crear_movimientos",
            movementFields(AssistantProposal.CreateMovements(creations.flatMap { it.drafts }), names),
            calls.size,
        )
    }
    // 4. Ante acciones distintas, la app atiende la primera interpretable.
    val first = parsed.firstOrNull { it != ParsedRequest.Unusable }
        ?: return ActionSnapshot(EvalActions.UNUSABLE, emptyMap(), calls.size)
    val index = parsed.indexOf(first)
    return ActionSnapshot(canonicalCall(calls[index]).name, requestFields(first, names), calls.size)
}

/**
 * Aplana lo que Luma acaba proponiendo: la respuesta del modelo tras [AssistantLanguage.refiner].
 *
 * Entradas: respuesta (o `null` si el motor falló), frase, categorías, hoy e idioma. Salida: acción y campos.
 * Las preguntas se comparan ya resueltas, con el dato y la categoría que se consultarían. Si no hay nada
 * que proponer, la app pregunta.
 */
fun understoodSnapshot(reply: ModelReply?, prompt: String, categories: List<Category>, today: LocalDate, language: AssistantLanguage): ActionSnapshot {
    if (reply == null) return ActionSnapshot(EvalActions.ERROR, emptyMap(), 0)
    return requestsSnapshot(language.refiner.refine(reply, prompt, categories, today).requests, prompt, categories, today, language)
}

/** Lo que Luma propone al final de un chat y las respuestas del modelo por turno; `null` si no se le consultó. */
data class ConversationResult(val understood: ActionSnapshot, val replies: List<ModelReply?>, val asked: Boolean)

/**
 * Recorre los mensajes de un caso igual que la app, sin confirmar ninguna tarjeta.
 *
 * Entradas: caso, categorías, hoy, [send], que consulta al modelo en un turno (o devuelve `null` si
 * falla), y [newTopic], que cierra su tema. Salida: propuesta para el último mensaje y respuestas.
 * Pasos por turno: 1) [ConversationMemory] resuelve lo que se entiende sin el modelo; 2) si no, se le
 * consulta y se contrasta la respuesta; 3) se recuerda la pregunta, el límite o la tarjeta de la que se habló.
 */
suspend fun converse(
    case: EvalCase, categories: List<Category>, today: LocalDate,
    newTopic: suspend () -> Unit = {}, send: suspend (turn: Int, text: String) -> ModelReply?,
): ConversationResult {
    val memory = ConversationMemory()
    val replies = mutableListOf<ModelReply?>()
    var question: MovementQuestion? = null
    var last = ActionSnapshot(EvalActions.ERROR, emptyMap(), 0)
    var asked = false
    (case.previous + case.prompt).forEachIndexed { turn, text ->
        var requestText = text
        var reply: ModelReply? = null
        // 1. Lo que se entiende por el mensaje anterior.
        val next = memory.next(text, question, categories, today, case.language)
        question = (next as? NextStep.Answer)?.question
        asked = next is NextStep.AskModel
        val requests = when (next) {
            is NextStep.Answer -> emptyList()
            is NextStep.Propose -> listOf(next.request)
            // 2. Las comprobaciones de Luma se aplican también a los mensajes anteriores.
            is NextStep.AskModel -> {
                requestText = next.text
                reply = send(turn, next.text)
                reply?.let { given ->
                    val understood = case.language.refiner.refine(given, next.text, categories, today)
                    if (!memory.remember(next.text, understood, given, today, case.language)) newTopic()
                    understood.requests
                }
            }
        }
        replies += reply
        last = when {
            requests == null -> ActionSnapshot(EvalActions.ERROR, emptyMap(), 0)
            question != null -> questionSnapshot(requireNotNull(question), categories.associate { it.id to it.name }, 1)
            else -> requestsSnapshot(requests, requestText, categories, today, case.language)
        }
        // 3. Lo mismo que guarda la app al enseñar una respuesta o una tarjeta.
        if (requests?.isNotEmpty() == true && requests.all { it is ParsedRequest.Ask }) {
            question = case.language.questions.resolve(requests.first() as ParsedRequest.Ask, requestText, categories, today)
        }
        val limit = (requests?.firstOrNull() as? ParsedRequest.SetLimit)?.categoryId ?: question?.takeIf { it.metric == QuestionMetric.LIMIT }?.categoryId
        limit?.let(memory::talkedAboutLimit)
        (requests?.singleOrNull() as? ParsedRequest.Ready)?.let { it.proposal as? AssistantProposal.CreateMovements }
            ?.let { memory.talkedAboutCard(it.drafts, saved = false) }
    }
    return ConversationResult(last, replies, asked)
}

/** Dato y categoría o palabras de una pregunta ya resuelta. */
private fun questionSnapshot(question: MovementQuestion, names: Map<String, String>, calls: Int) = ActionSnapshot(
    AssistantToolNames.ASK, compact("dato" to question.metric.wireName, "buscar_texto" to (question.text ?: question.categoryId?.let(names::get))), calls,
)

/** Acción y campos de unas peticiones ya tipadas; cuenta la primera, que es la que se atiende. */
internal fun requestsSnapshot(requests: List<ParsedRequest>, prompt: String, categories: List<Category>, today: LocalDate, language: AssistantLanguage): ActionSnapshot {
    val names = categories.associate { it.id to it.name }
    val first = requests.firstOrNull() ?: return ActionSnapshot(EvalActions.QUESTION, emptyMap(), 0)
    if (first is ParsedRequest.Ask) {
        return questionSnapshot(language.questions.resolve(first, prompt, categories, today), names, requests.size)
    }
    return ActionSnapshot(actionName(first), requestFields(first, names), requests.size)
}

/** Nombre de la herramienta que corresponde a una petición ya tipada. */
private fun actionName(request: ParsedRequest): String = when (request) {
    is ParsedRequest.Ready -> when (request.proposal) {
        is AssistantProposal.CreateMonthly -> AssistantToolNames.CREATE_MONTHLY
        is AssistantProposal.CreateCategory -> AssistantToolNames.CREATE_CATEGORY
        else -> AssistantToolNames.CREATE_MOVEMENTS
    }
    is ParsedRequest.Edit -> AssistantToolNames.EDIT_MOVEMENT
    is ParsedRequest.Delete -> AssistantToolNames.DELETE_MOVEMENT
    is ParsedRequest.DeleteMonthly -> AssistantToolNames.DELETE_MONTHLY
    is ParsedRequest.AdjustBalance -> AssistantToolNames.ADJUST_BALANCE
    is ParsedRequest.DeleteCategory -> AssistantToolNames.DELETE_CATEGORY
    is ParsedRequest.SetLimit, is ParsedRequest.RemoveLimit -> AssistantToolNames.SET_LIMIT
    is ParsedRequest.Ask -> AssistantToolNames.ASK
    ParsedRequest.Unusable -> EvalActions.UNUSABLE
}

/**
 * Convierte una petición tipada en campos de texto.
 *
 * Entradas: petición y nombres de categoría por identificador. Salida: mapa sin campos vacíos.
 */
private fun requestFields(request: ParsedRequest, names: Map<String, String>): Map<String, String> = when (request) {
    is ParsedRequest.Ready -> when (val proposal = request.proposal) {
        is AssistantProposal.CreateMovements -> movementFields(proposal, names)
        is AssistantProposal.CreateMonthly -> compact(
            "tipo" to typeText(proposal.draft.type),
            "importe" to canonicalAmount(proposal.draft.amountText),
            "dia_del_mes" to proposal.dayOfMonth.toString(),
            "categoria" to proposal.draft.categoryId?.let(names::get),
            "nota" to proposal.draft.description,
        )
        is AssistantProposal.CreateCategory -> compact("nombre" to proposal.name, "emoji" to proposal.emoji)
        else -> emptyMap()
    }
    is ParsedRequest.Edit -> queryFields(request.query) + changeFields(request.changes, names)
    is ParsedRequest.Delete -> queryFields(request.query) + compact("todos" to if (request.all) "sí" else null)
    is ParsedRequest.DeleteMonthly -> compact(
        "buscar_texto" to request.query.text,
        "buscar_importe" to request.query.amountText?.let(::canonicalAmount),
    )
    is ParsedRequest.AdjustBalance -> compact("saldo_real" to (if (request.negative) "-" else "") + canonicalAmount(request.targetText))
    is ParsedRequest.DeleteCategory -> compact("nombre" to request.name)
    // «cine» puede llegar como categoría o como texto: Luma prueba ambos, así que valen lo mismo.
    is ParsedRequest.Ask -> compact("dato" to request.metric?.wireName, "buscar_texto" to (request.category ?: request.text))
    is ParsedRequest.SetLimit -> compact("categoria" to request.categoryId?.let(names::get), "importe" to canonicalAmount(request.amountText))
    is ParsedRequest.RemoveLimit -> compact("categoria" to request.categoryId?.let(names::get), "quitar" to "sí")
    ParsedRequest.Unusable -> emptyMap()
}

/**
 * Campos de una creación de movimientos, ordenados por importe para no depender del orden del modelo.
 *
 * Entradas: propuesta y nombres de categoría. Salida: número de movimientos y `movN.campo`.
 */
private fun movementFields(proposal: AssistantProposal.CreateMovements, names: Map<String, String>): Map<String, String> {
    val sorted = proposal.drafts.sortedWith(compareBy({ amountOrNull(it.amountText) ?: BigDecimal.ZERO }, { it.type }))
    val fields = linkedMapOf(MOVEMENT_COUNT_FIELD to sorted.size.toString())
    sorted.forEachIndexed { index, draft ->
        val prefix = "mov${index + 1}."
        fields += compact(
            prefix + "tipo" to typeText(draft.type),
            prefix + "importe" to canonicalAmount(draft.amountText),
            prefix + "fecha" to dateText(draft.dateText),
            prefix + "categoria" to draft.categoryId?.let(names::get),
            prefix + "nota" to draft.description,
        )
    }
    return fields
}

/** Criterios de búsqueda de una edición o un borrado. */
private fun queryFields(query: MovementQuery): Map<String, String> = compact(
    "buscar_texto" to query.text,
    "buscar_fecha" to query.dateText?.let(::dateText),
    "buscar_importe" to query.amountText?.let(::canonicalAmount),
    "buscar_tipo" to query.type?.let(::typeText),
    "buscar_periodo" to query.period?.let { "${it.start}..${it.end}" },
)

/** Cambios de una edición; la categoría solo cuenta si se pide cambiarla. */
private fun changeFields(changes: MovementChanges, names: Map<String, String>): Map<String, String> = compact(
    "nuevo_tipo" to changes.type?.let(::typeText),
    "nuevo_importe" to changes.amountText?.let(::canonicalAmount),
    "nueva_fecha" to changes.dateText?.let(::dateText),
    "nueva_categoria" to if (changes.changeCategory) changes.categoryId?.let(names::get) else null,
    "nueva_nota" to changes.description,
)

/** Quita los pares sin valor para que «falta» y «vacío» signifiquen lo mismo. */
private fun compact(vararg pairs: Pair<String, String?>): Map<String, String> =
    pairs.mapNotNull { (key, value) -> value?.takeIf { it.isNotEmpty() }?.let { key to it } }.toMap()

/** Tipo de movimiento con el nombre que usan las herramientas. */
private fun typeText(type: TransactionType) = if (type == TransactionType.EXPENSE) "gasto" else "ingreso"

/** Una fecha ilegible llega vacía del parser; se marca para que no pase por «falta». */
private fun dateText(text: String) = text.ifEmpty { "(ilegible)" }

/** Lee un importe con coma decimal como decimal exacto; `null` si no es un número. */
private fun amountOrNull(text: String): BigDecimal? = runCatching { BigDecimal(text.replace(',', '.')) }.getOrNull()

/** Escribe un importe sin ceros sobrantes («12,50» → «12.5», «30,00» → «30») para comparar. */
fun canonicalAmount(text: String): String =
    amountOrNull(text)?.stripTrailingZeros()?.toPlainString() ?: text

/** Campos de texto libre: basta con que uno contenga al otro, sin acentos ni mayúsculas. */
private fun isFreeText(field: String) =
    field.endsWith("nota") || field.endsWith("buscar_texto")

/** Campos extra que el modelo puede añadir sin que se le pida: notas descriptivas. */
private fun isHarmlessExtra(field: String) = field.endsWith(".nota") || field == "nota"

/**
 * Compara una respuesta con la referencia del caso.
 *
 * Entradas: caso, respuesta del modelo (`null` si falló el motor), categorías y hoy.
 * Salida: [CaseScore] con el resultado y los campos que no coinciden.
 * Pasos: 1) acción distinta → fallo; 2) cada campo esperado debe coincidir salvo los opcionales
 * ausentes; 3) un campo que no se pidió cuenta como error salvo las notas; 4) sin errores es exacto.
 */
fun score(case: EvalCase, actual: ModelReply?, categories: List<Category>, today: LocalDate): CaseScore =
    compare(case, snapshot(case.reference, categories, today), snapshot(actual, categories, today))

/** Igual que [score], pero con lo que Luma propone tras contrastar la respuesta con la frase. */
fun scoreUnderstood(case: EvalCase, actual: ModelReply?, categories: List<Category>, today: LocalDate): CaseScore =
    compare(case, snapshot(case.reference, categories, today), understoodSnapshot(actual, case.prompt, categories, today, case.language))

/**
 * Puntúa un chat ya recorrido: la última respuesta del modelo y lo que Luma propone.
 *
 * Entradas: caso, resultado de [converse], categorías y hoy. Salida: puntuación del modelo y de Luma. Si
 * el último mensaje se entendió sin el modelo, las dos coinciden.
 */
fun scoreConversation(case: EvalCase, result: ConversationResult, categories: List<Category>, today: LocalDate): Pair<CaseScore, CaseScore> {
    val understood = compare(case, snapshot(case.reference, categories, today), result.understood)
    return (if (result.asked) score(case, result.replies.last(), categories, today) else understood) to understood
}

/** Compara la acción y los campos esperados con los obtenidos; los pasos están en [score]. */
internal fun compare(case: EvalCase, expected: ActionSnapshot, got: ActionSnapshot): CaseScore {
    // 1. Si la herramienta no es la esperada, los campos no importan.
    if (expected.action != got.action) {
        return CaseScore(
            EvalOutcome.FAIL, 0, expected.fields.size.coerceAtLeast(1),
            listOf(FieldMismatch("acción", expected.action, got.action)), expected, got,
        )
    }
    var matched = 0
    var total = 0
    val mismatches = mutableListOf<FieldMismatch>()
    val keys = (expected.fields.keys + got.fields.keys).filterNot { it in case.ignored }.sorted()
    for (key in keys) {
        val want = expected.fields[key]
        val have = got.fields[key]
        when {
            // 3. Campos que no se pidieron.
            want == null -> if (!isHarmlessExtra(key)) {
                total++
                mismatches += FieldMismatch(key, null, have)
            }
            // 2. Un opcional que falta no cuenta ni a favor ni en contra.
            have == null && key in case.optional -> Unit
            else -> {
                total++
                if (have != null && fieldMatches(key, want, have, case.accepted[key].orEmpty())) matched++
                else mismatches += FieldMismatch(key, want, have)
            }
        }
    }
    // 4. Una pregunta esperada y recibida no tiene campos y es exacta.
    val outcome = if (mismatches.isEmpty()) EvalOutcome.EXACT else EvalOutcome.PARTIAL
    return CaseScore(outcome, matched, total, mismatches, expected, got)
}

/**
 * Decide si un campo coincide.
 *
 * Pasos: 1) alternativas aceptadas; 2) emoji: cualquiera salvo el genérico; 3) texto libre por
 * contenido; 4) el resto, igual sin acentos ni mayúsculas.
 */
private fun fieldMatches(field: String, want: String, have: String, accepted: Set<String>): Boolean {
    val normalizedHave = normalize(have)
    return when {
        accepted.any { normalize(it) == normalizedHave } -> true
        field == "emoji" -> have != DEFAULT_CATEGORY_EMOJI
        isFreeText(field) -> normalize(want).let { normalizedHave.contains(it) || it.contains(normalizedHave) }
        else -> normalize(want) == normalizedHave
    }
}

package dev.okami.luma.assistant.eval

import dev.okami.luma.assistant.AssistantProposal
import dev.okami.luma.assistant.AssistantToolNames
import dev.okami.luma.assistant.DEFAULT_CATEGORY_EMOJI
import dev.okami.luma.assistant.ModelReply
import dev.okami.luma.assistant.MovementChanges
import dev.okami.luma.assistant.MovementQuery
import dev.okami.luma.assistant.ParsedRequest
import dev.okami.luma.assistant.QuestionResolver
import dev.okami.luma.assistant.RequestRefiner
import dev.okami.luma.assistant.ToolCallParser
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
}

/**
 * Caso de la batería: una frase y la respuesta que daría un modelo perfecto.
 *
 * [reference] es la llamada a herramienta ideal (o un texto si lo correcto es preguntar). No se
 * compara su JSON, sino lo que Luma entiende de ella tras [ToolCallParser], así que un `"12.50"` y
 * un `12.5` valen lo mismo. [optional] son campos que pueden faltar sin penalizar (si aparecen,
 * deben acertar), [ignored] no se miran y [accepted] admite valores alternativos por campo.
 */
data class EvalCase(
    val id: String,
    val feature: EvalFeature,
    val prompt: String,
    val reference: ModelReply,
    val optional: Set<String> = emptySet(),
    val ignored: Set<String> = emptySet(),
    val accepted: Map<String, Set<String>> = emptyMap(),
)

/** Acción reconocida en una respuesta, aplanada a campos de texto comparables. */
data class ActionSnapshot(val action: String, val fields: Map<String, String>, val calls: Int)

/** Resultado de un caso: exacto, parcial (acción correcta con algún campo mal) o fallo. */
enum class EvalOutcome { EXACT, PARTIAL, FAIL }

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
)

/** Nombres de acción que no son herramientas. */
object EvalActions {
    const val QUESTION = "(pregunta)"
    const val UNUSABLE = "(inutilizable)"
    const val ERROR = "(error)"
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
    val parsed = calls.map { ToolCallParser.parse(it.name, it.arguments, categories, today) }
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
    return ActionSnapshot(calls[index].name, requestFields(first, names), calls.size)
}

/**
 * Aplana lo que Luma acaba proponiendo: la respuesta del modelo tras [RequestRefiner].
 *
 * Entradas: respuesta (o `null` si el motor falló), frase, categorías y hoy. Salida: acción y campos.
 * Las preguntas se comparan ya resueltas, con el dato y la categoría que se consultarían. Si no hay nada
 * que proponer, la app pregunta.
 */
fun understoodSnapshot(reply: ModelReply?, prompt: String, categories: List<Category>, today: LocalDate): ActionSnapshot {
    if (reply == null) return ActionSnapshot(EvalActions.ERROR, emptyMap(), 0)
    return requestsSnapshot(RequestRefiner.refine(reply, prompt, categories, today).requests, prompt, categories, today)
}

/** Acción y campos de unas peticiones ya tipadas; cuenta la primera, que es la que se atiende. */
internal fun requestsSnapshot(requests: List<ParsedRequest>, prompt: String, categories: List<Category>, today: LocalDate): ActionSnapshot {
    val names = categories.associate { it.id to it.name }
    val first = requests.firstOrNull() ?: return ActionSnapshot(EvalActions.QUESTION, emptyMap(), 0)
    if (first is ParsedRequest.Ask) {
        val question = QuestionResolver.resolve(first, prompt, categories, today)
        return ActionSnapshot(AssistantToolNames.ASK, compact(
            "dato" to question.metric.wireName, "buscar_texto" to (question.text ?: question.categoryId?.let(names::get)),
        ), requests.size)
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
    compare(case, snapshot(case.reference, categories, today), understoodSnapshot(actual, case.prompt, categories, today))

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

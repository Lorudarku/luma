package dev.okami.luma.assistant

import dev.okami.luma.domain.model.Category
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

/**
 * Nombre inglés de cada herramienta y el que usa Luma por dentro.
 *
 * El modelo acierta más si las herramientas van en el idioma del mensaje; [canonicalCall] deshace la
 * traducción nada más recibir la respuesta, así que el resto de Luma solo conoce [AssistantToolNames].
 */
private val TOOLS = mapOf(
    "add_transactions" to AssistantToolNames.CREATE_MOVEMENTS,
    "add_monthly_payment" to AssistantToolNames.CREATE_MONTHLY,
    "edit_transaction" to AssistantToolNames.EDIT_MOVEMENT,
    "delete_transaction" to AssistantToolNames.DELETE_MOVEMENT,
    "adjust_balance" to AssistantToolNames.ADJUST_BALANCE,
    "delete_monthly_payment" to AssistantToolNames.DELETE_MONTHLY,
    "create_category" to AssistantToolNames.CREATE_CATEGORY,
    "delete_category" to AssistantToolNames.DELETE_CATEGORY,
    "category_limit" to AssistantToolNames.SET_LIMIT,
    "ask_records" to AssistantToolNames.ASK,
)

/**
 * Argumentos en inglés y su nombre interno.
 *
 * El tipo se llama «kind»: la plantilla de Gemma se salta los argumentos que se llaman igual que una palabra de
 * JSON Schema («type»), y el modelo no llega a verlos.
 */
private val ARGUMENTS = mapOf(
    "transactions" to "movimientos", "date" to "fecha", "kind" to "tipo", "type" to "tipo", "amount" to "importe", "category" to "categoria", "note" to "nota",
    "day_of_month" to "dia_del_mes", "real_balance" to "saldo_real", "name" to "nombre", "remove" to "quitar", "all" to "todos", "metric" to "dato",
    "search_text" to "buscar_texto", "search_date" to "buscar_fecha", "search_amount" to "buscar_importe", "search_kind" to "buscar_tipo",
    "new_kind" to "nuevo_tipo", "new_amount" to "nuevo_importe", "new_date" to "nueva_fecha", "new_category" to "nueva_categoria", "new_note" to "nueva_nota",
)

/** Datos que se pueden consultar, con su nombre en inglés. */
private val METRICS = linkedMapOf(
    "spent" to QuestionMetric.SPENT, "received" to QuestionMetric.RECEIVED, "left_over" to QuestionMetric.LEFT_OVER,
    "current_balance" to QuestionMetric.BALANCE_NOW, "largest_expense" to QuestionMetric.LARGEST, "by_category" to QuestionMetric.BY_CATEGORY,
    "latest" to QuestionMetric.LATEST, "limit" to QuestionMetric.LIMIT,
)

/**
 * Pasa una llamada del modelo a los nombres internos de Luma.
 *
 * Entrada: llamada con nombres en inglés o ya internos. Salida: la misma con los nombres de
 * [AssistantToolNames]; una herramienta que no está en la lista se deja como está.
 * Pasos: 1) nombre de la herramienta; 2) argumentos, también dentro de la lista de movimientos; 3) el dato
 * que se consulta. Los tipos y las fechas los entiende [ToolCallParser] en los dos idiomas.
 */
fun canonicalCall(call: ToolCallRequest): ToolCallRequest {
    // 1. Las llamadas en español no se tocan; el modelo confunde a veces singular y plural («add_transaction»).
    val name = TOOLS[call.name] ?: TOOLS[call.name + "s"] ?: TOOLS[call.name.removeSuffix("s")] ?: return call
    // 2-3. Los nombres desconocidos se conservan y el parser los ignora.
    val arguments = canonicalNames(call.arguments).toMutableMap()
    (arguments["dato"] as? String)?.let { wanted -> METRICS[normalize(wanted)]?.let { arguments["dato"] = it.wireName } }
    // «by_category» como categoría es el dato repetido, no algo que buscar.
    if (name == AssistantToolNames.ASK) listOf("categoria", "buscar_texto").forEach { key -> if (arguments[key]?.toString()?.let(::normalize) in METRICS) arguments.remove(key) }
    return ToolCallRequest(name, arguments)
}

/** Traduce las claves de un objeto y de los objetos que contiene. */
private fun canonicalNames(fields: Map<*, *>): Map<String, Any?> =
    fields.entries.associate { (key, value) -> (ARGUMENTS[key] ?: key.toString()) to canonicalValue(value) }

/** Recorre listas y objetos; los demás valores quedan igual. */
private fun canonicalValue(value: Any?): Any? = when (value) {
    is Map<*, *> -> canonicalNames(value)
    is List<*> -> value.map(::canonicalValue)
    else -> value
}

/**
 * Versión inglesa de [assistantToolSchemas]: las mismas diez herramientas, con el mismo tamaño.
 *
 * Entrada: nombres de las categorías del usuario. Salida: descripciones JSON en el orden en que se registran.
 * Pasos: 1) fragmentos comunes; 2) una descripción por herramienta.
 */
internal fun englishToolSchemas(categoryNames: List<String>): List<String> {
    // 1. Fragmentos compartidos y breves; las categorías las escribe el usuario, así que se escapan.
    val category = if (categoryNames.isEmpty()) """{"type": "string"}""" else """{"type": "string", "enum": [${quoted(categoryNames)}]}"""
    val text = """{"type": "string"}"""
    val kind = """{"type": "string", "enum": ["expense", "income"]}"""
    val amount = """{"type": "string", "description": "Exact amount the user said, with a decimal point"}"""
    val date = """{"type": "string", "description": "YYYY-MM-DD"}"""
    val search = """"search_text": {"type": "string", "description": "Words that describe it, e.g. cinema"},
           "search_date": $date, "search_amount": $text, "search_kind": $kind"""
    // 2. Crear varios, crear mensual, corregir, borrar, borrar mensual, ajustar el saldo, categorías y consultas.
    return listOf(
        """
        {"name": "add_transactions", "description": "Records new expenses or income, all in one call.",
         "parameters": {"type": "object", "required": ["transactions"], "properties": {
           "date": $date,
           "transactions": {"type": "array", "items": {"type": "object", "required": ["kind", "amount", "category"], "properties": {
             "kind": $kind, "amount": $amount, "category": $category, "note": $text,
             "date": {"type": "string", "description": "Only if this transaction has a different date"}}}}}}}
        """.trimIndent(),
        """
        {"name": "add_monthly_payment", "description": "Creates an expense or income that repeats every month.",
         "parameters": {"type": "object", "required": ["kind", "amount", "day_of_month", "category"], "properties": {
           "kind": $kind, "amount": $amount, "day_of_month": {"type": "integer"}, "category": $category, "note": $text}}}
        """.trimIndent(),
        """
        {"name": "edit_transaction", "description": "Corrects a saved transaction: how to find it and only what changes.",
         "parameters": {"type": "object", "properties": {$search,
           "new_kind": $kind, "new_amount": $text, "new_date": $date, "new_category": $text, "new_note": $text}}}
        """.trimIndent(),
        """
        {"name": "delete_transaction", "description": "Deletes one or more saved transactions.",
         "parameters": {"type": "object", "properties": {$search,
           "all": {"type": "boolean", "description": "true to delete every match"}}}}
        """.trimIndent(),
        """
        {"name": "delete_monthly_payment", "description": "Removes a monthly expense or income.",
         "parameters": {"type": "object", "properties": {"search_text": $text, "search_amount": $text}}}
        """.trimIndent(),
        """
        {"name": "adjust_balance", "description": "Matches Luma to the money the user really has.",
         "parameters": {"type": "object", "required": ["real_balance"], "properties": {"real_balance": $amount}}}
        """.trimIndent(),
        """
        {"name": "create_category", "description": "Creates a new category.",
         "parameters": {"type": "object", "required": ["name", "emoji"], "properties": {"name": $text, "emoji": $text}}}
        """.trimIndent(),
        """
        {"name": "delete_category", "description": "Deletes a category.",
         "parameters": {"type": "object", "required": ["name"], "properties": {"name": $text}}}
        """.trimIndent(),
        """
        {"name": "category_limit", "description": "Sets, changes or removes the most to spend per month in a category.",
         "parameters": {"type": "object", "required": ["category"], "properties": {"category": $text, "amount": $text, "remove": {"type": "boolean"}}}}
        """.trimIndent(),
        """
        {"name": "ask_records", "description": "Answers questions about what is saved.",
         "parameters": {"type": "object", "required": ["metric"], "properties": {
           "metric": {"type": "string", "enum": [${quoted(METRICS.keys)}]}, "category": $text,
           "search_text": {"type": "string", "description": "Shop or thing they name, e.g. petrol"}}}}
        """.trimIndent(),
    )
}

/** Textos entre comillas y separados por comas, listos para una lista JSON. */
private fun quoted(names: Collection<String>): String =
    names.joinToString(", ") { "\"" + it.replace("\\", "\\\\").replace("\"", "\\\"") + "\"" }

/** Días de calendario que se escriben en el prompt para que el modelo no tenga que calcular fechas. */
private const val CALENDAR_DAYS = 7L

/**
 * Versión inglesa de [buildAssistantInstructions], con las mismas reglas y sin importes ni movimientos.
 *
 * Entradas: hoy y catálogo de categorías. Salida: instrucción de sistema en inglés.
 * Pasos: 1) la última semana, con el nombre de cada día; 2) categorías; 3) reglas de salida.
 */
internal fun englishInstructions(today: LocalDate, categories: List<Category>): String {
    // 1. Las fechas van ya resueltas: los modelos pequeños fallan al restar días.
    val calendar = (0 until CALENDAR_DAYS).joinToString(", ") { offset ->
        val day = today.minusDays(offset)
        val label = when (offset) {
            0L -> "today"
            1L -> "yesterday"
            else -> day.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.UK)
        }
        "$label $day"
    }
    // 2. Solo nombres: el modelo elige uno y la app lo resuelve a su identificador.
    val categoryNames = categories.joinToString(", ") { it.name }.ifEmpty { "none" }
    // 3. Reglas cortas: una sola llamada, formato fijo y preguntar antes que inventar.
    return """
        You are the assistant in Luma, a spending app. You turn each message into one tool call.
        Dates: $calendar. "The Nth" is this month. No date means today.
        Euros. Categories: $categoryNames.
        Rules:
        - Several transactions: a single call to add_transactions.
        - Income is money coming in (salary, someone paid me, refund, I sold something); expense is money going out.
        - Copy each amount exactly, with a decimal point; never make one up.
        - Something that repeats every month: add_monthly_payment; to stop it: delete_monthly_payment.
        - Correct or delete something saved: edit_transaction or delete_transaction with the words that describe it.
        - "Delete all of today's expenses": delete_transaction with all=true, search_date and search_kind, without search_text.
        - An expense or income uses a category from the list. create_category only if they say to create or add a category (short name and one emoji).
        - Limit, cap, budget or not spending more than X on a category: category_limit. It is not an expense.
        - If they say how much money they really have: adjust_balance with that balance.
        - If they ask about what is saved (how much, on what, which, when): ask_records. Never answer with figures yourself.
        - If the amount is missing or it is not a request for Luma, ask in English without tools.
    """.trimIndent()
}

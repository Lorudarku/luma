package dev.okami.luma.assistant

import dev.okami.luma.domain.model.Category
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

/** Nombres de las herramientas que el modelo puede pedir; la app decide si las ejecuta. */
object AssistantToolNames {
    const val CREATE_MOVEMENTS = "crear_movimientos"
    const val CREATE_MONTHLY = "crear_pago_mensual"
    const val EDIT_MOVEMENT = "editar_movimiento"
    const val DELETE_MOVEMENT = "borrar_movimiento"
    const val ADJUST_BALANCE = "ajustar_saldo"
    const val DELETE_MONTHLY = "borrar_pago_mensual"
    const val CREATE_CATEGORY = "crear_categoria"
    const val DELETE_CATEGORY = "borrar_categoria"
    const val SET_LIMIT = "limite_categoria"
    const val ASK = "consultar"
}

/**
 * Límite de tokens de toda la conversación con el que el modelo es fiable en GPU.
 *
 * Medido con la batería de evaluación en un Xiaomi (GPU Adreno): con Gemma 4 E2B en GPU las
 * respuestas se corrompen en cuanto el contexto pasa de unos 2.048 tokens (números y fechas con
 * cifras perdidas), aunque se pida un contexto mayor; en CPU no ocurre. Por eso las instrucciones
 * y las herramientas se mantienen muy por debajo (unos 1.400 tokens) y el motor empieza un tema
 * nuevo antes de acercarse a este límite. Es un límite del modelo en GPU, no de un teléfono concreto.
 */
const val GPU_SAFE_CONTEXT_TOKENS = 2048

/**
 * Descripciones de herramientas en el formato OpenAPI que espera el motor local.
 *
 * Son diez y muy cortas a propósito: todo el prompt debe caber holgado por debajo de
 * [GPU_SAFE_CONTEXT_TOKENS]. Lo común (calendario y lista de categorías) va una sola vez en las
 * instrucciones; solo las dos herramientas de alta llevan la lista cerrada de categorías, porque
 * sin ella el modelo tiende a crear una categoría en vez de registrar el gasto. Los importes se
 * piden como texto para no pasar nunca por coma flotante.
 *
 * Entradas: hoy (se conserva por compatibilidad; las fechas resueltas van en las instrucciones) y
 * nombres de las categorías del usuario.
 * Salida: descripciones JSON en el orden en que se registran en el motor.
 * Pasos: 1) fragmentos comunes; 2) una descripción por herramienta.
 * El ajuste de saldo solo recibe el saldo real: la diferencia la calcula Luma, nunca el modelo.
 * En las consultas solo dice qué dato se pide: el periodo y las cifras también los pone Luma.
 */
@Suppress("UNUSED_PARAMETER") // today: las fechas resueltas van en las instrucciones.
fun assistantToolSchemas(today: LocalDate, categoryNames: List<String>): List<String> {
    // 1. Fragmentos compartidos y breves. Comillas y barras se escapan: las categorías las escribe el usuario.
    val categories = categoryNames.joinToString(", ") { "\"" + it.replace("\\", "\\\\").replace("\"", "\\\"") + "\"" }
    val category = if (categoryNames.isEmpty()) """{"type": "string"}""" else """{"type": "string", "enum": [$categories]}"""
    val text = """{"type": "string"}"""
    val type = """{"type": "string", "enum": ["gasto", "ingreso"]}"""
    val amount = """{"type": "string", "description": "Importe exacto del usuario, con punto decimal"}"""
    val date = """{"type": "string", "description": "AAAA-MM-DD"}"""
    val search = """"buscar_texto": {"type": "string", "description": "Palabras que lo describen, p. ej. cine"},
           "buscar_fecha": $date, "buscar_importe": $text, "buscar_tipo": $type"""
    val metrics = QuestionMetric.entries.joinToString(", ") { "\"" + it.wireName + "\"" }
    // 2. Crear varios, crear mensual, corregir, borrar, borrar mensual, ajustar el saldo, categorías y consultas.
    return listOf(
        """
        {"name": "${AssistantToolNames.CREATE_MOVEMENTS}", "description": "Registra gastos o ingresos nuevos, todos en una llamada.",
         "parameters": {"type": "object", "required": ["movimientos"], "properties": {
           "fecha": $date,
           "movimientos": {"type": "array", "items": {"type": "object", "required": ["tipo", "importe", "categoria"], "properties": {
             "tipo": $type, "importe": $amount, "categoria": $category, "nota": $text,
             "fecha": {"type": "string", "description": "Solo si este movimiento tiene otra fecha"}}}}}}}
        """.trimIndent(),
        """
        {"name": "${AssistantToolNames.CREATE_MONTHLY}", "description": "Crea un gasto o ingreso que se repite cada mes.",
         "parameters": {"type": "object", "required": ["tipo", "importe", "dia_del_mes", "categoria"], "properties": {
           "tipo": $type, "importe": $amount, "dia_del_mes": {"type": "integer"}, "categoria": $category, "nota": $text}}}
        """.trimIndent(),
        """
        {"name": "${AssistantToolNames.EDIT_MOVEMENT}", "description": "Corrige un movimiento guardado: cómo encontrarlo y solo lo que cambia.",
         "parameters": {"type": "object", "properties": {$search,
           "nuevo_tipo": $type, "nuevo_importe": $text, "nueva_fecha": $date, "nueva_categoria": $text, "nueva_nota": $text}}}
        """.trimIndent(),
        """
        {"name": "${AssistantToolNames.DELETE_MOVEMENT}", "description": "Borra uno o varios movimientos guardados.",
         "parameters": {"type": "object", "properties": {$search,
           "todos": {"type": "boolean", "description": "true para borrar todos los que cumplen"}}}}
        """.trimIndent(),
        """
        {"name": "${AssistantToolNames.DELETE_MONTHLY}", "description": "Elimina un gasto o ingreso mensual.",
         "parameters": {"type": "object", "properties": {"buscar_texto": $text, "buscar_importe": $text}}}
        """.trimIndent(),
        """
        {"name": "${AssistantToolNames.ADJUST_BALANCE}", "description": "Cuadra Luma con el dinero real del usuario.",
         "parameters": {"type": "object", "required": ["saldo_real"], "properties": {"saldo_real": $amount}}}
        """.trimIndent(),
        """
        {"name": "${AssistantToolNames.CREATE_CATEGORY}", "description": "Crea una categoría nueva.",
         "parameters": {"type": "object", "required": ["nombre", "emoji"], "properties": {"nombre": $text, "emoji": $text}}}
        """.trimIndent(),
        """
        {"name": "${AssistantToolNames.DELETE_CATEGORY}", "description": "Elimina una categoría.",
         "parameters": {"type": "object", "required": ["nombre"], "properties": {"nombre": $text}}}
        """.trimIndent(),
        """
        {"name": "${AssistantToolNames.SET_LIMIT}", "description": "Pone, cambia o quita el gasto máximo al mes de una categoría.",
         "parameters": {"type": "object", "required": ["categoria"], "properties": {"categoria": $text, "importe": $text, "quitar": {"type": "boolean"}}}}
        """.trimIndent(),
        """
        {"name": "${AssistantToolNames.ASK}", "description": "Responde preguntas sobre lo guardado.",
         "parameters": {"type": "object", "required": ["dato"], "properties": {
           "dato": {"type": "string", "enum": [$metrics]}, "categoria": $text,
           "buscar_texto": {"type": "string", "description": "Comercio o cosa que nombra, p. ej. gasolina"}}}}
        """.trimIndent(),
    )
}

/** Días de calendario que se escriben en el prompt para que el modelo no tenga que calcular fechas. */
private const val PROMPT_CALENDAR_DAYS = 7L

/**
 * Construye las instrucciones de sistema con el contexto mínimo: fecha, calendario cercano y
 * categorías del usuario. No incluye importes ni movimientos guardados.
 *
 * Entradas: fecha de hoy y catálogo de categorías.
 * Salida: texto en español para la instrucción de sistema del modelo, breve para que el prompt
 * quede por debajo de [GPU_SAFE_CONTEXT_TOKENS].
 * Pasos: 1) fecha y semana recientes con su día; 2) categorías; 3) reglas de salida.
 */
fun buildAssistantInstructions(today: LocalDate, categories: List<Category>): String {
    val spanish = Locale.forLanguageTag("es-ES")
    // 1. Los modelos pequeños fallan al restar días: se les da la última semana ya resuelta.
    val calendar = (0 until PROMPT_CALENDAR_DAYS).joinToString(", ") { offset ->
        val day = today.minusDays(offset)
        val label = when (offset) {
            0L -> "hoy"
            1L -> "ayer"
            2L -> "anteayer " + day.dayOfWeek.getDisplayName(TextStyle.FULL, spanish)
            else -> day.dayOfWeek.getDisplayName(TextStyle.FULL, spanish)
        }
        "$label $day"
    }
    // 2. Solo nombres: el modelo elige uno y la app lo resuelve a su identificador.
    val categoryNames = categories.joinToString(", ") { it.name }.ifEmpty { "ninguna" }
    // 3. Reglas cortas: una sola llamada, formato fijo y preguntar antes que inventar.
    return """
        Eres el asistente de Luma, app de gastos. Conviertes cada mensaje en una llamada a herramienta.
        Fechas: $calendar. «El día N» es de este mes. Sin fecha, hoy.
        Euros. Categorías: $categoryNames.
        Reglas:
        - Varios movimientos: una sola llamada a ${AssistantToolNames.CREATE_MOVEMENTS}.
        - Ingreso es dinero que entra (nómina, me pagaron, devolución, vendí); gasto, el que sale.
        - Copia cada importe tal cual, con punto decimal; nunca lo inventes.
        - Lo que se repite cada mes: ${AssistantToolNames.CREATE_MONTHLY}; quitarlo: ${AssistantToolNames.DELETE_MONTHLY}.
        - Corregir o borrar algo guardado: ${AssistantToolNames.EDIT_MOVEMENT} o ${AssistantToolNames.DELETE_MOVEMENT} con las palabras que lo describen.
        - «Borra todos los gastos de hoy»: ${AssistantToolNames.DELETE_MOVEMENT} con todos=true, buscar_fecha y buscar_tipo, sin buscar_texto.
        - Un gasto o ingreso usa una categoría de la lista. ${AssistantToolNames.CREATE_CATEGORY} solo si dice «crea» o «añade» una categoría (nombre corto y un emoji).
        - Límite, tope, presupuesto o no gastar más de X en una categoría: ${AssistantToolNames.SET_LIMIT}. No es un gasto.
        - Si dice cuánto dinero tiene de verdad: ${AssistantToolNames.ADJUST_BALANCE} con ese saldo.
        - Si pregunta por lo guardado (cuánto, en qué, cuál, cuándo): ${AssistantToolNames.ASK}. Nunca contestes tú con cifras.
        - Si falta el importe o no es una petición de Luma, pregunta en español sin herramientas.
    """.trimIndent()
}

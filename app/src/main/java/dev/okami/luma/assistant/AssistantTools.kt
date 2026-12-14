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
}

/**
 * Descripciones de herramientas en el formato OpenAPI que espera el motor local.
 *
 * Son cinco y cortas a propósito: con pocas herramientas el prompt cabe holgado y el modelo
 * pequeño se equivoca menos. Los importes se piden como texto para no pasar nunca por coma
 * flotante. Las categorías van como lista cerrada, así la decodificación restringida solo
 * admite nombres que existen, y las fechas llevan hoy y ayer ya resueltos.
 *
 * Entradas: hoy y nombres de las categorías del usuario.
 * Salida: descripciones JSON en el orden en que se registran en el motor.
 * Pasos: 1) fragmentos comunes; 2) una descripción por herramienta.
 * El ajuste de saldo solo recibe el saldo real: la diferencia la calcula Luma, nunca el modelo.
 */
fun assistantToolSchemas(today: LocalDate, categoryNames: List<String>): List<String> {
    // 1. Comillas y barras se escapan: los nombres de categoría los escribe el usuario.
    val categories = categoryNames.joinToString(", ") { "\"" + it.replace("\\", "\\\\").replace("\"", "\\\"") + "\"" }
    val category = if (categoryNames.isEmpty()) """{"type": "string"}"""
    else """{"type": "string", "enum": [$categories], "description": "La categoría que mejor encaja"}"""
    val date = """{"type": "string", "description": "AAAA-MM-DD. Hoy es $today y ayer ${today.minusDays(1)}"}"""
    val search = """
        "buscar_texto": {"type": "string", "description": "Palabras de la nota o categoría del movimiento, p. ej. cine"},
        "buscar_fecha": $date,
        "buscar_importe": {"type": "string", "description": "Importe actual, si lo dice"}"""
    // 2. Crear varios, crear mensual, corregir, borrar y ajustar el saldo.
    return listOf(
        """
        {"name": "${AssistantToolNames.CREATE_MOVEMENTS}",
         "description": "Registra uno o varios gastos o ingresos nuevos. Todos los del mensaje van en una sola llamada.",
         "parameters": {"type": "object", "required": ["fecha", "movimientos"], "properties": {
           "fecha": $date,
           "movimientos": {"type": "array", "items": {"type": "object", "required": ["tipo", "importe", "categoria"], "properties": {
             "tipo": {"type": "string", "enum": ["gasto", "ingreso"]},
             "importe": {"type": "string", "description": "La cantidad exacta que dice el usuario para este movimiento, con punto decimal"},
             "fecha": {"type": "string", "description": "AAAA-MM-DD, solo si este movimiento tiene otra fecha (p. ej. dice hoy para uno y ayer para otro)"},
             "categoria": $category,
             "nota": {"type": "string", "description": "Concepto breve, p. ej. Mercadona"}}}}}}}
        """.trimIndent(),
        """
        {"name": "${AssistantToolNames.CREATE_MONTHLY}",
         "description": "Crea un gasto que se repite cada mes, como un alquiler o una suscripción.",
         "parameters": {"type": "object", "required": ["importe", "dia_del_mes", "categoria"], "properties": {
           "importe": {"type": "string", "description": "La cantidad exacta que dice el usuario, con punto decimal"},
           "dia_del_mes": {"type": "integer", "description": "Día del mes del cargo, de 1 a 31"},
           "categoria": $category,
           "nota": {"type": "string", "description": "Concepto, p. ej. Netflix"}}}}
        """.trimIndent(),
        """
        {"name": "${AssistantToolNames.EDIT_MOVEMENT}",
         "description": "Corrige un movimiento ya guardado. Indica cómo encontrarlo y solo los campos que cambian.",
         "parameters": {"type": "object", "properties": {$search,
           "nuevo_tipo": {"type": "string", "enum": ["gasto", "ingreso"]},
           "nuevo_importe": {"type": "string"},
           "nueva_fecha": $date,
           "nueva_categoria": $category,
           "nueva_nota": {"type": "string"}}}}
        """.trimIndent(),
        """
        {"name": "${AssistantToolNames.DELETE_MOVEMENT}",
         "description": "Borra un movimiento ya guardado. Indica cómo encontrarlo.",
         "parameters": {"type": "object", "properties": {$search}}}
        """.trimIndent(),
        """
        {"name": "${AssistantToolNames.ADJUST_BALANCE}",
         "description": "Cuadra el dinero de Luma con el que el usuario tiene de verdad. Luma calcula la diferencia y crea el movimiento de ajuste.",
         "parameters": {"type": "object", "required": ["saldo_real"], "properties": {
           "saldo_real": {"type": "string", "description": "El dinero que el usuario dice tener de verdad, no el que muestra Luma, con punto decimal"}}}}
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
 * Salida: texto en español para la instrucción de sistema del modelo.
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
            else -> day.dayOfWeek.getDisplayName(TextStyle.FULL, spanish)
        }
        "$label $day"
    }
    // 2. Solo nombres: el modelo elige uno y la app lo resuelve a su identificador.
    val categoryNames = categories.joinToString(", ") { it.name }.ifEmpty { "ninguna" }
    // 3. Reglas cortas: una sola llamada, formato fijo y preguntar antes que inventar.
    return """
        Eres el asistente de Luma, una app de gastos personales. Conviertes cada mensaje del usuario en una llamada a herramienta.
        Hoy es ${today.dayOfWeek.getDisplayName(TextStyle.FULL, spanish)} $today. Días recientes: $calendar.
        Moneda: euros. Categorías: $categoryNames.
        Reglas:
        - Si el mensaje tiene varios movimientos, usa una única llamada a ${AssistantToolNames.CREATE_MOVEMENTS} con todos.
        - Gasto es dinero que sale; ingreso es dinero que entra (nómina, me pagaron, me ingresaron, devolución).
        - Copia cada importe tal cual lo dice el usuario, con punto decimal y sin símbolo ni separador de miles. Nunca lo cambies ni lo inventes.
        - Fecha AAAA-MM-DD: si dice ayer, anteayer o un día de la semana, copia esa fecha de los días recientes; si no dice nada, hoy. Una fecha dicha vale para todos los movimientos del mensaje.
        - Cada movimiento lleva la categoría de la lista que mejor encaje.
        - Para corregir o borrar algo ya guardado usa ${AssistantToolNames.EDIT_MOVEMENT} o ${AssistantToolNames.DELETE_MOVEMENT} con las palabras que lo describen, aunque no sepas la fecha: Luma lo busca y el usuario elige.
        - Si el usuario dice cuánto dinero tiene de verdad y quiere que Luma cuadre, usa ${AssistantToolNames.ADJUST_BALANCE} con ese saldo real. No calcules la diferencia: Luma la calcula.
        - Si falta el importe o no entiendes la petición, contesta con una pregunta corta en español sin llamar a herramientas.
        - No inventes datos.
    """.trimIndent()
}

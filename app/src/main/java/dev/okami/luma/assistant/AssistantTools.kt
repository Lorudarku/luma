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
}

/**
 * Descripciones de herramientas en el formato OpenAPI que espera el motor local.
 *
 * Son ocho y cortas a propósito: con pocas herramientas el prompt cabe holgado y el modelo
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
        "buscar_importe": {"type": "string", "description": "Importe actual, si lo dice"},
        "buscar_tipo": {"type": "string", "enum": ["gasto", "ingreso"], "description": "Solo si dice gastos o ingresos"}"""
    // 2. Crear varios, crear mensual, corregir, borrar, borrar mensual, ajustar el saldo y gestionar categorías.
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
         "description": "Crea un gasto o un ingreso que se repite cada mes, como un alquiler, una suscripción o una nómina.",
         "parameters": {"type": "object", "required": ["tipo", "importe", "dia_del_mes", "categoria"], "properties": {
           "tipo": {"type": "string", "enum": ["gasto", "ingreso"]},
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
         "description": "Borra uno o varios movimientos ya guardados. Indica cómo encontrarlos.",
         "parameters": {"type": "object", "properties": {$search,
           "todos": {"type": "boolean", "description": "true si pide borrar todos los que cumplen, p. ej. todos los gastos de hoy"}}}}
        """.trimIndent(),
        """
        {"name": "${AssistantToolNames.DELETE_MONTHLY}",
         "description": "Elimina un gasto o ingreso mensual (una regla que se repite cada mes), por ejemplo si se creó por error.",
         "parameters": {"type": "object", "properties": {
           "buscar_texto": {"type": "string", "description": "Palabras de la nota o categoría del mensual, p. ej. Netflix"},
           "buscar_importe": {"type": "string", "description": "Importe del mensual, si lo dice"}}}}
        """.trimIndent(),
        """
        {"name": "${AssistantToolNames.ADJUST_BALANCE}",
         "description": "Cuadra el dinero de Luma con el que el usuario tiene de verdad. Luma calcula la diferencia y crea el movimiento de ajuste.",
         "parameters": {"type": "object", "required": ["saldo_real"], "properties": {
           "saldo_real": {"type": "string", "description": "El dinero que el usuario dice tener de verdad, no el que muestra Luma, con punto decimal"}}}}
        """.trimIndent(),
        """
        {"name": "${AssistantToolNames.CREATE_CATEGORY}",
         "description": "Crea una categoría nueva para clasificar gastos o ingresos.",
         "parameters": {"type": "object", "required": ["nombre", "emoji"], "properties": {
           "nombre": {"type": "string", "description": "Nombre corto con mayúscula inicial, p. ej. Pan"},
           "emoji": {"type": "string", "description": "Un solo emoji que la represente, p. ej. 🍞"}}}}
        """.trimIndent(),
        """
        {"name": "${AssistantToolNames.DELETE_CATEGORY}",
         "description": "Elimina una categoría existente. Sus movimientos se conservan sin categoría.",
         "parameters": {"type": "object", "required": ["nombre"], "properties": {
           "nombre": {"type": "string", "description": "Nombre de la categoría que quiere eliminar"}}}}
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
        - Fecha AAAA-MM-DD: si dice ayer, anteayer o un día de la semana, copia esa fecha de los días recientes; si dice «el día N» sin mes, es ese día de este mes ($today tiene el mes actual); si no dice nada, hoy. Una fecha dicha vale para todos los movimientos del mensaje.
        - Cada movimiento lleva la categoría de la lista que mejor encaje.
        - Para algo que se repite cada mes (alquiler, suscripción, nómina) usa ${AssistantToolNames.CREATE_MONTHLY} con su tipo, y para quitar uno de esos ${AssistantToolNames.DELETE_MONTHLY}.
        - Para borrar varios a la vez («borra todos los gastos de hoy», «elimina los gastos del día 14») usa una sola llamada a ${AssistantToolNames.DELETE_MOVEMENT} con todos=true, la fecha y el tipo, sin buscar_texto.
        - Para corregir o borrar algo ya guardado usa ${AssistantToolNames.EDIT_MOVEMENT} o ${AssistantToolNames.DELETE_MOVEMENT} con las palabras que lo describen, aunque no sepas la fecha: Luma lo busca y el usuario elige.
        - Para crear una categoría usa ${AssistantToolNames.CREATE_CATEGORY} con un nombre corto y un emoji que la represente; para quitarla, ${AssistantToolNames.DELETE_CATEGORY}. Crear una categoría no registra ningún gasto.
        - Si el usuario dice cuánto dinero tiene de verdad y quiere que Luma cuadre, usa ${AssistantToolNames.ADJUST_BALANCE} con ese saldo real. No calcules la diferencia: Luma la calcula.
        - Si falta el importe o no entiendes la petición, contesta con una pregunta corta en español sin llamar a herramientas.
        - No inventes datos.
    """.trimIndent()
}

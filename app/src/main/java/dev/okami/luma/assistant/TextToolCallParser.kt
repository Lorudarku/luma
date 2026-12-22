package dev.okami.luma.assistant

import com.google.gson.JsonElement
import com.google.gson.JsonParser

/**
 * Lee llamadas a herramienta que el modelo escribe como texto en formato XML, para runtimes que no
 * las reconocen por sí mismos (p. ej. LFM3 en LiteRT-LM):
 *
 * ```
 * <tool_call>
 * <function=crear_movimientos>
 * <parameter=movimientos>
 * [{"tipo": "gasto", "importe": "12.50"}]
 * </parameter>
 * </function>
 * </tool_call>
 * ```
 *
 * El resultado es tan poco fiable como cualquier salida del modelo: solo se reconstruye la forma
 * de [ToolCallRequest] y después pasa por [ToolCallParser] y la confirmación del usuario.
 */
object TextToolCallParser {
    private val CALL = Regex("""<tool_call>\s*<function=([^\n>]+)>(.*?)</function>\s*</tool_call>""", RegexOption.DOT_MATCHES_ALL)
    private val PARAMETER = Regex("""<parameter=([^>\n]+)>\n?(.*?)\n?</parameter>""", RegexOption.DOT_MATCHES_ALL)

    /**
     * Extrae las llamadas del texto.
     *
     * Entrada: texto completo de la respuesta. Salida: llamadas en orden, o lista vacía si no hay.
     * Pasos: 1) busca cada bloque `<tool_call>`; 2) lee sus parámetros; 3) convierte cada valor.
     */
    fun parse(text: String): List<ToolCallRequest> =
        CALL.findAll(text).map { call ->
            // 1-2. Nombre de la función y pares parámetro-valor.
            val arguments = PARAMETER.findAll(call.groupValues[2]).associate { parameter ->
                parameter.groupValues[1].trim() to parseValue(parameter.groupValues[2].trim())
            }
            ToolCallRequest(call.groupValues[1].trim(), arguments)
        }.toList()

    /**
     * Convierte un valor de parámetro al tipo que usaría una llamada JSON.
     *
     * Entrada: texto del parámetro. Salida: lista o mapa si es JSON de objeto o lista, booleano
     * para `true`/`false` y, en otro caso, el texto tal cual (los importes siguen siendo texto).
     */
    private fun parseValue(raw: String): Any? = when {
        raw == "true" -> true
        raw == "false" -> false
        raw.startsWith("[") || raw.startsWith("{") ->
            runCatching { toKotlin(JsonParser.parseString(raw)) }.getOrDefault(raw)
        else -> raw
    }

    /** Convierte JSON a mapas, listas, textos, números y booleanos de Kotlin. */
    private fun toKotlin(element: JsonElement): Any? = when {
        element.isJsonNull -> null
        element.isJsonArray -> element.asJsonArray.map(::toKotlin)
        element.isJsonObject -> element.asJsonObject.entrySet().associate { it.key to toKotlin(it.value) }
        element.asJsonPrimitive.isBoolean -> element.asBoolean
        // Los números quedan como texto para no pasar nunca un importe por coma flotante.
        else -> element.asString
    }
}

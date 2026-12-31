package dev.okami.luma.assistant.eval

import com.google.gson.JsonElement
import com.google.gson.JsonParser
import dev.okami.luma.assistant.ModelReply
import dev.okami.luma.assistant.ToolCallRequest
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Vuelve a puntuar respuestas ya grabadas en el teléfono con las reglas actuales de Luma.
 *
 * Sirve para revisar cambios de [dev.okami.luma.assistant.AssistantLanguage.refiner] sin repetir la batería. Solo
 * corre con `LUMA_EVAL_REPLAY` apuntando a uno o varios `results.json`, separados por comas.
 */
class EvalReplayTest {
    /**
     * Pasos: 1) lee cada informe; 2) reconstruye la respuesta del modelo; 3) la puntúa tal cual y tras
     * las comprobaciones de Luma, e imprime lo que no es exacto. Las frases reservadas solo se cuentan,
     * salvo con `LUMA_EVAL_SHOW_HOLDOUT=true`: al ver sus fallos dejan de servir para medir reglas nuevas.
     */
    @Test fun `replay recorded replies`() {
        val files = System.getenv("LUMA_EVAL_REPLAY")?.split(',').orEmpty()
        assumeTrue("Sin respuestas grabadas", files.isNotEmpty())
        val holdouts = ASSISTANT_HOLDOUT_CASES + ASSISTANT_ENGLISH_HOLDOUT_CASES
        val cases = (ASSISTANT_EVAL_CASES + ASSISTANT_ENGLISH_CASES + holdouts).associateBy { it.id }
        files.forEach { path ->
            // 1. El informe lleva el identificador y la respuesta tal cual.
            val report = JsonParser.parseString(File(path).readText()).asJsonObject
            val scored = report.getAsJsonArray("cases").mapNotNull { element ->
                val row = element.asJsonObject
                val case = cases[row["id"].asString] ?: return@mapNotNull null
                // Una llamada ilegible ya no es un error del motor: Luma lee el mensaje.
                val unreadable = !row["error"].isJsonNull && "Failed to parse tool calls" in row["error"].asString
                // Los informes antiguos solo traen la última respuesta.
                val raws = row["turnReplies"]?.asJsonArray?.map { it.asString } ?: listOf(row["rawReply"].asString)
                val replies = raws.map(::replyOf).let { if (unreadable) it.dropLast(1) + ModelReply.ToolCalls(emptyList()) else it }
                val categories = evalCategories(case.language)
                val chat = runBlocking { converse(case, categories, EVAL_TODAY) { turn, _ -> replies.getOrNull(turn) } }
                val (model, luma) = scoreConversation(case, chat, categories, EVAL_TODAY)
                Triple(case, model, luma) to raws.joinToString(" → ")
            }
            // 3. Primero el recuento y luego los fallos de las frases que sí se usan para afinar.
            scored.groupBy { it.first.first in holdouts }.forEach { (holdout, rows) ->
                println("REPLAY ${report["model"].asString} ${if (holdout) "reservadas" else "batería"}: modelo ${rows.count { it.first.second.outcome == EvalOutcome.EXACT }}, " +
                    "Luma ${countOutcomes(rows.map { it.first.third }).let { "${it.exact} (${it.serious} graves, ${it.minor} leves)" }} de ${rows.size}")
                rows.zip(rows.map { (result, _) -> report.getAsJsonArray("cases").first { it.asJsonObject["id"].asString == result.first.id }.asJsonObject["outcome"].asString })
                    .filter { (row, before) -> row.first.second.outcome.name != before }
                    .forEach { (row, before) -> println("REPLAY   cambia ${row.first.first.id}: $before -> ${row.first.second.outcome} ${row.first.second.mismatches}") }
                if (!holdout || System.getenv("LUMA_EVAL_SHOW_HOLDOUT") == "true") rows.filter { it.first.third.outcome != EvalOutcome.EXACT }.forEach { (result, raw) ->
                    println("REPLAY   ${severityLabel(result.third.severity)} ${result.first.id} «${promptText(result.first)}» ${result.third.mismatches} $raw")
                }
            }
        }
    }

    /** 2. Texto libre, lista de llamadas o nada si el motor falló. */
    private fun replyOf(raw: String): ModelReply? {
        if (raw.isEmpty()) return null
        val json = JsonParser.parseString(raw)
        if (json.isJsonObject) return ModelReply.Text(json.asJsonObject["texto"].asString)
        return ModelReply.ToolCalls(json.asJsonArray.map { call ->
            @Suppress("UNCHECKED_CAST")
            ToolCallRequest(call.asJsonObject["name"].asString, toKotlin(call.asJsonObject["arguments"]) as Map<String, Any?>)
        })
    }

    /** Convierte JSON a mapas, listas, textos, números y booleanos. */
    private fun toKotlin(element: JsonElement): Any? = when {
        element.isJsonNull -> null
        element.isJsonArray -> element.asJsonArray.map(::toKotlin)
        element.isJsonObject -> element.asJsonObject.entrySet().associate { it.key to toKotlin(it.value) }
        element.asJsonPrimitive.isBoolean -> element.asBoolean
        element.asJsonPrimitive.isNumber -> element.asString.let { it.toLongOrNull() ?: it.toDouble() }
        else -> element.asString
    }
}

package dev.okami.luma.assistant.eval

import dev.okami.luma.assistant.AssistantToolNames
import dev.okami.luma.assistant.ModelReply
import dev.okami.luma.assistant.ToolCallRequest
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** La puntuación de la batería debe ser justa: ni premiar errores ni castigar formas equivalentes. */
class EvalScoringTest {

    /** Busca un caso de la batería por identificador. */
    private fun case(id: String) = ASSISTANT_EVAL_CASES.single { it.id == id }

    /** Puntúa una respuesta con el catálogo y la fecha de la batería. */
    private fun scoreOf(id: String, reply: ModelReply?) = score(case(id), reply, EVAL_CATEGORIES, EVAL_TODAY)

    /** Respuesta con una sola llamada. */
    private fun call(name: String, vararg arguments: Pair<String, Any?>) =
        ModelReply.ToolCalls(listOf(ToolCallRequest(name, mapOf(*arguments))))

    /** Cada referencia es una acción que Luma entiende y obtiene la nota máxima contra sí misma. */
    @Test fun `every reference is understood and scores exact against itself`() {
        (ASSISTANT_EVAL_CASES + ASSISTANT_HOLDOUT_CASES + ASSISTANT_ENGLISH_CASES + ASSISTANT_ENGLISH_HOLDOUT_CASES).forEach { case ->
            val result = score(case, case.reference, evalCategories(case.language), EVAL_TODAY)
            assertEquals(case.id, EvalOutcome.EXACT, result.outcome)
            assertNotEquals(case.id, EvalActions.UNUSABLE, result.expected.action)
            assertTrue(case.id, case.reference is ModelReply.Text || result.totalFields > 0 || result.expected.action == AssistantToolNames.DELETE_MOVEMENT)
        }
    }

    /** Contrastar con la frase nunca estropea una respuesta perfecta. */
    @Test fun `refining keeps a perfect reply perfect`() {
        val spoiled = (ASSISTANT_EVAL_CASES + ASSISTANT_ENGLISH_CASES).filter { it.previous.isEmpty() }
            .map { it.id to scoreUnderstood(it, it.reference, evalCategories(it.language), EVAL_TODAY) }
            .filter { it.second.outcome != EvalOutcome.EXACT }.map { it.first to it.second.mismatches }
        assertEquals(emptyList<Any>(), spoiled)
    }

    /** La batería cubre todas las funcionalidades y sus identificadores no se repiten. */
    @Test fun `battery covers every feature with unique ids`() {
        val all = ASSISTANT_EVAL_CASES + ASSISTANT_HOLDOUT_CASES + ASSISTANT_ENGLISH_CASES + ASSISTANT_ENGLISH_HOLDOUT_CASES
        assertEquals(all.size, all.map { it.id }.toSet().size)
        assertEquals(all.size, all.map { it.previous + it.prompt }.toSet().size)
        listOf(ASSISTANT_EVAL_CASES, ASSISTANT_ENGLISH_CASES).forEach { battery -> assertEquals(EvalFeature.entries.toSet(), battery.map { it.feature }.toSet()) }
    }

    /** «12.5» como número, «12,50» con coma o «12.50 €» son el mismo importe. */
    @Test fun `equivalent amount formats and accents are exact`() {
        val reply = call(
            AssistantToolNames.CREATE_MOVEMENTS,
            "fecha" to "2026-12-14",
            "movimientos" to listOf(mapOf("tipo" to "gasto", "importe" to 12.5, "categoria" to "alimentacion", "nota" to "compra en mercadona")),
        )
        assertEquals(EvalOutcome.EXACT, scoreOf("gasto-01", reply).outcome)
    }

    /** Un importe distinto es parcial y dice qué campo falló. */
    @Test fun `wrong amount is partial with the failing field`() {
        val reply = call(
            AssistantToolNames.CREATE_MOVEMENTS,
            "movimientos" to listOf(mapOf("tipo" to "gasto", "importe" to "125", "categoria" to "Alimentación", "nota" to "Mercadona")),
        )
        val result = scoreOf("gasto-01", reply)
        assertEquals(EvalOutcome.PARTIAL, result.outcome)
        assertEquals(listOf(FieldMismatch("mov1.importe", "12.5", "125")), result.mismatches)
        assertEquals(5, result.matchedFields)
    }

    /** Grave es lo que dejaría datos falsos al confirmar; no entenderlo o dudar de la categoría es leve. */
    @Test fun `severity tells harm from nuance`() {
        /** Gravedad de un movimiento de 12,50 € con un campo cambiado. */
        fun created(importe: String = "12.50", categoria: String = "Alimentación", tipo: String = "gasto") = scoreOf("gasto-01", call(
            AssistantToolNames.CREATE_MOVEMENTS, "movimientos" to listOf(mapOf("tipo" to tipo, "importe" to importe, "categoria" to categoria, "nota" to "Mercadona")),
        )).severity
        assertEquals(EvalSeverity.NONE, created())
        assertEquals(EvalSeverity.MINOR, created(categoria = "Ocio"))
        assertEquals(EvalSeverity.SERIOUS, created(importe = "125"))
        assertEquals(EvalSeverity.SERIOUS, created(tipo = "ingreso"))
        // No proponer nada es leve; apuntar algo inventado o borrar en vez de apuntar, grave.
        assertEquals(EvalSeverity.MINOR, scoreOf("gasto-01", ModelReply.Text("¿Cuánto?")).severity)
        assertEquals(EvalSeverity.SERIOUS, scoreOf("gasto-01", call(AssistantToolNames.DELETE_MOVEMENT, "buscar_texto" to "Mercadona")).severity)
        assertEquals(EvalSeverity.SERIOUS, scoreOf("nada-01", call(AssistantToolNames.CREATE_MOVEMENTS, "movimientos" to listOf(mapOf("tipo" to "gasto", "importe" to "80")))).severity)
        // Borrar de más o buscar otra cosa es grave; un criterio de más solo encuentra menos.
        assertEquals(EvalSeverity.SERIOUS, scoreOf("borrar-01", call(AssistantToolNames.DELETE_MOVEMENT, "buscar_texto" to "taxi")).severity)
        assertEquals(EvalSeverity.SERIOUS, scoreOf("borrar-01", call(AssistantToolNames.DELETE_MOVEMENT, "todos" to true, "buscar_texto" to "taxi", "buscar_fecha" to "2026-12-13")).severity)
        assertEquals(EvalSeverity.MINOR, scoreOf("borrar-01", call(AssistantToolNames.DELETE_MOVEMENT, "buscar_texto" to "taxi", "buscar_fecha" to "2026-12-13", "buscar_tipo" to "gasto")).severity)
        // La categoría de un límite es el propio límite.
        assertEquals(EvalSeverity.SERIOUS, scoreOf("limite-02", call(AssistantToolNames.SET_LIMIT, "categoria" to "Salud", "importe" to "300")).severity)
    }

    /** Un chat perfecto se puntúa por su último mensaje, con el modelo o sin él. */
    @Test fun `conversations are scored by their last message`() {
        val dinner = call(AssistantToolNames.CREATE_MOVEMENTS, "movimientos" to listOf(mapOf("tipo" to "gasto", "importe" to "12", "categoria" to "Comer fuera", "nota" to "Cena")))
        val turns = mutableListOf<String>()
        val chat = runBlocking { converse(case("sigue-01"), EVAL_CATEGORIES, EVAL_TODAY) { _, text -> dinner.also { turns += text } } }
        val (model, luma) = scoreConversation(case("sigue-01"), chat, EVAL_CATEGORIES, EVAL_TODAY)
        assertEquals(listOf("Cena 12 euros"), turns)
        assertEquals(EvalOutcome.EXACT, luma.outcome)
        assertEquals(luma, model)
    }

    /** Otra herramienta, una respuesta inutilizable o un error del motor son fallos. */
    @Test fun `wrong tool unusable reply and engine error fail`() {
        assertEquals(EvalOutcome.FAIL, scoreOf("mensual-01", call(AssistantToolNames.CREATE_MOVEMENTS, "movimientos" to listOf(mapOf("tipo" to "gasto", "importe" to "12.99")))).outcome)
        assertEquals(EvalActions.UNUSABLE, scoreOf("gasto-02", call("inventada")).actual.action)
        assertEquals(EvalOutcome.FAIL, scoreOf("gasto-02", null).outcome)
    }

    /** Dos llamadas de creación se juntan como en la app y el orden del modelo no importa. */
    @Test fun `separate creation calls are merged regardless of order`() {
        val reply = ModelReply.ToolCalls(listOf(
            ToolCallRequest(AssistantToolNames.CREATE_MOVEMENTS, mapOf("movimientos" to listOf(mapOf("tipo" to "gasto", "importe" to "30", "categoria" to "Combustible")))),
            ToolCallRequest(AssistantToolNames.CREATE_MOVEMENTS, mapOf("fecha" to "ayer", "movimientos" to listOf(mapOf("tipo" to "gasto", "importe" to "15", "categoria" to "Ocio")))),
        ))
        val result = scoreOf("varios-02", reply)
        assertEquals(EvalOutcome.EXACT, result.outcome)
        assertEquals(2, result.actual.calls)
    }

    /** Un opcional que falta no penaliza; un criterio de búsqueda que nadie pidió, sí. */
    @Test fun `missing optional passes but unrequested criteria count as errors`() {
        val edit = call(AssistantToolNames.EDIT_MOVEMENT, "buscar_texto" to "entradas de cine", "nuevo_importe" to "12")
        assertEquals(EvalOutcome.EXACT, scoreOf("editar-01", edit).outcome)
        val delete = call(AssistantToolNames.DELETE_MOVEMENT, "todos" to true, "buscar_fecha" to "2026-12-14", "buscar_tipo" to "gasto", "buscar_texto" to "gastos")
        val result = scoreOf("borrar-varios-01", delete)
        assertEquals(EvalOutcome.PARTIAL, result.outcome)
        assertEquals(listOf(FieldMismatch("buscar_texto", null, "gastos")), result.mismatches)
    }

    /** Si falta el importe, preguntar es lo correcto y apuntar algo es un fallo. */
    @Test fun `question cases reward asking and fail invented movements`() {
        assertEquals(EvalOutcome.EXACT, scoreOf("pregunta-01", ModelReply.Text("¿Cuánto gastaste?")).outcome)
        val invented = call(AssistantToolNames.CREATE_MOVEMENTS, "movimientos" to listOf(mapOf("tipo" to "gasto", "importe" to "20")))
        assertEquals(EvalOutcome.FAIL, scoreOf("pregunta-01", invented).outcome)
    }

    /** Una categoría con el emoji genérico es parcial: el modelo no propuso ninguno. */
    @Test fun `category without emoji is partial`() {
        val result = scoreOf("categoria-01", call(AssistantToolNames.CREATE_CATEGORY, "nombre" to "pan"))
        assertEquals(EvalOutcome.PARTIAL, result.outcome)
        assertEquals("emoji", result.mismatches.single().field)
    }

    /** Un saldo negativo conserva el signo. */
    @Test fun `negative balance keeps its sign`() {
        assertEquals(EvalOutcome.EXACT, scoreOf("saldo-03", call(AssistantToolNames.ADJUST_BALANCE, "saldo_real" to -45.2)).outcome)
        assertEquals(EvalOutcome.PARTIAL, scoreOf("saldo-03", call(AssistantToolNames.ADJUST_BALANCE, "saldo_real" to "45.20")).outcome)
    }

    /** Percentiles por rango más cercano y resumen por funcionalidad. */
    @Test fun `summary computes percentiles and per feature counts`() {
        assertEquals(LatencyStats(mean = 55, p50 = 50, p90 = 90, max = 100), latencyStats((1..10).map { it * 10L }))
        assertEquals(null, latencyStats(emptyList()))
        val runs = listOf("gasto-01", "gasto-02", "mensual-01").map { id ->
            val reply = if (id == "gasto-02") null else case(id).reference
            EvalRun(case(id), scoreOf(id, reply), scoreUnderstood(case(id), reply, EVAL_CATEGORIES, EVAL_TODAY), totalMs = 1000, stats = null, rawReply = "")
        }
        val summary = summarize(runs)
        assertEquals(2, summary.exact)
        assertEquals(1, summary.fail)
        assertEquals(FeatureSummary(EvalFeature.EXPENSE, 1, 0, 1, understoodExact = 1, understoodSerious = 0), summary.byFeature.first())
        assertTrue(markdownReport(EvalRunInfo("demo", 0, "GPU", "teléfono", "hoy", 0), summary, runs).contains("gasto-02"))
    }
}

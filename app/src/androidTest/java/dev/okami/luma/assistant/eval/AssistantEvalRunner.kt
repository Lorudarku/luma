package dev.okami.luma.assistant.eval

import android.os.Build
import android.os.Bundle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.okami.luma.assistant.AssistantLanguage
import dev.okami.luma.assistant.EngineBackend
import dev.okami.luma.assistant.LiteRtAssistantEngine
import dev.okami.luma.assistant.ModelFileStore
import dev.okami.luma.assistant.ModelReply
import dev.okami.luma.assistant.ReplyStats
import dev.okami.luma.assistant.SamplerMode
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Ejecuta la batería del asistente con un modelo real en el teléfono y guarda el informe.
 *
 * No forma parte de las pruebas normales: solo corre con `-e runAssistantEval true`, porque tarda
 * varios minutos y necesita un modelo de varios GB. Lo lanza `tools/run_assistant_eval.sh`.
 *
 * Argumentos de instrumentación (todos opcionales salvo `runAssistantEval`):
 * - `modelPath`: archivo `.litertlm`; por defecto, el que tiene instalado la app.
 * - `modelName`: nombre para el informe; por defecto, el del archivo.
 * - `backend`: `auto`, `gpu` o `cpu`.
 * - `cases`: identificadores o prefijos separados por comas (p. ej. `gasto,borrar-varios-01`).
 * - `set`: `tuning` (la batería, por defecto), `variety` (solo sus frases variadas), `holdout` (frases
 *   reservadas), `new` (variadas y reservadas) o `all`.
 * - `language`: `es` (por defecto) o `en`; cambia las frases, las instrucciones, las reglas y las categorías.
 *   En inglés no hay `variety`: `new` son las reservadas.
 * - `thinking`: `true` o `false` para pedir o quitar el razonamiento previo; sin él, lo que diga el modelo.
 * - `maxTokens`: tamaño del contexto del motor; sin él, el del archivo del modelo.
 * - `constrained`: `true` activa la decodificación restringida del runtime.
 * - `sampler`: `greedy` (por defecto), `model` (el del archivo) o `lowtemp`.
 * - `onlyTools`: diagnóstico; nombres de herramientas que se dejan en el prompt.
 * - `stats`: `false` para no pedir medidas al runtime (primer token, tokens/s).
 * - `freshEngine`: `true` carga un motor nuevo para cada caso. Hace falta en modelos con estado
 *   recurrente (LFM) en LiteRT-LM < 0.20, donde una conversación nueva hereda el estado de la anterior.
 *
 * Privacidad: solo usa la batería ficticia y la fecha fija; no abre la base de datos de Luma ni
 * escribe nada en Logcat. El informe queda en la carpeta externa privada de la app de validación.
 */
@RunWith(AndroidJUnit4::class)
class AssistantEvalRunner {

    /**
     * Carga el modelo, pasa cada caso en un tema nuevo y escribe los informes.
     *
     * Pasos: 1) lee los argumentos y salta si no se pidió la evaluación; 2) carga el modelo y mide
     * el tiempo; 3) una respuesta de calentamiento que no cuenta; 4) cada caso en un tema nuevo,
     * guardando el progreso tras cada uno; 5) resumen en Markdown, JSON y CSV.
     */
    @Test
    fun runBattery() = runBlocking {
        // 1. Sin el argumento explícito, la prueba no hace nada.
        val args = InstrumentationRegistry.getArguments()
        assumeTrue("Evaluación del asistente no solicitada", args.getString(ARG_RUN) == "true")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val store = ModelFileStore(context)
        val modelFile = args.getString(ARG_MODEL_PATH)?.let(::File) ?: store.modelFile
        // El modelo de la app reutiliza su misma caché, como en uso real; otros modelos, una aparte.
        val engineCacheDir = if (modelFile == store.modelFile) store.cacheDir
        else File(context.cacheDir, "assistant-eval").apply { mkdirs() }
        check(modelFile.isFile) { "No hay modelo en ${modelFile.path}" }
        val modelName = args.getString(ARG_MODEL_NAME) ?: modelFile.nameWithoutExtension
        val backend = when (args.getString(ARG_BACKEND)?.lowercase()) {
            "gpu" -> EngineBackend.GPU
            "cpu" -> EngineBackend.CPU
            else -> EngineBackend.AUTO
        }
        val language = AssistantLanguage.fromTag(args.getString(ARG_LANGUAGE) ?: "es")
        val categories = evalCategories(language)
        val cases = selectCases(args, language)
        val startedAt = LocalDateTime.now()
        val outDir = File(
            requireNotNull(context.getExternalFilesDir(null)),
            "assistant-eval/${startedAt.format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))}_${safeName(modelName)}",
        ).apply { mkdirs() }

        val thinking = args.getString(ARG_THINKING)?.toBooleanStrictOrNull()
        val freshEngine = args.getString(ARG_FRESH_ENGINE) == "true"
        val collectStats = args.getString(ARG_STATS) != "false"
        val maxTokens = args.getString(ARG_MAX_TOKENS)?.toIntOrNull()
        val constrained = args.getString(ARG_CONSTRAINED) == "true"
        val onlyTools = args.getString(ARG_ONLY_TOOLS)?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
        val samplerMode = when (args.getString(ARG_SAMPLER)) {
            "model" -> SamplerMode.MODEL_DEFAULT
            "lowtemp" -> SamplerMode.LOW_TEMPERATURE
            else -> SamplerMode.GREEDY
        }

        /** Crea un motor con la configuración pedida. */
        fun newEngine() = LiteRtAssistantEngine(modelFile.path, engineCacheDir.path, backend, collectStats = collectStats, thinking = thinking, maxNumTokens = maxTokens,
            constrainedDecoding = constrained, samplerMode = samplerMode,
            // Igual que en la app para su modelo; otros modelos pueden no tener codificador de audio.
            withAudio = modelFile == store.modelFile)

        // 2. La carga incluye leer el archivo y preparar el backend.
        var engine = newEngine()
        val loadMs = measureMs { engine.prepare() }
        val evalContext = language.context(EVAL_TODAY, categories).let { full ->
            // Diagnóstico: `onlyTools` deja solo las herramientas indicadas para acortar el prompt.
            full.copy(toolSchemas = full.toolSchemas.filter { schema -> onlyTools.isEmpty() || onlyTools.any { schema.contains("\"name\": \"$it\"") } })
        }
        val settings = listOfNotNull(
            "en inglés".takeIf { language == AssistantLanguage.ENGLISH },
            thinking?.let { if (it) "razonamiento activado" else "razonamiento desactivado" },
            "motor nuevo por caso".takeIf { freshEngine },
            "sin medidas del runtime".takeIf { !collectStats },
            maxTokens?.let { "contexto de $it tokens" },
            "decodificación restringida".takeIf { constrained },
            "solo herramientas ${onlyTools.joinToString()}".takeIf { onlyTools.isNotEmpty() },
            "muestreo ${samplerMode.name}".takeIf { samplerMode != SamplerMode.GREEDY },
        ).joinToString(", ").ifEmpty { "predeterminada" }
        val loaded = EvalRunInfo(
            modelName = modelName,
            modelBytes = modelFile.length(),
            backend = engine.activeBackend?.name ?: backend.name,
            device = "${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE})",
            startedAt = startedAt.format(DateTimeFormatter.ISO_LOCAL_DATE_TIME),
            loadMs = loadMs,
            settings = settings,
        )
        try {
            // 3. La primera respuesta compila kernels de GPU y sería injustamente lenta.
            if (!freshEngine) runCatching { engine.send(if (language == AssistantLanguage.ENGLISH) "Hello" else "Hola", evalContext) }
            // Esa primera respuesta puede haber pasado el motor de GPU a CPU: el informe dice el que se mide.
            val info = loaded.copy(backend = engine.activeBackend?.name ?: loaded.backend)
            // 4. Cada caso empieza un tema nuevo (o un motor nuevo): ninguno ve los anteriores.
            val runs = mutableListOf<EvalRun>()

            /** Deja al modelo sin memoria de lo anterior, con un motor nuevo si hace falta. */
            suspend fun newTopic() {
                if (freshEngine) {
                    engine.close()
                    check(engine.awaitClosed(CLOSE_TIMEOUT_MS)) { "El motor anterior no se liberó" }
                    engine = newEngine()
                    engine.prepare()
                }
                engine.startNewTopic()
            }
            cases.forEachIndexed { index, case ->
                if (index > 0) newTopic() else engine.startNewTopic()
                var last: Result<ModelReply>? = null
                var totalMs = 0L
                var stats: ReplyStats? = null
                // Solo se mide el último mensaje; sin consultar al modelo, tarda cero.
                val chat = converse(case, categories, EVAL_TODAY, newTopic = { newTopic() }) { _, text ->
                    val spent = measureMs { last = runCatching { engine.send(text, evalContext) } }
                    totalMs = spent
                    stats = engine.lastReplyStats().takeIf { last?.isSuccess == true }
                    last?.getOrNull()
                }
                val (modelScore, understood) = scoreConversation(case, chat, categories, EVAL_TODAY)
                val run = EvalRun(
                    case = case,
                    score = modelScore,
                    understood = understood,
                    totalMs = if (chat.asked) totalMs else 0,
                    stats = stats.takeIf { chat.asked },
                    rawReply = chat.replies.last()?.let(::rawReplyText).orEmpty(),
                    error = last?.exceptionOrNull()?.let { it.javaClass.simpleName + ": " + it.message?.take(200) },
                    turnReplies = chat.replies.map { it?.let(::rawReplyText).orEmpty() },
                )
                runs += run
                reportStatus("${index + 1}/${cases.size} ${case.id}: Luma ${scoreLabel(run.understood)}, modelo ${outcomeLabel(run.score.outcome)} (${run.totalMs} ms)")
                // Si la ejecución se corta, lo hecho hasta ahora no se pierde.
                File(outDir, "results.json").writeText(resultsJson(info, summarize(runs), runs).toString(2))
            }
            // 5. Informes finales.
            val summary = summarize(runs)
            File(outDir, "report.md").writeText(markdownReport(info, summary, runs))
            File(outDir, "results.json").writeText(resultsJson(info, summary, runs).toString(2))
            File(outDir, "results.csv").writeText(resultsCsv(info, runs))
            reportStatus("Exactos: Luma ${summary.understood.exact}/${summary.total}, modelo ${summary.exact}/${summary.total}. Informe: ${outDir.path}")
        } finally {
            engine.close()
        }
    }

    /**
     * Filtra la batería por identificadores o prefijos.
     *
     * Entradas: argumentos e idioma. Salida: casos del conjunto pedido, en su orden; todos si no hay filtro.
     */
    private fun selectCases(args: Bundle, language: AssistantLanguage): List<EvalCase> {
        val pool = if (language == AssistantLanguage.ENGLISH) when (args.getString(ARG_SET)) {
            "holdout", "new" -> ASSISTANT_ENGLISH_HOLDOUT_CASES
            "all" -> ASSISTANT_ENGLISH_CASES + ASSISTANT_ENGLISH_HOLDOUT_CASES
            else -> ASSISTANT_ENGLISH_CASES
        } else when (args.getString(ARG_SET)) {
            "variety" -> ASSISTANT_VARIETY_CASES
            "holdout" -> ASSISTANT_HOLDOUT_CASES
            "new" -> ASSISTANT_VARIETY_CASES + ASSISTANT_HOLDOUT_CASES
            "all" -> ASSISTANT_EVAL_CASES + ASSISTANT_HOLDOUT_CASES
            else -> ASSISTANT_EVAL_CASES
        }
        val filters = args.getString(ARG_CASES)?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
        if (filters.isEmpty()) return pool
        return pool.filter { case -> filters.any { case.id.startsWith(it) } }
            .also { check(it.isNotEmpty()) { "Ningún caso coincide con $filters" } }
    }

    /** Envía una línea de progreso a la salida de `am instrument`, que ve quien lanza la batería. */
    private fun reportStatus(text: String) {
        InstrumentationRegistry.getInstrumentation().sendStatus(0, Bundle().apply { putString("stream", "$text\n") })
    }

    private companion object {
        const val ARG_RUN = "runAssistantEval"
        const val ARG_MODEL_PATH = "modelPath"
        const val ARG_MODEL_NAME = "modelName"
        const val ARG_BACKEND = "backend"
        const val ARG_CASES = "cases"
        const val ARG_SET = "set"
        const val ARG_LANGUAGE = "language"
        const val ARG_THINKING = "thinking"
        const val ARG_FRESH_ENGINE = "freshEngine"
        const val ARG_STATS = "stats"
        const val ARG_MAX_TOKENS = "maxTokens"
        const val ARG_CONSTRAINED = "constrained"
        const val ARG_SAMPLER = "sampler"
        const val ARG_ONLY_TOOLS = "onlyTools"
        const val CLOSE_TIMEOUT_MS = 30_000L
    }
}

/** Ejecuta un bloque que suspende y devuelve cuánto tardó en milisegundos. */
private suspend fun measureMs(block: suspend () -> Unit): Long {
    val start = System.nanoTime()
    block()
    return (System.nanoTime() - start) / 1_000_000
}

/** Nombre apto para una carpeta. */
private fun safeName(name: String) = name.replace(Regex("[^A-Za-z0-9._-]"), "_").take(60)

/** Respuesta del modelo como texto JSON compacto, para el informe. */
private fun rawReplyText(reply: ModelReply): String = when (reply) {
    is ModelReply.Text -> JSONObject().put("texto", reply.text).toString()
    is ModelReply.ToolCalls -> JSONArray(reply.calls.map { JSONObject().put("name", it.name).put("arguments", JSONObject(it.arguments.mapValues { (_, value) -> plain(value) })) }).toString()
}

/** Pasa los números del runtime a tipos de Kotlin: `JSONObject` escribe `null` si no conoce la clase. */
private fun plain(value: Any?): Any? = when (value) {
    is Number -> value.toString().let { it.toLongOrNull() ?: it.toDouble() }
    is Map<*, *> -> JSONObject(value.entries.associate { it.key.toString() to plain(it.value) })
    is List<*> -> JSONArray(value.map(::plain))
    else -> value
}

/**
 * Informe completo en JSON, pensado para comparar modelos con `tools/compare_assistant_evals.py`.
 *
 * Entradas: datos de la ejecución, resumen y resultados. Salida: objeto JSON.
 */
private fun resultsJson(info: EvalRunInfo, summary: EvalSummary, runs: List<EvalRun>): JSONObject {
    /** Estadísticas de latencia o nulo. */
    fun latency(stats: LatencyStats?) = stats?.let { JSONObject().put("mean", it.mean).put("p50", it.p50).put("p90", it.p90).put("max", it.max) }
    return JSONObject()
        .put("model", info.modelName)
        .put("modelBytes", info.modelBytes)
        .put("backend", info.backend)
        .put("device", info.device)
        .put("startedAt", info.startedAt)
        .put("loadMs", info.loadMs)
        .put("settings", info.settings)
        .put("batteryDate", EVAL_TODAY.toString())
        .put("summary", JSONObject()
            .put("total", summary.total).put("exact", summary.exact).put("partial", summary.partial).put("fail", summary.fail)
            .put("serious", summary.serious).put("minor", summary.minor)
            .put("fieldAccuracy", summary.fieldAccuracy)
            .put("understood", summary.understood.let { JSONObject().put("exact", it.exact).put("partial", it.partial).put("fail", it.fail).put("serious", it.serious).put("minor", it.minor) })
            .put("latencyMs", latency(summary.latency) ?: JSONObject.NULL)
            .put("timeToFirstTokenMs", latency(summary.timeToFirstToken) ?: JSONObject.NULL)
            .put("decodeTokensPerSecond", summary.decodeTokensPerSecond ?: JSONObject.NULL)
            .put("byFeature", JSONArray(summary.byFeature.map {
                JSONObject().put("feature", it.feature.name).put("label", it.feature.label)
                    .put("exact", it.exact).put("partial", it.partial).put("fail", it.fail).put("understoodExact", it.understoodExact).put("understoodSerious", it.understoodSerious)
            })))
        .put("cases", JSONArray(runs.map { run ->
            JSONObject()
                .put("id", run.case.id)
                .put("feature", run.case.feature.name)
                .put("prompt", run.case.prompt)
                .put("previous", JSONArray(run.case.previous))
                .put("outcome", run.score.outcome.name)
                .put("understoodOutcome", run.understood.outcome.name)
                .put("understoodSeverity", run.understood.severity.name)
                .put("severity", run.score.severity.name)
                .put("understoodAction", run.understood.actual.action)
                .put("understoodFields", JSONObject(run.understood.actual.fields))
                .put("matchedFields", run.score.matchedFields)
                .put("totalFields", run.score.totalFields)
                .put("expectedAction", run.score.expected.action)
                .put("expectedFields", JSONObject(run.score.expected.fields))
                .put("actualAction", run.score.actual.action)
                .put("actualFields", JSONObject(run.score.actual.fields))
                .put("calls", run.score.actual.calls)
                .put("mismatches", JSONArray(run.score.mismatches.map {
                    JSONObject().put("field", it.field).put("expected", it.expected ?: JSONObject.NULL).put("actual", it.actual ?: JSONObject.NULL)
                }))
                .put("totalMs", run.totalMs)
                .put("timeToFirstTokenMs", run.stats?.timeToFirstTokenMs ?: JSONObject.NULL)
                .put("prefillTokens", run.stats?.prefillTokens ?: JSONObject.NULL)
                .put("decodeTokens", run.stats?.decodeTokens ?: JSONObject.NULL)
                .put("prefillTokensPerSecond", run.stats?.prefillTokensPerSecond ?: JSONObject.NULL)
                .put("decodeTokensPerSecond", run.stats?.decodeTokensPerSecond ?: JSONObject.NULL)
                .put("rawReply", run.rawReply)
                .put("turnReplies", JSONArray(run.turnReplies))
                .put("error", run.error ?: JSONObject.NULL)
        }))
}

/**
 * Una fila por caso para abrir en una hoja de cálculo.
 *
 * Entradas: datos de la ejecución y resultados. Salida: CSV con cabecera y separador coma.
 */
private fun resultsCsv(info: EvalRunInfo, runs: List<EvalRun>): String = buildString {
    /** Entrecomilla un valor CSV. */
    fun q(value: Any?) = "\"" + (value?.toString() ?: "").replace("\"", "\"\"") + "\""
    append("model,backend,case,feature,outcome,understood_outcome,understood_severity,matched_fields,total_fields,total_ms,ttft_ms,prefill_tokens,decode_tokens,decode_tps\n")
    runs.forEach { run ->
        append(listOf(
            q(info.modelName), q(info.backend), q(run.case.id), q(run.case.feature.name), q(run.score.outcome.name), q(run.understood.outcome.name), q(run.understood.severity.name),
            run.score.matchedFields, run.score.totalFields, run.totalMs,
            run.stats?.timeToFirstTokenMs ?: "", run.stats?.prefillTokens ?: "", run.stats?.decodeTokens ?: "",
            run.stats?.decodeTokensPerSecond?.let { String.format(java.util.Locale.ROOT, "%.1f", it) } ?: "",
        ).joinToString(","))
        append('\n')
    }
}

package dev.okami.luma.assistant.eval

import dev.okami.luma.assistant.ReplyStats
import java.util.Locale

/**
 * Resultado de ejecutar un caso.
 *
 * [score] puntúa la respuesta del modelo tal cual; [understood], lo que Luma propone tras contrastarla
 * con la frase, que es lo que ve el usuario.
 * [totalMs] es el tiempo de pared de la respuesta completa; [stats] son las medidas del motor
 * (tiempo al primer token y tokens), si las ofrece. [rawReply] es la respuesta del modelo tal cual,
 * para revisar fallos; solo contiene frases ficticias de la batería.
 */
data class EvalRun(
    val case: EvalCase,
    val score: CaseScore,
    val understood: CaseScore,
    val totalMs: Long,
    val stats: ReplyStats?,
    val rawReply: String,
    val error: String? = null,
)

/** Media y percentiles de una serie de tiempos, en milisegundos. */
data class LatencyStats(val mean: Long, val p50: Long, val p90: Long, val max: Long)

/** Recuento de una funcionalidad: respuestas del modelo y, en [understoodExact], aciertos de Luma. */
data class FeatureSummary(val feature: EvalFeature, val exact: Int, val partial: Int, val fail: Int, val understoodExact: Int) {
    val total: Int get() = exact + partial + fail
}

/** Recuento de resultados de un conjunto de casos. */
data class OutcomeCount(val exact: Int, val partial: Int, val fail: Int)

/** Cuenta los resultados de una serie. */
private fun countOutcomes(outcomes: List<EvalOutcome>) =
    OutcomeCount(outcomes.count { it == EvalOutcome.EXACT }, outcomes.count { it == EvalOutcome.PARTIAL }, outcomes.count { it == EvalOutcome.FAIL })

/** Resumen de una ejecución completa de la batería. */
data class EvalSummary(
    val total: Int,
    val exact: Int,
    val partial: Int,
    val fail: Int,
    val fieldAccuracy: Double,
    val understood: OutcomeCount,
    val latency: LatencyStats?,
    val timeToFirstToken: LatencyStats?,
    val decodeTokensPerSecond: Double?,
    val byFeature: List<FeatureSummary>,
)

/**
 * Calcula media y percentiles por el método del rango más cercano.
 *
 * Entrada: tiempos en ms. Salida: estadísticas o `null` si no hay datos.
 */
fun latencyStats(values: List<Long>): LatencyStats? {
    if (values.isEmpty()) return null
    val sorted = values.sorted()
    /** Percentil p (0–100) por rango más cercano. */
    fun percentile(p: Int) = sorted[((p / 100.0) * sorted.size).let { kotlin.math.ceil(it).toInt() - 1 }.coerceIn(0, sorted.lastIndex)]
    return LatencyStats(sorted.sum() / sorted.size, percentile(50), percentile(90), sorted.last())
}

/**
 * Resume una ejecución.
 *
 * Entrada: resultados por caso. Salida: totales, precisión por campo, latencias y desglose.
 * Pasos: 1) recuentos; 2) precisión por campo sobre los campos evaluados; 3) latencias de
 * respuesta y del primer token; 4) desglose por funcionalidad en el orden de [EvalFeature].
 */
fun summarize(runs: List<EvalRun>): EvalSummary {
    // 1. Recuentos globales.
    val count = { outcome: EvalOutcome -> runs.count { it.score.outcome == outcome } }
    // 2. Un fallo de acción cuenta todos los campos esperados como errados.
    val fields = runs.sumOf { it.score.totalFields }
    val matched = runs.sumOf { it.score.matchedFields }
    // 3. Solo los motores que dan medidas aportan primer token y velocidad.
    val ttft = runs.mapNotNull { it.stats?.timeToFirstTokenMs }
    val decode = runs.mapNotNull { it.stats?.decodeTokensPerSecond }
    // 4. Funcionalidades presentes en esta ejecución.
    val byFeature = EvalFeature.entries.mapNotNull { feature ->
        val ofFeature = runs.filter { it.case.feature == feature }
        if (ofFeature.isEmpty()) null
        else countOutcomes(ofFeature.map { it.score.outcome }).let { (exact, partial, fail) ->
            FeatureSummary(feature, exact, partial, fail, ofFeature.count { it.understood.outcome == EvalOutcome.EXACT })
        }
    }
    return EvalSummary(
        total = runs.size,
        exact = count(EvalOutcome.EXACT),
        partial = count(EvalOutcome.PARTIAL),
        fail = count(EvalOutcome.FAIL),
        fieldAccuracy = if (fields == 0) 0.0 else matched.toDouble() / fields,
        understood = countOutcomes(runs.map { it.understood.outcome }),
        latency = latencyStats(runs.map { it.totalMs }),
        timeToFirstToken = latencyStats(ttft),
        decodeTokensPerSecond = decode.takeIf { it.isNotEmpty() }?.average(),
        byFeature = byFeature,
    )
}

/** Datos de la ejecución que no dependen de los casos: modelo, dispositivo y carga. */
data class EvalRunInfo(
    val modelName: String,
    val modelBytes: Long,
    val backend: String,
    val device: String,
    val startedAt: String,
    val loadMs: Long,
    val settings: String = "predeterminada",
)

/**
 * Escribe el informe legible en Markdown.
 *
 * Entradas: datos de ejecución, resumen y resultados. Salida: texto Markdown.
 * Pasos: 1) cabecera con modelo y carga; 2) totales y latencias; 3) tabla por funcionalidad;
 * 4) un renglón por caso y, debajo, el detalle de los que no son exactos.
 */
fun markdownReport(info: EvalRunInfo, summary: EvalSummary, runs: List<EvalRun>): String = buildString {
    val es = Locale.forLanguageTag("es-ES")
    /** Porcentaje con un decimal. */
    fun pct(part: Int, whole: Int) = if (whole == 0) "–" else String.format(es, "%.1f %%", part * 100.0 / whole)
    /** Latencias en segundos con un decimal. */
    fun seconds(ms: Long) = String.format(es, "%.1f s", ms / 1000.0)
    /** Fila de latencias o guion si el motor no las da. */
    fun latencyRow(name: String, stats: LatencyStats?) =
        if (stats == null) "| $name | – | – | – | – |\n"
        else "| $name | ${seconds(stats.mean)} | ${seconds(stats.p50)} | ${seconds(stats.p90)} | ${seconds(stats.max)} |\n"
    // 1. Identificación de la ejecución.
    append("# Evaluación del asistente: ${info.modelName}\n\n")
    append("- Fecha: ${info.startedAt}\n- Dispositivo: ${info.device}\n- Backend: ${info.backend}\n- Configuración: ${info.settings}\n")
    append("- Tamaño del modelo: ${String.format(es, "%.2f GB", info.modelBytes / 1e9)}\n")
    append("- Carga del modelo: ${seconds(info.loadMs)}\n- Fecha simulada de la batería: $EVAL_TODAY\n\n")
    // 2. Totales.
    append("## Resultado\n\n| | Exactos | Parciales | Fallos | Precisión por campo |\n|---|---|---|---|---|\n")
    summary.understood.let { append("| Lo que propone Luma | ${it.exact} (${pct(it.exact, summary.total)}) | ${it.partial} (${pct(it.partial, summary.total)}) | ${it.fail} (${pct(it.fail, summary.total)}) | – |\n") }
    append("| Modelo sin comprobar | ${summary.exact} (${pct(summary.exact, summary.total)}) | ${summary.partial} (${pct(summary.partial, summary.total)}) | ")
    append("${summary.fail} (${pct(summary.fail, summary.total)}) | ${String.format(es, "%.1f %%", summary.fieldAccuracy * 100)} |\n\n")
    append("| Latencia | Media | p50 | p90 | Máx. |\n|---|---|---|---|---|\n")
    append(latencyRow("Respuesta completa", summary.latency))
    append(latencyRow("Primer token", summary.timeToFirstToken))
    summary.decodeTokensPerSecond?.let { append("\nVelocidad media de generación: ${String.format(es, "%.1f", it)} tokens/s\n") }
    // 3. Por funcionalidad.
    append("\n## Por funcionalidad\n\n| Funcionalidad | Casos | Luma, exactos | Modelo, exactos | Parciales | Fallos |\n|---|---|---|---|---|---|\n")
    summary.byFeature.forEach { append("| ${it.feature.label} | ${it.total} | ${it.understoodExact} | ${it.exact} | ${it.partial} | ${it.fail} |\n") }
    // 4. Casos.
    append("\n## Casos\n\n| Caso | Frase | Luma | Modelo | Campos | Tiempo |\n|---|---|---|---|---|---|\n")
    runs.forEach { run ->
        append("| ${run.case.id} | ${run.case.prompt.replace("|", "\\|")} | ${outcomeLabel(run.understood.outcome)} | ${outcomeLabel(run.score.outcome)} | ")
        append("${run.score.matchedFields}/${run.score.totalFields} | ${seconds(run.totalMs)} |\n")
    }
    val wrong = runs.filter { it.score.outcome != EvalOutcome.EXACT || it.understood.outcome != EvalOutcome.EXACT }
    if (wrong.isNotEmpty()) append("\n## Detalle de lo que no es exacto\n")
    wrong.forEach { run ->
        append("\n### ${run.case.id}: ${run.case.prompt}\n\n")
        run.error?.let { append("- Error del motor: $it\n") }
        listOf("Luma" to run.understood, "Modelo" to run.score).forEach { (who, score) ->
            score.mismatches.forEach { append("- $who, `${it.field}`: esperado `${it.expected ?: "(nada)"}`, obtenido `${it.actual ?: "(nada)"}`\n") }
        }
        append("- Respuesta del modelo: `${run.rawReply.replace("`", "'")}`\n")
    }
}

/** Etiqueta en español de un resultado. */
fun outcomeLabel(outcome: EvalOutcome) = when (outcome) {
    EvalOutcome.EXACT -> "✅ exacto"
    EvalOutcome.PARTIAL -> "🟡 parcial"
    EvalOutcome.FAIL -> "❌ fallo"
}

package dev.okami.luma.ui.explorer

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import dev.okami.luma.domain.model.SpendingHistory
import dev.okami.luma.domain.model.SpendingPace
import dev.okami.luma.domain.model.StatisticsPeriod
import dev.okami.luma.domain.model.currencyScale
import dev.okami.luma.ui.common.formatAxisMoney
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate

/** Altura del área de dibujo de las gráficas de Inicio. */
private val ChartHeight = 180.dp

/** Separación entre el área de dibujo y las etiquetas de los ejes. */
private val AxisGap = 6.dp

/**
 * Sitúa un importe exacto entre dos extremos como fracción 0..1, solo para coordenadas de dibujo.
 *
 * Entradas: valor y extremos en unidades mínimas (admite todo el rango de [Long]).
 * Salida: fracción en coma flotante; 0,5 si el rango es nulo. Ningún cálculo financiero la usa.
 */
internal fun chartFraction(value: Long, low: Long, high: Long): Float {
    val range = BigDecimal.valueOf(high).subtract(BigDecimal.valueOf(low))
    if (range.signum() == 0) return 0.5f
    return BigDecimal.valueOf(value).subtract(BigDecimal.valueOf(low)).divide(range, 12, RoundingMode.HALF_UP).toFloat()
}

/** Marcas del eje vertical: paso entre líneas y número de tramos sobre el cero. */
internal data class AxisScale(val step: Long, val intervals: Int) {
    /** Valor de la línea superior del eje. */
    val top: Long get() = Math.multiplyExact(step, intervals.toLong())

    /** Valores de todas las líneas, del cero a la superior. */
    val ticks: List<Long> get() = (0..intervals).map { step * it }
}

/**
 * Elige un eje vertical con cifras redondas que cubra el máximo con poco espacio vacío.
 *
 * Entradas: máximo a representar y escala de la moneda (decimales).
 * Salida: el paso más pequeño de la forma 1, 2 o 5 × 10ⁿ unidades enteras con el que bastan como
 * mucho cuatro tramos (y al menos dos); nunca menor que una unidad, para que las marcas no lleven
 * decimales.
 */
internal fun niceAxis(max: Long, scale: Int): AxisScale {
    val unit = BigDecimal.TEN.pow(scale).toLong()
    val target = BigDecimal.valueOf(max.coerceAtLeast(1))
    var magnitude = unit
    while (true) {
        for (factor in longArrayOf(1, 2, 5)) {
            val step = Math.multiplyExact(magnitude, factor)
            val intervals = target.divide(BigDecimal.valueOf(step), 0, RoundingMode.CEILING).toInt()
            if (intervals <= MAX_INTERVALS) return AxisScale(step, intervals.coerceAtLeast(2))
        }
        magnitude = Math.multiplyExact(magnitude, 10L)
    }
}

/** Como mucho, tramos del eje vertical: más líneas no se leen en un móvil. */
private const val MAX_INTERVALS = 4

/**
 * Gráfica del gasto acumulado del periodo frente a lo habitual, con ejes en dinero y días.
 *
 * Entradas: ritmo de gasto, moneda, etiquetas del eje horizontal (día → texto), formateador del
 * texto del día elegido, colores y descripción accesible.
 * Salida: línea en escalones del periodo (hasta hoy), línea discontinua de lo habitual (todo el
 * periodo), marcas redondas a la izquierda y días debajo. Tocar elige un día y su texto
 * aparece encima, con lo gastado y lo habitual ese día.
 * Pasos: 1) escala y día elegido; 2) texto del día; 3) rejilla y etiquetas; 4) líneas y punto.
 */
@Composable
fun PaceChart(pace: SpendingPace, currency: String, dayLabel: (Int) -> String?, selectedText: @Composable (Int) -> String,
    description: String, modifier: Modifier = Modifier) {
    // 1. El eje cubre lo gastado y lo habitual con dos tramos redondos.
    val top = maxOf(pace.current.maxOrNull() ?: 0L, pace.typical.maxOrNull() ?: 0L, 1L)
    val axis = niceAxis(top, currencyScale(currency))
    var selected by remember(pace) { mutableIntStateOf(pace.elapsed - 1) }
    val measurer = rememberTextMeasurer()
    val labelStyle = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
    val grid = MaterialTheme.colorScheme.outlineVariant
    val line = MaterialTheme.colorScheme.primary
    val habit = MaterialTheme.colorScheme.onSurfaceVariant
    val ticks = axis.ticks.map { it to formatAxisMoney(it, currency) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // 2. Lo que dice el día elegido, en palabras.
        Text(selectedText(selected.coerceAtLeast(0)), style = MaterialTheme.typography.bodyMedium)
        Canvas(Modifier.fillMaxWidth().height(ChartHeight).semantics { contentDescription = description }
            .pointerInput(pace) {
                detectTapGestures { tap ->
                    val left = axisWidth(measurer, ticks.map { it.second }, labelStyle) + AxisGap.toPx()
                    val fraction = ((tap.x - left) / (size.width - left)).coerceIn(0f, 1f)
                    selected = (fraction * (pace.days - 1)).let { kotlin.math.round(it).toInt() }.coerceAtMost(pace.elapsed - 1)
                }
            }) {
            // 3. Rejilla horizontal con sus importes y días bajo el eje.
            val plot = drawAxes(measurer, ticks, axis.top, labelStyle, grid, (0 until pace.days).mapNotNull { day ->
                dayLabel(day)?.let { (day.toFloat() / (pace.days - 1).coerceAtLeast(1)) to it }
            })
            val x = { day: Int -> plot.left + plot.width * day / (pace.days - 1).coerceAtLeast(1) }
            val y = { amount: Long -> plot.bottom - plot.height * chartFraction(amount, 0, axis.top) }
            // 4. Lo habitual, discontinuo; lo de este periodo, en escalones, y el día elegido.
            if (pace.typical.isNotEmpty()) {
                val path = Path().apply {
                    pace.typical.forEachIndexed { day, amount -> if (day == 0) moveTo(x(day), y(amount)) else lineTo(x(day), y(amount)) }
                }
                drawPath(path, habit, style = Stroke(2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f))))
            }
            if (pace.current.isNotEmpty()) {
                val path = Path().apply {
                    moveTo(x(0), y(0))
                    pace.current.forEachIndexed { day, amount -> lineTo(x(day), y(if (day == 0) 0 else pace.current[day - 1])); lineTo(x(day), y(amount)) }
                }
                drawPath(path, line, style = Stroke(3.dp.toPx(), join = StrokeJoin.Round))
                val day = selected.coerceIn(0, pace.elapsed - 1)
                drawLine(grid, Offset(x(day), plot.top), Offset(x(day), plot.bottom), 1.dp.toPx())
                drawCircle(line, 5.dp.toPx(), Offset(x(day), y(pace.current[day])))
            }
        }
    }
}

/**
 * Barras de gasto por mes (o por año) con la media como línea discontinua y ejes en dinero.
 *
 * Entradas: gasto agrupado, moneda, etiqueta de cada barra, texto de la barra elegida, acción al
 * elegir una, colores y descripción accesible.
 * Salida: barras con marcas redondas, nombre de cada barra debajo y la media; tocar una
 * barra la resalta y avisa con su posición.
 * Pasos: 1) escala; 2) texto de la barra elegida; 3) rejilla, barras y media.
 */
@Composable
fun SpendingBarsChart(history: SpendingHistory, currency: String, barLabel: (LocalDate) -> String,
    selectedIndex: Int, onSelect: (Int) -> Unit, description: String, modifier: Modifier = Modifier) {
    // 1. El eje cubre la barra más alta y la media.
    val top = maxOf(history.bars.maxOfOrNull { it.expense } ?: 0L, history.average ?: 0L, 1L)
    val axis = niceAxis(top, currencyScale(currency))
    val measurer = rememberTextMeasurer()
    val labelStyle = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
    val grid = MaterialTheme.colorScheme.outlineVariant
    val bar = MaterialTheme.colorScheme.primary
    val dim = MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
    val habit = MaterialTheme.colorScheme.onSurfaceVariant
    val ticks = axis.ticks.map { it to formatAxisMoney(it, currency) }
    val count = history.bars.size
    // Con muchas barras solo se rotula una de cada pocas para que no se pisen.
    val every = ((count + 5) / 6).coerceAtLeast(1)
    Canvas(modifier.fillMaxWidth().height(ChartHeight).semantics { contentDescription = description }
        .pointerInput(history) {
            detectTapGestures { tap ->
                val left = axisWidth(measurer, ticks.map { it.second }, labelStyle) + AxisGap.toPx()
                val slot = (size.width - left) / count
                onSelect(((tap.x - left) / slot).toInt().coerceIn(0, count - 1))
            }
        }) {
        // 3. Cada barra ocupa su hueco; la elegida va en color pleno.
        val labels = history.bars.mapIndexedNotNull { index, item ->
            if (index % every == 0 || index == count - 1) ((index + 0.5f) / count) to barLabel(item.start) else null
        }
        val plot = drawAxes(measurer, ticks, axis.top, labelStyle, grid, labels, centered = true)
        val slot = plot.width / count
        history.bars.forEachIndexed { index, item ->
            val height = plot.height * chartFraction(item.expense, 0, axis.top)
            drawRoundRect(if (index == selectedIndex) bar else dim, Offset(plot.left + slot * index + slot * 0.18f, plot.bottom - height),
                Size(slot * 0.64f, height), CornerRadius(4.dp.toPx()))
        }
        history.average?.let { average ->
            val y = plot.bottom - plot.height * chartFraction(average, 0, axis.top)
            drawLine(habit, Offset(plot.left, y), Offset(plot.right, y), 2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f)))
        }
    }
}

/**
 * Leyenda de una gráfica: una muestra de línea continua o discontinua y su nombre.
 *
 * Entradas: color, si la línea es discontinua y texto.
 */
@Composable
fun ChartLegend(color: Color, dashed: Boolean, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Canvas(Modifier.width(18.dp).height(4.dp)) {
            drawLine(color, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), if (dashed) 2.dp.toPx() else 3.dp.toPx(),
                pathEffect = if (dashed) PathEffect.dashPathEffect(floatArrayOf(6f, 4f)) else null)
        }
        Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Área de dibujo que queda dentro de los ejes, en píxeles. */
private data class PlotArea(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
}

/** Ancho de la etiqueta más larga del eje vertical, en píxeles. */
private fun axisWidth(measurer: TextMeasurer, labels: List<String>, style: TextStyle): Float =
    labels.maxOf { measurer.measure(it, style).size.width }.toFloat()

/**
 * Dibuja la rejilla horizontal con sus importes a la izquierda y las etiquetas bajo el eje.
 *
 * Entradas: medidor de texto, marcas (importe y texto), máximo del eje, estilo, color de rejilla y
 * etiquetas horizontales como fracción del ancho; [centered] centra cada etiqueta en su posición.
 * Salida: área de dibujo restante. Las etiquetas de los extremos se alinean hacia dentro.
 */
private fun DrawScope.drawAxes(measurer: TextMeasurer, ticks: List<Pair<Long, String>>, max: Long, style: TextStyle,
    grid: Color, xLabels: List<Pair<Float, String>>, centered: Boolean = false): PlotArea {
    val gap = AxisGap.toPx()
    val left = axisWidth(measurer, ticks.map { it.second }, style) + gap
    val labelHeight = measurer.measure("0", style).size.height
    val top = labelHeight / 2f
    val plot = PlotArea(left, top, size.width, size.height - labelHeight - gap)
    ticks.forEach { (amount, text) ->
        val y = plot.bottom - plot.height * chartFraction(amount, 0, max)
        drawLine(grid, Offset(plot.left, y), Offset(plot.right, y), 1.dp.toPx())
        val layout = measurer.measure(text, style)
        drawText(layout, topLeft = Offset(left - gap - layout.size.width, y - layout.size.height / 2f))
    }
    xLabels.forEach { (fraction, text) ->
        val layout = measurer.measure(text, style)
        val anchor = plot.left + plot.width * fraction
        val x = if (centered) anchor - layout.size.width / 2f else anchor - layout.size.width * fraction
        drawText(layout, topLeft = Offset(x.coerceIn(plot.left - gap, size.width - layout.size.width), plot.bottom + gap))
    }
    return plot
}


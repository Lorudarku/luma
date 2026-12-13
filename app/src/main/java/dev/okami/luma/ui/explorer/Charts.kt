package dev.okami.luma.ui.explorer

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.okami.luma.R
import dev.okami.luma.domain.model.BalancePoint
import dev.okami.luma.domain.model.ExplorerDashboard
import dev.okami.luma.ui.common.LegendDot
import dev.okami.luma.ui.common.LumaCard
import dev.okami.luma.ui.common.formatMoneyDisplay
import dev.okami.luma.ui.common.formatPercentDisplay
import dev.okami.luma.ui.theme.LumaThemeTokens
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.math.abs

private val ChartDate: DateTimeFormatter = DateTimeFormatter.ofPattern("dd/MM/uuuu")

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

/**
 * Línea de saldo mínima, sin ejes, para tarjetas de resumen.
 *
 * Entradas: puntos de saldo, descripción accesible y modificador (define el tamaño).
 * Salida: área con degradado dorado y línea con el último punto marcado.
 */
@Composable
fun Sparkline(points: List<BalancePoint>, description: String, modifier: Modifier = Modifier) {
    if (points.size < 2) return
    val line = MaterialTheme.colorScheme.primary
    val dot = MaterialTheme.colorScheme.surface
    val low = points.minOf { it.balanceMinor }
    val high = points.maxOf { it.balanceMinor }
    Canvas(modifier.semantics { contentDescription = description }) {
        val inset = 6.dp.toPx()
        val coordinates = points.mapIndexed { index, point ->
            Offset(size.width * index / points.lastIndex,
                inset + (size.height - 2 * inset) * (1f - chartFraction(point.balanceMinor, low, high)))
        }
        drawBalanceArea(coordinates, line)
        drawCircle(line, 4.5.dp.toPx(), coordinates.last())
        drawCircle(dot, 2.dp.toPx(), coordinates.last())
    }
}

/**
 * Dibuja el área bajo la curva y la línea de saldo con el color principal.
 *
 * Entradas: coordenadas ya calculadas y color de la serie.
 */
private fun DrawScope.drawBalanceArea(coordinates: List<Offset>, color: Color) {
    val stroke = Path().apply {
        moveTo(coordinates.first().x, coordinates.first().y)
        coordinates.drop(1).forEach { lineTo(it.x, it.y) }
    }
    val area = Path().apply {
        addPath(stroke)
        lineTo(coordinates.last().x, size.height)
        lineTo(coordinates.first().x, size.height)
        close()
    }
    drawPath(area, Brush.verticalGradient(listOf(color.copy(alpha = 0.28f), color.copy(alpha = 0f))))
    drawPath(stroke, color, style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
}

/**
 * Tarjeta de saldo con ejes exactos, punto seleccionable, gesto para cambiar de periodo y tabla.
 *
 * Entradas: puntos, moneda, título, aclaración opcional y desplazamiento de periodo.
 * Salida: gráfica accesible; el valor seleccionado y la tabla muestran importes exactos.
 * Pasos: 1) calcula extremos y marcas del eje Y con BigDecimal; 2) dibuja rejilla, área, línea y
 * selección; 3) tocar selecciona un punto y deslizar horizontalmente cambia de periodo.
 */
@Composable
fun BalanceChartCard(points: List<BalancePoint>, currency: String, title: String, hint: String?, onShift: (Int) -> Unit) {
    if (points.isEmpty()) return
    // 1. Extremos y marcas exactos; Float solo para posiciones en pantalla.
    val low = points.minOf { it.balanceMinor }
    val high = points.maxOf { it.balanceMinor }
    val range = BigDecimal.valueOf(high).subtract(BigDecimal.valueOf(low))
    val ticks = (0..2).map { index ->
        BigDecimal.valueOf(high).subtract(range.multiply(BigDecimal(index)).divide(BigDecimal(2), 0, RoundingMode.HALF_UP)).longValueExact()
    }
    val line = MaterialTheme.colorScheme.primary
    val grid = MaterialTheme.colorScheme.outlineVariant
    val zero = MaterialTheme.colorScheme.outline
    val surface = MaterialTheme.colorScheme.surface
    var selected by remember(points) { mutableIntStateOf(points.lastIndex) }
    var table by remember { mutableStateOf(false) }
    LumaCard(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            TextButton(onClick = { table = !table }) {
                Text(stringResource(if (table) R.string.analysis_hide_table else R.string.analysis_show_table))
            }
        }
        Text(stringResource(R.string.analysis_selected_point, points[selected].date.format(ChartDate),
            formatMoneyDisplay(points[selected].balanceMinor, currency)), style = MaterialTheme.typography.bodyMedium)
        Row(Modifier.height(180.dp)) {
            Canvas(Modifier.weight(1f).fillMaxHeight().padding(vertical = 8.dp)
                .semantics { contentDescription = title }
                .pointerInput(points) { detectTapGestures { offset -> selected = ((offset.x / size.width) * points.lastIndex).toInt().coerceIn(points.indices) } }
                .pointerInput(points) {
                    var drag = 0f
                    detectHorizontalDragGestures(onDragStart = { drag = 0f }, onDragCancel = { drag = 0f },
                        onDragEnd = { if (abs(drag) > 56.dp.toPx()) onShift(if (drag < 0) 1 else -1) }) { change, amount -> change.consume(); drag += amount }
                }) {
                // 2. Rejilla discreta, cero marcado si la curva lo cruza, área y selección.
                repeat(3) { index -> val y = size.height * index / 2; drawLine(grid, Offset(0f, y), Offset(size.width, y), 1.dp.toPx()) }
                if (low < 0 && high > 0) {
                    val zeroY = size.height * (1f - chartFraction(0, low, high))
                    drawLine(zero, Offset(0f, zeroY), Offset(size.width, zeroY), 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f)))
                }
                val coordinates = points.mapIndexed { index, point ->
                    Offset(size.width * index / points.lastIndex.coerceAtLeast(1), size.height * (1f - chartFraction(point.balanceMinor, low, high)))
                }
                if (coordinates.size > 1) drawBalanceArea(coordinates, line)
                val focus = coordinates[selected]
                drawLine(line.copy(alpha = 0.5f), Offset(focus.x, 0f), Offset(focus.x, size.height), 1.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f)))
                drawCircle(line, 5.dp.toPx(), focus)
                drawCircle(surface, 2.dp.toPx(), focus)
            }
            Column(Modifier.fillMaxHeight().widthIn(max = 110.dp).padding(start = 8.dp), verticalArrangement = Arrangement.SpaceBetween) {
                ticks.forEach { tick ->
                    Text(formatMoneyDisplay(tick, currency), style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(points.first().date.format(ChartDate), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(points.last().date.format(ChartDate), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        hint?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        if (table) points.forEach {
            Text("${it.date.format(ChartDate)} · ${formatMoneyDisplay(it.balanceMinor, currency)}", style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/**
 * Barras de ingresos y gastos por intervalo; tocar una abre la lista exacta que la compone.
 *
 * Entradas: panel de la moneda y acción con la fecha final del intervalo elegido.
 * Salida: tarjeta con leyenda, escala máxima y tabla alternativa con botones por intervalo.
 */
@Composable
fun FlowBarsCard(data: ExplorerDashboard, onSelect: (LocalDate) -> Unit) {
    val max = data.flow.maxOfOrNull { maxOf(it.income, it.expense) }?.coerceAtLeast(1) ?: 1
    var table by remember { mutableStateOf(false) }
    val finance = LumaThemeTokens.financeColors
    val baseline = MaterialTheme.colorScheme.outlineVariant
    val title = stringResource(R.string.analysis_flow_title)
    LumaCard(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            TextButton(onClick = { table = !table }) {
                Text(stringResource(if (table) R.string.analysis_hide_table else R.string.analysis_show_table))
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            LegendLabel(finance.income, stringResource(R.string.income))
            LegendLabel(finance.expense, stringResource(R.string.expenses))
        }
        Canvas(Modifier.fillMaxWidth().height(150.dp).semantics { contentDescription = title }.pointerInput(data.flow) {
            detectTapGestures { offset ->
                if (data.flow.isNotEmpty()) onSelect(data.flow[((offset.x / size.width) * data.flow.size).toInt().coerceIn(data.flow.indices)].date)
            }
        }) {
            val slot = size.width / data.flow.size.coerceAtLeast(1)
            val bar = (slot * 0.36f).coerceAtMost(14.dp.toPx())
            val radius = CornerRadius(bar / 2, bar / 2)
            data.flow.forEachIndexed { index, point ->
                val center = index * slot + slot / 2
                listOf(point.income to finance.income, point.expense to finance.expense).forEachIndexed { side, (amount, color) ->
                    if (amount == 0L) return@forEachIndexed
                    val height = (chartFraction(amount, 0, max) * size.height).coerceAtLeast(2.dp.toPx())
                    val left = if (side == 0) center - bar - 1.dp.toPx() else center + 1.dp.toPx()
                    drawRoundRect(color, Offset(left, size.height - height), Size(bar, height), radius)
                }
            }
            drawLine(baseline, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx())
        }
        if (data.flow.isNotEmpty()) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(data.flow.first().date.format(ChartDate), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(data.flow.last().date.format(ChartDate), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text("${stringResource(R.string.analysis_flow_max, formatMoneyDisplay(max, data.currency))} · ${stringResource(R.string.analysis_flow_hint)}",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (table) data.flow.forEach { point ->
            TextButton(onClick = { onSelect(point.date) }) {
                Text("${point.date.format(ChartDate)}: +${formatMoneyDisplay(point.income, data.currency)} / −${formatMoneyDisplay(point.expense, data.currency)}")
            }
        }
    }
}

/** Una categoría del reparto con su posición para el color. */
private data class CategorySlice(val id: String?, val amount: Long, val percent: BigDecimal)

/**
 * Anillo del gasto por categoría con su leyenda completa; tocar una fila abre sus movimientos.
 *
 * Entradas: panel de la moneda, nombre visible de cada categoría y acción de detalle.
 * Salida: anillo con las cinco mayores y «otras», y una fila pulsable por cada categoría.
 * Pasos: 1) ordena de mayor a menor; 2) dibuja arcos proporcionales con un pequeño hueco;
 * 3) lista todas las categorías con importe exacto y porcentaje.
 */
@Composable
fun CategoryDonutCard(data: ExplorerDashboard, labelOf: @Composable (String?) -> String, onSelect: (String?) -> Unit) {
    // 1. Las mayores primero; el resto comparte un color neutro.
    val slices = data.categoryExpenses.entries.sortedByDescending { it.value }
        .map { (id, amount) -> CategorySlice(id, amount, data.categoryPercentages[id] ?: BigDecimal.ZERO) }
    if (slices.isEmpty()) return
    val finance = LumaThemeTokens.financeColors
    val colorOf = { index: Int -> if (index < DONUT_SERIES) finance.series(index) else finance.chartRest }
    val description = stringResource(R.string.analysis_category_chart)
    LumaCard(Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.explore_category_spending), style = MaterialTheme.typography.titleMedium)
        Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(168.dp).semantics { contentDescription = description }) {
                // 2. Arcos exactos en proporción; Float solo para ángulos.
                val stroke = 24.dp.toPx()
                val gap = if (slices.size > 1) 2f else 0f
                var angle = -90f
                slices.forEachIndexed { index, slice ->
                    val sweep = 360f * chartFraction(slice.amount, 0, data.expense.coerceAtLeast(1))
                    if (sweep > gap) drawArc(colorOf(index), angle + gap / 2, sweep - gap, useCenter = false,
                        topLeft = Offset(stroke / 2, stroke / 2), size = Size(size.width - stroke, size.height - stroke),
                        style = Stroke(stroke))
                    angle += sweep
                }
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(stringResource(R.string.analysis_total), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(formatMoneyDisplay(data.expense, data.currency), style = MaterialTheme.typography.titleSmall,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 110.dp))
            }
        }
        // 3. Leyenda completa: la alternativa accesible al anillo.
        slices.forEachIndexed { index, slice ->
            CategoryShareRow(colorOf(index), labelOf(slice.id), slice.percent, slice.amount, data.currency) { onSelect(slice.id) }
        }
    }
}

/** Número de categorías con color propio en el anillo y la barra de reparto. */
internal const val DONUT_SERIES = 5

/**
 * Fila de reparto: punto de color, nombre, porcentaje e importe exacto; pulsable.
 *
 * Entradas: color, etiqueta, porcentaje, importe, moneda y acción.
 */
@Composable
fun CategoryShareRow(color: Color, label: String, percent: BigDecimal, amount: Long, currency: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        LegendDot(color)
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(formatPercentDisplay(percent), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(formatMoneyDisplay(amount, currency), style = MaterialTheme.typography.titleSmall)
    }
}

/**
 * Punto y texto de una leyenda.
 *
 * Entradas: color de la serie y su nombre.
 */
@Composable
private fun LegendLabel(color: Color, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        LegendDot(color)
        Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

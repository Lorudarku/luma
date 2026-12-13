package dev.okami.luma.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.okami.luma.R
import dev.okami.luma.domain.model.Category
import dev.okami.luma.ui.theme.LumaThemeTokens

/**
 * Color de las tarjetas: blanco sobre el fondo crema en claro y una superficie elevada en oscuro.
 *
 * Salida: color de contenedor coherente con el tema aplicado.
 */
@Composable
@ReadOnlyComposable
fun lumaCardColor(): Color {
    val scheme = MaterialTheme.colorScheme
    return if (scheme.background.luminance() > 0.5f) scheme.surfaceContainerLowest else scheme.surfaceContainer
}

/**
 * Tarjeta base de Luma: esquinas amplias, sin sombra y con el color de [lumaCardColor].
 *
 * Entradas: modificador, acción opcional al pulsar, relleno interior y contenido en columna.
 * Salida: [Surface] pulsable solo si se proporciona [onClick].
 */
@Composable
fun LumaCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    contentPadding: PaddingValues = PaddingValues(16.dp),
    verticalArrangement: Arrangement.Vertical = Arrangement.spacedBy(8.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = MaterialTheme.shapes.large
    val body: @Composable () -> Unit = {
        Column(Modifier.padding(contentPadding), verticalArrangement = verticalArrangement, content = content)
    }
    if (onClick == null) Surface(modifier, shape = shape, color = lumaCardColor(), content = body)
    else Surface(onClick = onClick, modifier = modifier, shape = shape, color = lumaCardColor(), content = body)
}

/**
 * Título de sección con una acción de texto opcional alineada a la derecha.
 *
 * Entradas: título, etiqueta y acción opcionales.
 * Salida: fila marcada como encabezado para lectores de pantalla.
 */
@Composable
fun SectionHeader(title: String, modifier: Modifier = Modifier, actionLabel: String? = null, onAction: (() -> Unit)? = null) {
    Row(modifier.fillMaxWidth().heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f).semantics { heading() })
        if (actionLabel != null && onAction != null) TextButton(onClick = onAction) { Text(actionLabel) }
    }
}

/**
 * Círculo con el emoji de la categoría o, sin categoría, una flecha que indica el tipo.
 *
 * Entradas: categoría opcional, si es ingreso y diámetro.
 * Salida: avatar decorativo; el texto de la fila ya nombra la categoría.
 */
@Composable
fun CategoryAvatar(category: Category?, isIncome: Boolean, modifier: Modifier = Modifier, size: Dp = 40.dp) {
    val finance = LumaThemeTokens.financeColors
    val container = if (isIncome) finance.incomeContainer else MaterialTheme.colorScheme.surfaceContainerHigh
    Box(modifier.size(size).clip(CircleShape).background(container), contentAlignment = Alignment.Center) {
        when {
            category != null -> Text(category.emoji, fontSize = (size.value * 0.45f).sp)
            else -> Icon(
                painterResource(if (isIncome) R.drawable.ic_arrow_down else R.drawable.ic_arrow_up),
                contentDescription = null,
                tint = if (isIncome) finance.income else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(size * 0.5f),
            )
        }
    }
}

/** Sentido de una variación para colorear su píldora. */
enum class Trend { UP, DOWN, FLAT }

/**
 * Píldora compacta con una variación: verde si mejora el balance, roja si empeora.
 *
 * Entradas: texto ya formateado y sentido de la variación.
 * Salida: etiqueta con flecha textual; el color nunca es la única pista.
 */
@Composable
fun TrendPill(text: String, trend: Trend, modifier: Modifier = Modifier) {
    val finance = LumaThemeTokens.financeColors
    val (container, content, arrow) = when (trend) {
        Trend.UP -> Triple(finance.incomeContainer, finance.income, "▲")
        Trend.DOWN -> Triple(finance.expenseContainer, MaterialTheme.colorScheme.error, "▼")
        Trend.FLAT -> Triple(MaterialTheme.colorScheme.surfaceContainerHigh, MaterialTheme.colorScheme.onSurfaceVariant, "=")
    }
    Surface(modifier, shape = MaterialTheme.shapes.small, color = container, contentColor = content) {
        Text("$arrow $text", style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp))
    }
}

/**
 * Punto de color de una leyenda.
 *
 * Entradas: color y diámetro.
 */
@Composable
fun LegendDot(color: Color, modifier: Modifier = Modifier, size: Dp = 10.dp) {
    Box(modifier.size(size).clip(CircleShape).background(color))
}

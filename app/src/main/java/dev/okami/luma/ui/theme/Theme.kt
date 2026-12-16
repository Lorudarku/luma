package dev.okami.luma.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

private val DarkColorScheme = darkColorScheme(
    primary = GoldPrimaryDark,
    onPrimary = GoldOnPrimaryDark,
    primaryContainer = GoldPrimaryContainerDark,
    onPrimaryContainer = GoldOnPrimaryContainerDark,
    secondary = GoldSecondaryDark,
    secondaryContainer = GoldSecondaryContainerDark,
    onSecondaryContainer = GoldOnSecondaryContainerDark,
    tertiary = GoldTertiaryDark,
    error = ExpenseRedDark,
    errorContainer = ExpenseRedContainerDark,
    background = WarmBackgroundDark,
    onBackground = InkDark,
    surface = WarmBackgroundDark,
    onSurface = InkDark,
    surfaceVariant = WarmSurfaceVariantDark,
    onSurfaceVariant = InkVariantDark,
    surfaceContainerLowest = WarmSurfaceLowestDark,
    surfaceContainerLow = WarmSurfaceLowDark,
    surfaceContainer = WarmSurfaceContainerDark,
    surfaceContainerHigh = WarmSurfaceHighDark,
    surfaceContainerHighest = WarmSurfaceHighestDark,
    outline = OutlineDark,
    outlineVariant = OutlineVariantDark,
)

private val LightColorScheme = lightColorScheme(
    primary = GoldPrimaryLight,
    onPrimary = GoldOnPrimaryLight,
    primaryContainer = GoldPrimaryContainerLight,
    onPrimaryContainer = GoldOnPrimaryContainerLight,
    secondary = GoldSecondaryLight,
    secondaryContainer = GoldSecondaryContainerLight,
    onSecondaryContainer = GoldOnSecondaryContainerLight,
    tertiary = GoldTertiaryLight,
    error = ExpenseRedLight,
    errorContainer = ExpenseRedContainerLight,
    background = WarmBackgroundLight,
    onBackground = InkLight,
    surface = WarmBackgroundLight,
    onSurface = InkLight,
    surfaceVariant = WarmSurfaceVariantLight,
    onSurfaceVariant = InkVariantLight,
    surfaceContainerLowest = WarmSurfaceLowestLight,
    surfaceContainerLow = WarmSurfaceLowLight,
    surfaceContainer = WarmSurfaceContainerLight,
    surfaceContainerHigh = WarmSurfaceHighLight,
    surfaceContainerHighest = WarmSurfaceHighestLight,
    outline = OutlineLight,
    outlineVariant = OutlineVariantLight,
)

/**
 * Colores semánticos que Material 3 no modela: importes y series de gráficas.
 *
 * Se resuelven desde [LumaTheme] para que sigan el tema aplicado, no solo la preferencia del sistema.
 * [chartSeries] asigna colores por posición; [chartRest] agrupa el resto de categorías.
 */
@Immutable
data class FinanceColors(
    val income: Color,
    val expense: Color,
    val incomeContainer: Color,
    val expenseContainer: Color,
    val chartSeries: List<Color>,
    val chartRest: Color,
) {
    /**
     * Devuelve el color de una serie por su posición, repitiendo la paleta si hace falta.
     *
     * Entrada: índice no negativo de la serie.
     * Salida: color estable para ese índice.
     */
    fun series(index: Int): Color = chartSeries[index.mod(chartSeries.size)]
}

private val LightFinanceColors = FinanceColors(
    income = IncomeGreenLight, expense = ExpenseRedLight,
    incomeContainer = IncomeGreenContainerLight, expenseContainer = ExpenseRedContainerLight,
    chartSeries = ChartSeriesLight, chartRest = ChartRestLight,
)
private val DarkFinanceColors = FinanceColors(
    income = IncomeGreenDark, expense = ExpenseRedDark,
    incomeContainer = IncomeGreenContainerDark, expenseContainer = ExpenseRedContainerDark,
    chartSeries = ChartSeriesDark, chartRest = ChartRestDark,
)

private val LocalFinanceColors = staticCompositionLocalOf { LightFinanceColors }

/** Acceso a los tokens propios de Luma, análogo a [MaterialTheme]. */
object LumaThemeTokens {
    /**
     * Devuelve los colores de importes y gráficas del [LumaTheme] más cercano.
     *
     * Salida: paleta clara u oscura según el `darkTheme` con el que se aplicó el tema.
     */
    val financeColors: FinanceColors
        @Composable
        @ReadOnlyComposable
        get() = LocalFinanceColors.current
}

/**
 * Aplica el sistema visual dorado de Luma en tema claro u oscuro.
 *
 * Entradas: si debe usarse el tema oscuro (por defecto, la preferencia del sistema) y contenido hijo.
 * Salida: contenido envuelto en [MaterialTheme] y con [FinanceColors] disponibles.
 * Pasos: elige la paleta dorada oscura/clara, publica los colores financieros y después
 * tipografía, formas, colores y contenido.
 */
@Composable
fun LumaTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    // 1. Una paleta propia evita que los colores dinámicos sustituyan el dorado por azul.
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme
    val financeColors = if (darkTheme) DarkFinanceColors else LightFinanceColors

    // 2. Los tokens propios y MaterialTheme se publican juntos para que siempre coincidan.
    CompositionLocalProvider(LocalFinanceColors provides financeColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = Typography,
            shapes = LumaShapes,
            content = content
        )
    }
}

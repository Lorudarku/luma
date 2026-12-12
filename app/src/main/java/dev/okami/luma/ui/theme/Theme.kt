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
    secondary = GoldSecondaryDark,
    tertiary = GoldTertiaryDark,
    error = ExpenseRedDark,
    background = WarmBackgroundDark,
    surface = WarmSurfaceDark,
    surfaceVariant = WarmSurfaceVariantDark,
)

private val LightColorScheme = lightColorScheme(
    primary = GoldPrimaryLight,
    secondary = GoldSecondaryLight,
    tertiary = GoldTertiaryLight,
    error = ExpenseRedLight,
    background = WarmBackgroundLight,
    surface = WarmSurfaceLight,
    surfaceVariant = WarmSurfaceVariantLight,
)

/**
 * Colores semánticos de importes que Material 3 no modela: ingreso y gasto.
 *
 * Se resuelven desde [LumaTheme] para que sigan el tema aplicado, no solo la preferencia del sistema.
 */
@Immutable
data class FinanceColors(val income: Color, val expense: Color)

private val LightFinanceColors = FinanceColors(income = IncomeGreenLight, expense = ExpenseRedLight)
private val DarkFinanceColors = FinanceColors(income = IncomeGreenDark, expense = ExpenseRedDark)

private val LocalFinanceColors = staticCompositionLocalOf { LightFinanceColors }

/** Acceso a los tokens propios de Luma, análogo a [MaterialTheme]. */
object LumaThemeTokens {
    /**
     * Devuelve los colores de ingreso y gasto del [LumaTheme] más cercano.
     *
     * Salida: paleta clara u oscura según el `darkTheme` con el que se aplicó el tema.
     */
    val financeColors: FinanceColors
        @Composable
        @ReadOnlyComposable
        get() = LocalFinanceColors.current
}

/**
 * Aplica el sistema visual dorado estable de Luma en tema claro u oscuro.
 *
 * Entradas: preferencia de tema oscuro y contenido hijo.
 * Salida: contenido envuelto en [MaterialTheme] y con [FinanceColors] disponibles.
 * Pasos: elige la paleta dorada oscura/clara, publica los colores financieros y después
 * tipografía, colores y contenido.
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

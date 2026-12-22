package dev.okami.luma.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/** Dígitos de ancho fijo: las columnas de importes quedan alineadas y no «bailan» al cambiar. */
private const val TABULAR_FIGURES = "tnum"

private val Base = Typography()

/**
 * Escala tipográfica de Luma sobre la fuente del sistema, sin fuentes descargables.
 *
 * Las cifras grandes (display/headline) usan pesos medios y dígitos tabulares; el texto corrido
 * conserva los valores de Material 3.
 */
val Typography = Typography(
    displaySmall = Base.displaySmall.copy(
        fontWeight = FontWeight.SemiBold, fontSize = 40.sp, lineHeight = 48.sp,
        letterSpacing = (-1).sp, fontFeatureSettings = TABULAR_FIGURES,
    ),
    headlineLarge = Base.headlineLarge.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = TABULAR_FIGURES),
    headlineMedium = Base.headlineMedium.copy(
        fontWeight = FontWeight.SemiBold, letterSpacing = (-0.4).sp, fontFeatureSettings = TABULAR_FIGURES,
    ),
    headlineSmall = Base.headlineSmall.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = TABULAR_FIGURES),
    titleLarge = Base.titleLarge.copy(fontWeight = FontWeight.SemiBold),
    titleMedium = Base.titleMedium.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = TABULAR_FIGURES),
    titleSmall = Base.titleSmall.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = TABULAR_FIGURES),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Normal,
        fontSize = 16.sp,
        lineHeight = 24.sp,
        letterSpacing = 0.5.sp,
    ),
    bodySmall = Base.bodySmall.copy(fontFeatureSettings = TABULAR_FIGURES),
    labelSmall = Base.labelSmall.copy(fontFeatureSettings = TABULAR_FIGURES),
)

package dev.okami.luma.ui.theme

import androidx.compose.ui.graphics.Color

// Dirección «Dorado sereno»: dorado como acento, superficies cálidas y cifras en tinta neutra.

// Tema claro.
val GoldPrimaryLight = Color(0xFF735C00)
val GoldOnPrimaryLight = Color(0xFFFFFFFF)
val GoldPrimaryContainerLight = Color(0xFFFFE08A)
val GoldOnPrimaryContainerLight = Color(0xFF241A00)
val GoldSecondaryLight = Color(0xFF675E40)
val GoldSecondaryContainerLight = Color(0xFFEFE2BC)
val GoldOnSecondaryContainerLight = Color(0xFF211B04)
val GoldTertiaryLight = Color(0xFF2F6F8F)
val InkLight = Color(0xFF1F1B13)
val InkVariantLight = Color(0xFF5C5444)
val OutlineLight = Color(0xFF7E7663)
val OutlineVariantLight = Color(0xFFD8CDB4)
val WarmBackgroundLight = Color(0xFFFFF9EE)
val WarmSurfaceLowestLight = Color(0xFFFFFFFF)
val WarmSurfaceLowLight = Color(0xFFFFFBF4)
val WarmSurfaceContainerLight = Color(0xFFF5EDDA)
val WarmSurfaceHighLight = Color(0xFFEFE7D4)
val WarmSurfaceHighestLight = Color(0xFFE9E1CE)
val WarmSurfaceVariantLight = Color(0xFFEDE1C9)

// Tema oscuro.
val GoldPrimaryDark = Color(0xFFE9C349)
val GoldOnPrimaryDark = Color(0xFF3C2F00)
val GoldPrimaryContainerDark = Color(0xFF574500)
val GoldOnPrimaryContainerDark = Color(0xFFFFE08A)
val GoldSecondaryDark = Color(0xFFD3C6A1)
val GoldSecondaryContainerDark = Color(0xFF4E4629)
val GoldOnSecondaryContainerDark = Color(0xFFEFE2BC)
val GoldTertiaryDark = Color(0xFF8CCDEE)
val InkDark = Color(0xFFEDE1CF)
val InkVariantDark = Color(0xFFD0C5B0)
val OutlineDark = Color(0xFF99907C)
val OutlineVariantDark = Color(0xFF4D4639)
val WarmBackgroundDark = Color(0xFF16130E)
val WarmSurfaceLowestDark = Color(0xFF110E09)
val WarmSurfaceLowDark = Color(0xFF1E1B15)
val WarmSurfaceContainerDark = Color(0xFF231F19)
val WarmSurfaceHighDark = Color(0xFF2D2A23)
val WarmSurfaceHighestDark = Color(0xFF38342D)
val WarmSurfaceVariantDark = Color(0xFF4D4639)

// Importes: verde para ingresos y rojo para gastos/errores, con contraste en ambos temas.
val IncomeGreenLight = Color(0xFF006D3A)
val IncomeGreenContainerLight = Color(0xFFDDF5E5)
val IncomeGreenDark = Color(0xFF6DDB9B)
val IncomeGreenContainerDark = Color(0xFF0E3B24)
val ExpenseRedLight = Color(0xFFB3261E)
val ExpenseRedContainerLight = Color(0xFFFCE4E1)
val ExpenseRedDark = Color(0xFFFFB4AB)
val ExpenseRedContainerDark = Color(0xFF5C1712)

// Series de gráficas: tonos que se distinguen también por luminosidad, no solo por matiz.
val ChartSeriesLight = listOf(
    Color(0xFF735C00), Color(0xFF2F6F8F), Color(0xFFD08A3C), Color(0xFF7A5BA6),
    Color(0xFF4F7A3A), Color(0xFFB0577A),
)
val ChartSeriesDark = listOf(
    Color(0xFFE9C349), Color(0xFF8CCDEE), Color(0xFFF2AE6B), Color(0xFFC6AEF0),
    Color(0xFFA6D38C), Color(0xFFF0A3C2),
)
val ChartRestLight = Color(0xFFCFC6B2)
val ChartRestDark = Color(0xFF6A6252)

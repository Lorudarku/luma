package dev.okami.luma.ui.explorer

import org.junit.Assert.assertEquals
import org.junit.Test

/** Ejes de las gráficas: cifras redondas, en unidades enteras y sin espacio vacío excesivo. */
class ChartAxisTest {
    /** Entrada: máximos en céntimos de euro. Salida: paso redondo y entre dos y cuatro tramos. */
    @Test fun axisCoversMaximumWithRoundSteps() {
        assertEquals(AxisScale(50_000, 3), niceAxis(105_000, 2)) // 1.050 € → 0, 500, 1.000, 1.500
        assertEquals(AxisScale(50_000, 2), niceAxis(88_803, 2)) // 888,03 € → 0, 500, 1.000
        assertEquals(AxisScale(100, 2), niceAxis(1, 2)) // nunca menos de una unidad
        assertEquals(AxisScale(1, 4), niceAxis(4, 0)) // monedas sin decimales
        assertEquals(listOf(0L, 50_000L, 100_000L, 150_000L), niceAxis(105_000, 2).ticks)
    }
}

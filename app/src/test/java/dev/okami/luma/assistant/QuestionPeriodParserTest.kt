package dev.okami.luma.assistant

import dev.okami.luma.domain.model.StatisticsPeriod
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** El periodo de una pregunta sale de reglas fijas, nunca del modelo. Hoy es lunes 14/12/2026. */
class QuestionPeriodParserTest {
    private val today = LocalDate.of(2026, 12, 14)

    /** Cada frase da un inicio y un fin inclusivos exactos. */
    @Test fun `reads common periods`() {
        mapOf(
            "¿cuánto he gastado hoy?" to ("2026-12-14" to "2026-12-14"),
            "¿y ayer?" to ("2026-12-13" to "2026-12-13"),
            "el día 20" to ("2026-11-20" to "2026-11-20"),
            "el viernes" to ("2026-12-11" to "2026-12-11"),
            "el lunes" to ("2026-12-07" to "2026-12-07"),
            "el fin de semana" to ("2026-12-12" to "2026-12-13"),
            "esta semana" to ("2026-12-14" to "2026-12-20"),
            "la semana pasada" to ("2026-12-07" to "2026-12-13"),
            "en total este mes" to ("2026-12-01" to "2026-12-31"),
            "el mes pasado" to ("2026-11-01" to "2026-11-30"),
            "este año" to ("2026-01-01" to "2026-12-31"),
            "el año pasado" to ("2025-01-01" to "2025-12-31"),
            "en 2024" to ("2024-01-01" to "2024-12-31"),
            "en noviembre" to ("2026-11-01" to "2026-11-30"),
            "en febrero de 2024" to ("2024-02-01" to "2024-02-29"),
            "el 5 de noviembre" to ("2026-11-05" to "2026-11-05"),
            "el 24 de diciembre" to ("2026-12-24" to "2026-12-24"),
            "del 3 al 10 de noviembre" to ("2026-11-03" to "2026-11-10"),
            "de enero a marzo" to ("2026-01-01" to "2026-03-31"),
            "desde octubre" to ("2026-10-01" to "2026-12-14"),
            "en los últimos 30 días" to ("2026-11-15" to "2026-12-14"),
            "los últimos tres meses" to ("2026-09-15" to "2026-12-14"),
        ).forEach { (text, expected) ->
            val period = AssistantLanguage.SPANISH.periods.find(text, today)
            assertEquals(text, expected, period?.start.toString() to period?.end.toString())
        }
    }

    /** En enero, «diciembre» es el del año anterior y un rango puede cruzar el año. */
    @Test fun `months without a year are the most recent ones`() {
        val january = LocalDate.of(2027, 1, 10)
        assertEquals(LocalDate.of(2026, 12, 1), AssistantLanguage.SPANISH.periods.find("en diciembre", january)?.start)
        val crossing = AssistantLanguage.SPANISH.periods.find("de noviembre a enero", january)
        assertEquals(LocalDate.of(2026, 11, 1) to LocalDate.of(2027, 1, 31), crossing?.start to crossing?.end)
    }

    /** Las escalas naturales se conservan para nombrarlas; «en total» no tiene inicio. */
    @Test fun `keeps the natural scale and the whole history`() {
        assertEquals(StatisticsPeriod.MONTH, AssistantLanguage.SPANISH.periods.find("en noviembre", today)?.scale)
        assertEquals(QuestionPeriod(null, today), AssistantLanguage.SPANISH.periods.find("¿cuánto llevo en total?", today))
    }

    /** Sin periodo reconocible no se adivina: lo decide y lo avisa quien pregunta. */
    @Test fun `unknown periods are not guessed`() {
        listOf("¿cuánto he gastado en café?", "el 31 de noviembre", "mi mayor gasto").forEach {
            assertNull(it, AssistantLanguage.SPANISH.periods.find(it, today))
        }
    }
}

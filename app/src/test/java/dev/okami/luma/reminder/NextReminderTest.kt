package dev.okami.luma.reminder

import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Test

/** El aviso salta una vez al día a la hora del reloj, también al cambiar la hora. */
class NextReminderTest {
    private val madrid = ZoneId.of("Europe/Madrid")

    /** Hoy si no ha llegado la hora; mañana si ya ha pasado o es justo ahora. */
    @Test fun `today or tomorrow`() {
        val nine = LocalTime.of(21, 0)
        assertEquals(Instant.parse("2026-12-14T20:00:00Z"), nextReminder(nine, Instant.parse("2026-12-14T19:59:00Z"), madrid))
        assertEquals(Instant.parse("2026-12-15T20:00:00Z"), nextReminder(nine, Instant.parse("2026-12-14T20:00:00Z"), madrid))
        assertEquals(Instant.parse("2026-12-15T20:00:00Z"), nextReminder(nine, Instant.parse("2026-12-14T22:30:00Z"), madrid))
    }

    /** La noche del cambio de hora, las 21:00 siguen siendo las 21:00. */
    @Test fun `daylight saving keeps the clock time`() {
        assertEquals(Instant.parse("2027-03-28T19:00:00Z"),
            nextReminder(LocalTime.of(21, 0), Instant.parse("2027-03-27T20:30:00Z"), madrid))
        // Las 02:30 no existen ese día: se avisa a las 03:30, una sola vez.
        assertEquals(Instant.parse("2027-03-28T01:30:00Z"),
            nextReminder(LocalTime.of(2, 30), Instant.parse("2027-03-27T20:30:00Z"), madrid))
    }
}

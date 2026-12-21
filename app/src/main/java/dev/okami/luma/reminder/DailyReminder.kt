package dev.okami.luma.reminder

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.content.edit
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/** Hora propuesta la primera vez: al final del día, cuando ya se sabe qué se ha gastado. */
val DEFAULT_REMINDER_TIME: LocalTime = LocalTime.of(21, 0)

/** Elección del usuario; desactivado hasta que lo pida. */
data class ReminderSettings(val enabled: Boolean = false, val time: LocalTime = DEFAULT_REMINDER_TIME)

/**
 * Próximo instante en que toca avisar.
 *
 * Entradas: hora elegida, ahora y zona. Salida: hoy a esa hora si aún no ha llegado; si no, mañana.
 * Un cambio de hora se resuelve con las reglas de la zona: el aviso sigue a la hora del reloj.
 */
fun nextReminder(time: LocalTime, now: Instant, zone: ZoneId): Instant {
    val local = now.atZone(zone)
    val today = ZonedDateTime.of(local.toLocalDate(), time, zone).toInstant()
    return if (today > now) today else ZonedDateTime.of(local.toLocalDate().plusDays(1), time, zone).toInstant()
}

/**
 * Recordatorio diario opcional, local y sin red.
 *
 * Guarda solo si está activo y a qué hora, fuera de la base cifrada porque el aviso salta con Luma
 * bloqueada; no contiene ni consulta movimientos. Usa alarmas inexactas para no pedir el permiso
 * de alarmas exactas: llegan en los [WINDOW_MILLIS] siguientes a la hora y, si el teléfono lleva rato en
 * reposo, cuando el usuario lo coge. `setAndAllowWhileIdle` lo despertaría antes, pero con hasta una
 * hora de margen aunque esté en uso.
 */
class DailyReminder(context: Context) {
    private val context = context.applicationContext
    private val preferences = this.context.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)

    /** Lee la elección guardada; una hora ilegible vuelve a la predeterminada. */
    fun read(): ReminderSettings {
        val minutes = preferences.getInt(KEY_MINUTES, -1)
        val time = if (minutes in 0 until MINUTES_PER_DAY) LocalTime.of(minutes / 60, minutes % 60) else DEFAULT_REMINDER_TIME
        return ReminderSettings(preferences.getBoolean(KEY_ENABLED, false), time)
    }

    /** Guarda la elección y programa o cancela el aviso. */
    fun update(settings: ReminderSettings) {
        preferences.edit {
            putBoolean(KEY_ENABLED, settings.enabled)
            putInt(KEY_MINUTES, settings.time.hour * 60 + settings.time.minute)
        }
        schedule()
    }

    /**
     * Programa el próximo aviso según lo guardado, o lo cancela si está desactivado.
     *
     * Efectos: sustituye la alarma anterior, así que se puede llamar tantas veces como haga falta (al
     * abrir Luma, tras reiniciar el teléfono o al cambiar la hora).
     */
    fun schedule(now: Instant = Instant.now(), zone: ZoneId = ZoneId.systemDefault()) {
        val alarms = context.getSystemService(AlarmManager::class.java)
        val settings = read()
        val alarm = PendingIntent.getBroadcast(
            context, 0, Intent(context, ReminderReceiver::class.java).setAction(ReminderReceiver.ACTION_REMIND),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        if (settings.enabled) {
            alarms.setWindow(AlarmManager.RTC_WAKEUP, nextReminder(settings.time, now, zone).toEpochMilli(), WINDOW_MILLIS, alarm)
        } else {
            alarms.cancel(alarm)
        }
    }

    private companion object {
        const val FILE_NAME = "luma_reminder"
        const val KEY_ENABLED = "enabled"
        const val KEY_MINUTES = "minutes_of_day"
        const val MINUTES_PER_DAY = 24 * 60

        /** Margen de la alarma; Android no admite menos de diez minutos sin el permiso de exactas. */
        const val WINDOW_MILLIS = 10 * 60 * 1000L
    }
}

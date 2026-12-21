package dev.okami.luma.reminder

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import dev.okami.luma.MainActivity
import dev.okami.luma.R

/**
 * Muestra el recordatorio a su hora y lo vuelve a programar.
 *
 * No está exportado: solo recibe su propia alarma y avisos del sistema (reinicio, actualización de
 * Luma o cambio de hora), que borran o descolocan las alarmas.
 */
class ReminderReceiver : BroadcastReceiver() {
    /**
     * Atiende un aviso.
     *
     * Pasos: 1) si es la alarma y sigue activo, muestra la notificación; 2) en todos los casos programa
     * el siguiente, porque cada alarma vale para una sola vez.
     */
    override fun onReceive(context: Context, intent: Intent) {
        val reminder = DailyReminder(context)
        // 1. Una alarma que llega tarde, ya desactivada, no avisa.
        if (intent.action == ACTION_REMIND && reminder.read().enabled) notify(context)
        // 2. Desactivado, programar equivale a cancelar.
        reminder.schedule()
    }

    /** Notificación sin datos del usuario que abre Luma; sin permiso no se muestra nada. */
    private fun notify(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, context.getString(R.string.reminder_title), NotificationManager.IMPORTANCE_DEFAULT)
        )
        // Misma intención que el icono de Luma: vuelve a la app abierta en vez de crear otra pantalla.
        val open = Intent(context, MainActivity::class.java).setAction(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        manager.notify(NOTIFICATION_ID, NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_nav_transactions)
            .setContentTitle(context.getString(R.string.reminder_notification_title))
            .setContentText(context.getString(R.string.reminder_notification_body))
            .setContentIntent(PendingIntent.getActivity(context, 1, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .setAutoCancel(true)
            .build())
    }

    companion object {
        const val ACTION_REMIND = "dev.okami.luma.action.DAILY_REMINDER"
        private const val CHANNEL_ID = "daily_reminder"
        private const val NOTIFICATION_ID = 2
    }
}

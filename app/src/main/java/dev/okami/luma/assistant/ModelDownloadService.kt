package dev.okami.luma.assistant

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import dev.okami.luma.LumaApplication
import dev.okami.luma.MainActivity
import dev.okami.luma.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Servicio en primer plano que mantiene viva la descarga del modelo aunque el usuario salga de Luma.
 *
 * Muestra una notificación con el avance (sin datos del usuario) y se detiene al terminar. No se
 * exporta: solo Luma puede arrancarlo.
 */
class ModelDownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null

    /** No admite enlaces: solo se arranca. */
    override fun onBind(intent: Intent?): IBinder? = null

    /**
     * Pasa a primer plano y lanza la descarga si no está ya en marcha.
     *
     * Pasos: 1) notificación obligatoria del servicio; 2) descarga con avance; 3) al terminar,
     * quita la notificación y se detiene.
     */
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // 1. Android exige la notificación en pocos segundos tras arrancar.
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, getString(R.string.assistant_download_channel), NotificationManager.IMPORTANCE_LOW)
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification(0L), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFICATION_ID, notification(0L))
        }
        if (job?.isActive == true) return START_NOT_STICKY
        // 2. El controlador publica el estado; aquí solo se refleja en la notificación.
        val controller = (application as LumaApplication).modelDownloads
        job = scope.launch {
            try {
                controller.run { bytes -> showProgress(manager, bytes) }
            } finally {
                controller.onStopped()
                // 3. Terminada (bien o mal), la notificación sobra.
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    /**
     * Actualiza el avance de la notificación si el usuario permite notificaciones.
     *
     * Luma no pide ese permiso solo para esto: sin él, el avance se ve dentro de la app.
     */
    private fun showProgress(manager: NotificationManager, bytes: Long) {
        val allowed = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        if (allowed) manager.notify(NOTIFICATION_ID, notification(bytes))
    }

    /** Android 15+ limita el tiempo de las sincronizaciones: se detiene y se retoma al volver a Luma. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        stopSelf()
    }

    /** Cancela la descarga; el archivo parcial se conserva para reanudarla. */
    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    /**
     * Notificación de avance.
     *
     * Entrada: bytes descargados. Salida: notificación silenciosa que abre Luma al tocarla.
     */
    private fun notification(bytes: Long): Notification {
        val total = (application as LumaApplication).modelDownloads.state.value.totalBytes
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_assistant)
            .setContentTitle(getString(R.string.assistant_download_notification))
            .setProgress(PROGRESS_MAX, (bytes * PROGRESS_MAX / total).toInt(), bytes == 0L)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(open)
            .build()
    }

    private companion object {
        const val CHANNEL_ID = "assistant_download"
        const val NOTIFICATION_ID = 1
        const val PROGRESS_MAX = 1000
    }
}

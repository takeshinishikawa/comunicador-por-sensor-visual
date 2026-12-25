package io.github.takeshinishikawa.comunicador.safety

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder

/** A chamada em curso neste processo, para o serviço saber se ainda há o que manter e a quem mandar o "Silenciar". */
internal object OngoingCall {
    /** `null` = nenhuma chamada em curso. */
    @Volatile var silence: (() -> Unit)? = null
}

/**
 * Mantém o processo vivo e mostra a notificação enquanto a campainha toca. **Não** toca nada: o som é do processo
 * ([AlarmTone]), então a campainha funciona mesmo se o Android recusar o serviço.
 *
 * `START_NOT_STICKY`: recriado pelo sistema, sem o app, ele só mostraria uma notificação sem som. Quem retoma a chamada
 * depois de uma queda é o app, ao reabrir ([BellController.resume]).
 */
class BellService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val silence = OngoingCall.silence
        when {
            silence == null -> stopSelf(startId) // a chamada acabou antes de o serviço abrir; com o número, não derruba a seguinte
            intent?.action == ACTION_SILENCE -> silence() // quem encerra a chamada também para este serviço
            else -> showOrGiveUp(startId)
        }
        return START_NOT_STICKY
    }

    private fun showOrGiveUp(startId: Int) {
        try {
            val notification = bellNotification(this)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (e: RuntimeException) {
            stopSelf(startId) // recusado em 2º plano: o som segue, e a próxima repetição tenta de novo
        }
    }

    internal companion object {
        const val ACTION_SILENCE = "io.github.takeshinishikawa.comunicador.safety.SILENCE"
        const val NOTIFICATION_ID = 1
        const val CHANNEL_ID = "campainha"
    }
}

private fun bellNotification(context: Context): Notification {
    // Canal sem som próprio: quem toca é a campainha, no canal de alarme.
    val channel = NotificationChannel(BellService.CHANNEL_ID, "Campainha", NotificationManager.IMPORTANCE_DEFAULT).apply {
        setSound(null, null)
        enableVibration(false)
    }
    context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)

    val silence = PendingIntent.getService(
        context,
        0,
        Intent(context, BellService::class.java).setAction(BellService.ACTION_SILENCE),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
    val openApp = context.packageManager.getLaunchIntentForPackage(context.packageName)?.let {
        PendingIntent.getActivity(context, 0, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }
    val builder = Notification.Builder(context, BellService.CHANNEL_ID)
        .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
        .setContentTitle("Campainha tocando")
        .setContentText("Alguém está chamando. Toque em Silenciar ao atender.")
        .setCategory(Notification.CATEGORY_ALARM)
        .setVisibility(Notification.VISIBILITY_PUBLIC)
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .setContentIntent(openApp)
        .addAction(Notification.Action.Builder(null, "Silenciar", silence).build())
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
    }
    return builder.build()
}

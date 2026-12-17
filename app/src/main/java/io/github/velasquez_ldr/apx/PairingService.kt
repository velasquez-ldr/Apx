package io.github.velasquez_ldr.apx

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.RemoteInput
import androidx.core.app.ServiceCompat
import io.github.muntashirakon.adb.android.AdbMdns
import java.util.concurrent.Executors

/**
 * Empareja Apx con la depuración inalámbrica.
 *
 * El código de 6 dígitos solo se ve en Ajustes, así que el usuario lo escribe en una
 * notificación (respuesta directa) sin salir de allí. Mientras tanto se busca por mDNS
 * el puerto de emparejamiento que anuncia el teléfono.
 */
class PairingService : Service() {

    private val executor = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())
    private var mdns: AdbMdns? = null
    private var pairingHost: String? = null
    private var pairingPort = -1

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_REPLY -> onCode(RemoteInput.getResultsFromIntent(intent)?.getCharSequence(KEY_CODE)?.toString())
            ACTION_CANCEL -> finish(null)
            else -> start()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        mdns?.stop()
        executor.shutdown()
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private fun start() {
        createChannel()
        ServiceCompat.startForeground(
            this, NOTIFICATION_ID, searchingNotification(),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE,
        )
        // Se reinicia siempre: si el sistema canceló la búsqueda anterior (p. ej. sin permiso
        // de red local en Android 17), volver a pulsar «Emparejar» la arranca de nuevo.
        mdns?.stop()
        handler.removeCallbacksAndMessages(null)
        run {
            mdns = AdbMdns(this, AdbMdns.SERVICE_TYPE_TLS_PAIRING) { host, port ->
                if (host != null && port > 0) handler.post {
                    pairingHost = host.hostAddress
                    pairingPort = port
                    notify(codeNotification(getString(R.string.pairing_found)))
                }
            }.also { it.start() }
        }
        // No dejamos el servicio vivo indefinidamente.
        handler.postDelayed({ finish(getString(R.string.pairing_timeout)) }, TIMEOUT_MS)
    }

    private fun onCode(code: String?) {
        val host = pairingHost
        val port = pairingPort
        if (code.isNullOrBlank() || host == null || port <= 0) {
            notify(codeNotification(getString(R.string.pairing_not_found)))
            return
        }
        notify(progressNotification())
        executor.execute {
            val ok = LocalAdb.pair(this, host, port, code.trim())
            // Recién emparejado: se conecta y Apx se da permiso para encender sola la
            // depuración inalámbrica a partir de ahora (ver LocalAdb.canAutoEnable).
            if (ok && LocalAdb.connect(this)) LocalAdb.grantAutoWireless(this)
            handler.post {
                if (ok) finish(getString(R.string.pairing_done))
                else notify(codeNotification(getString(R.string.pairing_failed)))
            }
        }
    }

    /** Detiene el servicio dejando, si hay [message], una notificación final. */
    private fun finish(message: String?) {
        mdns?.stop()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        if (message != null) {
            getSystemService(NotificationManager::class.java).notify(
                RESULT_NOTIFICATION_ID,
                baseNotification().setContentText(message).setAutoCancel(true)
                    .setContentIntent(openAppIntent()).build(),
            )
        }
        stopSelf()
    }

    // ---------- Notificaciones ----------

    private fun createChannel() {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.pairing_channel), NotificationManager.IMPORTANCE_HIGH)
        )
    }

    private fun baseNotification() = NotificationCompat.Builder(this, CHANNEL)
        .setSmallIcon(R.drawable.ic_shield)
        .setContentTitle(getString(R.string.pairing_title))
        .setPriority(NotificationCompat.PRIORITY_HIGH)
        .setCategory(NotificationCompat.CATEGORY_SERVICE)

    private fun searchingNotification(): Notification = baseNotification()
        .setContentText(getString(R.string.pairing_searching))
        .setStyle(NotificationCompat.BigTextStyle().bigText(getString(R.string.pairing_searching)))
        .setOngoing(true)
        .addAction(0, getString(R.string.cancel), serviceIntent(ACTION_CANCEL, 1))
        .build()

    private fun codeNotification(text: String): Notification {
        val input = RemoteInput.Builder(KEY_CODE).setLabel(getString(R.string.pairing_code_hint)).build()
        val reply = NotificationCompat.Action.Builder(0, getString(R.string.pairing_enter_code), serviceIntent(ACTION_REPLY, 2, mutable = true))
            .addRemoteInput(input)
            .build()
        return baseNotification()
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setOngoing(true)
            .setOnlyAlertOnce(false)
            .addAction(reply)
            .addAction(0, getString(R.string.cancel), serviceIntent(ACTION_CANCEL, 1))
            .build()
    }

    private fun progressNotification(): Notification = baseNotification()
        .setContentText(getString(R.string.pairing_in_progress))
        .setProgress(0, 0, true)
        .setOngoing(true)
        .build()

    private fun notify(notification: Notification) =
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification)

    private fun serviceIntent(action: String, code: Int, mutable: Boolean = false): PendingIntent =
        PendingIntent.getService(
            this, code, Intent(this, PairingService::class.java).setAction(action),
            PendingIntent.FLAG_UPDATE_CURRENT or
                if (mutable) PendingIntent.FLAG_MUTABLE else PendingIntent.FLAG_IMMUTABLE,
        )

    private fun openAppIntent(): PendingIntent = PendingIntent.getActivity(
        this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE,
    )

    companion object {
        private const val CHANNEL = "pairing"
        private const val NOTIFICATION_ID = 1
        private const val RESULT_NOTIFICATION_ID = 2
        private const val KEY_CODE = "code"
        private const val ACTION_REPLY = "io.github.velasquez_ldr.apx.pairing.REPLY"
        private const val ACTION_CANCEL = "io.github.velasquez_ldr.apx.pairing.CANCEL"
        private const val TIMEOUT_MS = 5 * 60 * 1000L

        fun start(context: Context) {
            context.startForegroundService(Intent(context, PairingService::class.java))
        }
    }
}

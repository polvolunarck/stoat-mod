package chat.stoat.services

import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import chat.stoat.R
import chat.stoat.activities.MainActivity
import chat.stoat.c2dm.ChannelRegistrator
import chat.stoat.c2dm.ChannelRegistrator.Companion.CHANNEL_ID_KEEPALIVE
import chat.stoat.internals.extensions.getStringBlocking
import chat.stoat.shared.resources.Res
import chat.stoat.shared.resources.keepalive_notification_text
import chat.stoat.shared.resources.keepalive_notification_title

/**
 * Foreground service that keeps the process (and the realtime websocket) alive so local
 * message notifications keep arriving while the app is in the background.
 *
 * FCM push cannot work in this build (the bundled google-services.json is a placeholder and
 * the server sends pushes with its own Firebase credentials), so notifications are generated
 * locally from websocket frames. The websocket only stays connected while the process lives.
 */
class RealtimeKeepAliveService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ChannelRegistrator(this).register()

        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val notification = NotificationCompat.Builder(this, CHANNEL_ID_KEEPALIVE)
            .setSmallIcon(R.drawable.ic_notification_monochrome)
            .setContentTitle(getStringBlocking(Res.string.keepalive_notification_title))
            .setContentText(getStringBlocking(Res.string.keepalive_notification_text))
            .setContentIntent(openApp)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .build()

        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            notification,
            if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        )

        // Recreate the service if Android kills it, as long as the session is still logged in.
        return START_STICKY
    }

    companion object {
        private const val NOTIFICATION_ID = 68

        fun start(context: Context) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, RealtimeKeepAliveService::class.java)
            )
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, RealtimeKeepAliveService::class.java))
        }
    }
}

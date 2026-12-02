package chat.stoat.services

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import chat.stoat.R
import chat.stoat.api.StoatAPI
import chat.stoat.api.realtime.frames.receivable.MessageFrame
import chat.stoat.api.settings.SyncedSettings
import chat.stoat.c2dm.RealtimeNotifier
import chat.stoat.persistence.KVStorage
import chat.stoat.shared.resources.Res
import chat.stoat.shared.resources.keepalive_notification_text
import chat.stoat.shared.resources.keepalive_notification_title
import chat.stoat.shared.resources.notification_channel_keepalive
import co.touchlab.kermit.Logger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.getString

class RealtimeKeepAliveService : Service() {
    private val serviceJob = SupervisorJob()
    private val serviceScope = CoroutineScope(Dispatchers.IO + serviceJob)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        running = true
        createChannel()
        startForeground(NOTIF_ID, buildNotification())
        serviceScope.launch {
            ensureSession()
            launch {
                StoatAPI.wsFrameChannel.filterIsInstance<MessageFrame>().collect { frame ->
                    // stoat-mod: processa uma notificação por vez (antes era 1 coroutine por mensagem)
                    RealtimeNotifier.handle(this@RealtimeKeepAliveService, frame)
                }
            }
            launch {
                while (isActive) {
                    // stoat-mod: era 15s; 60s já detecta logout e gasta menos CPU
                    delay(60000)
                    val token = StoatAPI.sessionToken
                    if (token.isEmpty()) {
                        val kv = KVStorage(this@RealtimeKeepAliveService)
                        val saved = kv.get("sessionToken")
                        if (saved.isNullOrEmpty()) {
                            stopSelf()
                            return@launch
                        }
                    }
                }
            }
        }
    }

    private suspend fun ensureSession() {
        if (StoatAPI.selfId != null) return
        val kv = KVStorage(this)
        val token = kv.get("sessionToken") ?: return
        runCatching {
            StoatAPI.hydrateFromPersistentCache()
            StoatAPI.loginAs(token)
            SyncedSettings.fetch()
        }.onFailure {
            Logger.withTag("RealtimeKeepAlive").w { "ensureSession failed: ${it.message}" }
        }
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            val existing = nm.getNotificationChannel(CHANNEL_ID)
            if (existing == null) {
                val channel = NotificationChannel(CHANNEL_ID, getStringSync(Res.string.notification_channel_keepalive), NotificationManager.IMPORTANCE_MIN).apply {
                    description = getStringSync(Res.string.keepalive_notification_text)
                    setShowBadge(false)
                    setSound(null, null)
                }
                nm.createNotificationChannel(channel)
            }
        }
    }

    private fun getStringSync(res: org.jetbrains.compose.resources.StringResource): String {
        return try {
            kotlinx.coroutines.runBlocking { getString(res) }
        } catch (_: Throwable) {
            "Stoat"
        }
    }

    private fun buildNotification() = NotificationCompat.Builder(this, CHANNEL_ID)
        .setSmallIcon(R.drawable.ic_stoat_24dp)
        .setContentTitle(getStringSync(Res.string.keepalive_notification_title))
        .setContentText(getStringSync(Res.string.keepalive_notification_text))
        .setOngoing(true)
        .setPriority(NotificationCompat.PRIORITY_MIN)
        .build()

    override fun onDestroy() {
        running = false
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "chat.stoat.keepalive"
        private const val NOTIF_ID = 9101

        // stoat-mod: start() idempotente (ReadyFrame chega a cada reconexão)
        @Volatile
        private var running = false

        fun start(context: Context) {
            if (running) return
            val intent = Intent(context, RealtimeKeepAliveService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, RealtimeKeepAliveService::class.java))
        }
    }
}

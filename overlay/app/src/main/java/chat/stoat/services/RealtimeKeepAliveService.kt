package chat.stoat.services

import android.app.AlarmManager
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
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import chat.stoat.R
import chat.stoat.activities.MainActivity
import chat.stoat.api.StoatAPI
import chat.stoat.api.realtime.DisconnectionState
import chat.stoat.api.realtime.RealtimeSocket
import chat.stoat.api.realtime.frames.receivable.MessageFrame
import chat.stoat.api.settings.SyncedSettings
import chat.stoat.c2dm.ChannelRegistrator
import chat.stoat.c2dm.RealtimeNotifier
import chat.stoat.persistence.KVStorage
import chat.stoat.shared.resources.Res
import chat.stoat.shared.resources.keepalive_notification_text
import chat.stoat.shared.resources.keepalive_notification_title
import chat.stoat.shared.resources.notification_channel_keepalive
import co.touchlab.kermit.Logger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.getString

/**
 * stoat-mod: mantém o websocket vivo com o app fechado para entregar
 * notificações de mensagem. Sem Firebase próprio, este foreground service
 * é o caminho de notificação fora do app.
 *
 * Robustez (fase "notificação com app fechado"):
 * - START_STICKY: se o sistema matar o processo, o serviço é recriado.
 * - onTaskRemoved agenda um reinício: alguns fabricantes matam o serviço
 *   quando o usuário fecha o app pelos Recentes.
 * - A sessão é (re)estabelecida em loop com backoff: no boot a rede pode
 *   não estar pronta e uma única tentativa deixava o serviço vivo mas
 *   sem websocket (sem notificação nenhuma).
 * - Sem token salvo (logout) o serviço para sozinho.
 *
 * Limite do Android: force-stop nas configurações impede qualquer
 * serviço/receiver até o usuário reabrir o app. Isso não é contornável.
 */
class RealtimeKeepAliveService : Service() {
    private val serviceJob = SupervisorJob()
    private val serviceScope = CoroutineScope(Dispatchers.IO + serviceJob)
    private var frameJob: Job? = null
    private var sessionJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
        // Garante também o canal de mensagens (ex.: logo após o boot ou
        // após atualizar o APK, antes de qualquer tela abrir).
        runCatching { ChannelRegistrator(this).register() }
        startForegroundCompat()
        startFrameCollector()
        startSessionLoop()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Reafirma o foreground (ex.: reinício via alarme após Recentes).
        startForegroundCompat()
        startFrameCollector()
        startSessionLoop()
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Fechar pelos Recentes não deveria parar um foreground service,
        // mas alguns fabricantes matam o processo mesmo assim. Agenda um
        // reinício curto; se o serviço continuar vivo, o onStartCommand
        // apenas reafirma a sessão.
        scheduleRestart(this)
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun startForegroundCompat() {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIF_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
            )
        } else {
            startForeground(NOTIF_ID, notification)
        }
    }

    private fun startFrameCollector() {
        if (frameJob?.isActive == true) return
        frameJob = serviceScope.launch {
            StoatAPI.wsFrameChannel.filterIsInstance<MessageFrame>().collect { frame ->
                // Uma notificação por vez, na ordem de chegada.
                RealtimeNotifier.handle(this@RealtimeKeepAliveService, frame)
            }
        }
    }

    private fun startSessionLoop() {
        if (sessionJob?.isActive == true) return
        sessionJob = serviceScope.launch {
            var backoffMs = INITIAL_BACKOFF_MS
            while (isActive) {
                val savedToken = runCatching {
                    KVStorage(this@RealtimeKeepAliveService).get("sessionToken")
                }.getOrNull()
                if (savedToken.isNullOrEmpty()) {
                    // Logout (ou nunca logou): não há o que notificar.
                    Logger.withTag(TAG).i { "sem token salvo, parando keepalive" }
                    stopSelf()
                    return@launch
                }

                val loggedIn = StoatAPI.selfId != null &&
                    StoatAPI.sessionToken == savedToken
                if (!loggedIn) {
                    val ok = runCatching {
                        StoatAPI.hydrateFromPersistentCache()
                        StoatAPI.loginAs(savedToken)
                        SyncedSettings.fetch()
                    }.onFailure {
                        Logger.withTag(TAG).w {
                            "sessão ainda não subiu (${it.message}); nova tentativa em ${backoffMs}ms"
                        }
                    }.isSuccess
                    if (!ok) {
                        delay(backoffMs)
                        backoffMs = (backoffMs * 2).coerceAtMost(MAX_BACKOFF_MS)
                        continue
                    }
                    backoffMs = INITIAL_BACKOFF_MS
                } else if (RealtimeSocket.disconnectionState == DisconnectionState.Disconnected) {
                    // Logado mas socket morto: pede reconexão (o próprio
                    // StoatAPI já tem backoff/jitter para o websocket).
                    StoatAPI.requestReconnect("keepalive watchdog")
                }
                delay(WATCHDOG_INTERVAL_MS)
            }
        }
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    getStringSync(Res.string.notification_channel_keepalive),
                    NotificationManager.IMPORTANCE_MIN,
                ).apply {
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

    private fun buildNotification(): Notification {
        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stoat_24dp)
            .setContentTitle(getStringSync(Res.string.keepalive_notification_title))
            .setContentText(getStringSync(Res.string.keepalive_notification_text))
            .setContentIntent(openApp)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .build()
    }

    companion object {
        private const val TAG = "RealtimeKeepAlive"
        private const val CHANNEL_ID = "chat.stoat.keepalive"
        private const val NOTIF_ID = 9101
        private const val INITIAL_BACKOFF_MS = 5_000L
        private const val MAX_BACKOFF_MS = 300_000L
        private const val WATCHDOG_INTERVAL_MS = 60_000L
        private const val RESTART_DELAY_MS = 2_000L

        /**
         * Tenta iniciar o serviço. Retorna false se o Android recusar
         * (ex.: início de foreground service em background sem isenção);
         * quem chama não deve quebrar por isso.
         */
        fun start(context: Context): Boolean {
            val intent = Intent(context, RealtimeKeepAliveService::class.java)
            return try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
                true
            } catch (t: Throwable) {
                Logger.withTag(TAG).w { "start recusado: ${t.message}" }
                false
            }
        }

        fun stop(context: Context) {
                context.stopService(Intent(context, RealtimeKeepAliveService::class.java))
        }

        fun scheduleRestart(context: Context) {
            val restartIntent = Intent(context, RealtimeKeepAliveService::class.java)
            val pending = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                PendingIntent.getForegroundService(
                    context,
                    9102,
                    restartIntent,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
            } else {
                PendingIntent.getService(
                    context,
                    9102,
                    restartIntent,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
            }
            val alarm = context.getSystemService(AlarmManager::class.java)
            runCatching {
                alarm.setAndAllowWhileIdle(
                    AlarmManager.ELAPSED_REALTIME_WAKEUP,
                    SystemClock.elapsedRealtime() + RESTART_DELAY_MS,
                    pending,
                )
            }.onFailure {
                Logger.withTag(TAG).w { "alarme de reinício falhou: ${it.message}" }
            }
        }
    }
}

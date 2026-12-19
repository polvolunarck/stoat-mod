package chat.stoat.mod

import android.app.Application
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import chat.stoat.api.StoatAPI
import chat.stoat.c2dm.PushRelay
import chat.stoat.composables.voice.StreamChatLayout as ModStreamChatLayout
import chat.stoat.services.RealtimeKeepAliveService
import chat.stoat.voice.VoiceCallManager
import com.google.firebase.messaging.FirebaseMessaging
import kotlin.coroutines.resume
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine

object AppMod {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun install(app: Application) {
        Mod.ui = AppModUi
        val prefs = app.getSharedPreferences("karma", android.content.Context.MODE_PRIVATE)
        Mod.reduceMotion = prefs.getBoolean("reduceMotion", false)
        Mod.onReduceMotionChanged = { prefs.edit().putBoolean("reduceMotion", it).apply() }
        Mod.alwaysShowSendButton = prefs.getBoolean("alwaysShowSendButton", false)
        Mod.onAlwaysShowSendButtonChanged = {
            prefs.edit().putBoolean("alwaysShowSendButton", it).apply()
        }
        // Karma (paridade web): preferências genéricas persistidas.
        Mod.compactMode = prefs.getBoolean("compactMode", false)
        Mod.messageFontScale = prefs.getFloat("messageFontScale", 1f)
        Mod.groupSpacingDp = prefs.getFloat("groupSpacingDp", 10f)
        Mod.showUnreadConversations = prefs.getBoolean("showUnreadConversations", true)
        Mod.copyIdInMenus = prefs.getBoolean("copyIdInMenus", true)
        Mod.gifTapToPlay = prefs.getBoolean("gifTapToPlay", false)
        Mod.dateFormat = prefs.getString("dateFormat", "dd/MM/yyyy") ?: "dd/MM/yyyy"
        Mod.timeFormat24h = prefs.getBoolean("timeFormat24h", true)
        Mod.soundMessage = prefs.getBoolean("soundMessage", true)
        Mod.soundMute = prefs.getBoolean("soundMute", true)
        Mod.soundDeafen = prefs.getBoolean("soundDeafen", true)
        Mod.soundJoinLeave = prefs.getBoolean("soundJoinLeave", true)
        Mod.soundStream = prefs.getBoolean("soundStream", true)
        Mod.noiseSuppression = prefs.getBoolean("noiseSuppression", true)
        Mod.echoCancellation = prefs.getBoolean("echoCancellation", true)
        Mod.autoGain = prefs.getBoolean("autoGain", true)
        Mod.pushToTalk = prefs.getBoolean("pushToTalk", false)
        Mod.screenShareQuality = prefs.getString("screenShareQuality", "720p") ?: "720p"
        Mod.micDeviceKey = prefs.getString("micDeviceKey", "") ?: ""
        Mod.cameraDeviceKey = prefs.getString("cameraDeviceKey", "") ?: ""
        // Karma (paridade web): enumerar/aplicar microfone e câmera.
        Mod.micDevices = { ModVoiceDevices.micDeviceKeys(app) }
        Mod.cameraDevices = { ModVoiceDevices.cameraDeviceKeys(app) }
        Mod.onMicDeviceSelected = { key -> ModVoiceDevices.applyMicDevice(app, key) }
        Mod.onCameraDeviceSelected = { key -> ModVoiceDevices.applyCameraDevice(key) }
        // Karma (paridade web): colar imagem da área de transferência.
        ModClipboardImage.install(app)
        Mod.accentColor = prefs.getString("accentColor", "default") ?: "default"
        Mod.contrast = prefs.getString("contrast", "normal") ?: "normal"
        Mod.onPrefChanged = { key, value ->
            val e = prefs.edit()
            when (value) {
                is Boolean -> e.putBoolean(key, value)
                is Float -> e.putFloat(key, value)
                is String -> e.putString(key, value)
            }
            e.apply()
        }
        Mod.onLogout = {
            // stoat-mod (relay): logout tira inscrição/registro e rotaciona
            // as chaves; serviço permanente para na hora, como antes.
            scope.launch { PushRelay.unregister(app, rotate = true) }
            RealtimeKeepAliveService.stop(app)
        }
        // Ponte da tela de notificações (shared) para o relay (Android).
        Mod.relayStatus = { PushRelay.statusCode(app) }
        Mod.relayUrl = { PushRelay.displayUrl(app) }
        Mod.relayPreferKeepAlive = { PushRelay.preferKeepAlive(app) }
        Mod.relayLastDiagnostic = { PushRelay.lastDiagnostic(app) }
        Mod.onRelaySaveUrl = { url ->
            // Em branco = URL padrão de fábrica; salvar reativa o relay.
            PushRelay.setRelayUrl(app, url)
            registerRelay(app)
        }
        Mod.onRelaySetPreferKeepAlive = { prefer ->
            PushRelay.setPreferKeepAlive(app, prefer)
            if (prefer) {
                runCatching { RealtimeKeepAliveService.start(app) }
            } else if (PushRelay.isConfirmed(app)) {
                RealtimeKeepAliveService.stop(app)
            }
        }
        Mod.onRelayDisable = {
            // Escolha manual respeitada: não reativa sozinho depois.
            PushRelay.setDisabled(app, true)
            scope.launch {
                PushRelay.unregister(app, rotate = false)
                runCatching { RealtimeKeepAliveService.start(app) }
            }
        }
        Mod.onRegisterForNotifications = {
            // Login/permissão concedida: registro automático, sem o
            // usuário tocar em nada (respeita desativação manual).
            if (PushRelay.isConfigured(app)) registerRelay(app)
        }
        // stoat-mod (otimização): processo nascido em background (boot ou
        // serviço) já entra em modo econômico.
        val started = ProcessLifecycleOwner.get().lifecycle.currentState
            .isAtLeast(Lifecycle.State.STARTED)
        StoatAPI.setBackgroundEconomyMode(!started)
        // stoat-mod (relay): instalação nova já nasce com a URL padrão;
        // serviço permanente só deixa de ser padrão com registro
        // confirmado. Desativado manualmente, nada disto roda.
        if (PushRelay.shouldUseKeepAlive(app)) {
            runCatching { RealtimeKeepAliveService.start(app) }
        }
        if (PushRelay.isConfigured(app)) registerRelay(app)
    }

    private val registering = java.util.concurrent.atomic.AtomicBoolean(false)
    private val registerAgain = java.util.concurrent.atomic.AtomicBoolean(false)

    /**
     * Registro automático: espera a sessão subir (instalar e logar
     * basta; o login pode vir minutos depois do install e o gatilho
     * de login chama de novo). Retry espaçado com teto, voo único e
     * sem rede quando já confirmado — nada de loop quente.
     * Confirmado e sem preferência pelo serviço permanente: para o
     * keepalive. Falhando, a reserva continua e a tela mostra.
     */
    private fun registerRelay(app: Application) {
        // Gatilho durante um registro em voo (ex.: troca de conta no
        // meio) não é descartado: marca para rodar de novo ao terminar,
        // já com a sessão nova. Sem isto, o login novo ficava sem
        // registro até reabrir o app.
        if (!registering.compareAndSet(false, true)) {
            registerAgain.set(true)
            return
        }
        scope.launch {
            try {
                do {
                    registerAgain.set(false)
                    registerRelayOnce(app)
                } while (registerAgain.get())
            } finally {
                registering.set(false)
            }
        }
    }

    private suspend fun registerRelayOnce(app: Application) {
        // Reserva enquanto não confirma para a conta atual: na troca
        // de conta o logout parou o serviço permanente, e ele precisa
        // voltar até o relay confirmar para a conta nova.
        if (PushRelay.shouldUseKeepAlive(app)) {
            runCatching { RealtimeKeepAliveService.start(app) }
        }
        val delaysMs = longArrayOf(
            0, 5_000, 10_000, 20_000, 40_000, 60_000, 120_000, 180_000,
        )
        for (wait in delaysMs) {
            if (wait > 0) delay(wait)
            if (!PushRelay.isConfigured(app)) return
            val token = fcmToken()
            if (PushRelay.ensureRegistered(app, token)) {
                if (!PushRelay.preferKeepAlive(app)) {
                    RealtimeKeepAliveService.stop(app)
                }
                // Pacote guardado sem wake (FCM falhou/app morto)
                // é processado ao abrir/logar, não só no wake.
                PushRelay.handleWake(app)
                return
            }
        }
    }

    private suspend fun fcmToken(): String? =
        suspendCancellableCoroutine { continuation ->
            runCatching {
                FirebaseMessaging.getInstance().token
                    .addOnSuccessListener { if (continuation.isActive) continuation.resume(it) }
                    .addOnFailureListener { if (continuation.isActive) continuation.resume(null) }
            }.onFailure { if (continuation.isActive) continuation.resume(null) }
        }
}

object AppModUi : ModUi {
    @androidx.compose.runtime.Composable
    override fun isWatchingStream(channelId: String): Boolean {
        return VoiceCallManager.room != null &&
            ModVoiceState.watchingWithChatUserId != null &&
            VoiceCallManager.activeChannelId == channelId
    }

    @androidx.compose.runtime.Composable
    override fun StreamChatLayout(
        channelId: String,
        modifier: androidx.compose.ui.Modifier,
        chat: @androidx.compose.runtime.Composable (androidx.compose.ui.Modifier) -> Unit,
    ) {
        ModStreamChatLayout(channelId, modifier, chat)
    }
}

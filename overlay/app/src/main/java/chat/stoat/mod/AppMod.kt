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
        Mod.onLogout = {
            // stoat-mod (relay): logout tira inscrição/registro e rotaciona
            // as chaves; serviço permanente para na hora, como antes.
            scope.launch { PushRelay.unregister(app, rotate = true) }
            RealtimeKeepAliveService.stop(app)
        }
        // Ponte da tela de notificações (shared) para o relay (Android).
        Mod.relayStatus = { PushRelay.statusCode(app) }
        Mod.relayUrl = { PushRelay.relayUrl(app) }
        Mod.relayPreferKeepAlive = { PushRelay.preferKeepAlive(app) }
        Mod.onRelaySaveUrl = { url ->
            PushRelay.setRelayUrl(app, url)
            if (url.isNullOrBlank()) {
                runCatching { RealtimeKeepAliveService.start(app) }
            } else {
                registerRelay(app)
            }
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
            scope.launch {
                PushRelay.unregister(app, rotate = false)
                PushRelay.setRelayUrl(app, null)
                runCatching { RealtimeKeepAliveService.start(app) }
            }
        }
        Mod.onRegisterForNotifications = {
            if (PushRelay.isConfigured(app)) registerRelay(app)
        }
        // stoat-mod (otimização): processo nascido em background (boot ou
        // serviço) já entra em modo econômico.
        val started = ProcessLifecycleOwner.get().lifecycle.currentState
            .isAtLeast(Lifecycle.State.STARTED)
        StoatAPI.setBackgroundEconomyMode(!started)
        // stoat-mod (relay): serviço permanente só deixa de ser padrão com
        // relay configurado E registro confirmado; sem relay/Firebase,
        // comportamento atual intacto.
        if (PushRelay.shouldUseKeepAlive(app)) {
            runCatching { RealtimeKeepAliveService.start(app) }
        }
        if (PushRelay.isConfigured(app)) registerRelay(app)
    }

    /**
     * Registra no relay + inscreve na sessão, esperando a sessão subir
     * (login pode completar depois do install). Confirmado e sem
     * preferência pelo serviço permanente: para o keepalive.
     */
    private fun registerRelay(app: Application) {
        scope.launch {
            repeat(12) {
                val token = fcmToken()
                if (PushRelay.ensureRegistered(app, token)) {
                    if (!PushRelay.preferKeepAlive(app)) {
                        RealtimeKeepAliveService.stop(app)
                    }
                    return@launch
                }
                delay(5_000)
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

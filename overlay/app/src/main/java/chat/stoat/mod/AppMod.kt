package chat.stoat.mod

import android.app.Application
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import chat.stoat.api.StoatAPI
import chat.stoat.composables.voice.StreamChatLayout as ModStreamChatLayout
import chat.stoat.services.RealtimeKeepAliveService
import chat.stoat.voice.VoiceCallManager

object AppMod {
    fun install(app: Application) {
        Mod.ui = AppModUi
        Mod.onLogout = { RealtimeKeepAliveService.stop(app) }
        // stoat-mod (otimização): processo nascido em background (boot ou
        // serviço) já entra em modo econômico. Antes havia também um coletor
        // eterno de ReadyFrame só para reiniciar o serviço; o serviço é
        // START_STICKY e tem loop de sessão próprio, então o coletor só
        // acordava o processo a cada reconexão.
        val started = ProcessLifecycleOwner.get().lifecycle.currentState
            .isAtLeast(Lifecycle.State.STARTED)
        StoatAPI.setBackgroundEconomyMode(!started)
        runCatching { RealtimeKeepAliveService.start(app) }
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

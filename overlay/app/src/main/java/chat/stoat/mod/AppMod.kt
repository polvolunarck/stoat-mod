package chat.stoat.mod

import android.app.Application
import chat.stoat.api.StoatAPI
import chat.stoat.api.realtime.frames.receivable.ReadyFrame
import chat.stoat.composables.voice.StreamChatLayout as ModStreamChatLayout
import chat.stoat.services.RealtimeKeepAliveService
import chat.stoat.voice.VoiceCallManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.launch

object AppMod {
    fun install(app: Application) {
        Mod.ui = AppModUi
        // stoat-mod: garante serviço de notificações ativo quando há app/processo
        runCatching { RealtimeKeepAliveService.start(app) }
        CoroutineScope(Dispatchers.IO).launch {
            StoatAPI.wsFrameChannel.filterIsInstance<ReadyFrame>().collect {
                runCatching { RealtimeKeepAliveService.start(app) }
            }
        }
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

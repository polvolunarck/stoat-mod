package chat.stoat.mod

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

object Mod {
    var activeChannelId: String? = null // canal aberto na tela
    var ui: ModUi = NoModUi

    // stoat-mod: para o serviço de notificação na hora do logout
    // (sem depender do watchdog acordar).
    var onLogout: (() -> Unit)? = null
}

interface ModUi {
    @Composable
    fun isWatchingStream(channelId: String): Boolean

    @Composable
    fun StreamChatLayout(
        channelId: String,
        modifier: Modifier,
        chat: @Composable (Modifier) -> Unit,
    )
}

private object NoModUi : ModUi {
    @Composable
    override fun isWatchingStream(channelId: String) = false

    @Composable
    override fun StreamChatLayout(
        channelId: String,
        modifier: Modifier,
        chat: @Composable (Modifier) -> Unit,
    ) = chat(modifier)
}

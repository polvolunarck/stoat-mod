package chat.stoat.mod

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier

object Mod {
    var activeChannelId: String? = null // canal aberto na tela
    var ui: ModUi = NoModUi

    // stoat-mod: para o serviço de notificação na hora do logout
    // (sem depender do watchdog acordar).
    var onLogout: (() -> Unit)? = null

    // stoat-mod (relay de push): ponte shared -> Android. A tela de
    // notificações lê o estado e chama as ações; quem implementa é o
    // AppMod (Android). Sem implementação (iOS/desktop), a seção some.
    // status: "unconfigured" | "pending" | "active"
    var relayStatus: () -> String = { "unconfigured" }
    var relayUrl: () -> String? = { null }
    var relayPreferKeepAlive: () -> Boolean = { false }
    var onRelaySaveUrl: ((String?) -> Unit)? = null
    var onRelaySetPreferKeepAlive: ((Boolean) -> Unit)? = null
    var onRelayDisable: (() -> Unit)? = null
    // Diagnóstico do último pacote do relay: (hora formatada, código
    // do resultado) sem conteúdo; null = nenhum pacote ainda.
    var relayLastDiagnostic: () -> Pair<String, String>? = { null }
    // Chamado quando o usuário aceita notificações (login/rationale):
    // com relay configurado, registra; sem, não faz nada.
    var onRegisterForNotifications: (() -> Unit)? = null

    // Karma (acessibilidade, como no Stoat web): reduzir animações.
    // GIFs e avatares animados ficam parados. Persistido no Android.
    var reduceMotion by mutableStateOf(false)
    var onReduceMotionChanged: ((Boolean) -> Unit)? = null

    // Karma (acessibilidade do web): botão de enviar sempre visível.
    var alwaysShowSendButton by mutableStateOf(false)
    var onAlwaysShowSendButtonChanged: ((Boolean) -> Unit)? = null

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

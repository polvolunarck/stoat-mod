package chat.stoat.mod

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import io.github.vinceglb.filekit.PlatformFile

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

    // Karma (paridade web): preferências persistidas via AppMod.
    var onPrefChanged: ((String, Any) -> Unit)? = null
    var compactMode by mutableStateOf(false)
    var messageFontScale by mutableStateOf(1f)
    var groupSpacingDp by mutableStateOf(10f)
    var showUnreadConversations by mutableStateOf(true)
    var copyIdInMenus by mutableStateOf(true)
    var gifTapToPlay by mutableStateOf(false)
    var dateFormat by mutableStateOf("dd/MM/yyyy")
    var timeFormat24h by mutableStateOf(true)
    var soundMessage by mutableStateOf(true)
    var soundMute by mutableStateOf(true)
    var soundDeafen by mutableStateOf(true)
    var soundJoinLeave by mutableStateOf(true)
    var soundStream by mutableStateOf(true)
    var noiseSuppression by mutableStateOf(true)
    var echoCancellation by mutableStateOf(true)
    var autoGain by mutableStateOf(true)
    var pushToTalk by mutableStateOf(false)
    var screenShareQuality by mutableStateOf("720p")
    // Karma (paridade web): microfone/câmera escolhidos, persistidos.
    // Chave vazia = padrão do sistema. A chave do microfone é
    // "tipo|nome do produto" (o id do Android muda entre boots); a da
    // câmera é "frente|id" do Camera2, estável no aparelho.
    var micDeviceKey by mutableStateOf("")
    var cameraDeviceKey by mutableStateOf("")
    // Ponte shared -> Android para enumerar/aplicar dispositivos.
    // Sem implementação (iOS/desktop), as listas vêm vazias e as
    // linhas de seleção somem da tela de Voz e Vídeo.
    var micDevices: () -> List<String> = { emptyList() }
    var cameraDevices: () -> List<String> = { emptyList() }
    var onMicDeviceSelected: ((String) -> Unit)? = null
    var onCameraDeviceSelected: ((String) -> Unit)? = null

    // Karma (paridade web): colar imagem da área de transferência.
    // O AppMod observa o clipboard e expõe a imagem atual, se houver;
    // a versão muda a cada troca para o compositor reavaliar.
    var clipboardImageVersion by mutableStateOf(0)
    var clipboardImageFile: () -> PlatformFile? = { null }
    var accentColor: String
        get() = ModThemePrefs.accentColor
        set(value) { ModThemePrefs.accentColor = value }
    var contrast: String
        get() = ModThemePrefs.contrast
        set(value) { ModThemePrefs.contrast = value }

    fun setPref(key: String, value: Any) {
        when (key) {
            "compactMode" -> compactMode = value as Boolean
            "messageFontScale" -> messageFontScale = value as Float
            "groupSpacingDp" -> groupSpacingDp = value as Float
            "showUnreadConversations" -> showUnreadConversations = value as Boolean
            "copyIdInMenus" -> copyIdInMenus = value as Boolean
            "gifTapToPlay" -> gifTapToPlay = value as Boolean
            "dateFormat" -> dateFormat = value as String
            "timeFormat24h" -> timeFormat24h = value as Boolean
            "soundMessage" -> soundMessage = value as Boolean
            "soundMute" -> soundMute = value as Boolean
            "soundDeafen" -> soundDeafen = value as Boolean
            "soundJoinLeave" -> soundJoinLeave = value as Boolean
            "soundStream" -> soundStream = value as Boolean
            "noiseSuppression" -> noiseSuppression = value as Boolean
            "echoCancellation" -> echoCancellation = value as Boolean
            "autoGain" -> autoGain = value as Boolean
            "pushToTalk" -> pushToTalk = value as Boolean
            "screenShareQuality" -> screenShareQuality = value as String
            "micDeviceKey" -> micDeviceKey = value as String
            "cameraDeviceKey" -> cameraDeviceKey = value as String
            "accentColor" -> accentColor = value as String
            "contrast" -> contrast = value as String
        }
        onPrefChanged?.invoke(key, value)
    }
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

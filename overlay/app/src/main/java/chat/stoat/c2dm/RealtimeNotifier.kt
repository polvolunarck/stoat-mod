package chat.stoat.c2dm

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.core.app.ActivityCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import chat.stoat.api.StoatAPI
import chat.stoat.api.internals.MessageFlag
import chat.stoat.api.internals.has
import chat.stoat.api.realtime.frames.receivable.LightMessageFrame
import chat.stoat.api.realtime.frames.receivable.MessageFrame
import chat.stoat.api.routes.channel.fetchSingleChannel
import chat.stoat.api.settings.ModNotificationDecision
import chat.stoat.api.settings.ModNotificationSettings
import chat.stoat.core.model.schemas.ChannelType
import chat.stoat.mod.Mod
import co.touchlab.kermit.Logger
import kotlinx.coroutines.withTimeoutOrNull

object RealtimeNotifier {
    // stoat-mod: deduplica por id da mensagem (reconexões do websocket e
    // um eventual push FCM não podem notificar a mesma mensagem 2x).
    private val seenMessageIds = object : LinkedHashSet<String>() {}
    private const val MAX_SEEN = 200

    // stoat-mod (otimização): canal desconhecido não refaz fetch HTTP a cada
    // mensagem; tenta de novo após 30 s (10 min envenenava DM nova).
    private val unknownChannelAt = HashMap<String, Long>()
    private const val UNKNOWN_CHANNEL_RETRY_MS = 30_000L

    /**
     * stoat-mod: dedupe compartilhado websocket × push relay, em duas
     * fases. [isSeen] só olha; [markSeen] só é chamado DEPOIS de a
     * notificação postar de verdade. Antes, marcar acontecia antes de
     * permissão/nível/postagem: um descarte ou uma falha silenciosa
     * envenenava o outro caminho e a DM nunca notificava.
     */
    fun isSeen(messageId: String): Boolean = synchronized(seenMessageIds) {
        messageId in seenMessageIds
    }

    fun markSeen(messageId: String) {
        synchronized(seenMessageIds) {
            seenMessageIds.add(messageId)
            while (seenMessageIds.size > MAX_SEEN) {
                seenMessageIds.remove(seenMessageIds.first())
            }
        }
    }

    suspend fun handle(context: Context, frame: MessageFrame) = handleInternal(
        context = context,
        channelId = frame.channel,
        authorId = frame.author,
        messageId = frame.id,
        isSystem = frame.system != null,
        mentions = frame.mentions,
        masqueradeName = frame.masquerade?.name,
        content = frame.content,
        hasAttachments = frame.attachments?.isNotEmpty() == true,
        flags = frame.flags,
    )

    suspend fun handle(context: Context, frame: LightMessageFrame) = handleInternal(
        context = context,
        channelId = frame.channel,
        authorId = frame.author,
        messageId = frame.id,
        isSystem = frame.system != null,
        mentions = frame.mentions,
        masqueradeName = frame.masquerade?.name,
        content = frame.content,
        hasAttachments = frame.attachments?.isNotEmpty() == true,
        flags = frame.flags,
    )

    private suspend fun handleInternal(
        context: Context,
        channelId: String?,
        authorId: String?,
        messageId: String?,
        isSystem: Boolean,
        mentions: List<String>?,
        masqueradeName: String?,
        content: String?,
        hasAttachments: Boolean,
        flags: Int?,
    ) {
        try {
            if (channelId == null || authorId == null || messageId == null) return
            if (isSystem) return
            // Sem sessão hidratada não dá para saber se a mensagem é do
            // próprio usuário; melhor não notificar do que notificar a si.
            val selfId = StoatAPI.selfId ?: return
            if (authorId == selfId) return
            if (isSeen(messageId)) return
            // Sem permissão, não gasta fetch/bitmap/shortcut à toa.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ActivityCompat.checkSelfPermission(
                    context,
                    android.Manifest.permission.POST_NOTIFICATIONS,
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                return
            }
            val appState = ProcessLifecycleOwner.get().lifecycle.currentState
            if (appState.isAtLeast(Lifecycle.State.RESUMED) && Mod.activeChannelId == channelId) {
                return
            }
            // Após boot/processo morto o cache pode não ter o canal; sem
            // servidor/tipo o nível "todas as mensagens" do servidor era
            // ignorado. Busca o canal uma vez nesses casos.
            val channel = StoatAPI.channelCache[channelId] ?: run {
                val now = SystemClock.elapsedRealtime()
                val lastMiss = synchronized(unknownChannelAt) { unknownChannelAt[channelId] }
                if (lastMiss != null && now - lastMiss < UNKNOWN_CHANNEL_RETRY_MS) {
                    null
                } else {
                    // Teto curto: fetch lento não segura a notificação;
                    // estourando, decide como desconhecido sem marcar
                    // dedupe (relay/reconexão ainda notificam).
                    runCatching {
                        withTimeoutOrNull(3_000) { fetchSingleChannel(channelId) }
                    }.getOrNull()
                        ?.also { StoatAPI.channelCache[channelId] = it }
                        ?: run {
                            synchronized(unknownChannelAt) {
                                if (unknownChannelAt.size > 64) unknownChannelAt.clear()
                                unknownChannelAt[channelId] = now
                            }
                            null
                        }
                }
            }
            val serverId = channel?.server
            // Canal fora do cache/fetch frio = tipo desconhecido: DM
            // sem menção caía em "só menções" e sumia. Agora DM
            // notifica salvo silêncio explícito dela, e desconhecido
            // sem menção só descarta SEM marcar dedupe (o relay ainda
            // pode notificar o mesmo pacote).
            val kind = ModNotificationDecision.kindOf(channel?.channelType?.value, serverId)
            val mentionsSelf = mentions?.contains(selfId) == true ||
                (flags has MessageFlag.MentionsEveryone) ||
                (flags has MessageFlag.MentionsOnline)
            if (!ModNotificationSettings.shouldNotify(
                    channelId, serverId, kind, mentionsSelf,
                    unknownKindNotifies = false,
                )
            ) {
                return
            }
            val authorUser = StoatAPI.userCache[authorId]
            val authorName = masqueradeName
                ?: authorUser?.displayName
                ?: authorUser?.username
                ?: "Unknown"
            // Corpo truncado: a notificação não mostra mais que isso e
            // mensagem gigante só custava memória/binder.
            val body = content?.takeIf { it.isNotBlank() }?.take(500)
                ?: if (hasAttachments) "(attachment)" else "(message)"
            val image = authorUser?.avatar?.id?.let { "https://cdn.revoltusercontent.com/avatars/$it" }
            // stoat-mod (otimização): nome/ícone vêm dos caches em memória;
            // a notificação não abre mais o banco por mensagem.
            val server = serverId?.let { StoatAPI.serverCache[it] }
            val channelName = when (channel?.channelType) {
                ChannelType.DirectMessage -> authorName
                ChannelType.TextChannel -> "#${channel.name ?: "channel"}"
                else -> channel?.name ?: authorName
            }.let { base ->
                if (server?.name != null && channel?.channelType != ChannelType.DirectMessage) {
                    "${server.name} · $base"
                } else {
                    base
                }
            }
            val conversationIconUrl = when (channel?.channelType) {
                ChannelType.TextChannel, ChannelType.VoiceChannel ->
                    server?.icon?.id?.let { "https://cdn.revoltusercontent.com/icons/$it" }
                ChannelType.Group ->
                    channel.icon?.id?.let { "https://cdn.revoltusercontent.com/icons/$it" }
                else -> image
            }
            val postResult = postMessageNotification(
                context = context,
                channelId = channelId,
                messageId = messageId,
                authorId = authorId,
                authorName = authorName,
                body = body,
                image = image,
                channelName = channelName,
                isGroupConversation = channel?.channelType != ChannelType.DirectMessage,
                conversationIconUrl = conversationIconUrl,
                conversationFallbackName = server?.name ?: channelName,
                // Foto de perfil do autor: bitmap pequeno com cache
                // do Glide (disco+memória) e timeout curto; rajada do
                // mesmo autor reusa o cache, sem baixar de novo.
                allowNetworkImages = true,
            )
            // Dedupe só depois de postar de verdade: sem permissão,
            // canal bloqueado ou exceção não marcam, e o relay (ou a
            // próxima reconexão) ainda pode notificar.
            if (postResult == ModPostResult.POSTED) {
                markSeen(messageId)
            } else {
                Logger.withTag("RealtimeNotifier").w {
                    "not posted ($postResult); dedupe nao marcado"
                }
            }
        } catch (t: Throwable) {
            Logger.withTag("RealtimeNotifier").w { "notify failed: ${t.message}" }
        }
    }
}

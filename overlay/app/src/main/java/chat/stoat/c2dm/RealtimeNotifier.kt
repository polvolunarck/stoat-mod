package chat.stoat.c2dm

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.core.app.ActivityCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import chat.stoat.api.StoatAPI
import chat.stoat.api.realtime.frames.receivable.MessageFrame
import chat.stoat.api.routes.channel.fetchSingleChannel
import chat.stoat.api.settings.ModNotificationSettings
import chat.stoat.core.model.schemas.ChannelType
import chat.stoat.mod.Mod
import co.touchlab.kermit.Logger

object RealtimeNotifier {
    // stoat-mod: deduplica por id da mensagem (reconexões do websocket e
    // um eventual push FCM não podem notificar a mesma mensagem 2x).
    private val seenMessageIds = object : LinkedHashSet<String>() {}
    private const val MAX_SEEN = 200

    // stoat-mod (otimização): canal desconhecido não refaz fetch HTTP a cada
    // mensagem; tenta de novo só após 10 min.
    private val unknownChannelAt = HashMap<String, Long>()
    private const val UNKNOWN_CHANNEL_RETRY_MS = 600_000L

    private fun alreadySeen(messageId: String): Boolean = synchronized(seenMessageIds) {
        if (!seenMessageIds.add(messageId)) {
            true
        } else {
            while (seenMessageIds.size > MAX_SEEN) {
                seenMessageIds.remove(seenMessageIds.first())
            }
            false
        }
    }

    suspend fun handle(context: Context, frame: MessageFrame) {
        try {
            val channelId = frame.channel ?: return
            val authorId = frame.author ?: return
            val messageId = frame.id ?: return
            if (frame.system != null) return
            // Sem sessão hidratada não dá para saber se a mensagem é do
            // próprio usuário; melhor não notificar do que notificar a si.
            val selfId = StoatAPI.selfId ?: return
            if (authorId == selfId) return
            if (alreadySeen(messageId)) return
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
                    runCatching { fetchSingleChannel(channelId) }.getOrNull()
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
            val isDmOrGroup = channel?.channelType == ChannelType.DirectMessage ||
                channel?.channelType == ChannelType.Group
            val mentionsSelf = frame.mentions?.contains(selfId) == true
            if (!ModNotificationSettings.shouldNotify(channelId, serverId, isDmOrGroup, mentionsSelf)) {
                return
            }
            val authorUser = StoatAPI.userCache[authorId]
            val authorName = frame.masquerade?.name
                ?: authorUser?.displayName
                ?: authorUser?.username
                ?: "Unknown"
            val body = frame.content?.takeIf { it.isNotBlank() }
                ?: if (frame.attachments?.isNotEmpty() == true) "(attachment)" else "(message)"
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
            postMessageNotification(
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
            )
        } catch (t: Throwable) {
            Logger.withTag("RealtimeNotifier").w { "notify failed: ${t.message}" }
        }
    }
}

package chat.stoat.c2dm

import android.content.Context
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
            val appState = ProcessLifecycleOwner.get().lifecycle.currentState
            if (appState.isAtLeast(Lifecycle.State.RESUMED) && Mod.activeChannelId == channelId) {
                return
            }
            // Após boot/processo morto o cache pode não ter o canal; sem
            // servidor/tipo o nível "todas as mensagens" do servidor era
            // ignorado. Busca o canal uma vez nesses casos.
            val channel = StoatAPI.channelCache[channelId]
                ?: runCatching { fetchSingleChannel(channelId) }.getOrNull()
                    ?.also { StoatAPI.channelCache[channelId] = it }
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
            postMessageNotification(
                context = context,
                channelId = channelId,
                messageId = messageId,
                authorId = authorId,
                authorName = authorName,
                body = body,
                image = image,
            )
        } catch (t: Throwable) {
            Logger.withTag("RealtimeNotifier").w { "notify failed: ${t.message}" }
        }
    }
}

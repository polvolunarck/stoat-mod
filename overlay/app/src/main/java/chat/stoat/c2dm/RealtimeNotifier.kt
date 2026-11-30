package chat.stoat.c2dm

import android.content.Context
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import chat.stoat.api.StoatAPI
import chat.stoat.api.realtime.frames.receivable.MessageFrame
import chat.stoat.api.settings.ModNotificationSettings
import chat.stoat.core.model.schemas.ChannelType
import chat.stoat.mod.Mod
import co.touchlab.kermit.Logger

object RealtimeNotifier {
    suspend fun handle(context: Context, frame: MessageFrame) {
        try {
            val channelId = frame.channel ?: return
            val authorId = frame.author ?: return
            if (frame.system != null) return
            val selfId = StoatAPI.selfId
            if (selfId != null && authorId == selfId) return
            val appState = ProcessLifecycleOwner.get().lifecycle.currentState
            if (appState.isAtLeast(Lifecycle.State.RESUMED) && Mod.activeChannelId == channelId) {
                return
            }
            val channel = StoatAPI.channelCache[channelId]
            val serverId = channel?.server
            val isDmOrGroup = channel?.channelType == ChannelType.DirectMessage || channel?.channelType == ChannelType.Group
            val mentionsSelf = selfId != null && (frame.mentions?.contains(selfId) == true)
            if (!ModNotificationSettings.shouldNotify(channelId, serverId, isDmOrGroup, mentionsSelf)) {
                return
            }
            val authorUser = StoatAPI.userCache[authorId]
            val masqueradeName = frame.masquerade?.name
            val memberName = if (serverId != null && selfId != null) {
                // best effort: not directly exposing member nick from cache here; try to read via members
                null
            } else null
            val authorName = masqueradeName
                ?: memberName
                ?: authorUser?.displayName
                ?: authorUser?.username
                ?: "Unknown"
            val body = frame.content?.takeIf { it.isNotBlank() } ?: if (frame.attachments?.isNotEmpty() == true) "(attachment)" else "(message)"
            val image = authorUser?.avatar?.id?.let { "https://cdn.revoltusercontent.com/avatars/$it" }
            postMessageNotification(
                context = context,
                channelId = channelId,
                messageId = frame.id ?: return,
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

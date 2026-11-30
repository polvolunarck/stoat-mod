package chat.stoat.api.settings

import chat.stoat.api.StoatAPI
import chat.stoat.core.model.schemas.NotificationSettings
import chat.stoat.core.model.schemas.ChannelType

object NotificationLevel {
    const val ALL = "all"
    const val MENTION = "mention"
    const val NONE = "none"
    const val MUTED = "muted"
}

object ModNotificationSettings {
    fun serverLevel(serverId: String): String? = SyncedSettings.notifications.server[serverId]

    fun shouldNotify(
        channelId: String,
        serverId: String?,
        isDmOrGroup: Boolean,
        mentionsSelf: Boolean,
    ): Boolean {
        val channelLevel = SyncedSettings.notifications.channel[channelId]
        val level = channelLevel ?: serverId?.let { SyncedSettings.notifications.server[it] }
            ?: if (isDmOrGroup) NotificationLevel.ALL else NotificationLevel.MENTION
        return when (level) {
            NotificationLevel.ALL -> true
            NotificationLevel.MENTION -> mentionsSelf
            NotificationLevel.MUTED, NotificationLevel.NONE -> false
            else -> if (isDmOrGroup) true else mentionsSelf
        }
    }

    suspend fun setServerLevel(serverId: String, level: String?) {
        val current: NotificationSettings = SyncedSettings.notifications
        val nextServer = current.server.toMutableMap()
        if (level == null) {
            nextServer.remove(serverId)
        } else {
            nextServer[serverId] = level
        }
        SyncedSettings.updateNotifications(current.copy(server = nextServer))
    }
}

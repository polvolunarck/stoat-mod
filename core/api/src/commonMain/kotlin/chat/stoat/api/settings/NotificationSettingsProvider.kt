package chat.stoat.api.settings

/** Same values the web client writes, so app and browser stay in sync. */
object NotificationLevel {
    const val ALL = "all"
    const val MENTION = "mention"
    const val NONE = "none"
    const val MUTED = "muted"
}

object NotificationSettingsProvider {
    fun isChannelMuted(channelId: String, serverId: String?): Boolean {
        if (serverId != null) {
            // When the server is muted, all channels are muted
            if (SyncedSettings.notifications.server[serverId] == NotificationLevel.MUTED) return true
        }

        return SyncedSettings.notifications.channel[channelId] == NotificationLevel.MUTED
    }

    /** The level explicitly set for [serverId], or null when the user never changed it. */
    fun serverLevel(serverId: String): String? = SyncedSettings.notifications.server[serverId]

    /**
     * Channel level, then server level, then the default (all in DMs/groups, mentions in servers).
     */
    fun shouldNotify(
        channelId: String,
        serverId: String?,
        isDmOrGroup: Boolean,
        mentionsSelf: Boolean,
    ): Boolean {
        val n = SyncedSettings.notifications
        val level = n.channel[channelId]
            ?: serverId?.let { n.server[it] }
            ?: if (isDmOrGroup) NotificationLevel.ALL else NotificationLevel.MENTION
        return when (level) {
            NotificationLevel.ALL -> true
            NotificationLevel.MENTION -> mentionsSelf
            else -> false
        }
    }

    /** null = back to the default ("Only @mentions"). */
    suspend fun setServerLevel(serverId: String, level: String?) {
        val current = SyncedSettings.notifications
        val server = if (level == null) current.server - serverId else current.server + (serverId to level)
        SyncedSettings.updateNotifications(current.copy(server = server))
    }
}

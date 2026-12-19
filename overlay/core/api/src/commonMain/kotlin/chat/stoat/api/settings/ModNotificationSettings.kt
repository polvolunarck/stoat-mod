package chat.stoat.api.settings

import chat.stoat.core.model.schemas.NotificationSettings

object NotificationLevel {
    const val ALL = "all"
    const val MENTION = "mention"
    const val NONE = "none"
    const val MUTED = "muted"
}

object ModNotificationSettings {
    fun serverLevel(serverId: String): String? = SyncedSettings.notifications.server[serverId]

    /** Nível explícito do canal, se houver (null = sem ajuste próprio). */
    fun channelLevel(channelId: String): String? =
        SyncedSettings.notifications.channel[channelId]

    /**
     * Os níveis sincronizados já foram buscados nesta sessão? Num wake
     * frio do relay eles podem estar vazios; nesse caso nível ausente
     * não é silêncio — quem decide é a regra do tipo de canal.
     */
    fun levelsLoaded(): Boolean = SyncedSettings.notificationsFetchedAtElapsed > 0L

    fun shouldNotify(
        channelId: String,
        serverId: String?,
        kind: ModNotificationDecision.Kind,
        mentionsSelf: Boolean,
        unknownKindNotifies: Boolean = false,
    ): Boolean = ModNotificationDecision.decide(
        authorId = null,
        selfIds = emptyList(),
        kind = kind,
        channelLevel = channelLevel(channelId),
        serverLevel = serverId?.let { serverLevel(it) },
        mentionsSelf = mentionsSelf,
        unknownKindNotifies = unknownKindNotifies,
    ) == ModNotificationDecision.Outcome.NOTIFY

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

    // Karma (paridade web): silenciar/dessilenciar a categoria
    // inteira numa escrita só, sem N atualizações sincronizadas.
    suspend fun setChannelLevels(channelIds: List<String>, level: String?) {
        val current: NotificationSettings = SyncedSettings.notifications
        val nextChannel = current.channel.toMutableMap()
        channelIds.forEach { channelId ->
            if (level == null) nextChannel.remove(channelId)
            else nextChannel[channelId] = level
        }
        SyncedSettings.updateNotifications(current.copy(channel = nextChannel))
    }

    // Karma (paridade web): nível de notificação por canal.
    suspend fun setChannelLevel(channelId: String, level: String?) {
        val current: NotificationSettings = SyncedSettings.notifications
        val nextChannel = current.channel.toMutableMap()
        if (level == null) nextChannel.remove(channelId) else nextChannel[channelId] = level
        SyncedSettings.updateNotifications(current.copy(channel = nextChannel))
    }
}

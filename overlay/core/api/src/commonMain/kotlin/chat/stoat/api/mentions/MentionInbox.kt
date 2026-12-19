package chat.stoat.api.mentions

import androidx.compose.runtime.mutableStateOf
import chat.stoat.api.StoatAPI
import chat.stoat.api.StoatAPIHost
import chat.stoat.api.StoatJson
import chat.stoat.api.internals.MessageFlag
import chat.stoat.api.internals.has
import chat.stoat.core.model.schemas.ChannelType
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer

/**
 * stoat-mod: caixa de menções (tipo a do Discord).
 *
 * Fontes: ChannelUnread.mentions (não lidas, vindas do servidor) +
 * histórico local registrado daqui pra frente quando uma menção chega
 * pelo realtime (foreground ou background econômico). A API não tem
 * endpoint global de menções antigas já lidas, e varrer todos os
 * canais custaria caro, então histórico antigo já lido não é
 * importado; a lista cresce a partir desta versão.
 *
 * Custo: só menção relevante escreve, no máximo [MAX_ENTRIES]
 * entradas num único valor do KVStorage. Mensagem comum não toca aqui.
 */
@Serializable
data class MentionEntry(
    val messageId: String,
    val channelId: String,
    val authorId: String,
    val authorName: String,
    val authorAvatarId: String? = null,
    val serverId: String? = null,
    val serverName: String? = null,
    val channelName: String? = null,
    val channelType: String? = null,
    val content: String = "",
    val kind: String = KIND_DIRECT,
    val read: Boolean = false,
) {
    companion object {
        const val KIND_DIRECT = "direct"
        const val KIND_EVERYONE = "everyone"
        const val KIND_ONLINE = "online"
        const val KIND_ROLE = "role"
    }
}

object MentionInbox {
    private const val MAX_ENTRIES = 200
    private const val MAX_CONTENT = 280
    private val roleRegex = "<%([0-9A-HJKMNP-TV-Z]{26})>".toRegex()

    private val mutex = Mutex()
    private var loadedForSelfId: String? = null

    /** Lista atual, recente primeiro. Observável pela UI (badge/lista). */
    val entries = mutableStateOf<List<MentionEntry>>(emptyList())

    private fun key(selfId: String) = "mod/mentions/$selfId"

    suspend fun load() {
        val selfId = StoatAPI.selfId ?: return
        mutex.withLock {
            if (loadedForSelfId == selfId) return
            val raw = runCatching {
                StoatAPIHost.storage.kvStorage.get(key(selfId))
            }.getOrNull()
            entries.value = raw?.let {
                runCatching {
                    StoatJson.decodeFromString(
                        ListSerializer(MentionEntry.serializer()),
                        it,
                    )
                }.getOrNull()
            }?.sortedByDescending { it.messageId }?.take(MAX_ENTRIES)
                ?: emptyList()
            loadedForSelfId = selfId
        }
    }

    private suspend fun persistLocked() {
        val selfId = loadedForSelfId ?: StoatAPI.selfId ?: return
        runCatching {
            StoatAPIHost.storage.kvStorage.set(
                key(selfId),
                StoatJson.encodeToString(
                    ListSerializer(MentionEntry.serializer()),
                    entries.value,
                ),
            )
        }
    }

    /** Substitui a lista (merge feito pela tela) e persiste. */
    suspend fun replaceAll(next: List<MentionEntry>) {
        load()
        mutex.withLock {
            entries.value = next
                .distinctBy { it.messageId }
                .sortedByDescending { it.messageId }
                .take(MAX_ENTRIES)
            persistLocked()
        }
    }

    suspend fun markRead(messageId: String) {
        load()
        mutex.withLock {
            if (entries.value.none { it.messageId == messageId && !it.read }) return
            entries.value = entries.value.map {
                if (it.messageId == messageId) it.copy(read = true) else it
            }
            persistLocked()
        }
    }

    suspend fun markAllRead() {
        load()
        mutex.withLock {
            if (entries.value.none { !it.read }) return
            entries.value = entries.value.map { it.copy(read = true) }
            persistLocked()
        }
    }

    /**
     * Registra se for menção relevante: direta, @everyone, @online ou
     * cargo seu (quando o membro já está em cache; sem cache não
     * inventa). Resposta com menção cai em direta, pois o servidor
     * inclui o autor respondido em `mentions`. Própria/sistema quem
     * chama já filtra. Canal silenciado também entra na lista; quem
     * decide badge/notificação é a UI/serviço.
     */
    suspend fun recordIfRelevant(
        messageId: String?,
        channelId: String?,
        authorId: String?,
        content: String?,
        mentions: List<String>?,
        flags: Int?,
        masqueradeName: String?,
    ) {
        if (messageId == null || channelId == null || authorId == null) return
        val selfId = StoatAPI.selfId ?: return
        if (authorId == selfId) return

        val channel = StoatAPI.channelCache[channelId]
        val kind = when {
            mentions?.contains(selfId) == true -> MentionEntry.KIND_DIRECT
            flags has MessageFlag.MentionsEveryone -> MentionEntry.KIND_EVERYONE
            flags has MessageFlag.MentionsOnline -> MentionEntry.KIND_ONLINE
            isRoleMention(content, channel?.server, selfId) -> MentionEntry.KIND_ROLE
            else -> return
        }

        load()
        mutex.withLock {
            if (entries.value.any { it.messageId == messageId }) return
            val author = StoatAPI.userCache[authorId]
            val server = channel?.server?.let { StoatAPI.serverCache[it] }
            val entry = MentionEntry(
                messageId = messageId,
                channelId = channelId,
                authorId = authorId,
                authorName = listOf(
                    masqueradeName,
                    author?.displayName,
                    author?.username,
                ).firstOrNull { !it.isNullOrBlank() } ?: "Unknown",
                authorAvatarId = author?.avatar?.id,
                serverId = channel?.server,
                serverName = server?.name,
                channelName = when (channel?.channelType) {
                    ChannelType.TextChannel -> channel.name?.let { "#$it" }
                    ChannelType.DirectMessage -> null
                    else -> channel?.name
                },
                channelType = channel?.channelType?.value,
                content = content?.take(MAX_CONTENT) ?: "",
                kind = kind,
                read = false,
            )
            entries.value = (listOf(entry) + entries.value)
                .sortedByDescending { it.messageId }
                .take(MAX_ENTRIES)
            persistLocked()
        }
    }

    private fun isRoleMention(content: String?, serverId: String?, selfId: String): Boolean {
        if (content.isNullOrEmpty() || serverId == null) return false
        val roleIds = roleRegex.findAll(content).map { it.groupValues[1] }.toList()
        if (roleIds.isEmpty()) return false
        val selfRoles = StoatAPI.members.getMember(serverId, selfId)?.roles
            ?: return false
        return selfRoles.any { it in roleIds }
    }
}

package chat.stoat.api.settings

/**
 * stoat-mod: decisão pura de notificar ou não, compartilhada pelo
 * websocket e pelo relay de push. Sem Android/banco/rede aqui de
 * propósito: dá para provar a tabela de decisão em harness local
 * (DM com/sem menção, autor outro/próprio, silenciado, canal
 * desconhecido) sem aparelho.
 *
 * Regras (correção da DM que não notificava):
 * - Autor é a própria conta (qualquer id conhecido dela, ex.: o
 *   subscribedSelfId do relay num wake frio sem sessão hidratada):
 *   nunca notifica.
 * - DM notifica sempre, salvo silêncio explícito da própria DM
 *   (nível do canal muted/none). Menção e nível de servidor não
 *   entram: DM sem menção não pode cair em "só menções" porque o
 *   canal estava fora do cache ou o fetch falhou no frio.
 * - Grupo: padrão todas; nível explícito do canal manda.
 * - Canal de servidor: canal > servidor > padrão só-menções.
 * - Tipo desconhecido: quem chama decide. No relay, o servidor já
 *   decidiu mandar push, então notifica (salvo silêncio explícito
 *   do canal); no websocket, só com menção, e sem marcar dedupe —
 *   o pacote do relay ainda pode notificar depois.
 * - Relay (serverAlreadyFiltered): o pushd já aplicou os níveis do
 *   usuário e o payload enxuto pode nem trazer menções; reaplicar
 *   "só menções" aqui derrubaria push legítimo. Só silêncio
 *   explícito do canal (níveis carregados) descarta.
 */
object ModNotificationDecision {
    enum class Kind { DIRECT_MESSAGE, GROUP, SERVER_CHANNEL, UNKNOWN }

    enum class Outcome { NOTIFY, DROP_SELF, DROP_MUTED, DROP_LEVEL, DROP_UNKNOWN }

    fun kindOf(channelType: String?, serverId: String?): Kind = when (channelType) {
        "DirectMessage", "SavedMessages" -> Kind.DIRECT_MESSAGE
        "Group" -> Kind.GROUP
        "TextChannel", "VoiceChannel" -> Kind.SERVER_CHANNEL
        else -> if (!serverId.isNullOrEmpty()) Kind.SERVER_CHANNEL else Kind.UNKNOWN
    }

    fun decide(
        authorId: String?,
        selfIds: Collection<String?>,
        kind: Kind,
        channelLevel: String?,
        serverLevel: String?,
        mentionsSelf: Boolean,
        unknownKindNotifies: Boolean,
        serverAlreadyFiltered: Boolean = false,
    ): Outcome {
        if (!authorId.isNullOrEmpty() && selfIds.any { !it.isNullOrEmpty() && it == authorId }) {
            return Outcome.DROP_SELF
        }
        if (serverAlreadyFiltered) {
            return if (channelLevel == NotificationLevel.MUTED ||
                channelLevel == NotificationLevel.NONE
            ) {
                Outcome.DROP_MUTED
            } else {
                Outcome.NOTIFY
            }
        }
        return when (kind) {
            Kind.DIRECT_MESSAGE ->
                if (channelLevel == NotificationLevel.MUTED ||
                    channelLevel == NotificationLevel.NONE
                ) {
                    Outcome.DROP_MUTED
                } else {
                    Outcome.NOTIFY
                }
            Kind.GROUP -> byLevel(channelLevel ?: NotificationLevel.ALL, mentionsSelf)
            Kind.SERVER_CHANNEL -> byLevel(
                channelLevel ?: serverLevel ?: NotificationLevel.MENTION,
                mentionsSelf,
            )
            Kind.UNKNOWN -> when {
                channelLevel == NotificationLevel.MUTED ||
                    channelLevel == NotificationLevel.NONE -> Outcome.DROP_MUTED
                mentionsSelf || unknownKindNotifies -> Outcome.NOTIFY
                else -> Outcome.DROP_UNKNOWN
            }
        }
    }

    private fun byLevel(level: String, mentionsSelf: Boolean): Outcome = when (level) {
        NotificationLevel.ALL -> Outcome.NOTIFY
        NotificationLevel.MENTION ->
            if (mentionsSelf) Outcome.NOTIFY else Outcome.DROP_LEVEL
        NotificationLevel.MUTED, NotificationLevel.NONE -> Outcome.DROP_MUTED
        else -> if (mentionsSelf) Outcome.NOTIFY else Outcome.DROP_LEVEL
    }

    /** Campos de um payload de push já extraídos do JSON. */
    data class RelayFields(
        val isMessage: Boolean,
        val messageId: String?,
        val channelId: String?,
        val authorId: String?,
        val kind: Kind,
        val serverId: String?,
    )

    /**
     * Seleção de campos dos formatos que o pushd já usou:
     * - FCM-like: {type:"push.message", author, channel, message}
     * - Web Push completo: {tag, message:{_id, channel, author},
     *   channel:{channel_type, _id, server?}}
     * - Web Push enxuto: sem message; canal vem do tag.
     * Outro tipo (amizade etc.) não é mensagem: consome sem notificar.
     * Autor ausente vira null (nunca iguala a própria conta).
     */
    fun relayFields(
        isFcmShape: Boolean,
        hasMessage: Boolean,
        tag: String?,
        timestamp: Long,
        fcmMessageId: String?,
        fcmChannelId: String?,
        fcmAuthorId: String?,
        messageId: String?,
        messageChannelId: String?,
        messageAuthorId: String?,
        channelObjectId: String?,
        channelType: String?,
        channelServerId: String?,
        cachedChannelType: String?,
        cachedServerId: String?,
    ): RelayFields {
        if (!isFcmShape && !hasMessage && tag.isNullOrEmpty()) {
            return RelayFields(false, null, null, null, Kind.UNKNOWN, null)
        }
        val resolvedMessageId = when {
            isFcmShape -> fcmMessageId
            hasMessage -> messageId
            else -> "relay-$tag-$timestamp"
        }?.takeIf { it.isNotEmpty() }
        val resolvedChannelId = (when {
            isFcmShape -> fcmChannelId
            hasMessage -> messageChannelId
            else -> tag
        }?.takeIf { it.isNotEmpty() }
            ?: channelObjectId?.takeIf { it.isNotEmpty() })
        val resolvedAuthorId = (when {
            isFcmShape -> fcmAuthorId
            hasMessage -> messageAuthorId
            else -> null
        })?.takeIf { it.isNotEmpty() }
        val serverId = cachedServerId?.takeIf { it.isNotEmpty() }
            ?: channelServerId?.takeIf { it.isNotEmpty() }
        val kind = kindOf(cachedChannelType ?: channelType, serverId)
        return RelayFields(
            isMessage = true,
            messageId = resolvedMessageId,
            channelId = resolvedChannelId,
            authorId = resolvedAuthorId,
            kind = kind,
            serverId = serverId,
        )
    }
}

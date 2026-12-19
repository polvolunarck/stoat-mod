package chat.stoat.mod

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import chat.stoat.api.StoatAPI
import chat.stoat.api.internals.MessageFlag
import chat.stoat.api.internals.ULID
import chat.stoat.api.internals.has
import chat.stoat.api.mentions.MentionEntry
import chat.stoat.api.mentions.MentionInbox
import chat.stoat.api.routes.channel.fetchSingleChannel
import chat.stoat.api.routes.channel.fetchSingleMessage
import chat.stoat.api.routes.user.getOrFetchUser
import chat.stoat.api.settings.Experiments
import chat.stoat.c2dm.NotificationDeepLink
import chat.stoat.composables.generic.UserAvatar
import chat.stoat.core.designsystem.icons.StoatIcons
import chat.stoat.core.designsystem.icons.painter
import chat.stoat.core.model.schemas.AutumnResource
import chat.stoat.core.model.schemas.ChannelType
import chat.stoat.internals.StoatWebLink
import chat.stoat.internals.extensions.zero
import chat.stoat.navigation.Navigator
import chat.stoat.navigation.Route
import chat.stoat.screens.chat.LocalIsConnected
import chat.stoat.shared.resources.Res
import chat.stoat.shared.resources.back
import chat.stoat.shared.resources.mod_mentions_description
import chat.stoat.shared.resources.mod_mentions_empty
import chat.stoat.shared.resources.mod_mentions_empty_description
import chat.stoat.shared.resources.mod_mentions_history_note
import chat.stoat.shared.resources.mod_mentions_mark_all_read
import chat.stoat.shared.resources.mod_mentions_mentioned_you
import chat.stoat.shared.resources.mod_mentions_recent
import chat.stoat.shared.resources.mod_mentions_time_days
import chat.stoat.shared.resources.mod_mentions_time_hours
import chat.stoat.shared.resources.mod_mentions_time_minutes
import chat.stoat.shared.resources.mod_mentions_time_now
import chat.stoat.shared.resources.mod_mentions_title
import chat.stoat.shared.resources.mod_mentions_you
import chat.stoat.shared.resources.tap_to_retry
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Clock

private const val MAX_FETCH_UNREAD = 50

/**
 * stoat-mod: caixa de menções tipo a do Discord. Junta as não lidas do
 * servidor (ChannelUnread.mentions) com o histórico local registrado
 * pelo realtime. Busca mensagem por ID só ao abrir, com limite.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MentionsScreen(navigator: Navigator) {
    val scope = rememberCoroutineScope()
    var isLoading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var reloadTick by remember { mutableStateOf(0) }
    val entries by MentionInbox.entries
    val unreadCount = entries.count { !it.read }

    LaunchedEffect(reloadTick) {
        isLoading = true
        error = null
        try {
            loadMentions()
        } catch (e: Exception) {
            error = e.message
        } finally {
            isLoading = false
        }
    }

    Scaffold(
        topBar = {
            Column {
                AnimatedVisibility(LocalIsConnected.current) {
                    Spacer(
                        Modifier.height(
                            WindowInsets.statusBars.asPaddingValues()
                                .calculateTopPadding()
                        )
                    )
                }
                TopAppBar(
                    title = {
                        Text(
                            text = stringResource(Res.string.mod_mentions_title),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = { navigator.popBackStack() }) {
                            Icon(
                                painter = StoatIcons.Back.painter(),
                                contentDescription = stringResource(Res.string.back),
                            )
                        }
                    },
                    actions = {
                        if (unreadCount > 0) {
                            TextButton(onClick = {
                                scope.launch { markAllMentionsRead() }
                            }) {
                                Text(stringResource(Res.string.mod_mentions_mark_all_read))
                            }
                        }
                    },
                )
            }
        },
        contentWindowInsets = WindowInsets.zero,
    ) { pv ->
        Box(
            modifier = Modifier
                .padding(pv)
                .fillMaxSize(),
        ) {
            when {
                isLoading && entries.isEmpty() -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(modifier = Modifier.size(48.dp))
                    }
                }

                entries.isEmpty() -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 48.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Icon(
                            painter = StoatIcons.Notifications.painter(),
                            contentDescription = null,
                            modifier = Modifier.size(56.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(16.dp))
                        Text(
                            text = error
                                ?: stringResource(Res.string.mod_mentions_empty),
                            style = MaterialTheme.typography.titleMedium,
                            color = if (error != null) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                            textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = stringResource(
                                Res.string.mod_mentions_empty_description
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                        if (error != null) {
                            Spacer(Modifier.height(8.dp))
                            TextButton(onClick = { reloadTick++ }) {
                                Text(stringResource(Res.string.tap_to_retry))
                            }
                        }
                    }
                }

                else -> {
                    LazyColumn(
                        modifier = Modifier.fillMaxHeight(),
                        contentPadding = WindowInsets.navigationBars.asPaddingValues(),
                    ) {
                        item(key = "header") {
                            Column(
                                modifier = Modifier.padding(
                                    horizontal = 16.dp,
                                    vertical = 12.dp,
                                )
                            ) {
                                Text(
                                    text = stringResource(Res.string.mod_mentions_recent),
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        items(entries, key = { it.messageId }) { entry ->
                            MentionRow(
                                entry = entry,
                                onClick = {
                                    scope.launch {
                                        MentionInbox.markRead(entry.messageId)
                                        runCatching {
                                            StoatAPI.unreads.markAsRead(
                                                entry.channelId,
                                                entry.messageId,
                                            )
                                        }
                                    }
                                    NotificationDeepLink.pendingNavigation.value =
                                        StoatWebLink.Message(
                                            entry.channelId,
                                            entry.messageId,
                                        )
                                    if (Experiments.usePolar.isEnabled) {
                                        navigator.navigate(
                                            Route.Main.Conversation(entry.channelId)
                                        )
                                    } else {
                                        navigator.popBackStack()
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MentionRow(entry: MentionEntry, onClick: () -> Unit) {
    val where = listOfNotNull(entry.serverName, entry.channelName)
        .joinToString(" – ")
        .ifBlank { entry.channelName ?: "" }
    // Autor nunca em branco: nome salvo pode vir vazio (masquerade sem
    // nome) ou "Unknown" (autor fora do cache ao registrar).
    val authorName = entry.authorName.takeIf { it.isNotBlank() && it != "Unknown" }
        ?: StoatAPI.userCache[entry.authorId]?.let {
            it.displayName?.takeIf { n -> n.isNotBlank() }
                ?: it.username?.takeIf { n -> n.isNotBlank() }
        }
        ?: entry.authorName.ifBlank { "Unknown" }
    val unread = !entry.read
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (unread) {
                    Modifier.background(
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.08f)
                    )
                } else {
                    Modifier
                }
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        if (unread) {
            Box(
                modifier = Modifier
                    .padding(top = 16.dp)
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary)
            )
            Spacer(Modifier.width(6.dp))
        } else {
            Spacer(Modifier.width(16.dp))
        }
        UserAvatar(
            username = authorName,
            userId = entry.authorId,
            avatar = entry.authorAvatarId?.let { AutumnResource(id = it) },
            size = 40.dp,
        )
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.Top) {
                Text(
                    text = buildAnnotatedString {
                        withStyle(
                            SpanStyle(
                                fontWeight = if (unread) {
                                    FontWeight.Bold
                                } else {
                                    FontWeight.SemiBold
                                }
                            )
                        ) {
                            append(authorName)
                        }
                        append(" ")
                        append(stringResource(Res.string.mod_mentions_mentioned_you))
                        if (where.isNotBlank()) {
                            append(" ")
                            withStyle(
                                SpanStyle(
                                    fontWeight = if (unread) {
                                        FontWeight.Bold
                                    } else {
                                        FontWeight.SemiBold
                                    }
                                )
                            ) {
                                append(where)
                            }
                            append(":")
                        }
                    },
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontWeight = if (unread) FontWeight.Bold else FontWeight.Normal,
                    ),
                    color = if (unread) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f)
                    },
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = relativeTime(entry.messageId),
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontWeight = if (unread) FontWeight.Bold else FontWeight.Normal,
                    ),
                    color = if (unread) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f)
                    },
                )
            }
            if (entry.content.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Row {
                    Box(
                        modifier = Modifier
                            .width(3.dp)
                            .height(36.dp)
                            .background(
                                if (unread) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.outlineVariant
                                }
                            )
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = previewText(entry.content),
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontWeight = if (unread) {
                                FontWeight.SemiBold
                            } else {
                                FontWeight.Normal
                            },
                        ),
                        color = if (unread) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f)
                        },
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun relativeTime(messageId: String): String {
    val now = Clock.System.now().toEpochMilliseconds()
    val then = runCatching { ULID.asTimestamp(messageId) }.getOrDefault(now)
    val diffMinutes = ((now - then).coerceAtLeast(0) / 60_000L)
    return when {
        diffMinutes < 1 -> stringResource(Res.string.mod_mentions_time_now)
        diffMinutes < 60 -> stringResource(
            Res.string.mod_mentions_time_minutes,
            diffMinutes.toInt(),
        )
        diffMinutes < 60 * 24 -> stringResource(
            Res.string.mod_mentions_time_hours,
            (diffMinutes / 60).toInt(),
        )
        else -> stringResource(
            Res.string.mod_mentions_time_days,
            (diffMinutes / (60 * 24)).toInt(),
        )
    }
}

@Composable
private fun previewText(content: String): AnnotatedString {
    val you = stringResource(Res.string.mod_mentions_you)
    var text = content
    text = Regex(":[0-9A-HJKMNP-TV-Z]{26}:").replace(text) { "[sticker]" }
    // <@id> -> @nome (cache) ou @você; <%id> -> @cargo; <#id> -> #canal
    text = Regex("<@([0-9A-HJKMNP-TV-Z]{26})>").replace(text) { match ->
        val id = match.groupValues[1]
        when {
            id == StoatAPI.selfId -> "@$you"
            else -> StoatAPI.userCache[id]?.let {
                "@${it.displayName ?: it.username ?: "user"}"
            } ?: "@user"
        }
    }
    text = Regex("<%([0-9A-HJKMNP-TV-Z]{26})>").replace(text) { "@cargo" }
    text = Regex("<#([0-9A-HJKMNP-TV-Z]{26})>").replace(text) { match ->
        val name = StoatAPI.channelCache[match.groupValues[1]]?.name
        if (name != null) "#$name" else "#channel"
    }
    val highlight = MaterialTheme.colorScheme.primary
    return buildAnnotatedString {
        var last = 0
        Regex("@\\S+").findAll(text).forEach { match ->
            append(text.substring(last, match.range.first))
            withStyle(
                SpanStyle(
                    color = highlight,
                    fontWeight = FontWeight.SemiBold,
                )
            ) {
                append(match.value)
            }
            last = match.range.last + 1
        }
        append(text.substring(last))
    }
}

/** Não lidas do servidor + histórico local, recente primeiro. */
private suspend fun loadMentions() {
    MentionInbox.load()
    val unreadByMessage = LinkedHashMap<String, String>() // messageId -> channelId
    StoatAPI.unreads.getAllUnreads().forEach { unread ->
        unread.mentions?.forEach { messageId ->
            unreadByMessage[messageId] = unread.id
        }
    }

    val local = MentionInbox.entries.value
    val localIds = local.map { it.messageId }.toSet()
    val missing = unreadByMessage.entries
        .filter { it.key !in localIds }
        .sortedByDescending { it.key }
        .take(MAX_FETCH_UNREAD)

    // Busca limitada e em lotes: abrir a tela não vira uma rajada.
    val fetched = mutableListOf<MentionEntry>()
    for (batch in missing.chunked(10)) {
        fetched += coroutineScope {
            batch.map { (messageId, channelId) ->
                async {
                    runCatching { fetchMentionEntry(channelId, messageId) }.getOrNull()
                }
            }.awaitAll().filterNotNull()
        }
    }

    // Só marca lido com evidência positiva: o canal foi ackado até
    // depois desta mensagem (last_id >= messageId) e ela não está mais
    // na lista de menções do servidor. Antes, bastava a menção não
    // aparecer na lista — mas sync que falha deixa a lista vazia com
    // isLoaded=true, e abrir a tela marcava TUDO como lido pra sempre
    // (sem ponto, sem texto forte: era o bug da #91).
    val ackByChannel = StoatAPI.unreads.getAllUnreads()
        .associate { it.id to it.last_id }
    val merged = (local.map { entry ->
        val ackedPast = ackByChannel[entry.channelId]
            ?.let { it >= entry.messageId } == true
        when {
            // Ainda está nas não lidas do servidor e o canal não foi
            // ackado até ela: é não lida de verdade — ressuscita quem
            // o bug antigo marcou lido sem evidência. (Marcar todas
            // como lidas acka o canal, então não ressuscita essas.)
            entry.read && entry.messageId in unreadByMessage && !ackedPast ->
                entry.copy(read = false)
            !entry.read && entry.messageId !in unreadByMessage && ackedPast ->
                entry.copy(read = true)
            else -> entry
        }
    } + fetched).distinctBy { it.messageId }

    MentionInbox.replaceAll(repairAuthors(merged))
}

private suspend fun fetchMentionEntry(
    channelId: String,
    messageId: String,
): MentionEntry? {
    val message = fetchSingleMessage(channelId, messageId)
    val authorId = message.author ?: return null
    if (authorId == StoatAPI.selfId || message.system != null) return null
    val author = runCatching { getOrFetchUser(authorId) }.getOrNull()
    val channel = StoatAPI.channelCache[channelId]
        ?: runCatching { fetchSingleChannel(channelId) }.getOrNull()
            ?.also { StoatAPI.channelCache[channelId] = it }
    val server = channel?.server?.let { StoatAPI.serverCache[it] }
    val kind = when {
        message.flags has MessageFlag.MentionsEveryone -> MentionEntry.KIND_EVERYONE
        message.flags has MessageFlag.MentionsOnline -> MentionEntry.KIND_ONLINE
        else -> MentionEntry.KIND_DIRECT
    }
    return MentionEntry(
        messageId = messageId,
        channelId = channelId,
        authorId = authorId,
        authorName = listOf(
            message.masquerade?.name,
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
        content = message.content?.take(280)
            ?: if (message.attachments?.isNotEmpty() == true) {
                "(attachment)"
            } else {
                ""
            },
        kind = kind,
        read = false,
    )
}

private suspend fun markAllMentionsRead() {
    val latestByChannel = MentionInbox.entries.value
        .filter { !it.read }
        .groupBy { it.channelId }
        .mapValues { (_, list) -> list.maxOf { it.messageId } }
    MentionInbox.markAllRead()
    latestByChannel.forEach { (channelId, messageId) ->
        runCatching { StoatAPI.unreads.markAsRead(channelId, messageId) }
    }
}

/**
 * Repara entradas antigas sem nome de autor (vazio de masquerade ou
 * "Unknown" de autor fora do cache ao registrar): busca o usuário,
 * limitado, e grava nome/avatar de verdade.
 */
private suspend fun repairAuthors(
    entries: List<MentionEntry>,
): List<MentionEntry> {
    val brokenIds = entries
        .filter { it.authorName.isBlank() || it.authorName == "Unknown" }
        .map { it.authorId }
        .distinct()
        .take(20)
    if (brokenIds.isEmpty()) return entries
    val users = coroutineScope {
        brokenIds.chunked(10).flatMap { batch ->
            batch.map { id ->
                async { id to runCatching { getOrFetchUser(id) }.getOrNull() }
            }.awaitAll()
        }.toMap()
    }
    return entries.map { entry ->
        val user = users[entry.authorId] ?: return@map entry
        val name = listOf(user.displayName, user.username)
            .firstOrNull { !it.isNullOrBlank() }
        if (name == null && entry.authorAvatarId != null) {
            entry
        } else {
            entry.copy(
                authorName = name ?: entry.authorName.ifBlank { "Unknown" },
                authorAvatarId = entry.authorAvatarId ?: user.avatar?.id,
            )
        }
    }
}

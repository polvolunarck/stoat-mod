package chat.stoat.mod

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import chat.stoat.api.StoatAPI
import chat.stoat.api.routes.channel.fetchGroupParticipants
import chat.stoat.api.routes.channel.patchChannel
import chat.stoat.api.routes.server.banMember
import chat.stoat.core.designsystem.components.SheetButton
import chat.stoat.core.designsystem.icons.StoatIcons
import chat.stoat.core.designsystem.icons.painter
import chat.stoat.core.model.schemas.ChannelType
import chat.stoat.shared.resources.Res
import chat.stoat.shared.resources.cancel
import chat.stoat.shared.resources.mod_action_failed
import chat.stoat.shared.resources.mod_ban_by_id
import chat.stoat.shared.resources.mod_ban_by_id_description
import chat.stoat.shared.resources.mod_ban_reason
import chat.stoat.shared.resources.mod_transfer_group
import chat.stoat.shared.resources.mod_transfer_group_description
import chat.stoat.shared.resources.mod_user_id
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/**
 * Karma (paridade web): transferir o dono do grupo pelo menu do
 * canal, igual ao web. Só aparece para quem é o dono atual; a troca é
 * PATCH /channels/{id} com o novo owner.
 */
@Composable
fun ModTransferGroupEntry(channelId: String, onHideSheet: suspend () -> Unit) {
    val channel = StoatAPI.channelCache[channelId] ?: return
    if (channel.channelType != ChannelType.Group) return
    if (channel.owner != StoatAPI.selfId) return

    val scope = rememberCoroutineScope()
    var showPicker by remember { mutableStateOf(false) }
    var confirmTarget by remember { mutableStateOf<Pair<String, String>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var participants by remember(channelId) {
        mutableStateOf<List<Pair<String, String>>>(emptyList())
    }

    LaunchedEffect(showPicker) {
        if (!showPicker) return@LaunchedEffect
        val fromCache = channel.recipients.orEmpty()
            .filter { it != StoatAPI.selfId }
            .map { userId ->
                userId to (StoatAPI.userCache[userId]?.let {
                    it.displayName ?: it.username
                } ?: userId)
            }
        participants = fromCache
        // Nomes que faltam no cache vêm da lista de participantes.
        runCatching { fetchGroupParticipants(channelId) }.onSuccess { users ->
            val byId = users.associateBy { it.id }
            participants = channel.recipients.orEmpty()
                .filter { it != StoatAPI.selfId }
                .map { userId ->
                    userId to (byId[userId]?.let {
                        it.displayName ?: it.username
                    } ?: StoatAPI.userCache[userId]?.let {
                        it.displayName ?: it.username
                    } ?: userId)
                }
        }
    }

    SheetButton(
        leadingContent = {
            Icon(
                painter = StoatIcons.OwnershipTransferred.painter(),
                contentDescription = null,
            )
        },
        headlineContent = { Text(stringResource(Res.string.mod_transfer_group)) },
        onClick = { showPicker = true },
    )

    if (showPicker) {
        AlertDialog(
            onDismissRequest = { showPicker = false },
            title = { Text(stringResource(Res.string.mod_transfer_group)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(
                        stringResource(Res.string.mod_transfer_group_description),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    participants.forEach { (userId, name) ->
                        ListItem(
                            modifier = Modifier.clickable {
                                showPicker = false
                                confirmTarget = userId to name
                            },
                        ) {
                            Text(name)
                        }
                    }
                    error?.let {
                        Text(
                            stringResource(Res.string.mod_action_failed, it),
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { showPicker = false }) {
                    Text(stringResource(Res.string.cancel))
                }
            },
        )
    }

    confirmTarget?.let { (userId, name) ->
        AlertDialog(
            onDismissRequest = { confirmTarget = null },
            title = { Text(stringResource(Res.string.mod_transfer_group)) },
            text = {
                Text(
                    stringResource(Res.string.mod_transfer_group_description) +
                        "\n\n$name"
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmTarget = null
                    scope.launch {
                        runCatching { patchChannel(channelId, owner = userId) }
                            .onSuccess { onHideSheet() }
                            .onFailure {
                                error = it.message ?: "?"
                                showPicker = true
                            }
                    }
                }) {
                    Text(stringResource(Res.string.mod_transfer_group))
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmTarget = null }) {
                    Text(stringResource(Res.string.cancel))
                }
            },
        )
    }
}

/**
 * Karma (paridade web): banir por ID na tela de banimentos, para quem
 * nem está no servidor (o web tem o mesmo campo). Reusa o PUT de ban
 * que já existe; erro do servidor aparece no próprio diálogo.
 */
@Composable
fun ModBanByIdRow(serverId: String, onBanned: () -> Unit) {
    val scope = rememberCoroutineScope()
    var show by remember { mutableStateOf(false) }
    var userId by remember { mutableStateOf("") }
    var reason by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    ListItem(
        leadingContent = {
            Icon(painter = StoatIcons.Ban.painter(), contentDescription = null)
        },
        modifier = Modifier.clickable { show = true },
    ) {
        Column {
            Text(stringResource(Res.string.mod_ban_by_id))
            Text(
                stringResource(Res.string.mod_ban_by_id_description),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    if (show) {
        AlertDialog(
            onDismissRequest = { if (!busy) show = false },
            title = { Text(stringResource(Res.string.mod_ban_by_id)) },
            text = {
                Column {
                    OutlinedTextField(
                        value = userId,
                        onValueChange = { userId = it.trim() },
                        label = { Text(stringResource(Res.string.mod_user_id)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = reason,
                        onValueChange = { reason = it },
                        label = { Text(stringResource(Res.string.mod_ban_reason)) },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp),
                    )
                    error?.let {
                        Text(
                            stringResource(Res.string.mod_action_failed, it),
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !busy && userId.isNotBlank(),
                    onClick = {
                        busy = true
                        error = null
                        scope.launch {
                            runCatching {
                                banMember(
                                    serverId = serverId,
                                    userId = userId,
                                    reason = reason.ifBlank { null },
                                    deleteMessageSeconds = 0,
                                )
                            }.onSuccess {
                                busy = false
                                show = false
                                userId = ""
                                reason = ""
                                onBanned()
                            }.onFailure {
                                busy = false
                                error = it.message ?: "?"
                            }
                        }
                    },
                ) {
                    Text(stringResource(Res.string.mod_ban_by_id))
                }
            },
            dismissButton = {
                TextButton(enabled = !busy, onClick = { show = false }) {
                    Text(stringResource(Res.string.cancel))
                }
            },
        )
    }
}

package chat.stoat.mod

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.unit.dp
import chat.stoat.api.StoatAPI
import chat.stoat.api.internals.PermissionBit
import chat.stoat.api.internals.has
import chat.stoat.api.routes.server.createServerChannel
import chat.stoat.api.routes.server.patchServer
import chat.stoat.api.settings.ModNotificationSettings
import chat.stoat.api.settings.NotificationLevel
import chat.stoat.core.designsystem.components.SheetButton
import chat.stoat.core.designsystem.icons.StoatIcons
import chat.stoat.core.designsystem.icons.painter
import chat.stoat.core.model.schemas.Category
import chat.stoat.core.model.schemas.ChannelType
import chat.stoat.internals.extensions.rememberServerPermissions
import chat.stoat.internals.server.UncategorisedChannelSectionId
import chat.stoat.internals.server.serverChannelSections
import chat.stoat.internals.server.toServerCategories
import chat.stoat.platform.plainTextClipEntry
import chat.stoat.shared.resources.Res
import chat.stoat.shared.resources.cancel
import chat.stoat.shared.resources.channel_context_sheet_actions_copy_id
import chat.stoat.shared.resources.mod_category_name
import chat.stoat.shared.resources.mod_channel_name
import chat.stoat.shared.resources.mod_create_channel
import chat.stoat.shared.resources.mod_create_voice_channel
import chat.stoat.shared.resources.mod_delete_category
import chat.stoat.shared.resources.mod_delete_category_description
import chat.stoat.shared.resources.mod_mark_category_read
import chat.stoat.shared.resources.mod_mute_category
import chat.stoat.shared.resources.mod_rename
import chat.stoat.shared.resources.mod_unmute_category
import chat.stoat.shared.resources.unknown
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/**
 * Karma (paridade web): menu completo da categoria no toque longo,
 * igual ao clique direito do web — marcar como lida, silenciar,
 * criar canal (texto/voz) dentro dela, renomear, apagar e copiar ID.
 * Criar/renomear/apagar só com ManageChannel (e some na prévia
 * "ver como cargo" sem essa permissão, como no web).
 */
@Composable
fun ModCategoryContextSheet(
    serverId: String,
    category: Category,
    onHideSheet: suspend () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboard.current
    val permissions by rememberServerPermissions(serverId)
    val canManage = permissions has PermissionBit.ManageChannel
    val channelIds = category.channels.orEmpty()
    val allMuted = channelIds.isNotEmpty() && channelIds.all {
        ModNotificationSettings.channelLevel(it) == NotificationLevel.MUTED
    }

    var createType by remember { mutableStateOf<ChannelType?>(null) }
    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }

    @Composable
    fun row(
        title: StringResource,
        icon: chat.stoat.core.designsystem.icons.StoatIcon,
        dangerous: Boolean = false,
        action: () -> Unit,
    ) {
        SheetButton(
            leadingContent = {
                Icon(painter = icon.painter(), contentDescription = null)
            },
            headlineContent = { Text(stringResource(title)) },
            dangerous = dangerous,
            onClick = action,
        )
    }

    Column {
        Text(
            category.title ?: stringResource(Res.string.unknown),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
        )

        row(Res.string.mod_mark_category_read, StoatIcons.MarkRead) {
            scope.launch {
                channelIds.forEach { channelId ->
                    StoatAPI.channelCache[channelId]?.lastMessageID?.let { last ->
                        StoatAPI.unreads.markAsRead(channelId, last, sync = true)
                    }
                }
                onHideSheet()
            }
        }

        row(
            if (allMuted) Res.string.mod_unmute_category
            else Res.string.mod_mute_category,
            StoatIcons.Deafened,
        ) {
            scope.launch {
                runCatching {
                    ModNotificationSettings.setChannelLevels(
                        channelIds,
                        if (allMuted) null else NotificationLevel.MUTED,
                    )
                }
                onHideSheet()
            }
        }

        if (canManage) {
            row(Res.string.mod_create_channel, StoatIcons.Add) {
                createType = ChannelType.TextChannel
            }
            row(Res.string.mod_create_voice_channel, StoatIcons.Call) {
                createType = ChannelType.VoiceChannel
            }
            row(Res.string.mod_rename, StoatIcons.ConfirmEdit) {
                renaming = true
            }
        }

        row(
            Res.string.channel_context_sheet_actions_copy_id,
            StoatIcons.CopyId,
        ) {
            scope.launch {
                category.id?.let {
                    clipboard.setClipEntry(plainTextClipEntry("Category", it))
                }
                onHideSheet()
            }
        }

        if (canManage && category.id != UncategorisedChannelSectionId) {
            row(
                Res.string.mod_delete_category,
                StoatIcons.Delete,
                dangerous = true,
            ) {
                deleting = true
            }
        }
    }

    createType?.let { type ->
        ModNameDialog(
            title = if (type == ChannelType.VoiceChannel) {
                Res.string.mod_create_voice_channel
            } else {
                Res.string.mod_create_channel
            },
            label = Res.string.mod_channel_name,
            initial = "",
            onDismiss = { createType = null },
            onConfirm = { name ->
                createType = null
                scope.launch {
                    runCatching {
                        val channel = createServerChannel(serverId, name, type)
                        val channelId = requireNotNull(channel.id)
                        val server = requireNotNull(StoatAPI.serverCache[serverId])
                        val sections = serverChannelSections(server).map { section ->
                            section.copy(
                                channelIds = section.channelIds
                                    .filterNot { it == channelId } +
                                    if (section.id == category.id) {
                                        listOf(channelId)
                                    } else {
                                        emptyList()
                                    }
                            )
                        }
                        patchServer(serverId, categories = sections.toServerCategories())
                    }
                    onHideSheet()
                }
            },
        )
    }

    if (renaming) {
        ModNameDialog(
            title = Res.string.mod_rename,
            label = Res.string.mod_category_name,
            initial = category.title.orEmpty(),
            onDismiss = { renaming = false },
            onConfirm = { name ->
                renaming = false
                scope.launch {
                    runCatching {
                        val server = requireNotNull(StoatAPI.serverCache[serverId])
                        val sections = serverChannelSections(server).map { section ->
                            if (section.id == category.id) {
                                section.copy(title = name)
                            } else {
                                section
                            }
                        }
                        patchServer(serverId, categories = sections.toServerCategories())
                    }
                    onHideSheet()
                }
            },
        )
    }

    if (deleting) {
        AlertDialog(
            onDismissRequest = { deleting = false },
            title = { Text(stringResource(Res.string.mod_delete_category)) },
            text = {
                Text(stringResource(Res.string.mod_delete_category_description))
            },
            confirmButton = {
                TextButton(onClick = {
                    deleting = false
                    scope.launch {
                        runCatching {
                            val server = requireNotNull(StoatAPI.serverCache[serverId])
                            val sections = serverChannelSections(server)
                            val removed = sections.first { it.id == category.id }
                            val updated = sections
                                .filterNot { it.id == category.id }
                                .map { section ->
                                    if (section.id == UncategorisedChannelSectionId) {
                                        section.copy(
                                            channelIds = section.channelIds +
                                                removed.channelIds
                                        )
                                    } else {
                                        section
                                    }
                                }
                            patchServer(
                                serverId,
                                categories = updated.toServerCategories(),
                            )
                        }
                        onHideSheet()
                    }
                }) {
                    Text(stringResource(Res.string.mod_delete_category))
                }
            },
            dismissButton = {
                TextButton(onClick = { deleting = false }) {
                    Text(stringResource(Res.string.cancel))
                }
            },
        )
    }
}

@Composable
private fun ModNameDialog(
    title: StringResource,
    label: StringResource,
    initial: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var name by remember(initial) { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(title)) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text(stringResource(label)) },
                singleLine = true,
            )
        },
        confirmButton = {
            TextButton(
                enabled = name.trim().length in 1..32,
                onClick = { onConfirm(name.trim()) },
            ) {
                Text(stringResource(title))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(Res.string.cancel))
            }
        },
    )
}

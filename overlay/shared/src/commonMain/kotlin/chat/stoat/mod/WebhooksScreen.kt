package chat.stoat.mod

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.unit.dp
import chat.stoat.api.routes.webhooks.ChannelWebhook
import chat.stoat.api.routes.webhooks.createChannelWebhook
import chat.stoat.api.routes.webhooks.deleteChannelWebhook
import chat.stoat.api.routes.webhooks.fetchChannelWebhooks
import chat.stoat.api.routes.webhooks.renameChannelWebhook
import chat.stoat.composables.generic.UserAvatar
import chat.stoat.core.designsystem.icons.StoatIcons
import chat.stoat.core.designsystem.icons.painter
import chat.stoat.core.model.data.STOAT_BASE
import chat.stoat.navigation.Navigator
import chat.stoat.platform.plainTextClipEntry
import chat.stoat.shared.resources.Res
import chat.stoat.shared.resources.back
import chat.stoat.shared.resources.mod_bots_cancel
import chat.stoat.shared.resources.mod_bots_copied
import chat.stoat.shared.resources.mod_bots_create_action
import chat.stoat.shared.resources.mod_bots_saved
import chat.stoat.shared.resources.mod_bots_save
import chat.stoat.shared.resources.mod_webhooks
import chat.stoat.shared.resources.mod_webhooks_copy_url
import chat.stoat.shared.resources.mod_webhooks_create
import chat.stoat.shared.resources.mod_webhooks_delete
import chat.stoat.shared.resources.mod_webhooks_delete_confirm
import chat.stoat.shared.resources.mod_webhooks_empty
import chat.stoat.shared.resources.mod_webhooks_load_failed
import chat.stoat.shared.resources.mod_webhooks_name
import chat.stoat.shared.resources.mod_webhooks_rename
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/** Karma: webhooks do canal, como no Stoat web. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WebhooksScreen(navigator: Navigator, channelId: String) {
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboard.current
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var webhooks by remember { mutableStateOf<List<ChannelWebhook>>(emptyList()) }
    var selected by remember { mutableStateOf<ChannelWebhook?>(null) }
    var showCreate by remember { mutableStateOf(false) }
    var showRename by remember { mutableStateOf(false) }
    var showDelete by remember { mutableStateOf(false) }
    var input by remember { mutableStateOf("") }
    val copiedText = stringResource(Res.string.mod_bots_copied)
    val savedText = stringResource(Res.string.mod_bots_saved)
    val loadFailedText = stringResource(Res.string.mod_webhooks_load_failed)

    LaunchedEffect(channelId) {
        try {
            webhooks = fetchChannelWebhooks(channelId)
        } catch (e: Exception) {
            error = loadFailedText
        } finally {
            loading = false
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(selected?.name ?: stringResource(Res.string.mod_webhooks)) },
                navigationIcon = {
                    IconButton(onClick = {
                        if (selected != null) selected = null
                        else navigator.popBackStack()
                    }) {
                        Icon(
                            StoatIcons.Back.painter(),
                            contentDescription = stringResource(Res.string.back),
                        )
                    }
                },
            )
        },
    ) { pv ->
        Column(
            Modifier.padding(pv).fillMaxSize().verticalScroll(rememberScrollState())
        ) {
            message?.let {
                Text(
                    it,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
            when {
                loading -> CircularProgressIndicator(Modifier.padding(16.dp))
                error != null -> Text(
                    error!!,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(16.dp),
                )
                selected == null -> {
                    ListItem(
                        headlineContent = {
                            Text(stringResource(Res.string.mod_webhooks_create))
                        },
                        leadingContent = {
                            Icon(StoatIcons.Webhook.painter(), contentDescription = null)
                        },
                        modifier = Modifier.clickable { input = ""; showCreate = true },
                    )
                    if (webhooks.isEmpty()) {
                        Text(
                            stringResource(Res.string.mod_webhooks_empty),
                            modifier = Modifier.padding(16.dp),
                        )
                    }
                    webhooks.forEach { webhook ->
                        ListItem(
                            headlineContent = { Text(webhook.name) },
                            supportingContent = { Text(webhook.id) },
                            leadingContent = {
                                UserAvatar(
                                    username = webhook.name,
                                    userId = webhook.id,
                                    avatar = webhook.avatar,
                                    size = 40.dp,
                                )
                            },
                            modifier = Modifier.clickable {
                                selected = webhook
                                message = null
                            },
                        )
                    }
                }
                else -> {
                    val webhook = selected!!
                    ModAvatarPickerRow { avatarId ->
                        scope.launch {
                            runCatching {
                                val updated = chat.stoat.api.routes.webhooks
                                    .editChannelWebhookAvatar(webhook, avatarId)
                                webhooks = webhooks.map { if (it.id == updated.id) updated else it }
                                selected = updated
                            }.onFailure { message = it.message }
                        }
                    }
                    ListItem(
                        headlineContent = {
                            Text(stringResource(Res.string.mod_webhooks_rename))
                        },
                        modifier = Modifier.clickable {
                            input = webhook.name
                            showRename = true
                        },
                    )
                    // URL com token: só copia sob ação explícita.
                    ListItem(
                        headlineContent = {
                            Text(stringResource(Res.string.mod_webhooks_copy_url))
                        },
                        modifier = Modifier.clickable {
                            scope.launch {
                                clipboard.setClipEntry(
                                    plainTextClipEntry(
                                        "Webhook URL",
                                        "$STOAT_BASE/webhooks/${webhook.id}/${webhook.token}",
                                    )
                                )
                                message = copiedText
                            }
                        },
                    )
                    ListItem(
                        headlineContent = {
                            Text(
                                stringResource(Res.string.mod_webhooks_delete),
                                color = MaterialTheme.colorScheme.error,
                            )
                        },
                        modifier = Modifier.clickable { showDelete = true },
                    )
                }
            }
        }
    }

    if (showCreate) {
        AlertDialog(
            onDismissRequest = { showCreate = false },
            title = { Text(stringResource(Res.string.mod_webhooks_create)) },
            text = {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    label = { Text(stringResource(Res.string.mod_webhooks_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(
                    enabled = input.isNotBlank(),
                    onClick = {
                        showCreate = false
                        scope.launch {
                            try {
                                val created = createChannelWebhook(channelId, input.trim())
                                webhooks = webhooks + created
                                selected = created
                            } catch (e: Exception) {
                                message = e.message
                            }
                        }
                    },
                ) { Text(stringResource(Res.string.mod_bots_create_action)) }
            },
            dismissButton = {
                TextButton(onClick = { showCreate = false }) {
                    Text(stringResource(Res.string.mod_bots_cancel))
                }
            },
        )
    }

    if (showRename && selected != null) {
        AlertDialog(
            onDismissRequest = { showRename = false },
            title = { Text(stringResource(Res.string.mod_webhooks_rename)) },
            text = {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    label = { Text(stringResource(Res.string.mod_webhooks_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(
                    enabled = input.isNotBlank(),
                    onClick = {
                        showRename = false
                        scope.launch {
                            try {
                                val updated = renameChannelWebhook(selected!!, input.trim())
                                webhooks = webhooks.map {
                                    if (it.id == updated.id) updated else it
                                }
                                selected = updated
                                message = savedText
                            } catch (e: Exception) {
                                message = e.message
                            }
                        }
                    },
                ) { Text(stringResource(Res.string.mod_bots_save)) }
            },
            dismissButton = {
                TextButton(onClick = { showRename = false }) {
                    Text(stringResource(Res.string.mod_bots_cancel))
                }
            },
        )
    }

    if (showDelete && selected != null) {
        AlertDialog(
            onDismissRequest = { showDelete = false },
            title = { Text(stringResource(Res.string.mod_webhooks_delete)) },
            text = { Text(stringResource(Res.string.mod_webhooks_delete_confirm)) },
            confirmButton = {
                TextButton(onClick = {
                    showDelete = false
                    scope.launch {
                        try {
                            deleteChannelWebhook(selected!!)
                            webhooks = webhooks.filter { it.id != selected!!.id }
                            selected = null
                            message = savedText
                        } catch (e: Exception) {
                            message = e.message
                        }
                    }
                }) { Text(stringResource(Res.string.mod_webhooks_delete)) }
            },
            dismissButton = {
                TextButton(onClick = { showDelete = false }) {
                    Text(stringResource(Res.string.mod_bots_cancel))
                }
            },
        )
    }
}

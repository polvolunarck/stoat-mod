package chat.stoat.mod

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.material3.Switch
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
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import chat.stoat.api.StoatAPI
import chat.stoat.api.routes.bots.OwnedBot
import chat.stoat.api.routes.bots.cancelBotDiscover
import chat.stoat.api.routes.bots.createBot
import chat.stoat.api.routes.bots.fetchBotDiscoverStatus
import chat.stoat.api.routes.bots.requestBotDiscover
import chat.stoat.api.routes.bots.deleteBot
import chat.stoat.api.routes.bots.editBot
import chat.stoat.api.routes.bots.fetchOwnedBots
import chat.stoat.api.routes.bots.inviteBotToServer
import chat.stoat.composables.generic.UserAvatar
import chat.stoat.composables.mfa.MfaPromptSheet
import chat.stoat.composables.mfa.rememberMfaPrompt
import chat.stoat.core.designsystem.components.ListHeader
import chat.stoat.core.designsystem.icons.StoatIcons
import chat.stoat.core.designsystem.icons.painter
import chat.stoat.core.model.schemas.User
import chat.stoat.navigation.Navigator
import chat.stoat.platform.InviteLinks
import chat.stoat.platform.plainTextClipEntry
import chat.stoat.shared.resources.Res
import chat.stoat.shared.resources.back
import chat.stoat.shared.resources.mod_bots
import chat.stoat.shared.resources.mod_bots_cancel
import chat.stoat.shared.resources.mod_bots_change_username
import chat.stoat.shared.resources.mod_bots_confirm
import chat.stoat.shared.resources.mod_bots_copied
import chat.stoat.shared.resources.mod_bots_copy_id
import chat.stoat.shared.resources.mod_bots_copy_invite_url
import chat.stoat.shared.resources.mod_bots_copy_token
import chat.stoat.shared.resources.mod_bots_create
import chat.stoat.shared.resources.mod_bots_create_action
import chat.stoat.shared.resources.mod_bots_create_description
import chat.stoat.shared.resources.mod_bots_delete
import chat.stoat.shared.resources.mod_bots_delete_confirm
import chat.stoat.shared.resources.mod_bots_discover
import chat.stoat.shared.resources.mod_bots_discover_cancel
import chat.stoat.shared.resources.mod_bots_discover_request
import chat.stoat.shared.resources.mod_bots_discover_status
import chat.stoat.shared.resources.mod_bots_description
import chat.stoat.shared.resources.mod_bots_docs
import chat.stoat.shared.resources.mod_bots_docs_description
import chat.stoat.shared.resources.mod_bots_empty
import chat.stoat.shared.resources.mod_bots_hide_token
import chat.stoat.shared.resources.mod_bots_invite
import chat.stoat.shared.resources.mod_bots_invite_choose_server
import chat.stoat.shared.resources.mod_bots_invited
import chat.stoat.shared.resources.mod_bots_load_failed
import chat.stoat.shared.resources.mod_bots_name
import chat.stoat.shared.resources.mod_bots_public
import chat.stoat.shared.resources.mod_bots_reset_token
import chat.stoat.shared.resources.mod_bots_reset_token_confirm
import chat.stoat.shared.resources.mod_bots_reset_token_description
import chat.stoat.shared.resources.mod_bots_save
import chat.stoat.shared.resources.mod_bots_saved
import chat.stoat.shared.resources.mod_bots_show_token
import chat.stoat.shared.resources.mod_bots_token_warning
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject

/**
 * Karma: aba de Bots igual à do Stoat web — listar, criar, público,
 * convidar pra servidor, token (só sob ação explícita), redefinir
 * token, trocar username e excluir (com ticket MFA, como no web).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BotsScreen(navigator: Navigator) {
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboard.current
    val openLink = koinInject<InviteLinks>().rememberOpener()
    val mfaPrompt = rememberMfaPrompt()

    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var bots by remember { mutableStateOf<List<OwnedBot>>(emptyList()) }
    var users by remember { mutableStateOf<Map<String, User>>(emptyMap()) }
    var selectedId by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }

    var showCreate by remember { mutableStateOf(false) }
    var showRename by remember { mutableStateOf(false) }
    var showReset by remember { mutableStateOf(false) }
    var showDelete by remember { mutableStateOf(false) }
    var showInvite by remember { mutableStateOf(false) }
    var tokenVisible by remember { mutableStateOf(false) }
    var discoverStatus by remember { mutableStateOf<String?>(null) }
    var input by remember { mutableStateOf("") }

    val copiedText = stringResource(Res.string.mod_bots_copied)
    val savedText = stringResource(Res.string.mod_bots_saved)
    val invitedText = stringResource(Res.string.mod_bots_invited)
    val loadFailedText = stringResource(Res.string.mod_bots_load_failed)

    fun reload() {
        scope.launch {
            loading = true
            try {
                val res = fetchOwnedBots()
                bots = res.bots
                users = res.users.associateBy { it.id ?: "" }
                error = null
            } catch (e: Exception) {
                error = loadFailedText
            } finally {
                loading = false
            }
        }
    }

    LaunchedEffect(Unit) { reload() }

    LaunchedEffect(selectedId) {
        discoverStatus = null
        val id = selectedId ?: return@LaunchedEffect
        discoverStatus = try {
            fetchBotDiscoverStatus(id)?.status ?: "none"
        } catch (e: Exception) {
            null
        }
    }

    val selected = bots.firstOrNull { it.id == selectedId }
    val selectedUser = selected?.let { users[it.id] }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        selectedUser?.let { it.displayName ?: it.username }
                            ?: stringResource(Res.string.mod_bots)
                    )
                },
                navigationIcon = {
                    IconButton(onClick = {
                        if (selected != null) {
                            selectedId = null
                            tokenVisible = false
                        } else {
                            navigator.popBackStack()
                        }
                    }) {
                        Icon(
                            painter = StoatIcons.Back.painter(),
                            contentDescription = stringResource(Res.string.back),
                        )
                    }
                },
            )
        },
    ) { pv ->
        Column(
            Modifier
                .padding(pv)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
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
                    ListHeader { Text(stringResource(Res.string.mod_bots_description)) }
                    ListItem(
                        headlineContent = { Text(stringResource(Res.string.mod_bots_create)) },
                        supportingContent = {
                            Text(stringResource(Res.string.mod_bots_create_description))
                        },
                        leadingContent = {
                            Icon(StoatIcons.Bot.painter(), contentDescription = null)
                        },
                        modifier = Modifier.clickable { input = ""; showCreate = true },
                    )
                    ListItem(
                        headlineContent = { Text(stringResource(Res.string.mod_bots_docs)) },
                        supportingContent = {
                            Text(stringResource(Res.string.mod_bots_docs_description))
                        },
                        modifier = Modifier.clickable {
                            openLink("https://developers.stoat.chat")
                        },
                    )
                    Spacer(Modifier.height(8.dp))
                    if (bots.isEmpty()) {
                        Text(
                            stringResource(Res.string.mod_bots_empty),
                            modifier = Modifier.padding(16.dp),
                        )
                    }
                    bots.forEach { bot ->
                        val user = users[bot.id]
                        ListItem(
                            headlineContent = {
                                Text(user?.displayName ?: user?.username ?: bot.id)
                            },
                            supportingContent = { Text("@${user?.username ?: bot.id}") },
                            leadingContent = {
                                UserAvatar(
                                    username = user?.username ?: bot.id,
                                    userId = bot.id,
                                    avatar = user?.avatar,
                                    size = 40.dp,
                                )
                            },
                            modifier = Modifier.clickable {
                                selectedId = bot.id
                                tokenVisible = false
                                message = null
                            },
                        )
                    }
                }
                else -> {
                    val bot = selected
                    Row(
                        Modifier.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        UserAvatar(
                            username = selectedUser?.username ?: bot.id,
                            userId = bot.id,
                            avatar = selectedUser?.avatar,
                            size = 56.dp,
                        )
                        Column(Modifier.padding(start = 12.dp)) {
                            Text(
                                selectedUser?.displayName
                                    ?: selectedUser?.username ?: bot.id,
                                style = MaterialTheme.typography.titleLarge,
                            )
                            Text("@${selectedUser?.username ?: bot.id}")
                        }
                    }
                    ListItem(
                        headlineContent = { Text(stringResource(Res.string.mod_bots_public)) },
                        trailingContent = {
                            Switch(
                                checked = bot.public,
                                onCheckedChange = { value ->
                                    scope.launch {
                                        try {
                                            val updated = editBot(bot.id, public = value)
                                            bots = bots.map {
                                                if (it.id == bot.id) updated else it
                                            }
                                            message = savedText
                                        } catch (e: Exception) {
                                            message = e.message
                                        }
                                    }
                                },
                            )
                        },
                    )
                    ModAvatarPickerRow { avatarId ->
                        scope.launch {
                            runCatching { chat.stoat.api.routes.bots.editBotAvatar(bot.id, avatarId) }
                                .onSuccess { message = savedText }
                                .onFailure { message = it.message }
                        }
                    }
                    ListItem(
                        headlineContent = {
                            Text(stringResource(Res.string.mod_bots_change_username))
                        },
                        modifier = Modifier.clickable {
                            input = selectedUser?.username ?: ""
                            showRename = true
                        },
                    )
                    ListItem(
                        headlineContent = {
                            Text(stringResource(Res.string.mod_bots_invite))
                        },
                        modifier = Modifier.clickable { showInvite = true },
                    )
                    ListItem(
                        headlineContent = {
                            Text(stringResource(Res.string.mod_bots_copy_invite_url))
                        },
                        modifier = Modifier.clickable {
                            scope.launch {
                                clipboard.setClipEntry(
                                    plainTextClipEntry(
                                        "Bot invite",
                                        "https://stoat.chat/bot/${bot.id}",
                                    )
                                )
                                message = copiedText
                            }
                        },
                    )
                    ListItem(
                        headlineContent = { Text(stringResource(Res.string.mod_bots_copy_id)) },
                        modifier = Modifier.clickable {
                            scope.launch {
                                clipboard.setClipEntry(
                                    plainTextClipEntry("Bot ID", bot.id)
                                )
                                message = copiedText
                            }
                        },
                    )
                    // Token: só aparece/copia sob ação explícita.
                    ListItem(
                        headlineContent = {
                            Text(
                                stringResource(
                                    if (tokenVisible) Res.string.mod_bots_hide_token
                                    else Res.string.mod_bots_show_token
                                )
                            )
                        },
                        supportingContent = {
                            Text(stringResource(Res.string.mod_bots_token_warning))
                        },
                        modifier = Modifier.clickable { tokenVisible = !tokenVisible },
                    )
                    val botToken = bot.token
                    if (tokenVisible && botToken != null) {
                        Text(
                            botToken,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                        ListItem(
                            headlineContent = {
                                Text(stringResource(Res.string.mod_bots_copy_token))
                            },
                            modifier = Modifier.clickable {
                                scope.launch {
                                    clipboard.setClipEntry(
                                        plainTextClipEntry("Bot token", botToken)
                                    )
                                    message = copiedText
                                }
                            },
                        )
                    }
                    ListItem(
                        headlineContent = {
                            Text(stringResource(Res.string.mod_bots_reset_token))
                        },
                        supportingContent = {
                            Text(stringResource(Res.string.mod_bots_reset_token_description))
                        },
                        modifier = Modifier.clickable { showReset = true },
                    )
                    ListHeader { Text(stringResource(Res.string.mod_bots_discover)) }
                    if (discoverStatus != null && discoverStatus != "none") {
                        Text(
                            stringResource(
                                Res.string.mod_bots_discover_status,
                                discoverStatus!!,
                            ),
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                    }
                    ListItem(
                        headlineContent = {
                            Text(
                                stringResource(
                                    if (discoverStatus == "none" || discoverStatus == null) {
                                        Res.string.mod_bots_discover_request
                                    } else {
                                        Res.string.mod_bots_discover_cancel
                                    }
                                )
                            )
                        },
                        modifier = Modifier.clickable {
                            scope.launch {
                                try {
                                    if (discoverStatus == "none" || discoverStatus == null) {
                                        requestBotDiscover(bot.id)
                                    } else {
                                        cancelBotDiscover(bot.id)
                                    }
                                    discoverStatus =
                                        fetchBotDiscoverStatus(bot.id)?.status ?: "none"
                                    message = savedText
                                } catch (e: Exception) {
                                    message = e.message
                                }
                            }
                        },
                    )
                    ListItem(
                        headlineContent = {
                            Text(
                                stringResource(Res.string.mod_bots_delete),
                                color = MaterialTheme.colorScheme.error,
                            )
                        },
                        modifier = Modifier.clickable { showDelete = true },
                    )
                }
            }
        }
    }

    MfaPromptSheet(mfaPrompt)

    if (showCreate) {
        AlertDialog(
            onDismissRequest = { showCreate = false },
            title = { Text(stringResource(Res.string.mod_bots_create)) },
            text = {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    label = { Text(stringResource(Res.string.mod_bots_name)) },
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
                                val (bot, user) = createBot(input.trim())
                                bots = bots + bot
                                users = users + (bot.id to user)
                                selectedId = bot.id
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
            title = { Text(stringResource(Res.string.mod_bots_change_username)) },
            text = {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    label = { Text(stringResource(Res.string.mod_bots_name)) },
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
                                editBot(selected.id, name = input.trim())
                                message = savedText
                                reload()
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

    if (showReset && selected != null) {
        AlertDialog(
            onDismissRequest = { showReset = false },
            title = { Text(stringResource(Res.string.mod_bots_reset_token)) },
            text = { Text(stringResource(Res.string.mod_bots_reset_token_confirm)) },
            confirmButton = {
                TextButton(onClick = {
                    showReset = false
                    scope.launch {
                        try {
                            val updated = editBot(selected.id, resetToken = true)
                            bots = bots.map { if (it.id == selected.id) updated else it }
                            tokenVisible = false
                            message = savedText
                        } catch (e: Exception) {
                            message = e.message
                        }
                    }
                }) { Text(stringResource(Res.string.mod_bots_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { showReset = false }) {
                    Text(stringResource(Res.string.mod_bots_cancel))
                }
            },
        )
    }

    if (showDelete && selected != null) {
        AlertDialog(
            onDismissRequest = { showDelete = false },
            title = { Text(stringResource(Res.string.mod_bots_delete)) },
            text = { Text(stringResource(Res.string.mod_bots_delete_confirm)) },
            confirmButton = {
                TextButton(onClick = {
                    showDelete = false
                    scope.launch {
                        try {
                            val ticket = mfaPrompt.request() ?: return@launch
                            deleteBot(selected.id, ticket.token)
                            bots = bots.filter { it.id != selected.id }
                            selectedId = null
                            message = savedText
                        } catch (e: Exception) {
                            message = e.message
                        }
                    }
                }) { Text(stringResource(Res.string.mod_bots_delete)) }
            },
            dismissButton = {
                TextButton(onClick = { showDelete = false }) {
                    Text(stringResource(Res.string.mod_bots_cancel))
                }
            },
        )
    }

    if (showInvite && selected != null) {
        val servers = StoatAPI.serverCache.values
            .sortedBy { it.name?.lowercase() ?: "" }
        AlertDialog(
            onDismissRequest = { showInvite = false },
            title = { Text(stringResource(Res.string.mod_bots_invite_choose_server)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    servers.forEach { server ->
                        ListItem(
                            headlineContent = { Text(server.name ?: server.id ?: "") },
                            modifier = Modifier.clickable {
                                showInvite = false
                                scope.launch {
                                    try {
                                        inviteBotToServer(selected.id, server.id ?: "")
                                        message = invitedText
                                    } catch (e: Exception) {
                                        message = e.message
                                    }
                                }
                            },
                        )
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { showInvite = false }) {
                    Text(stringResource(Res.string.mod_bots_cancel))
                }
            },
        )
    }
}

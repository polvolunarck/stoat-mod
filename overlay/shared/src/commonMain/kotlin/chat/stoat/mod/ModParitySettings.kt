package chat.stoat.mod

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import chat.stoat.core.designsystem.components.ListHeader
import chat.stoat.core.designsystem.icons.StoatIcons
import chat.stoat.core.designsystem.icons.painter
import chat.stoat.navigation.Navigator
import chat.stoat.shared.resources.Res
import chat.stoat.shared.resources.back
import chat.stoat.shared.resources.mod_accent_color
import chat.stoat.shared.resources.mod_add_account
import chat.stoat.shared.resources.mod_switch_account
import chat.stoat.shared.resources.mod_auto_gain
import chat.stoat.shared.resources.mod_contrast
import chat.stoat.shared.resources.mod_change_avatar
import chat.stoat.shared.resources.mod_clear_reactions
import chat.stoat.shared.resources.mod_copy_file_link
import chat.stoat.shared.resources.mod_compact_mode
import chat.stoat.shared.resources.mod_compact_mode_description
import chat.stoat.shared.resources.mod_create_invite
import chat.stoat.shared.resources.mod_copy_channel_link
import chat.stoat.shared.resources.mod_delete_channel
import chat.stoat.shared.resources.mod_leave_group
import chat.stoat.shared.resources.mod_notifications_level
import chat.stoat.shared.resources.mod_mention_user
import chat.stoat.shared.resources.mod_send_dm
import chat.stoat.shared.resources.mod_copy_id
import chat.stoat.shared.resources.mod_copy_id_description
import chat.stoat.shared.resources.mod_date_format
import chat.stoat.shared.resources.mod_feedback
import chat.stoat.shared.resources.mod_donate
import chat.stoat.shared.resources.mod_echo_cancellation
import chat.stoat.shared.resources.mod_guidelines
import chat.stoat.shared.resources.mod_privacy
import chat.stoat.shared.resources.mod_source_code
import chat.stoat.shared.resources.mod_terms
import chat.stoat.shared.resources.mod_gif_tap_to_play
import chat.stoat.shared.resources.mod_gif_tap_to_play_description
import chat.stoat.shared.resources.mod_group_spacing
import chat.stoat.shared.resources.mod_members
import chat.stoat.shared.resources.mod_camera_external
import chat.stoat.shared.resources.mod_camera_back
import chat.stoat.shared.resources.mod_camera_front
import chat.stoat.shared.resources.mod_mic_usb
import chat.stoat.shared.resources.mod_mic_bluetooth
import chat.stoat.shared.resources.mod_mic_wired
import chat.stoat.shared.resources.mod_mic_builtin
import chat.stoat.shared.resources.mod_device_default
import chat.stoat.shared.resources.mod_camera
import chat.stoat.shared.resources.mod_microphone
import chat.stoat.shared.resources.mod_message_size
import chat.stoat.shared.resources.mod_noise_suppression
import chat.stoat.shared.resources.mod_quick_switch
import chat.stoat.shared.resources.mod_search_all
import chat.stoat.shared.resources.mod_push_to_talk
import chat.stoat.shared.resources.mod_rename_session
import chat.stoat.shared.resources.mod_session_name
import chat.stoat.shared.resources.mod_push_to_talk_description
import chat.stoat.shared.resources.mod_screen_share_quality
import chat.stoat.shared.resources.mod_server_discover
import chat.stoat.shared.resources.mod_slowmode
import chat.stoat.shared.resources.mod_slowmode_off
import chat.stoat.shared.resources.mod_show_unread_conversations
import chat.stoat.shared.resources.mod_show_unread_conversations_description
import chat.stoat.shared.resources.mod_sound_deafen
import chat.stoat.shared.resources.mod_sound_join_leave
import chat.stoat.shared.resources.mod_sound_message
import chat.stoat.shared.resources.mod_sound_mute
import chat.stoat.shared.resources.mod_sound_stream
import chat.stoat.shared.resources.mod_sounds
import chat.stoat.shared.resources.mod_time_format
import chat.stoat.shared.resources.mod_voice_processing
import chat.stoat.shared.resources.mod_voice_settings
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

@Composable
fun ModToggle(
    title: StringResource,
    description: StringResource?,
    checked: Boolean,
    key: String,
) {
    ListItem(
        trailingContent = { Switch(checked = checked, onCheckedChange = null) },
        modifier = Modifier.clickable { Mod.setPref(key, !checked) },
    ) {
        Column {
            Text(stringResource(title))
            if (description != null) {
                Text(
                    stringResource(description),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
fun ModSliderRow(
    title: StringResource,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    key: String,
    label: String,
) {
    ListItem {
        Column {
            Text("${stringResource(title)}: $label")
            Slider(
                value = value,
                onValueChange = { Mod.setPref(key, it) },
                valueRange = range,
            )
        }
    }
}

@Composable
fun ModChoiceRow(title: StringResource, current: String, options: List<String>, key: String) {
    ListItem(
        modifier = Modifier.clickable {
            val next = options[(options.indexOf(current) + 1).mod(options.size)]
            Mod.setPref(key, next)
        },
    ) {
        Column {
            Text(stringResource(title))
            Text(
                current,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Seção de paridade web inserida na tela de Aparência. */
@Composable
fun ModAppearanceParitySection() {
    ModToggle(Res.string.mod_compact_mode, Res.string.mod_compact_mode_description, Mod.compactMode, "compactMode")
    ModSliderRow(
        Res.string.mod_message_size, Mod.messageFontScale, 0.8f..1.4f, "messageFontScale",
        "${(Mod.messageFontScale * 100).toInt()}%",
    )
    ModSliderRow(
        Res.string.mod_group_spacing, Mod.groupSpacingDp, 0f..24f, "groupSpacingDp",
        "${Mod.groupSpacingDp.toInt()}dp",
    )
    ModToggle(
        Res.string.mod_show_unread_conversations,
        Res.string.mod_show_unread_conversations_description,
        Mod.showUnreadConversations, "showUnreadConversations",
    )
    ModToggle(Res.string.mod_copy_id, Res.string.mod_copy_id_description, Mod.copyIdInMenus, "copyIdInMenus")
    ModToggle(Res.string.mod_gif_tap_to_play, Res.string.mod_gif_tap_to_play_description, Mod.gifTapToPlay, "gifTapToPlay")
    ModChoiceRow(
        Res.string.mod_date_format, Mod.dateFormat,
        listOf("dd/MM/yyyy", "MM/dd/yyyy", "yyyy-MM-dd"), "dateFormat",
    )
    ModChoiceRow(
        Res.string.mod_accent_color, Mod.accentColor,
        listOf("default", "purple", "blue", "green", "orange", "pink", "red"), "accentColor",
    )
    ModChoiceRow(
        Res.string.mod_contrast, Mod.contrast,
        listOf("normal", "more", "high"), "contrast",
    )
    ListItem(
        modifier = Modifier.clickable { Mod.setPref("timeFormat24h", !Mod.timeFormat24h) },
    ) {
        Column {
            Text(stringResource(Res.string.mod_time_format))
            Text(
                if (Mod.timeFormat24h) "24h" else "12h",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
fun ModSoundsSection() {
    ListHeader { Text(stringResource(Res.string.mod_sounds)) }
    ModToggle(Res.string.mod_sound_message, null, Mod.soundMessage, "soundMessage")
    ModToggle(Res.string.mod_sound_mute, null, Mod.soundMute, "soundMute")
    ModToggle(Res.string.mod_sound_deafen, null, Mod.soundDeafen, "soundDeafen")
    ModToggle(Res.string.mod_sound_join_leave, null, Mod.soundJoinLeave, "soundJoinLeave")
    ModToggle(Res.string.mod_sound_stream, null, Mod.soundStream, "soundStream")
}

/** Tela Voz e Vídeo (paridade web): processamento, PTT, qualidade, sons. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModVoiceSettingsScreen(navigator: Navigator) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(Res.string.mod_voice_settings)) },
                navigationIcon = {
                    IconButton(onClick = { navigator.popBackStack() }) {
                        Icon(StoatIcons.Back.painter(), contentDescription = stringResource(Res.string.back))
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()),
        ) {
            ListHeader { Text(stringResource(Res.string.mod_voice_processing)) }
            ModToggle(Res.string.mod_noise_suppression, null, Mod.noiseSuppression, "noiseSuppression")
            ModToggle(Res.string.mod_echo_cancellation, null, Mod.echoCancellation, "echoCancellation")
            ModToggle(Res.string.mod_auto_gain, null, Mod.autoGain, "autoGain")
            ModToggle(Res.string.mod_push_to_talk, Res.string.mod_push_to_talk_description, Mod.pushToTalk, "pushToTalk")
            ModChoiceRow(
                Res.string.mod_screen_share_quality, Mod.screenShareQuality,
                listOf("480p", "720p", "1080p"), "screenShareQuality",
            )
            // Karma (paridade web): microfone/câmera guardados. Tocar
            // alterna entre padrão do sistema e os aparelhos que o
            // Android enxerga (lista vem da ponte do AppMod).
            ModDeviceChoiceRow(
                title = Res.string.mod_microphone,
                devices = Mod.micDevices(),
                currentKey = Mod.micDeviceKey,
                label = { key -> modMicLabel(key) },
                onSelect = { key ->
                    Mod.setPref("micDeviceKey", key)
                    Mod.onMicDeviceSelected?.invoke(key)
                },
            )
            ModDeviceChoiceRow(
                title = Res.string.mod_camera,
                devices = Mod.cameraDevices(),
                currentKey = Mod.cameraDeviceKey,
                label = { key -> modCameraLabel(key) },
                onSelect = { key ->
                    Mod.setPref("cameraDeviceKey", key)
                    Mod.onCameraDeviceSelected?.invoke(key)
                },
            )
            ModSoundsSection()
        }
    }
}

/** Links do rodapé de Configurações do web: feedback, fonte, termos... */
@Composable
fun ModSettingsLinks(open: (String) -> Unit) {
    val links = listOf(
        Res.string.mod_feedback to "https://stt.gg/Testers",
        Res.string.mod_source_code to "https://github.com/stoatchat",
        Res.string.mod_donate to "https://ko-fi.com/stoat",
        Res.string.mod_terms to "https://stoat.chat/terms",
        Res.string.mod_privacy to "https://stoat.chat/privacy",
        Res.string.mod_guidelines to "https://stoat.chat/guidelines",
    )
    links.forEach { (title, url) ->
        ListItem(modifier = Modifier.clickable { open(url) }) {
            Text(stringResource(title))
        }
    }
}

/** Slowmode do canal (paridade web): ciclos de duração ao tocar. */
@Composable
fun ModSlowmodeRow(channelId: String) {
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var current by androidx.compose.runtime.remember(channelId) {
        androidx.compose.runtime.mutableStateOf(
            chat.stoat.api.StoatAPI.channelCache[channelId]?.slowmode ?: 0L
        )
    }
    val options = listOf(0L, 5L, 10L, 30L, 60L, 300L, 900L, 3600L)
    ListItem(
        modifier = Modifier.clickable {
            val next = options[(options.indexOf(current) + 1).mod(options.size)]
            current = next
            scope.launch {
                runCatching {
                    chat.stoat.api.routes.channel.patchChannel(channelId, slowmode = next)
                }
            }
        },
    ) {
        Column {
            Text(stringResource(Res.string.mod_slowmode))
            Text(
                if (current == 0L) stringResource(Res.string.mod_slowmode_off) else "${current}s",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Discover do servidor (paridade web): status, pedir, cancelar. */
@Composable
fun ModServerDiscoverSection(serverId: String) {
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var status by androidx.compose.runtime.remember(serverId) {
        androidx.compose.runtime.mutableStateOf<String?>(null)
    }
    androidx.compose.runtime.LaunchedEffect(serverId) {
        status = runCatching {
            chat.stoat.api.routes.bots.fetchServerDiscoverStatus(serverId)?.status
        }.getOrNull()
    }
    ListHeader { Text(stringResource(Res.string.mod_server_discover)) }
    ListItem(
        modifier = Modifier.clickable {
            scope.launch {
                runCatching {
                    if (status == null) {
                        chat.stoat.api.routes.bots.requestServerDiscover(serverId)
                        status = "Pending"
                    } else {
                        chat.stoat.api.routes.bots.cancelServerDiscover(serverId)
                        status = null
                    }
                }
            }
        },
    ) {
        Text(status ?: stringResource(Res.string.mod_server_discover))
    }
}

/** Painel de membros do servidor (paridade web). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModMembersScreen(navigator: Navigator, serverId: String) {
    var names by androidx.compose.runtime.remember {
        androidx.compose.runtime.mutableStateOf<List<String>>(emptyList())
    }
    androidx.compose.runtime.LaunchedEffect(serverId) {
        names = runCatching {
            val res = chat.stoat.api.routes.server.fetchMembers(serverId, includeOffline = true)
            val users = res.users.associateBy { it.id }
            res.members.map { member ->
                member.nickname
                    ?: users[member.id?.user]?.let { it.displayName ?: it.username }
                    ?: member.id?.user ?: "?"
            }.sorted()
        }.getOrDefault(emptyList())
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(Res.string.mod_members)) },
                navigationIcon = {
                    IconButton(onClick = { navigator.popBackStack() }) {
                        Icon(StoatIcons.Back.painter(), contentDescription = stringResource(Res.string.back))
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())) {
            names.forEach { name -> ListItem { Text(name) } }
        }
    }
}

/** Renomear sessão (paridade web). */
@Composable
fun ModRenameSessionRow(sessionId: String, currentName: String) {
    var show by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    var name by androidx.compose.runtime.remember(currentName) {
        androidx.compose.runtime.mutableStateOf(currentName)
    }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    ListItem(modifier = Modifier.clickable { show = true }) {
        Text(stringResource(Res.string.mod_rename_session))
    }
    if (show) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { show = false },
            title = { Text(stringResource(Res.string.mod_rename_session)) },
            text = {
                androidx.compose.material3.OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(Res.string.mod_session_name)) },
                )
            },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = {
                    show = false
                    scope.launch {
                        runCatching { chat.stoat.api.routes.bots.renameSession(sessionId, name) }
                    }
                }) { Text("OK") }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { show = false }) {
                    Text(stringResource(Res.string.back))
                }
            },
        )
    }
}

/** Trocar avatar (bot/webhook, paridade web): escolhe, sobe, devolve o id. */
@Composable
fun ModAvatarPickerRow(onUploaded: (String) -> Unit) {
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    ListItem(
        leadingContent = {
            chat.stoat.composables.generic.InlineMediaPicker(
                currentModel = null,
                circular = true,
                canRemove = false,
                onPick = { file ->
                    scope.launch {
                        runCatching {
                            chat.stoat.composables.generic.uploadPickedFile(
                                file, tag = "avatars", fallbackName = "avatar",
                            )
                        }.onSuccess(onUploaded)
                    }
                },
            )
        },
    ) {
        Text(stringResource(Res.string.mod_change_avatar))
    }
}

/** Cartão de conta no topo de Configurações (paridade web). */
@Composable
fun ModAccountCard(onClick: () -> Unit) {
    val self = chat.stoat.api.StoatAPI.selfId?.let { chat.stoat.api.StoatAPI.userCache[it] }
    ListItem(
        leadingContent = {
            chat.stoat.composables.generic.UserAvatar(
                username = self?.username ?: "?",
                userId = self?.id ?: "?",
                avatar = self?.avatar,
                size = 48.dp,
            )
        },
        modifier = Modifier.clickable(onClick = onClick),
    ) {
        Column {
            Text(
                self?.displayName ?: self?.username ?: "?",
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                "@${self?.username ?: "?"}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Multi-conta (paridade web): guardar sessões e trocar sem perder login. */
@Composable
fun ModAccountSwitcher(navigator: Navigator) {
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var accounts by androidx.compose.runtime.remember {
        androidx.compose.runtime.mutableStateOf<List<Triple<String, String, String>>>(emptyList())
    }
    val kv = chat.stoat.api.StoatAPIHost.storage.kvStorage
    suspend fun load(): List<Triple<String, String, String>> =
        kv.get("karmaAccounts")?.lines()?.filter { it.isNotBlank() }?.mapNotNull {
            val parts = it.split("|", limit = 3)
            if (parts.size == 3) Triple(parts[0], parts[1], parts[2]) else null
        } ?: emptyList()
    suspend fun save(list: List<Triple<String, String, String>>) {
        kv.set("karmaAccounts", list.joinToString("\n") { "${it.first}|${it.second}|${it.third}" })
        accounts = list
    }
    suspend fun stashCurrent(list: List<Triple<String, String, String>>): List<Triple<String, String, String>> {
        val token = kv.get("sessionToken") ?: return list
        val id = chat.stoat.api.StoatAPI.selfId ?: return list
        val name = chat.stoat.api.StoatAPI.userCache[id]?.username ?: id
        return list.filter { it.first != id } + Triple(id, name, token)
    }
    androidx.compose.runtime.LaunchedEffect(Unit) { accounts = load() }
    accounts.filter { it.first != chat.stoat.api.StoatAPI.selfId }.forEach { account ->
        ListItem(
            modifier = Modifier.clickable {
                scope.launch {
                    runCatching {
                        save(stashCurrent(load()))
                        kv.set("sessionToken", account.third)
                        kv.set("selfId", account.first)
                        chat.stoat.api.StoatAPI.logout()
                        chat.stoat.api.StoatAPI.loginAs(account.third)
                        navigator.resetTo(chat.stoat.navigation.Route.Chat)
                    }
                }
            },
        ) {
            Text("${stringResource(Res.string.mod_switch_account)}: @${account.second}")
        }
    }
    ListItem(
        modifier = Modifier.clickable {
            navigator.navigate(chat.stoat.navigation.Route.QuickSwitch)
        },
    ) {
        Text(stringResource(Res.string.mod_quick_switch))
    }
    ListItem(
        modifier = Modifier.clickable {
            scope.launch {
                runCatching {
                    save(stashCurrent(load()))
                    kv.remove("sessionToken")
                    kv.remove("selfId")
                    chat.stoat.api.StoatAPI.logout()
                    navigator.resetTo(chat.stoat.navigation.Route.Login.Greeting)
                }
            }
        },
    ) {
        Text(stringResource(Res.string.mod_add_account))
    }
}

/** Copiar ID (paridade web). */
@Composable
fun ModCopyIdRow(id: String) {
    val clipboard = androidx.compose.ui.platform.LocalClipboard.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    if (!Mod.copyIdInMenus) return
    ListItem(
        modifier = Modifier.clickable {
            scope.launch {
                clipboard.setClipEntry(chat.stoat.platform.plainTextClipEntry("ID", id))
            }
        },
    ) {
        Column {
            Text(stringResource(Res.string.mod_copy_id))
            Text(
                id,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Itens do menu do canal iguais aos do web. */
@Composable
fun ModChannelMenuExtras(channelId: String, onHideSheet: suspend () -> Unit) {
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val clipboard = androidx.compose.ui.platform.LocalClipboard.current
    val channel = chat.stoat.api.StoatAPI.channelCache[channelId] ?: return
    @Composable
    fun row(title: org.jetbrains.compose.resources.StringResource, action: suspend () -> Unit) {
        chat.stoat.core.designsystem.components.SheetButton(
            leadingContent = {},
            headlineContent = { Text(stringResource(title)) },
            onClick = { scope.launch { runCatching { action() }; onHideSheet() } },
        )
    }
    if (channel.server != null) {
        row(Res.string.mod_create_invite) {
            val invite = chat.stoat.api.routes.channel.createInvite(channelId)
            clipboard.setClipEntry(
                chat.stoat.platform.plainTextClipEntry("Invite", "https://stt.gg/invite/${invite.id}")
            )
        }
        row(Res.string.mod_copy_channel_link) {
            clipboard.setClipEntry(
                chat.stoat.platform.plainTextClipEntry(
                    "Channel", "https://stoat.chat/server/${channel.server}/channel/$channelId"
                )
            )
        }
    }
    // Nível de notificação do canal: ciclos tudo/menções/nada
    row(Res.string.mod_notifications_level) {
        val current = chat.stoat.api.settings.ModNotificationSettings.channelLevel(channelId)
        val next = when (current) {
            null, "all" -> "mention"
            "mention" -> "none"
            else -> null
        }
        chat.stoat.api.settings.ModNotificationSettings.setChannelLevel(channelId, next)
    }
    // Karma (paridade web): transferir dono do grupo
    ModTransferGroupEntry(channelId, onHideSheet)
    if (channel.channelType == chat.stoat.core.model.schemas.ChannelType.Group) {
        row(Res.string.mod_leave_group) {
            chat.stoat.api.routes.channel.leaveDeleteOrCloseChannel(channelId)
        }
    }
    if (channel.server != null) {
        row(Res.string.mod_delete_channel) {
            chat.stoat.api.routes.channel.leaveDeleteOrCloseChannel(channelId)
        }
    }
}

/** Itens do menu de membro iguais aos do web. */
@Composable
fun ModMemberMenuExtras(userId: String, onHideSheet: suspend () -> Unit) {
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val clipboard = androidx.compose.ui.platform.LocalClipboard.current
    chat.stoat.core.designsystem.components.SheetButton(
        leadingContent = {},
        headlineContent = { Text(stringResource(Res.string.mod_mention_user)) },
        onClick = {
            scope.launch {
                clipboard.setClipEntry(
                    chat.stoat.platform.plainTextClipEntry("Mention", "<@$userId>")
                )
                onHideSheet()
            }
        },
    )
    chat.stoat.core.designsystem.components.SheetButton(
        leadingContent = {},
        headlineContent = { Text(stringResource(Res.string.mod_send_dm)) },
        onClick = {
            scope.launch {
                runCatching { chat.stoat.api.routes.user.openDM(userId) }
                onHideSheet()
            }
        },
    )
}

/** Itens do menu da mensagem iguais aos do web. */
@Composable
fun ModMessageMenuExtras(
    message: chat.stoat.core.model.schemas.Message,
    onHideSheet: suspend () -> Unit,
) {
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val clipboard = androidx.compose.ui.platform.LocalClipboard.current
    if (!message.reactions.isNullOrEmpty()) {
        chat.stoat.core.designsystem.components.SheetButton(
            leadingContent = {},
            headlineContent = { Text(stringResource(Res.string.mod_clear_reactions)) },
            dangerous = true,
            onClick = {
                scope.launch {
                    runCatching {
                        chat.stoat.api.routes.channel.clearReactions(message.channel!!, message.id!!)
                    }
                    onHideSheet()
                }
            },
        )
    }
    message.attachments?.firstOrNull()?.let { attachment ->
        chat.stoat.core.designsystem.components.SheetButton(
            leadingContent = {},
            headlineContent = { Text(stringResource(Res.string.mod_copy_file_link)) },
            onClick = {
                scope.launch {
                    clipboard.setClipEntry(
                        chat.stoat.platform.plainTextClipEntry(
                            "File",
                            "${chat.stoat.core.model.data.STOAT_FILES}/attachments/${attachment.id}/${attachment.filename}",
                        )
                    )
                    onHideSheet()
                }
            },
        )
    }
}

/** Troca rápida global (equivalente móvel do Ctrl+K do web). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModQuickSwitchScreen(navigator: Navigator) {
    var query by androidx.compose.runtime.remember {
        androidx.compose.runtime.mutableStateOf("")
    }
    val channels = chat.stoat.api.StoatAPI.channelCache.values
        .filter { it.name?.contains(query, ignoreCase = true) == true }
        .sortedBy { it.name }
    val servers = chat.stoat.api.StoatAPI.serverCache.values
        .filter { it.name?.contains(query, ignoreCase = true) == true }
        .sortedBy { it.name }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(Res.string.mod_quick_switch)) },
                navigationIcon = {
                    IconButton(onClick = { navigator.popBackStack() }) {
                        Icon(StoatIcons.Back.painter(), contentDescription = stringResource(Res.string.back))
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())) {
            androidx.compose.material3.OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text(stringResource(Res.string.mod_search_all)) },
                modifier = Modifier.padding(16.dp),
                singleLine = true,
            )
            servers.forEach { server ->
                ListItem(
                    modifier = Modifier.clickable {
                        val first = server.channels?.firstOrNull()
                        if (first != null) {
                            chat.stoat.callbacks.ActionChannel.trySend(
                                chat.stoat.callbacks.Action.SwitchChannel(first)
                            )
                            navigator.resetTo(chat.stoat.navigation.Route.Chat)
                        }
                    },
                ) { Text(server.name ?: server.id ?: "?") }
            }
            channels.forEach { channel ->
                ListItem(
                    modifier = Modifier.clickable {
                        channel.id?.let {
                            chat.stoat.callbacks.ActionChannel.trySend(
                                chat.stoat.callbacks.Action.SwitchChannel(it)
                            )
                            navigator.resetTo(chat.stoat.navigation.Route.Chat)
                        }
                    },
                ) { Text("#${channel.name}") }
            }
        }
    }
}

/** Criar convite pelo menu do servidor (paridade web). */
@Composable
fun ModServerMenuExtras(serverId: String, onHideSheet: suspend () -> Unit) {
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val clipboard = androidx.compose.ui.platform.LocalClipboard.current
    chat.stoat.core.designsystem.components.SheetButton(
        leadingContent = {},
        headlineContent = { Text(stringResource(Res.string.mod_create_invite)) },
        onClick = {
            scope.launch {
                runCatching {
                    val channelId = chat.stoat.api.StoatAPI.serverCache[serverId]
                        ?.channels?.firstOrNull() ?: return@launch
                    val invite = chat.stoat.api.routes.channel.createInvite(channelId)
                    clipboard.setClipEntry(
                        chat.stoat.platform.plainTextClipEntry(
                            "Invite", "https://stt.gg/invite/${invite.id}"
                        )
                    )
                }
                onHideSheet()
            }
        },
    )
}

/** Rótulo do microfone guardado ("tipo|nome"), igual ao da chamada. */
@Composable
fun modMicLabel(key: String): String {
    if (key.isEmpty()) return stringResource(Res.string.mod_device_default)
    val name = key.substringAfter('|', "")
    val base = when (key.substringBefore('|')) {
        "builtin" -> stringResource(Res.string.mod_mic_builtin)
        "wired" -> stringResource(Res.string.mod_mic_wired)
        "bluetooth" -> stringResource(Res.string.mod_mic_bluetooth)
        "usb" -> stringResource(Res.string.mod_mic_usb)
        else -> name
    }
    return if (name.isNotBlank() && key.substringBefore('|') != "builtin" && base != name) {
        "$base ($name)"
    } else {
        base
    }
}

/** Rótulo da câmera guardada ("frente|id"). */
@Composable
fun modCameraLabel(key: String): String {
    if (key.isEmpty()) return stringResource(Res.string.mod_device_default)
    return when (key.substringBefore('|')) {
        "front" -> stringResource(Res.string.mod_camera_front)
        "back" -> stringResource(Res.string.mod_camera_back)
        else -> stringResource(Res.string.mod_camera_external)
    }
}

@Composable
fun ModDeviceChoiceRow(
    title: StringResource,
    devices: List<String>,
    currentKey: String,
    label: @Composable (String) -> String,
    onSelect: (String) -> Unit,
) {
    if (devices.isEmpty()) return
    val options = listOf("") + devices
    ListItem(
        modifier = Modifier.clickable {
            val next = options[(options.indexOf(currentKey) + 1).mod(options.size)]
            onSelect(next)
        },
    ) {
        Column {
            Text(stringResource(title))
            Text(
                label(currentKey),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

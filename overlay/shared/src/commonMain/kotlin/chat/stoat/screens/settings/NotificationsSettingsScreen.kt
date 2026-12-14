package chat.stoat.screens.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import chat.stoat.api.StoatAPI
import chat.stoat.api.routes.push.subscribePush
import chat.stoat.api.routes.push.unsubscribePush
import chat.stoat.core.designsystem.components.CenteredListItem
import chat.stoat.core.designsystem.icons.StoatIcons
import chat.stoat.core.designsystem.icons.painter
import chat.stoat.dialogs.NotificationRationaleDialog
import chat.stoat.navigation.Navigator
import chat.stoat.mod.PushRelaySettingsSection
import chat.stoat.persistence.KVStorage
import chat.stoat.platform.PushNotifications
import chat.stoat.platform.rememberNotificationPermissionRequest
import chat.stoat.platform.rememberNotificationSettingsOpener
import chat.stoat.settings.dsl.SettingsPage
import chat.stoat.shared.resources.Res
import chat.stoat.shared.resources.settings_notifications
import chat.stoat.shared.resources.settings_notifications_push
import chat.stoat.shared.resources.settings_notifications_push_description
import chat.stoat.shared.resources.settings_notifications_system
import chat.stoat.shared.resources.settings_notifications_system_description
import chat.stoat.shared.resources.settings_notifications_closed_app
import chat.stoat.shared.resources.settings_notifications_closed_app_description
import chat.stoat.shared.resources.settings_notifications_perf
import chat.stoat.shared.resources.settings_notifications_perf_description
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel

class NotificationsSettingsScreenViewModel(
    private val kvStorage: KVStorage,
    private val pushNotifications: PushNotifications,
) : ViewModel() {
    var showRationale by mutableStateOf(false)
    var isPushEnabled by mutableStateOf(false)
        private set
    var isUpdating by mutableStateOf(false)
        private set

    init {
        viewModelScope.launch {
            isPushEnabled = checkPushEnabled()
        }
    }

    private suspend fun checkPushEnabled(): Boolean {
        val hasPermission = pushNotifications.areNotificationsEnabled()
        if (!hasPermission) return false
        // stoat-mod (relay): o registro do relay não grava fcmToken no
        // KV, então o interruptor aparecia desligado a cada atualização
        // mesmo com o push ativo. Relay confirmado/registrando = ligado.
        val relay = chat.stoat.mod.Mod.relayStatus()
        if (relay == "confirmed" || relay == "registering") return true
        val hasToken = kvStorage.get("fcmToken") != null
        return hasToken
    }

    fun onEnableRequested() {
        showRationale = true
    }

    fun subscribeIfNeeded() {
        if (isUpdating) return
        // stoat-mod (relay): com relay configurado quem inscreve é o
        // Android (endpoint do relay); não sobrescrever com endpoint fcm.
        if (chat.stoat.mod.Mod.relayStatus() != "unconfigured") {
            chat.stoat.mod.Mod.onRegisterForNotifications?.invoke()
            isPushEnabled = true
            return
        }
        isUpdating = true
        viewModelScope.launch {
            val newToken = pushNotifications.fetchToken()
            if (newToken == null) {
                isUpdating = false
                return@launch
            }
            try {
                val existingToken = kvStorage.get("fcmToken")
                if (existingToken != newToken) {
                    subscribePush(auth = newToken)
                    kvStorage.set("fcmToken", newToken)
                }
                kvStorage.remove("pushNotificationsRejected")
                isPushEnabled = checkPushEnabled()
            } catch (e: Exception) {
                // subscribe failed, leave state unchanged
            } finally {
                isUpdating = false
            }
        }
    }

    fun disablePush() {
        if (isUpdating) return
        // stoat-mod (relay): desligar aqui não pode apagar a inscrição
        // do relay no Stoat; quem desliga o relay é a seção do relay.
        if (chat.stoat.mod.Mod.relayStatus() != "unconfigured") {
            isPushEnabled = true
            return
        }
        isUpdating = true
        viewModelScope.launch {
            try {
                val token = kvStorage.get("fcmToken")
                if (token != null) {
                    runCatching { unsubscribePush() }
                    kvStorage.remove("fcmToken")
                }
                kvStorage.set("pushNotificationsRejected", true)
                isPushEnabled = false
            } finally {
                isUpdating = false
            }
        }
    }
}

@Composable
fun NotificationsSettingsScreen(
    navigator: Navigator,
    viewModel: NotificationsSettingsScreenViewModel = koinViewModel()
) {
    val openNotificationSettings = rememberNotificationSettingsOpener()
    val askNotificationsPermission = rememberNotificationPermissionRequest { isGranted ->
        if (isGranted) viewModel.subscribeIfNeeded()
    }

    if (viewModel.showRationale) {
        NotificationRationaleDialog(
            onSelected = { accepted ->
                if (accepted) askNotificationsPermission()
            },
            onDismiss = { viewModel.showRationale = false }
        )
    }

    SettingsPage(
        navigator = navigator,
        title = { Text(stringResource(Res.string.settings_notifications)) }
    ) {
        CenteredListItem(
            headlineContent = { Text(stringResource(Res.string.settings_notifications_push)) },
            supportingContent = { Text(stringResource(Res.string.settings_notifications_push_description)) },
            trailingContent = {
                Switch(
                    checked = viewModel.isPushEnabled,
                    onCheckedChange = null,
                    enabled = !viewModel.isUpdating
                )
            },
            modifier = Modifier
                .semantics { role = Role.Switch }
                .clickable(enabled = !viewModel.isUpdating) {
                    if (viewModel.isPushEnabled) viewModel.disablePush()
                    else viewModel.onEnableRequested()
                }
        )
        // stoat-mod (relay): estado do push relay + voltar ao serviço permanente
        PushRelaySettingsSection()
        // stoat-mod: orientação para notificação com o app fechado
        // (permissão + bateria sem restrição); abre as configurações do sistema.
        CenteredListItem(
            headlineContent = { Text(stringResource(Res.string.settings_notifications_closed_app)) },
            supportingContent = { Text(stringResource(Res.string.settings_notifications_closed_app_description)) },
            trailingContent = {
                Icon(
                    painter = StoatIcons.SystemSettings.painter(),
                    contentDescription = null,
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
            },
            modifier = Modifier.clickable { openNotificationSettings() }
        )
        // stoat-mod: contadores leves do modo econômico (só memória,
        // zeram quando o processo morre) para medir no aparelho.
        CenteredListItem(
            headlineContent = { Text(stringResource(Res.string.settings_notifications_perf)) },
            supportingContent = {
                Text(
                    stringResource(
                        Res.string.settings_notifications_perf_description,
                        StoatAPI.ModPerf.framesDiscarded.toInt(),
                        StoatAPI.ModPerf.pingsSent.toInt(),
                        StoatAPI.ModPerf.reconnects.toInt(),
                        StoatAPI.ModPerf.notificationsPosted.toInt(),
                    )
                )
            },
        )
        CenteredListItem(
            headlineContent = { Text(stringResource(Res.string.settings_notifications_system)) },
            supportingContent = { Text(stringResource(Res.string.settings_notifications_system_description)) },
            trailingContent = {
                Icon(
                    painter = StoatIcons.SystemSettings.painter(),
                    contentDescription = null,
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
            },
            modifier = Modifier.clickable { openNotificationSettings() }
        )
    }
}

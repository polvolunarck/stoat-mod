package chat.stoat.screens.settings

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavController
import chat.stoat.api.routes.push.subscribePush
import chat.stoat.api.routes.push.unsubscribePush
import chat.stoat.core.designsystem.components.CenteredListItem
import chat.stoat.core.designsystem.icons.StoatIcons
import chat.stoat.core.designsystem.icons.painter
import chat.stoat.dialogs.NotificationRationaleDialog
import chat.stoat.persistence.KVStorage
import chat.stoat.settings.dsl.SettingsPage
import chat.stoat.shared.resources.Res
import chat.stoat.shared.resources.settings_notifications
import chat.stoat.shared.resources.settings_notifications_push
import chat.stoat.shared.resources.settings_notifications_push_description
import chat.stoat.shared.resources.settings_notifications_push_unavailable_fcm
import chat.stoat.shared.resources.settings_notifications_push_unavailable_login
import chat.stoat.shared.resources.settings_notifications_system
import chat.stoat.shared.resources.settings_notifications_system_description
import com.google.android.gms.tasks.OnCompleteListener
import com.google.firebase.messaging.FirebaseMessaging
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import org.koin.androidx.compose.koinViewModel

@SuppressLint("StaticFieldLeak")
class NotificationsSettingsScreenViewModel(
    private val kvStorage: KVStorage,
    private val context: Context
) : ViewModel() {
    var showRationale by mutableStateOf(false)
    var isPushEnabled by mutableStateOf(false)
        private set
    var isUpdating by mutableStateOf(false)
        private set
    var isLoggedIn by mutableStateOf(false)
        private set
    var pushUnavailableReason by mutableStateOf<PushUnavailableReason?>(null)
        private set

    init {
        viewModelScope.launch {
            isPushEnabled = checkPushEnabled()
            refreshLoginState()
        }
    }

    private suspend fun checkPushEnabled(): Boolean {
        val hasPermission = NotificationManagerCompat.from(context).areNotificationsEnabled()
        val hasToken = kvStorage.get("fcmToken") != null
        return hasPermission && hasToken
    }

    private suspend fun refreshLoginState() {
        isLoggedIn = kvStorage.get("sessionToken") != null
        if (!isLoggedIn && !isPushEnabled) {
            pushUnavailableReason = PushUnavailableReason.SIGN_IN_REQUIRED
        }
    }

    fun onEnableRequested() {
        if (!isLoggedIn) {
            pushUnavailableReason = PushUnavailableReason.SIGN_IN_REQUIRED
            return
        }
        showRationale = true
    }

    fun subscribeIfNeeded() {
        if (!isLoggedIn) {
            pushUnavailableReason = PushUnavailableReason.SIGN_IN_REQUIRED
            return
        }
        if (isUpdating) return
        isUpdating = true
        pushUnavailableReason = null
        FirebaseMessaging.getInstance().token.addOnCompleteListener(
            OnCompleteListener { task ->
                if (!task.isSuccessful) {
                    pushUnavailableReason = PushUnavailableReason.DEVICE_REGISTRATION_FAILED
                    isUpdating = false
                    return@OnCompleteListener
                }
                val newToken = task.result
                viewModelScope.launch {
                    try {
                        // Always (re)subscribe: the server-side subscription
                        // is idempotent, and this recovers the case where the
                        // token was stored without a subscription.
                        subscribePush(auth = newToken)
                        kvStorage.set("fcmToken", newToken)
                        kvStorage.remove("pushNotificationsRejected")
                        isPushEnabled = checkPushEnabled()
                        pushUnavailableReason = null
                    } catch (e: Exception) {
                        // subscribe failed, leave state unchanged
                        pushUnavailableReason = PushUnavailableReason.DEVICE_REGISTRATION_FAILED
                    } finally {
                        isUpdating = false
                    }
                }
            }
        )
    }

    fun disablePush() {
        if (isUpdating) return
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
                pushUnavailableReason = null
            } finally {
                isUpdating = false
            }
        }
    }
}

enum class PushUnavailableReason { SIGN_IN_REQUIRED, DEVICE_REGISTRATION_FAILED }

@Composable
fun NotificationsSettingsScreen(
    navController: NavController,
    viewModel: NotificationsSettingsScreenViewModel = koinViewModel()
) {
    val context = LocalContext.current

    val askNotificationsPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) viewModel.subscribeIfNeeded()
    }

    if (viewModel.showRationale) {
        NotificationRationaleDialog(
            onSelected = { accepted ->
                if (accepted) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        askNotificationsPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                    } else {
                        viewModel.subscribeIfNeeded()
                    }
                }
            },
            onDismiss = { viewModel.showRationale = false }
        )
    }

    SettingsPage(
        navController = navController,
        title = { Text(stringResource(Res.string.settings_notifications)) }
    ) {
        CenteredListItem(
            headlineContent = { Text(stringResource(Res.string.settings_notifications_push)) },
            supportingContent = {
                // CenteredListItem is a M3 ListItem: supportingContent is a single slot,
                // so both texts must be stacked explicitly or they overlap.
                Column {
                    Text(stringResource(Res.string.settings_notifications_push_description))
                    val reason = viewModel.pushUnavailableReason
                    if (!viewModel.isPushEnabled &&
                        (reason == PushUnavailableReason.SIGN_IN_REQUIRED ||
                            (reason == null && !viewModel.isLoggedIn))
                    ) {
                        Spacer(Modifier.height(4.dp))
                        Text(stringResource(Res.string.settings_notifications_push_unavailable_login))
                    } else if (!viewModel.isPushEnabled &&
                        reason == PushUnavailableReason.DEVICE_REGISTRATION_FAILED
                    ) {
                        Spacer(Modifier.height(4.dp))
                        Text(stringResource(Res.string.settings_notifications_push_unavailable_fcm))
                    }
                }
            },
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
            modifier = Modifier.clickable {
                val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                    putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                }
                context.startActivity(intent)
            }
        )
    }
}

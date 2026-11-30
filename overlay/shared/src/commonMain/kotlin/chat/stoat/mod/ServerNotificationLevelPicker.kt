package chat.stoat.mod

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import chat.stoat.api.settings.ModNotificationSettings
import chat.stoat.api.settings.NotificationLevel
import chat.stoat.core.designsystem.components.SheetButton
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import chat.stoat.shared.resources.Res
import chat.stoat.shared.resources.server_context_sheet_notifications
import chat.stoat.shared.resources.server_context_sheet_notifications_all
import chat.stoat.shared.resources.server_context_sheet_notifications_mention
import chat.stoat.shared.resources.server_context_sheet_notifications_none

@Composable
fun ServerNotificationLevelPicker(serverId: String) {
    val scope = rememberCoroutineScope()
    var current by remember(serverId) { mutableStateOf(ModNotificationSettings.serverLevel(serverId)) }

    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = stringResource(Res.string.server_context_sheet_notifications),
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
        )

        fun select(level: String?) {
            scope.launch {
                ModNotificationSettings.setServerLevel(serverId, level)
                current = ModNotificationSettings.serverLevel(serverId)
            }
        }

        val selAll = current == NotificationLevel.ALL
        val selMention = current == null || current == NotificationLevel.MENTION
        val selNone = current == NotificationLevel.NONE || current == NotificationLevel.MUTED

        SheetButton(
            headlineContent = { Text(stringResource(Res.string.server_context_sheet_notifications_all)) },
            leadingContent = {
                RadioButton(
                    selected = selAll,
                    onClick = { select(NotificationLevel.ALL) }
                )
            },
            onClick = { select(NotificationLevel.ALL) }
        )
        SheetButton(
            headlineContent = { Text(stringResource(Res.string.server_context_sheet_notifications_mention)) },
            leadingContent = {
                RadioButton(
                    selected = selMention,
                    onClick = { select(null) }
                )
            },
            onClick = { select(null) }
        )
        SheetButton(
            headlineContent = { Text(stringResource(Res.string.server_context_sheet_notifications_none)) },
            leadingContent = {
                RadioButton(
                    selected = selNone,
                    onClick = { select(NotificationLevel.NONE) }
                )
            },
            onClick = { select(NotificationLevel.NONE) }
        )
        HorizontalDivider()
    }
}

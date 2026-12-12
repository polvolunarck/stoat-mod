package chat.stoat.mod

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import chat.stoat.core.designsystem.components.CenteredListItem
import chat.stoat.shared.resources.Res
import chat.stoat.shared.resources.mod_relay_description
import chat.stoat.shared.resources.mod_relay_disable
import chat.stoat.shared.resources.mod_relay_prefer_keepalive
import chat.stoat.shared.resources.mod_relay_prefer_keepalive_description
import chat.stoat.shared.resources.mod_relay_save
import chat.stoat.shared.resources.mod_relay_status_active
import chat.stoat.shared.resources.mod_relay_status_no_permission
import chat.stoat.shared.resources.mod_relay_status_pending
import chat.stoat.shared.resources.mod_relay_status_unconfigured
import chat.stoat.shared.resources.mod_relay_title
import chat.stoat.shared.resources.mod_relay_url_label
import org.jetbrains.compose.resources.stringResource

/**
 * stoat-mod (relay): seção na tela de notificações. Estado e ações vêm
 * da ponte [Mod] (implementada no Android); sem implementação, some.
 */
@Composable
fun PushRelaySettingsSection() {
    if (Mod.onRelaySaveUrl == null) return
    var status by remember { mutableStateOf(Mod.relayStatus()) }
    var url by remember { mutableStateOf(Mod.relayUrl().orEmpty()) }
    var preferKeepAlive by remember { mutableStateOf(Mod.relayPreferKeepAlive()) }

    CenteredListItem(
        headlineContent = { Text(stringResource(Res.string.mod_relay_title)) },
        supportingContent = {
            Column {
                Text(stringResource(Res.string.mod_relay_description))
                Text(
                    stringResource(
                        when (status) {
                            "active" -> Res.string.mod_relay_status_active
                            "no_permission" -> Res.string.mod_relay_status_no_permission
                            "pending" -> Res.string.mod_relay_status_pending
                            else -> Res.string.mod_relay_status_unconfigured
                        },
                    ),
                )
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text(stringResource(Res.string.mod_relay_url_label)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                )
                Button(
                    onClick = {
                        Mod.onRelaySaveUrl?.invoke(url.trim().takeIf { it.isNotEmpty() })
                        status = Mod.relayStatus()
                    },
                    modifier = Modifier.padding(top = 8.dp),
                ) {
                    Text(stringResource(Res.string.mod_relay_save))
                }
                if (status != "unconfigured") {
                    TextButton(onClick = {
                        Mod.onRelayDisable?.invoke()
                        // Mantém a URL na tela: salvar reativa o relay.
                        status = "unconfigured"
                    }) {
                        Text(stringResource(Res.string.mod_relay_disable))
                    }
                }
            }
        },
    )
    CenteredListItem(
        headlineContent = { Text(stringResource(Res.string.mod_relay_prefer_keepalive)) },
        supportingContent = {
            Text(stringResource(Res.string.mod_relay_prefer_keepalive_description))
        },
        trailingContent = {
            Switch(checked = preferKeepAlive, onCheckedChange = null)
        },
        modifier = Modifier.clickable {
            preferKeepAlive = !preferKeepAlive
            Mod.onRelaySetPreferKeepAlive?.invoke(preferKeepAlive)
        },
    )
}

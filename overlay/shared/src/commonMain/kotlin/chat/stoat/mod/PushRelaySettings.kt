package chat.stoat.mod

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import chat.stoat.core.designsystem.components.CenteredListItem
import chat.stoat.shared.resources.Res
import chat.stoat.shared.resources.mod_relay_description
import chat.stoat.shared.resources.mod_relay_disable
import chat.stoat.shared.resources.mod_relay_last_packet
import chat.stoat.shared.resources.mod_relay_result_channel_blocked
import chat.stoat.shared.resources.mod_relay_result_decrypt_failed
import chat.stoat.shared.resources.mod_relay_result_duplicate
import chat.stoat.shared.resources.mod_relay_result_failed
import chat.stoat.shared.resources.mod_relay_result_invalid_payload
import chat.stoat.shared.resources.mod_relay_result_level
import chat.stoat.shared.resources.mod_relay_result_muted
import chat.stoat.shared.resources.mod_relay_result_no_permission
import chat.stoat.shared.resources.mod_relay_result_not_message
import chat.stoat.shared.resources.mod_relay_result_posted
import chat.stoat.shared.resources.mod_relay_result_self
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
                // Cartão de estado: verde = ativo, vermelho = desativado/
                // não confirmado, âmbar = registrando/aguardando. O texto
                // continua dizendo o estado (não depende só da cor) e as
                // cores têm variante clara p/ tema escuro.
                val dark = isSystemInDarkTheme()
                val statusColor = when (status) {
                    "active" -> if (dark) Color(0xFF81C784) else Color(0xFF2E7D32)
                    "pending", "no_permission" ->
                        if (dark) Color(0xFFFFCC80) else Color(0xFFEF6C00)
                    else -> if (dark) Color(0xFFEF9A9A) else Color(0xFFC62828)
                }
                Surface(
                    color = statusColor.copy(alpha = if (dark) 0.18f else 0.12f),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    ) {
                        Box(
                            Modifier.size(10.dp)
                                .background(statusColor, CircleShape),
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            stringResource(
                                when (status) {
                                    "active" -> Res.string.mod_relay_status_active
                                    "no_permission" -> Res.string.mod_relay_status_no_permission
                                    "pending" -> Res.string.mod_relay_status_pending
                                    else -> Res.string.mod_relay_status_unconfigured
                                },
                            ),
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.SemiBold,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
                // Diagnóstico discreto: hora + resultado do último
                // pacote (sem conteúdo), para saber se chegou e se
                // notificou — ou o motivo de não ter notificado.
                Mod.relayLastDiagnostic()?.let { (time, code) ->
                    Text(
                        stringResource(
                            Res.string.mod_relay_last_packet,
                            time,
                            stringResource(
                                when (code) {
                                    "posted" -> Res.string.mod_relay_result_posted
                                    "duplicate" -> Res.string.mod_relay_result_duplicate
                                    "self" -> Res.string.mod_relay_result_self
                                    "muted" -> Res.string.mod_relay_result_muted
                                    "level" -> Res.string.mod_relay_result_level
                                    "not_message" -> Res.string.mod_relay_result_not_message
                                    "no_permission" ->
                                        Res.string.mod_relay_result_no_permission
                                    "channel_blocked" ->
                                        Res.string.mod_relay_result_channel_blocked
                                    "decrypt_failed" ->
                                        Res.string.mod_relay_result_decrypt_failed
                                    "invalid_payload" ->
                                        Res.string.mod_relay_result_invalid_payload
                                    else -> Res.string.mod_relay_result_failed
                                },
                            ),
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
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

package chat.stoat.mod

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import chat.stoat.api.StoatAPI
import chat.stoat.api.internals.ViewAsRole
import chat.stoat.core.designsystem.components.SheetButton
import chat.stoat.core.designsystem.icons.StoatIcons
import chat.stoat.core.designsystem.icons.painter
import chat.stoat.shared.resources.Res
import chat.stoat.shared.resources.cancel
import chat.stoat.shared.resources.mod_view_as_role
import chat.stoat.shared.resources.mod_view_as_role_active
import chat.stoat.shared.resources.mod_view_as_role_apply
import chat.stoat.shared.resources.mod_view_as_role_default
import chat.stoat.shared.resources.mod_view_as_role_description
import chat.stoat.shared.resources.mod_view_as_role_exit
import chat.stoat.shared.resources.mod_view_as_role_no_roles
import chat.stoat.shared.resources.unknown
import chat.stoat.ui.colour.BrushCompat
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/**
 * Karma (paridade web): "ver como cargo" no menu do servidor. Abre o
 * seletor de cargos; com a prévia ativa, o mesmo item vira a saída.
 * A simulação em si mora em [ViewAsRole] e vale para a UI inteira
 * (lista de canais, menus, configurações, compositor).
 */
@Composable
fun ModViewAsRoleMenuEntry(serverId: String, onHideSheet: suspend () -> Unit) {
    val scope = rememberCoroutineScope()
    var showPicker by remember { mutableStateOf(false) }
    val active = ViewAsRole.isActiveFor(serverId)

    SheetButton(
        leadingContent = {
            Icon(painter = StoatIcons.Roles.painter(), contentDescription = null)
        },
        headlineContent = {
            Text(
                stringResource(
                    if (active) Res.string.mod_view_as_role_exit
                    else Res.string.mod_view_as_role
                )
            )
        },
        supportingContent = if (active) null else {
            { Text(stringResource(Res.string.mod_view_as_role_description)) }
        },
        onClick = {
            if (active) {
                ViewAsRole.stop()
                scope.launch { onHideSheet() }
            } else {
                showPicker = true
            }
        },
    )

    if (showPicker) {
        ModViewAsRolePicker(
            serverId = serverId,
            onDismiss = { showPicker = false },
            onApply = { roleIds ->
                ViewAsRole.start(serverId, roleIds)
                showPicker = false
                scope.launch { onHideSheet() }
            },
        )
    }
}

@Composable
private fun ModViewAsRolePicker(
    serverId: String,
    onDismiss: () -> Unit,
    onApply: (Set<String>) -> Unit,
) {
    val server = StoatAPI.serverCache[serverId]
    val roles = remember(server) {
        server?.roles.orEmpty().entries
            .sortedBy { it.value.rank ?: Double.MAX_VALUE }
    }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.mod_view_as_role)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    stringResource(Res.string.mod_view_as_role_description),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (roles.isEmpty()) {
                    Text(
                        stringResource(Res.string.mod_view_as_role_no_roles),
                        modifier = Modifier.padding(top = 16.dp),
                    )
                }
                roles.forEach { (roleId, role) ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                selected = if (roleId in selected) {
                                    selected - roleId
                                } else {
                                    selected + roleId
                                }
                            }
                            .padding(vertical = 4.dp),
                    ) {
                        Checkbox(
                            checked = roleId in selected,
                            onCheckedChange = { checked ->
                                selected = if (checked) {
                                    selected + roleId
                                } else {
                                    selected - roleId
                                }
                            },
                        )
                        role.colour?.let { colour ->
                            Box(
                                Modifier
                                    .size(12.dp)
                                    .clip(CircleShape)
                                    .background(BrushCompat.parseColour(colour))
                            )
                        }
                        Text(
                            role.name ?: stringResource(Res.string.unknown),
                            modifier = Modifier.padding(start = 8.dp),
                        )
                    }
                }
                if (selected.isEmpty()) {
                    Text(
                        stringResource(Res.string.mod_view_as_role_default),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onApply(selected) }) {
                Text(stringResource(Res.string.mod_view_as_role_apply))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(Res.string.cancel))
            }
        },
    )
}

/**
 * Faixa fixa no topo da lista de canais enquanto a prévia está ativa,
 * com a saída sempre à mão (como a barra do web).
 */
@Composable
fun ModViewAsRoleBanner(serverId: String?) {
    if (!ViewAsRole.isActiveFor(serverId)) return
    val server = serverId?.let { StoatAPI.serverCache[it] }
    val names = ViewAsRole.roleIds
        .mapNotNull { server?.roles?.get(it)?.name }
        .joinToString(", ")
        .ifEmpty { stringResource(Res.string.mod_view_as_role_default) }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.primaryContainer)
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Icon(
            painter = StoatIcons.Roles.painter(),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onPrimaryContainer,
            modifier = Modifier.size(18.dp),
        )
        Text(
            stringResource(Res.string.mod_view_as_role_active, names),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = { ViewAsRole.stop() }) {
            Text(stringResource(Res.string.mod_view_as_role_exit))
        }
    }
}

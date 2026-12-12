package chat.stoat.mod

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import chat.stoat.core.designsystem.components.CenteredListItem
import chat.stoat.shared.resources.Res
import chat.stoat.shared.resources.mod_profile_section_about
import chat.stoat.shared.resources.mod_profile_section_appearance
import chat.stoat.shared.resources.mod_visual_new
import chat.stoat.shared.resources.mod_visual_new_description
import org.jetbrains.compose.resources.stringResource

/**
 * stoat-mod: interruptor do visual novo (perfil organizado estilo
 * Discord + transmissão com chat estilo Kick). Desligado, volta à
 * forma anterior na hora, sem reinstalar. Fica sempre visível na
 * parte de perfil para poder religar.
 */
@Composable
fun ModVisualToggleSection() {
    if (Mod.onSetVisualNew == null) return
    CenteredListItem(
        headlineContent = { Text(stringResource(Res.string.mod_visual_new)) },
        supportingContent = { Text(stringResource(Res.string.mod_visual_new_description)) },
        trailingContent = {
            Switch(checked = Mod.visualNew, onCheckedChange = null)
        },
        modifier = Modifier.clickable {
            Mod.onSetVisualNew?.invoke(!Mod.visualNew)
        },
    )
}

/** Cabeçalho de seção do perfil organizado; some no visual anterior. */
@Composable
fun ModProfileAppearanceHeader() {
    if (!Mod.visualNew) return
    Text(
        text = stringResource(Res.string.mod_profile_section_appearance),
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 20.dp),
    )
}

@Composable
fun ModProfileAboutHeader() {
    if (!Mod.visualNew) return
    Text(
        text = stringResource(Res.string.mod_profile_section_about),
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 12.dp),
    )
}

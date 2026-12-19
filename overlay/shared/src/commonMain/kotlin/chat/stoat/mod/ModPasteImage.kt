package chat.stoat.mod

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import chat.stoat.core.designsystem.icons.StoatIcons
import chat.stoat.core.designsystem.icons.painter
import chat.stoat.shared.resources.Res
import chat.stoat.shared.resources.mod_paste_image
import io.github.vinceglb.filekit.PlatformFile
import org.jetbrains.compose.resources.stringResource

/**
 * Karma (paridade web): colar imagem da área de transferência no
 * compositor. Quando o clipboard tem imagem, aparece o chip "Colar
 * imagem" acima do campo (o Ctrl+V de teclado físico também cola,
 * tratado no MessageField; imagem vinda do teclado já entra pelo
 * contentReceiver do upstream). Dispensar esconde até o clipboard
 * mudar de novo.
 */
@Composable
fun ModPasteImageChip(onPaste: (PlatformFile) -> Unit) {
    val version = Mod.clipboardImageVersion
    var dismissedVersion by remember { mutableStateOf(-1) }
    if (version == dismissedVersion) return
    val file = remember(version) { Mod.clipboardImageFile() } ?: return

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
    ) {
        AssistChip(
            onClick = {
                dismissedVersion = version
                onPaste(file)
            },
            label = { Text(stringResource(Res.string.mod_paste_image)) },
            leadingIcon = {
                Icon(
                    painter = StoatIcons.AttachFile.painter(),
                    contentDescription = null,
                )
            },
        )
        IconButton(onClick = { dismissedVersion = version }) {
            Icon(
                painter = StoatIcons.CancelEditing.painter(),
                contentDescription = null,
            )
        }
    }
}

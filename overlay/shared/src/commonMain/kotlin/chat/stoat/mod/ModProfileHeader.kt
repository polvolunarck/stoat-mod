package chat.stoat.mod

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import chat.stoat.composables.generic.mediaModelUrl
import chat.stoat.core.designsystem.components.RemoteImage
import chat.stoat.core.designsystem.icons.StoatIcons
import chat.stoat.core.designsystem.icons.painter
import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.dialogs.FileKitType
import io.github.vinceglb.filekit.dialogs.compose.rememberFilePickerLauncher

/**
 * stoat-mod: prévia do perfil estilo Discord — banner e avatar juntos,
 * tocando em cada um para trocar a foto, sem seção separada de fotos.
 */
@Composable
fun ModProfileHeader(
    displayName: String,
    usernameLine: String,
    pfpModel: Any?,
    backgroundModel: Any?,
    onPickPfp: (PlatformFile) -> Unit,
    onRemovePfp: () -> Unit,
    onPickBackground: (PlatformFile) -> Unit,
    onRemoveBackground: () -> Unit,
) {
    val pfpLauncher = rememberFilePickerLauncher(type = FileKitType.Image) { file ->
        if (file != null) onPickPfp(file)
    }
    val backgroundLauncher = rememberFilePickerLauncher(type = FileKitType.Image) { file ->
        if (file != null) onPickBackground(file)
    }

    Column(Modifier.fillMaxWidth()) {
        Box(Modifier.fillMaxWidth()) {
            // Banner: tocar troca a foto de fundo.
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(150.dp)
                    .background(MaterialTheme.colorScheme.surfaceContainer)
                    .clickable { backgroundLauncher.launch() }
            ) {
                mediaModelUrl(backgroundModel)?.let { url ->
                    RemoteImage(
                        url = url,
                        description = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                }
                EditBadge(Modifier.align(Alignment.TopEnd).padding(10.dp))
                if (backgroundModel != null) {
                    IconButton(
                        onClick = onRemoveBackground,
                        modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp)
                    ) {
                        Icon(
                            painter = StoatIcons.Dismiss.painter(),
                            contentDescription = null,
                            tint = Color.White
                        )
                    }
                }
            }

            // Avatar sobreposto: tocar troca a foto de perfil.
            Box(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .offset(x = 16.dp, y = 36.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(96.dp)
                        .clip(CircleShape)
                        .border(4.dp, MaterialTheme.colorScheme.background, CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceContainer)
                        .clickable { pfpLauncher.launch() },
                    contentAlignment = Alignment.Center
                ) {
                    val url = mediaModelUrl(pfpModel)
                    if (url != null) {
                        RemoteImage(
                            url = url,
                            description = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize().clip(CircleShape)
                        )
                    } else {
                        Text(
                            text = displayName.take(1).uppercase(),
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
                EditBadge(Modifier.align(Alignment.BottomEnd))
                if (pfpModel != null) {
                    IconButton(
                        onClick = onRemovePfp,
                        modifier = Modifier.align(Alignment.TopEnd).offset(x = 18.dp, y = (-18).dp)
                    ) {
                        Icon(
                            painter = StoatIcons.Dismiss.painter(),
                            contentDescription = null
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(44.dp))
        Text(
            text = displayName,
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 16.dp)
        )
        Text(
            text = usernameLine,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 16.dp)
        )
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun EditBadge(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(30.dp)
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.65f)),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            painter = StoatIcons.Edit.painter(),
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(16.dp)
        )
    }
}

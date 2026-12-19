package chat.stoat.mod

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

// Karma: sem WebView embutido no desktop; o embed segue como imagem
// clicável, igual ao comportamento atual da plataforma.
@Composable
actual fun ModUrlEmbedPlayer(embed: ModUrlEmbed, modifier: Modifier) {
}

actual fun modUrlEmbedSupported(): Boolean = false

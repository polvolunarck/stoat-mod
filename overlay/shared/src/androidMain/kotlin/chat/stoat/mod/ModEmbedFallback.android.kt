package chat.stoat.mod

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import chat.stoat.composables.chat.specialembeds.EmbeddedIframeWebView
import chat.stoat.composables.chat.specialembeds.EmbeddedWebView
import chat.stoat.composables.chat.specialembeds.SpecialEmbedMaxWidth
import chat.stoat.composables.chat.specialembeds.VideoThumbnailPreview
import chat.stoat.composables.chat.specialembeds.spotifyEmbedUrl
import chat.stoat.composables.chat.specialembeds.youTubeEmbedUrl
import chat.stoat.composables.chat.specialembeds.youTubeFallbackThumbnailUrl
import chat.stoat.core.designsystem.theme.LocalThemeIsDark
import chat.stoat.shared.resources.Res
import chat.stoat.shared.resources.message_embed_special_youtube_switch_alt
import org.jetbrains.compose.resources.stringResource

/**
 * Karma (paridade web): player inline do fallback por URL, reusando o
 * WebView/iframe e as URLs que o upstream já usa nos embeds special.
 * YouTube é tap-to-play (miniatura primeiro), igual ao upstream.
 */
@Composable
actual fun ModUrlEmbedPlayer(embed: ModUrlEmbed, modifier: Modifier) {
    when (embed) {
        is ModUrlEmbed.YouTube -> {
            var playing by remember(embed.videoId) { mutableStateOf(false) }
            Crossfade(
                targetState = playing,
                label = "karma youtube url embed",
                modifier = modifier,
            ) { isPlaying ->
                if (isPlaying) {
                    EmbeddedIframeWebView(
                        iframeUrl = youTubeEmbedUrl(
                            id = embed.videoId,
                            timestamp = embed.startSeconds?.toString(),
                            autoplay = true,
                        ),
                        title = "YouTube video player",
                        modifier = Modifier
                            .fillMaxWidth()
                            .widthIn(max = SpecialEmbedMaxWidth)
                            .aspectRatio(16f / 9f),
                    )
                } else {
                    VideoThumbnailPreview(
                        thumbnailUrl = youTubeFallbackThumbnailUrl(embed.videoId),
                        contentDescription = stringResource(
                            Res.string.message_embed_special_youtube_switch_alt
                        ),
                        onClick = { playing = true },
                    )
                }
            }
        }

        is ModUrlEmbed.Spotify -> {
            val useDarkTheme = LocalThemeIsDark.current
            val url = remember(embed.contentType, embed.id, useDarkTheme) {
                spotifyEmbedUrl(
                    contentType = embed.contentType,
                    id = embed.id,
                    darkTheme = useDarkTheme,
                )
            }
            val height = when (embed.contentType.lowercase()) {
                "track", "episode" -> 152.dp
                else -> 352.dp
            }
            EmbeddedWebView(
                url = url,
                modifier = modifier
                    .fillMaxWidth()
                    .widthIn(max = SpecialEmbedMaxWidth)
                    .height(height),
            )
        }
    }
}

actual fun modUrlEmbedSupported(): Boolean = true

package chat.stoat.mod

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import chat.stoat.api.settings.LoadedSettings

/**
 * Karma (paridade web): embeds iframe tocando no app.
 *
 * O upstream já toca YouTube/Spotify/Soundcloud/Bandcamp/Twitch/
 * Streamable/Apple Music quando o January marca o embed como
 * "special" (com toggles em Configurações → Chat, ligados por
 * padrão). O que faltava: link cuja prévia veio sem o special
 * (mensagem antiga, provedor que o January não etiquetou) caía só
 * na imagem clicável que abre fora. Este fallback reconhece a URL
 * do YouTube/Spotify e toca inline, respeitando os mesmos toggles.
 */
sealed interface ModUrlEmbed {
    data class YouTube(val videoId: String, val startSeconds: Long?) : ModUrlEmbed
    data class Spotify(val contentType: String, val id: String) : ModUrlEmbed
}

private val YouTubeHosts = setOf(
    "youtube.com", "www.youtube.com", "m.youtube.com",
    "music.youtube.com", "youtu.be", "www.youtu.be",
    "youtube-nocookie.com", "www.youtube-nocookie.com",
)

private val SpotifyTypes = setOf(
    "track", "album", "playlist", "artist", "episode", "show",
)

fun modUrlEmbed(url: String?): ModUrlEmbed? {
    if (!modUrlEmbedSupported()) return null
    val raw = url?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val withoutScheme = raw
        .removePrefix("https://")
        .removePrefix("http://")
    val host = withoutScheme.substringBefore('/').substringBefore('?')
        .lowercase()
    val pathAndQuery = withoutScheme.substringAfter('/', "")
    val path = pathAndQuery.substringBefore('?').trim('/')
    val query = pathAndQuery.substringAfter('?', "")
    val segments = path.split('/').filter { it.isNotEmpty() }

    if (host in YouTubeHosts) {
        if (!LoadedSettings.specialEmbedSettings.embedYouTube) return null
        val id = when {
            host.endsWith("youtu.be") -> segments.firstOrNull()
            segments.firstOrNull() in setOf("shorts", "live", "embed", "v") ->
                segments.getOrNull(1)
            else -> query.split('&')
                .firstOrNull { it.startsWith("v=") }
                ?.substringAfter("v=")
        }?.takeIf { it.matches(Regex("[A-Za-z0-9_-]{6,20}")) } ?: return null
        val start = query.split('&')
            .firstOrNull { it.startsWith("t=") || it.startsWith("start=") }
            ?.substringAfter('=')
            ?.removeSuffix("s")
            ?.toLongOrNull()
        return ModUrlEmbed.YouTube(id, start)
    }

    if (host == "open.spotify.com") {
        if (!LoadedSettings.specialEmbedSettings.embedSpotify) return null
        // URLs localizadas vêm como /intl-pt/track/<id>
        val typeIndex = segments.indexOfFirst { it in SpotifyTypes }
        if (typeIndex < 0) return null
        val id = segments.getOrNull(typeIndex + 1)
            ?.takeIf { it.matches(Regex("[A-Za-z0-9]{10,40}")) } ?: return null
        return ModUrlEmbed.Spotify(segments[typeIndex], id)
    }

    return null
}

@Composable
expect fun ModUrlEmbedPlayer(embed: ModUrlEmbed, modifier: Modifier = Modifier)

/** Player inline só onde há WebView embutido (Android). */
expect fun modUrlEmbedSupported(): Boolean

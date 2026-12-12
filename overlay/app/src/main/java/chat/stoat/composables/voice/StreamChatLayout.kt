package chat.stoat.composables.voice

import android.app.Activity
import android.content.res.Configuration
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import chat.stoat.activities.voice.ScreenShareActivity
import chat.stoat.composables.chat.displayNameInChannel
import chat.stoat.core.designsystem.icons.StoatIcons
import chat.stoat.core.designsystem.icons.painter
import chat.stoat.mod.Mod
import chat.stoat.mod.ModVoiceState
import chat.stoat.shared.resources.Res
import chat.stoat.shared.resources.mod_stream_chat
import chat.stoat.shared.resources.mod_stream_live
import org.jetbrains.compose.resources.stringResource
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import chat.stoat.voice.VoiceCallManager
import io.livekit.android.compose.local.RoomLocal
import io.livekit.android.compose.state.rememberTracks
import io.livekit.android.compose.types.TrackReference
import io.livekit.android.compose.ui.ScaleType
import io.livekit.android.compose.ui.VideoTrackView
import io.livekit.android.room.Room
import io.livekit.android.room.track.Track
import kotlinx.coroutines.delay

/**
 * Screen share above the chat (portrait) or beside it (landscape), like Kick/Twitch.
 */
@Composable
fun StreamChatLayout(
    channelId: String,
    modifier: Modifier = Modifier,
    chat: @Composable (Modifier) -> Unit,
) {
    if (!Mod.visualNew) { chat(modifier); return }
    val room = VoiceCallManager.room
    val watchedUserId = ModVoiceState.watchingWithChatUserId
    if (room == null || watchedUserId == null || VoiceCallManager.activeChannelId != channelId) {
        chat(modifier)
        return
    }

    val tracks by rememberTracks(
        sources = listOf(Track.Source.SCREEN_SHARE),
        passedRoom = room
    )
    val stream = tracks.firstOrNull { it.participant.identity?.value == watchedUserId }
    if (stream == null) {
        chat(modifier)
        return
    }

    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    if (landscape) {
        val view = LocalView.current
        DisposableEffect(Unit) {
            val activity = view.context as? Activity
            val window = activity?.window
            val controller = window?.let { WindowCompat.getInsetsController(it, view) }
            controller?.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller?.hide(WindowInsetsCompat.Type.systemBars())
            onDispose {
                controller?.show(WindowInsetsCompat.Type.systemBars())
            }
        }
        Row(modifier) {
            StreamPlayer(
                stream = stream,
                room = room,
                channelId = channelId,
                modifier = Modifier.weight(0.66f).fillMaxHeight()
            )
            StreamChatPane(Modifier.weight(0.34f).fillMaxHeight(), chat)
        }
    } else {
        Column(modifier) {
            StreamPlayer(
                stream = stream,
                room = room,
                channelId = channelId,
                modifier = Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.statusBars)
                    .aspectRatio(16f / 9f)
            )
            StreamChatPane(Modifier.fillMaxWidth().weight(1f), chat)
        }
    }
}

@Composable
private fun StreamPlayer(
    stream: TrackReference,
    room: Room,
    channelId: String,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var showControls by remember { mutableStateOf(true) }

    // stoat-mod: para de decodificar o vídeo quando o app não está visível
    val lifecycleOwner = LocalLifecycleOwner.current
    var isStarted by remember {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START, Lifecycle.Event.ON_RESUME -> isStarted = true
                Lifecycle.Event.ON_STOP -> isStarted = false
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(showControls) {
        if (showControls) {
            delay(3000)
            showControls = false
        }
    }

    Box(
        modifier = modifier
            .background(Color.Black)
            .clickable { showControls = !showControls }
    ) {
        if (isStarted) {
            CompositionLocalProvider(RoomLocal provides room) {
                VideoTrackView(
                    trackReference = stream,
                    room = room,
                    scaleType = ScaleType.FitInside,
                    modifier = Modifier.fillMaxSize()
                )
            }
        }

        Text(
            text = stringResource(Res.string.mod_stream_live),
            color = Color.White,
            fontWeight = FontWeight.Bold,
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(8.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(Color(0xFFE02424))
                .padding(horizontal = 8.dp, vertical = 2.dp)
        )

        AnimatedVisibility(
            visible = showControls,
            modifier = Modifier.align(Alignment.TopEnd),
            enter = fadeIn(),
            exit = fadeOut()
        ) {
            Row {
                IconButton(onClick = {
                    stream.participant.identity?.value?.let { id ->
                        ScreenShareActivity.start(context, id, channelId)
                    }
                }) {
                    Icon(
                        painter = StoatIcons.EnterFullscreen.painter(),
                        contentDescription = null,
                        tint = Color.White
                    )
                }
                IconButton(onClick = { ModVoiceState.watchingWithChatUserId = null }) {
                    Icon(
                        painter = StoatIcons.Dismiss.painter(),
                        contentDescription = null,
                        tint = Color.White
                    )
                }
            }
        }

        AnimatedVisibility(
            visible = showControls,
            modifier = Modifier.align(Alignment.BottomStart),
            enter = fadeIn(),
            exit = fadeOut()
        ) {
            Text(
                text = stream.participant.identity?.value
                    ?.let { displayNameInChannel(it, channelId) }
                    ?: "",
                color = Color.White,
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.padding(8.dp)
            )
        }
    }
}

/** Chat da transmissão com cabeçalho, como na Kick: ler e enviar sem sair. */
@Composable
private fun StreamChatPane(
    modifier: Modifier,
    chat: @Composable (Modifier) -> Unit,
) {
    Column(modifier) {
        Text(
            text = stringResource(Res.string.mod_stream_chat),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
        )
        chat(Modifier.fillMaxWidth().weight(1f))
    }
}

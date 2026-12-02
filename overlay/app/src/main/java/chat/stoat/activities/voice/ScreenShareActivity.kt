package chat.stoat.activities.voice

import android.app.Activity
import android.app.PictureInPictureParams
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.util.Rational
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import chat.stoat.core.designsystem.icons.StoatIcons
import chat.stoat.core.designsystem.icons.painter
import chat.stoat.platform.StoatAppTheme
import chat.stoat.shared.resources.Res
import chat.stoat.shared.resources.voice_action_floating_window
import chat.stoat.shared.resources.voice_action_view_fullscreen
import chat.stoat.shared.resources.voice_quality
import chat.stoat.shared.resources.voice_quality_high
import chat.stoat.shared.resources.voice_quality_low
import chat.stoat.shared.resources.voice_quality_medium
import chat.stoat.shared.resources.voice_screen_share_ended
import chat.stoat.voice.VoiceCallManager
import io.livekit.android.compose.local.RoomLocal
import io.livekit.android.compose.state.rememberTracks
import io.livekit.android.compose.ui.RendererType
import io.livekit.android.compose.ui.ScaleType
import io.livekit.android.compose.ui.VideoTrackView
import io.livekit.android.room.track.RemoteTrackPublication
import io.livekit.android.room.track.Track
import io.livekit.android.room.track.VideoQuality
import org.jetbrains.compose.resources.stringResource

/**
 * Discord-style fullscreen view of somebody else's screen share. The LiveKit
 * [io.livekit.android.room.Room] lives in [VoiceCallManager], so this activity
 * reuses the same call instead of creating a new connection. It can also be
 * minimized into Android's picture-in-picture (floating) window.
 */
class ScreenShareActivity : ComponentActivity() {
    private val isInPictureInPicture = mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val participantId = intent.getStringExtra(EXTRA_PARTICIPANT_ID)
        if (participantId == null) {
            finish()
            return
        }

        WindowCompat.setDecorFitsSystemWindows(window, false)

        setContent {
            StoatAppTheme {
                ScreenShareScreen(
                    participantId = participantId,
                    isInPictureInPicture = isInPictureInPicture,
                    onEnterPictureInPicture = ::enterPictureInPicture,
                    onClose = ::finish,
                )
            }
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        isInPictureInPicture.value = isInPictureInPictureMode
    }

    // stoat-mod: keep-screen-on só enquanto a tela está visível (e não em segundo plano)
    override fun onStart() {
        super.onStart()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    override fun onStop() {
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        super.onStop()
    }

    private fun enterPictureInPicture() {
        runCatching {
            enterPictureInPictureMode(
                PictureInPictureParams.Builder()
                    .setAspectRatio(Rational(16, 9))
                    .build()
            )
        }
    }

    companion object {
        const val EXTRA_PARTICIPANT_ID = "participantId"
        const val EXTRA_CHANNEL_ID = "channelId"

        fun start(context: Context, participantId: String, channelId: String?) {
            context.startActivity(
                Intent(context, ScreenShareActivity::class.java).apply {
                    putExtra(EXTRA_PARTICIPANT_ID, participantId)
                    putExtra(EXTRA_CHANNEL_ID, channelId)
                }
            )
        }
    }
}

private val qualityOptions = listOf(
    Res.string.voice_quality_low to VideoQuality.LOW,
    Res.string.voice_quality_medium to VideoQuality.MEDIUM,
    Res.string.voice_quality_high to VideoQuality.HIGH,
)

@Composable
private fun VideoQuality.label(): String = stringResource(
    when (this) {
        VideoQuality.LOW -> Res.string.voice_quality_low
        VideoQuality.MEDIUM -> Res.string.voice_quality_medium
        VideoQuality.HIGH -> Res.string.voice_quality_high
    }
)

@Composable
private fun ScreenShareScreen(
    participantId: String,
    isInPictureInPicture: MutableState<Boolean>,
    onEnterPictureInPicture: () -> Unit,
    onClose: () -> Unit,
) {
    val view = LocalView.current
    val room = VoiceCallManager.room

    // The call can end while we are in fullscreen.
    LaunchedEffect(room) {
        if (room == null) onClose()
    }

    // Immersive, like the media viewer: bars hide on swipe and come back on exit.
    DisposableEffect(view) {
        val window = view.context.findActivity()?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        controller?.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller?.hide(WindowInsetsCompat.Type.systemBars())
        onDispose {
            controller?.show(WindowInsetsCompat.Type.systemBars())
            controller?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_DEFAULT
        }
    }

    BackHandler(onBack = onClose)

    // stoat-mod: só renderiza/decodifica o vídeo enquanto a tela está visível ou em PiP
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
    val showVideo = isStarted || isInPictureInPicture.value

    // stoat-mod: qualidade padrão média (antes HIGH) para não esquentar à toa
    var quality by remember { mutableStateOf(VideoQuality.MEDIUM) }
    var qualityMenuExpanded by remember { mutableStateOf(false) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        if (room != null) {
            CompositionLocalProvider(RoomLocal provides room) {
                val trackRefs by rememberTracks(passedRoom = room)
                val trackRef = remember(trackRefs, participantId) {
                    trackRefs.firstOrNull {
                        it.source == Track.Source.SCREEN_SHARE &&
                            it.participant.identity?.value == participantId
                    }
                }

                // Re-apply the chosen layer when the publication or selection changes.
                LaunchedEffect(trackRef?.publication, quality, showVideo) {
                    (trackRef?.publication as? RemoteTrackPublication)
                        ?.setVideoQuality(if (showVideo) quality else VideoQuality.LOW)
                }

                when {
                    trackRef == null -> {
                        // The participant stopped sharing (or never did).
                        Text(
                            text = stringResource(Res.string.voice_screen_share_ended),
                            color = MaterialTheme.colorScheme.onSurface,
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.align(Alignment.Center)
                        )
                    }
                    showVideo -> {
                        VideoTrackView(
                            trackReference = trackRef,
                            room = room,
                            // Show the whole shared screen with letterboxing.
                            scaleType = ScaleType.FitInside,
                            // TextureView keeps rendering inside the PiP window.
                            rendererType = RendererType.Texture,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }
            }
        }

        // No controls inside the floating window: it should be just the video.
        if (!isInPictureInPicture.value) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(12.dp)
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.85f),
                    shape = MaterialTheme.shapes.small
                ) {
                    Text(
                        text = "${stringResource(Res.string.voice_quality)}: ${quality.label()}",
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier
                            .clickable { qualityMenuExpanded = true }
                            .padding(horizontal = 12.dp, vertical = 12.dp)
                    )
                }
                DropdownMenu(
                    expanded = qualityMenuExpanded,
                    onDismissRequest = { qualityMenuExpanded = false }
                ) {
                    qualityOptions.forEach { (label, value) ->
                        DropdownMenuItem(
                            text = { Text(stringResource(label)) },
                            onClick = {
                                quality = value
                                qualityMenuExpanded = false
                            }
                        )
                    }
                }
                IconButton(
                    onClick = onEnterPictureInPicture,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        painter = StoatIcons.Sessions.painter(),
                        contentDescription = stringResource(Res.string.voice_action_floating_window),
                        tint = Color.White
                    )
                }
                IconButton(
                    onClick = onClose,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        painter = StoatIcons.ExitFullscreen.painter(),
                        contentDescription = stringResource(Res.string.voice_action_view_fullscreen),
                        tint = Color.White
                    )
                }
            }
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

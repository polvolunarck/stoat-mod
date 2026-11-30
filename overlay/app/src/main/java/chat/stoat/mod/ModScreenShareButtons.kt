package chat.stoat.mod

import android.content.Context
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import chat.stoat.activities.voice.ScreenShareActivity
import chat.stoat.callbacks.Action
import chat.stoat.callbacks.ActionChannel
import chat.stoat.core.designsystem.icons.StoatIcons
import chat.stoat.core.designsystem.icons.painter
import chat.stoat.screens.chat.ChatRouterDestination
import chat.stoat.voice.VoiceCallManager
import io.livekit.android.compose.types.TrackReference
import io.livekit.android.room.track.Track

object ModVoiceState {
    var watchingWithChatUserId: String? by mutableStateOf(null)
}

@Composable
fun BoxScope.ModScreenShareButtons(
    trackRef: TrackReference,
    channelId: String,
) {
    if (trackRef.source != Track.Source.SCREEN_SHARE) return
    val context = LocalContext.current
    val id = trackRef.participant.identity?.value ?: return
    IconButton(
        onClick = {
            ScreenShareActivity.start(context, id, channelId)
        },
        modifier = Modifier.align(Alignment.TopEnd).padding(4.dp)
    ) {
        Icon(
            painter = StoatIcons.EnterFullscreen.painter(),
            contentDescription = "Fullscreen"
        )
    }
    IconButton(
        onClick = {
            ModVoiceState.watchingWithChatUserId = id
            VoiceCallManager.isSheetVisible = false
            ActionChannel.trySend(Action.ChatNavigate(ChatRouterDestination.Channel(channelId)))
        },
        modifier = Modifier.align(Alignment.TopStart).padding(4.dp)
    ) {
        Icon(
            painter = StoatIcons.Watch.painter(),
            contentDescription = "Watch with chat"
        )
    }
}

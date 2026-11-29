package chat.stoat.c2dm

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.os.Build
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.Person
import androidx.core.app.RemoteInput
import androidx.core.content.LocusIdCompat
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.IconCompat
import chat.stoat.BuildConfig
import chat.stoat.R
import chat.stoat.activities.MainActivity
import chat.stoat.api.internals.ULID
import chat.stoat.api.routes.channel.fetchSingleChannel
import chat.stoat.api.routes.push.subscribePush
import chat.stoat.api.settings.NotificationSettingsProvider
import chat.stoat.c2dm.ChannelRegistrator.Companion.CHANNEL_ID_GROUP_CONVERSATIONS_MESSAGES
import chat.stoat.core.model.data.STOAT_FILES
import chat.stoat.internals.extensions.getStringBlocking
import chat.stoat.persistence.Database
import chat.stoat.persistence.KVStorage
import chat.stoat.persistence.SqlStorage
import chat.stoat.shared.resources.Res
import chat.stoat.shared.resources.channel_context_sheet_actions_mark_read
import chat.stoat.shared.resources.message_context_sheet_actions_reply
import com.bumptech.glide.Glide
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import logcat.LogPriority
import logcat.logcat
import kotlin.math.abs

private val LETTER_ICON_COLORS = intArrayOf(
    0xFF1565C0.toInt(),
    0xFF2E7D32.toInt(),
    0xFF6A1B9A.toInt(),
    0xFFC62828.toInt(),
    0xFF00838F.toInt(),
    0xFFE65100.toInt(),
    0xFF4527A0.toInt(),
    0xFF283593.toInt(),
)

private fun generateLetterBitmap(name: String, sizePx: Int = 256): Bitmap {
    val letter = name.firstOrNull()?.uppercaseChar()?.toString() ?: "?"
    val color = LETTER_ICON_COLORS[abs(name.hashCode()) % LETTER_ICON_COLORS.size]

    val bitmap = createBitmap(sizePx, sizePx)
    val canvas = Canvas(bitmap)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    paint.color = color
    canvas.drawCircle(sizePx / 2f, sizePx / 2f, sizePx / 2f, paint)

    paint.color = Color.WHITE
    paint.textSize = sizePx * 0.45f
    paint.textAlign = Paint.Align.CENTER
    paint.typeface = Typeface.DEFAULT_BOLD
    val bounds = Rect()
    paint.getTextBounds(letter, 0, 1, bounds)
    canvas.drawText(letter, sizePx / 2f, sizePx / 2f + bounds.height() / 2f - bounds.bottom, paint)

    return bitmap
}

object NotificationID {
    const val NEW_MESSAGE = 0
}

class HandlerService : FirebaseMessagingService() {
    companion object {
        // Posts notifications off the main thread: the Glide `.get()` calls
        // in the notification builder would otherwise block the main thread
        // of `onMessageReceived`, risking an ANR when the app is
        // backgrounded or closed.
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }

    override fun onNewToken(token: String) {
        super.onNewToken(token)
        // Persist the rotated token first, so a failing subscribe call can
        // never leave the app holding a token the server never saw.
        runCatching {
            runBlocking { KVStorage(this@HandlerService).set("fcmToken", token) }
        }.onFailure { e ->
            logcat(LogPriority.WARN) { "Saving rotated FCM token failed: $e" }
        }

        // The server may be unreachable right now; never let that escape and
        // kill the FCM callback.
        runCatching {
            runBlocking { subscribePush(auth = token) }
        }.onFailure { e ->
            logcat(LogPriority.WARN) { "Subscribing rotated FCM token failed: $e" }
        }
    }

    override fun onMessageReceived(fcmMessage: RemoteMessage) {
        val data = fcmMessage.data

        val type = data["type"]
        if (type != "push.message") {
            logcat(LogPriority.ERROR) { "Unknown message type: $type, abort" }
            return
        }

        // Cheap validation on the main thread. The rest of the work
        // (database access, avatar loads, posting the notification) runs off
        // the main thread, since the app may be in the background or closed.
        for (key in listOf("author", "author_name", "channel", "message")) {
            if (data[key].isNullOrEmpty()) {
                logcat(LogPriority.ERROR) { "Missing $key in message, abort" }
                return
            }
        }

        scope.launch {
            postPushNotification(fcmMessage)
        }
    }

    private fun postPushNotification(fcmMessage: RemoteMessage) {
        val data = fcmMessage.data

        val authorId = data["author"]!!
        val authorName = data["author_name"]!!
        val channelId = data["channel"]!!
        val messageId = data["message"]!!

        // The server pushes all DMs/groups and mentions, but applies no notification
        // levels, so the per-server setting has to be checked here too.
        val dbChannel = Database(SqlStorage.driver).channelQueries
            .findById(channelId).executeAsOneOrNull()
        val isDmOrGroup = dbChannel?.channelType in listOf("DirectMessage", "Group")
        // For server channels the server only pushes messages that mention us.
        val mentionsSelf = !isDmOrGroup
        if (!NotificationSettingsProvider.shouldNotify(
                channelId, dbChannel?.server, isDmOrGroup, mentionsSelf
            )
        ) return

        // `body` and `image` are optional on purpose: the server may omit
        // them and we still want a notification (letter icon fallback).
        val body = data["body"] ?: authorName
        val image: String? = data["image"]

        postMessageNotification(
            context = this,
            channelId = channelId,
            messageId = messageId,
            authorId = authorId,
            authorName = authorName,
            body = body,
            image = image,
        )
    }
}

/**
 * Builds and posts the MessagingStyle notification for a single message.
 *
 * Shared by [HandlerService] (FCM push while the app is backgrounded or
 * closed) and the in-app websocket listener (app in the foreground), so both
 * paths show the same Discord-style notification. Blocking (Glide loads,
 * database reads): call it off the main thread.
 */
internal fun postMessageNotification(
    context: Context,
    channelId: String,
    messageId: String,
    authorId: String,
    authorName: String,
    body: String,
    image: String?,
) {
    val messageTimestamp = ULID.asTimestamp(messageId)

    val db = Database(SqlStorage.driver)

    fun serverPrefix(serverId: String?): String? {
        if (serverId == null) return null
        return db.serverQueries.findById(serverId).executeAsOneOrNull()?.name
    }

    fun formatChannelName(type: String, name: String?, serverId: String?): String {
        val base = when (type) {
            "DirectMessage" -> return authorName
            "TextChannel" -> "#${name}"
            else -> name ?: return authorName
        }
        val prefix = serverPrefix(serverId) ?: return base
        return "$prefix · $base"
    }

    val channelName = db.channelQueries.findById(channelId).executeAsOneOrNull()?.let {
        formatChannelName(it.channelType, it.name, it.server)
    } ?: runBlocking {
        runCatching { fetchSingleChannel(channelId) }.getOrNull()?.let {
            formatChannelName(
                it.channelType?.value ?: "",
                it.name,
                it.server
            )
        } ?: authorName
    }

    fun loadBitmap(url: String) = Glide.with(context)
        .asBitmap()
        .load(url)
        .circleCrop()
        .submit()
        .get()

    val kv = KVStorage(context)
    val selfId = runBlocking { kv.get("selfId") }.orEmpty()
    val selfName = runBlocking { kv.get("selfName") }.orEmpty()
    val selfAvatarUrl = runBlocking { kv.get("selfAvatarUrl") }

    val selfBitmap: Bitmap = if (!selfAvatarUrl.isNullOrEmpty()) {
        runCatching { loadBitmap(selfAvatarUrl) }.getOrNull()
            ?: generateLetterBitmap(selfName.ifEmpty { "?" })
    } else {
        generateLetterBitmap(selfName.ifEmpty { "?" })
    }

    val self = Person.Builder()
        .setBot(false)
        .setKey(selfId.ifEmpty { "self" })
        .setIcon(IconCompat.createWithBitmap(selfBitmap))
        .setName(selfName.ifEmpty { "Me" })
        .build()

    val dbChannel = db.channelQueries.findById(channelId).executeAsOneOrNull()

    val authorBitmap = image?.let { url ->
        runCatching { loadBitmap(url) }.getOrNull()
    } ?: generateLetterBitmap(authorName)
    val conversationBitmap: Bitmap = when (dbChannel?.channelType) {
        "TextChannel", "VoiceChannel" -> {
            val server =
                dbChannel.server?.let { db.serverQueries.findById(it).executeAsOneOrNull() }
            val iconUrl = server?.iconId?.let { "$STOAT_FILES/icons/$it" }
            iconUrl?.let { runCatching { loadBitmap(it) }.getOrNull() }
                ?: generateLetterBitmap(server?.name ?: channelName)
        }

        "Group" -> {
            val iconUrl = dbChannel.iconId?.let { "$STOAT_FILES/icons/$it" }
            iconUrl?.let { runCatching { loadBitmap(it) }.getOrNull() }
                ?: generateLetterBitmap(dbChannel.name ?: channelName)
        }

        else -> authorBitmap
    }

    val author = Person.Builder()
        .setBot(false)
        .setKey(authorId)
        .setIcon(IconCompat.createWithBitmap(authorBitmap))
        .setName(authorName)
        .build()

    val shortcutId = "${BuildConfig.APPLICATION_ID}.channel.$channelId"

    val conversationIntent = Intent(context, MainActivity::class.java).apply {
        action = Intent.ACTION_VIEW
        putExtra("channelId", channelId)
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
    }

    val shortcut = ShortcutInfoCompat.Builder(context, shortcutId)
        .setShortLabel(channelName)
        .setLongLabel(channelName)
        .setIcon(IconCompat.createWithBitmap(conversationBitmap))
        .setIntent(conversationIntent)
        .setLongLived(true)
        .setPerson(author)
        .build()

    ShortcutManagerCompat.pushDynamicShortcut(context, shortcut)

    val remoteInput = RemoteInput.Builder("content").run {
        setLabel(getStringBlocking(Res.string.message_context_sheet_actions_reply))
        build()
    }

    val replyIntent = Intent(context, ReplyReceiver::class.java).apply {
        putExtra("channelId", channelId)
    }

    val replyAction: NotificationCompat.Action =
        NotificationCompat.Action.Builder(
            R.drawable.ic_reply_24dp,
            getStringBlocking(Res.string.message_context_sheet_actions_reply),
            PendingIntent.getBroadcast(
                context,
                channelId.hashCode(),
                replyIntent,
                PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
        )
            .addRemoteInput(remoteInput)
            .build()

    val markAsReadIntent = Intent(context, MarkAsReadReceiver::class.java).apply {
        putExtra("channelId", channelId)
        putExtra("messageId", messageId)
    }

    val markAsReadAction: NotificationCompat.Action =
        NotificationCompat.Action.Builder(
            R.drawable.ic_mark_chat_read_24dp,
            getStringBlocking(Res.string.channel_context_sheet_actions_mark_read),
            PendingIntent.getBroadcast(
                context,
                channelId.hashCode() xor 1,
                markAsReadIntent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
        )
            .build()

    val contentIntent = PendingIntent.getActivity(
        context,
        channelId.hashCode(),
        conversationIntent,
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    val existingStyle = NotificationManagerCompat.from(context)
        .activeNotifications
        .firstOrNull { it.tag == channelId && it.id == NotificationID.NEW_MESSAGE }
        ?.notification
        ?.let { NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(it) }

    val messagingStyle = (existingStyle ?: NotificationCompat.MessagingStyle(self))
        .setGroupConversation(dbChannel?.channelType != "DirectMessage")
        .setConversationTitle(channelName)
        .addMessage(body, messageTimestamp, author)

    val builder = NotificationCompat.Builder(context, CHANNEL_ID_GROUP_CONVERSATIONS_MESSAGES)
        .setSmallIcon(R.drawable.ic_stoat_24dp)
        .setContentTitle(authorName)
        .setContentText(body)
        .setContentIntent(contentIntent)
        .setCategory(NotificationCompat.CATEGORY_MESSAGE)
        .setStyle(messagingStyle)
        .addAction(replyAction)
        .addAction(markAsReadAction)
        .setPriority(NotificationCompat.PRIORITY_HIGH)
        .setAutoCancel(true)

    // Android 11 bubbles
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        builder.setShortcutId(shortcutId)
        builder.setLocusId(LocusIdCompat(shortcutId))

        val bubbleIntent = PendingIntent.getActivity(
            context,
            channelId.hashCode(),
            conversationIntent,
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val bubbleMetadata = NotificationCompat.BubbleMetadata.Builder(
            bubbleIntent,
            IconCompat.createWithBitmap(conversationBitmap)
        )
            .setDesiredHeight(600)
            .setAutoExpandBubble(false)
            .setSuppressNotification(false)
            .build()

        builder.setBubbleMetadata(bubbleMetadata)
    }

    val notificationManager = NotificationManagerCompat.from(context)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        ActivityCompat.checkSelfPermission(
            context,
            android.Manifest.permission.POST_NOTIFICATIONS
        ) != PackageManager.PERMISSION_GRANTED
    ) {
        context.logcat(LogPriority.WARN) {
            "POST_NOTIFICATIONS not granted; the system may drop the notification"
        }
    }
    notificationManager.notify(channelId, NotificationID.NEW_MESSAGE, builder.build())
}
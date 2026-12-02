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
import android.util.LruCache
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
import chat.stoat.core.model.data.STOAT_FILES
import chat.stoat.internals.extensions.getStringBlocking
import chat.stoat.persistence.Database
import chat.stoat.persistence.SqlStorage
import chat.stoat.shared.resources.Res
import chat.stoat.shared.resources.channel_context_sheet_actions_mark_read
import chat.stoat.shared.resources.message_context_sheet_actions_reply
import com.bumptech.glide.Glide
import kotlin.math.abs

private val MOD_LETTER_ICON_COLORS = intArrayOf(
    0xFF1565C0.toInt(),
    0xFF2E7D32.toInt(),
    0xFF6A1B9A.toInt(),
    0xFFC62828.toInt(),
    0xFF00838F.toInt(),
    0xFFE65100.toInt(),
    0xFF4527A0.toInt(),
    0xFF283593.toInt(),
)

// stoat-mod: cache LRU de 50 bitmaps (avatar/ícone) para não decodificar a cada mensagem
private val MOD_NOTIFICATION_BITMAP_CACHE = object : LruCache<String, Bitmap>(50) {
    override fun sizeOf(key: String, value: Bitmap): Int = 1
}

private fun modLetterBitmap(name: String, sizePx: Int = 128): Bitmap {
    val letter = name.firstOrNull()?.uppercaseChar()?.toString() ?: "?"
    val color = MOD_LETTER_ICON_COLORS[abs(name.hashCode()) % MOD_LETTER_ICON_COLORS.size]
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

internal fun postMessageNotification(
    context: Context,
    channelId: String,
    messageId: String,
    authorId: String,
    authorName: String,
    body: String,
    image: String?,
) {
    val db = Database(SqlStorage.driver)
    val messageTimestamp = ULID.asTimestamp(messageId)

    fun loadBitmap(url: String): Bitmap =
        MOD_NOTIFICATION_BITMAP_CACHE.get(url)
            ?: Glide.with(context).asBitmap().load(url)
                // stoat-mod: decodifica no máximo 128 px e guarda no cache LRU
                .override(128, 128).circleCrop().submit().get()
                .also { MOD_NOTIFICATION_BITMAP_CACHE.put(url, it) }

    fun letterBitmap(name: String): Bitmap =
        MOD_NOTIFICATION_BITMAP_CACHE.get("letter:$name")
            ?: modLetterBitmap(name).also { MOD_NOTIFICATION_BITMAP_CACHE.put("letter:$name", it) }

    fun formatChannelName(type: String, name: String?, serverId: String?): String {
        val serverPrefix = serverId?.let { sid ->
            db.serverQueries.findById(sid).executeAsOneOrNull()?.name
        }
        val base = when (type) {
            "DirectMessage" -> authorName
            "TextChannel" -> "#${name ?: "channel"}"
            else -> name ?: authorName
        }
        return if (serverPrefix != null && type != "DirectMessage") "$serverPrefix · $base" else base
    }

    val dbChannel = db.channelQueries.findById(channelId).executeAsOneOrNull()
    val channelName = dbChannel?.let {
        formatChannelName(it.channelType, it.name, it.server)
    } ?: authorName

    val authorBitmap = image?.let { runCatching { loadBitmap(it) }.getOrNull() } ?: letterBitmap(authorName)
    val conversationBitmap: Bitmap = when (dbChannel?.channelType) {
        "TextChannel", "VoiceChannel" -> {
            val serverId = dbChannel.server
            val iconUrl = serverId?.let { sid ->
                db.serverQueries.findById(sid).executeAsOneOrNull()?.iconId?.let { id -> "$STOAT_FILES/icons/$id" }
            }
            iconUrl?.let { runCatching { loadBitmap(it) }.getOrNull() } ?: letterBitmap(dbChannel.server ?: channelName)
        }
        "Group" -> {
            val iconUrl = dbChannel.iconId?.let { "$STOAT_FILES/icons/$it" }
            iconUrl?.let { runCatching { loadBitmap(it) }.getOrNull() } ?: letterBitmap(dbChannel.name ?: channelName)
        }
        else -> authorBitmap
    }

    val authorPerson = Person.Builder()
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
        .setPerson(authorPerson)
        .build()
    ShortcutManagerCompat.pushDynamicShortcut(context, shortcut)

    val remoteInput = RemoteInput.Builder("content")
        .setLabel(getStringBlocking(Res.string.message_context_sheet_actions_reply))
        .build()
    val replyIntent = Intent(context, ReplyReceiver::class.java).apply { putExtra("channelId", channelId) }
    val replyAction = NotificationCompat.Action.Builder(
        R.drawable.ic_reply_24dp,
        getStringBlocking(Res.string.message_context_sheet_actions_reply),
        PendingIntent.getBroadcast(context, channelId.hashCode(), replyIntent, PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    ).addRemoteInput(remoteInput).build()

    val markAsReadIntent = Intent(context, MarkAsReadReceiver::class.java).apply {
        putExtra("channelId", channelId)
        putExtra("messageId", messageId)
    }
    val markAsReadAction = NotificationCompat.Action.Builder(
        R.drawable.ic_mark_chat_read_24dp,
        getStringBlocking(Res.string.channel_context_sheet_actions_mark_read),
        PendingIntent.getBroadcast(context, channelId.hashCode() xor 1, markAsReadIntent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    ).build()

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

    val selfPerson = Person.Builder().setName("Me").build()
    val messagingStyle = (existingStyle ?: NotificationCompat.MessagingStyle(selfPerson))
        .setGroupConversation(dbChannel?.channelType != "DirectMessage")
        .setConversationTitle(channelName)
        .addMessage(body, messageTimestamp, authorPerson)

    val builder = NotificationCompat.Builder(context, ChannelRegistrator.CHANNEL_ID_GROUP_CONVERSATIONS_MESSAGES)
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

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        builder.setShortcutId(shortcutId)
        builder.setLocusId(LocusIdCompat(shortcutId))
        val bubbleIntent = PendingIntent.getActivity(
            context,
            channelId.hashCode(),
            conversationIntent,
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val bubbleMetadata = NotificationCompat.BubbleMetadata.Builder(bubbleIntent, IconCompat.createWithBitmap(conversationBitmap))
            .setDesiredHeight(600)
            .setAutoExpandBubble(false)
            .setSuppressNotification(false)
            .build()
        builder.setBubbleMetadata(bubbleMetadata)
    }

    if (ActivityCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
        return
    }
    NotificationManagerCompat.from(context).notify(channelId, NotificationID.NEW_MESSAGE, builder.build())
}

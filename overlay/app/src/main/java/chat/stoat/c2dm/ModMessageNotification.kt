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
import chat.stoat.api.StoatAPI
import chat.stoat.api.internals.ULID
import chat.stoat.internals.extensions.getStringBlocking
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

// stoat-mod: cache LRU de bitmaps (avatar/ícone) para não decodificar a cada mensagem
private val MOD_NOTIFICATION_BITMAP_CACHE = object : LruCache<String, Bitmap>(32) {
    override fun sizeOf(key: String, value: Bitmap): Int = 1
}

// stoat-mod (otimização): só republica o shortcut da conversa quando algo
// visível muda; antes era um pushDynamicShortcut (binder/IPC) por mensagem.
private val MOD_SHORTCUT_SIGNATURES = object : LinkedHashMap<String, String>(64, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean =
        size > 64
}

// Rótulos das ações cacheados por idioma (getStringBlocking usa runBlocking).
@Volatile
private var modActionLabels: Pair<String, Pair<String, String>>? = null

private fun modActionLabels(): Pair<String, String> {
    val locale = java.util.Locale.getDefault().toLanguageTag()
    modActionLabels?.let { if (it.first == locale) return it.second }
    val labels = getStringBlocking(Res.string.message_context_sheet_actions_reply) to
        getStringBlocking(Res.string.channel_context_sheet_actions_mark_read)
    modActionLabels = locale to labels
    return labels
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

// stoat-mod: estilo da conversa em memória (antes: query binder
// activeNotifications + parse do parcel a cada notificação). Expira em
// 5 min para não ressuscitar mensagens já dispensadas/lidas.
private val MOD_STYLE_CACHE =
    HashMap<String, Pair<Long, NotificationCompat.MessagingStyle>>()
private const val MOD_STYLE_TTL_MS = 300_000L
private val MOD_SELF_PERSON: Person by lazy { Person.Builder().setName("Me").build() }

internal fun postMessageNotification(
    context: Context,
    channelId: String,
    messageId: String,
    authorId: String,
    authorName: String,
    body: String,
    image: String?,
    channelName: String,
    isGroupConversation: Boolean,
    conversationIconUrl: String?,
    conversationFallbackName: String,
    allowNetworkImages: Boolean = true,
) {
    // stoat-mod (otimização): permissão primeiro; sem ela, zero trabalho.
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        ActivityCompat.checkSelfPermission(
            context,
            android.Manifest.permission.POST_NOTIFICATIONS,
        ) != PackageManager.PERMISSION_GRANTED
    ) {
        return
    }
    // Payload enxuto do relay pode não trazer id ULID de mensagem.
    val messageTimestamp = runCatching { ULID.asTimestamp(messageId) }
        .getOrDefault(System.currentTimeMillis())

    fun loadBitmap(url: String): Bitmap? =
        MOD_NOTIFICATION_BITMAP_CACHE.get(url)
            // Foto de perfil: Glide com cache em disco+memória (reusa
            // entre notificações e processos), bitmap pequeno redondo
            // e timeout curto — falhou, cai para a letra sem travar a
            // notificação. Rajada do mesmo autor acerta o cache.
            ?: if (!allowNetworkImages) {
                null
            } else {
                Glide.with(context).asBitmap().load(url)
                    .override(128, 128).circleCrop().submit()
                    .get(3, java.util.concurrent.TimeUnit.SECONDS)
                    .also { MOD_NOTIFICATION_BITMAP_CACHE.put(url, it) }
            }

    fun letterBitmap(name: String): Bitmap =
        MOD_NOTIFICATION_BITMAP_CACHE.get("letter:$name")
            ?: modLetterBitmap(name).also { MOD_NOTIFICATION_BITMAP_CACHE.put("letter:$name", it) }

    val authorBitmap = image?.let { runCatching { loadBitmap(it) }.getOrNull() }
        ?: letterBitmap(authorName)
    val conversationBitmap: Bitmap = conversationIconUrl
        ?.let { runCatching { loadBitmap(it) }.getOrNull() }
        ?: letterBitmap(conversationFallbackName)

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
    val shortcutSignature =
        "$channelName|$authorId|$authorName|${conversationIconUrl ?: conversationFallbackName}|${image ?: ""}"
    val shortcutChanged = synchronized(MOD_SHORTCUT_SIGNATURES) {
        val previous = MOD_SHORTCUT_SIGNATURES.put(channelId, shortcutSignature)
        previous != shortcutSignature
    }
    if (shortcutChanged) {
        val shortcut = ShortcutInfoCompat.Builder(context, shortcutId)
            .setShortLabel(channelName)
            .setLongLabel(channelName)
            .setIcon(IconCompat.createWithBitmap(conversationBitmap))
            .setIntent(conversationIntent)
            .setLongLived(true)
            .setPerson(authorPerson)
            .build()
        ShortcutManagerCompat.pushDynamicShortcut(context, shortcut)
    }

    val (replyLabel, markReadLabel) = modActionLabels()
    val remoteInput = RemoteInput.Builder("content")
        .setLabel(replyLabel)
        .build()
    val replyIntent = Intent(context, ReplyReceiver::class.java).apply { putExtra("channelId", channelId) }
    val replyAction = NotificationCompat.Action.Builder(
        R.drawable.ic_reply_24dp,
        replyLabel,
        PendingIntent.getBroadcast(context, channelId.hashCode(), replyIntent, PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    ).addRemoteInput(remoteInput).build()

    val markAsReadIntent = Intent(context, MarkAsReadReceiver::class.java).apply {
        putExtra("channelId", channelId)
        putExtra("messageId", messageId)
    }
    val markAsReadAction = NotificationCompat.Action.Builder(
        R.drawable.ic_mark_chat_read_24dp,
        markReadLabel,
        PendingIntent.getBroadcast(context, channelId.hashCode() xor 1, markAsReadIntent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    ).build()

    val contentIntent = PendingIntent.getActivity(
        context,
        channelId.hashCode(),
        conversationIntent,
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    val nowElapsed = android.os.SystemClock.elapsedRealtime()
    val messagingStyle = synchronized(MOD_STYLE_CACHE) {
        val cached = MOD_STYLE_CACHE[channelId]
        val style = if (cached != null && nowElapsed - cached.first < MOD_STYLE_TTL_MS) {
            cached.second
        } else {
            NotificationCompat.MessagingStyle(MOD_SELF_PERSON)
        }
        style.setGroupConversation(isGroupConversation)
            .setConversationTitle(channelName)
            .addMessage(body, messageTimestamp, authorPerson)
        if (MOD_STYLE_CACHE.size > 32) MOD_STYLE_CACHE.clear()
        MOD_STYLE_CACHE[channelId] = nowElapsed to style
        style
    }

    val builder = NotificationCompat.Builder(context, ChannelRegistrator.CHANNEL_ID_GROUP_CONVERSATIONS_MESSAGES)
        .setSmallIcon(R.drawable.ic_stoat_24dp)
        // Foto de perfil de quem mandou, grande ao lado do texto
        // (além do avatar da pessoa no MessagingStyle).
        .setLargeIcon(authorBitmap)
        .setContentTitle(authorName)
        .setContentText(body)
        .setContentIntent(contentIntent)
        .setCategory(NotificationCompat.CATEGORY_MESSAGE)
        .setStyle(messagingStyle)
        .addAction(replyAction)
        .addAction(markAsReadAction)
        .setPriority(NotificationCompat.PRIORITY_HIGH)
        // Rajada no mesmo canal: alerta na primeira, atualiza em silêncio.
        .setOnlyAlertOnce(true)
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

    NotificationManagerCompat.from(context).notify(channelId, NotificationID.NEW_MESSAGE, builder.build())
    StoatAPI.ModPerf.notificationsPosted++
}

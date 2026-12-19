package chat.stoat.c2dm

import android.app.NotificationManager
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
import android.os.SystemClock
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
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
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

// stoat-mod: falha de download de foto não é tentada de novo a cada
// mensagem (antes a mesma URL era baixada 2x por notificação — autor e
// conversa — e cada falha segurava a notificação por segundos).
private val MOD_IMAGE_NEGATIVE_CACHE = HashMap<String, Long>()
private const val MOD_IMAGE_NEGATIVE_TTL_MS = 30_000L

// Foto que não está em cache não segura a notificação: posta já com a
// letra e atualiza a mesma notificação quando a foto chega.
private val MOD_IMAGE_EXECUTOR = Executors.newSingleThreadExecutor { runnable ->
    Thread(runnable, "mod-notif-image").apply { isDaemon = true }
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

/**
 * Resultado real da postagem. Antes retornava Unit e falha silenciosa
 * (sem permissão, canal bloqueado/inexistente, exceção) contava como
 * sucesso: o dedupe envenenava o retry e o relay dava ack num pacote
 * que nunca virou notificação.
 */
internal enum class ModPostResult { POSTED, NO_PERMISSION, CHANNEL_BLOCKED, FAILED }

private fun modImageRecentlyFailed(url: String): Boolean =
    synchronized(MOD_IMAGE_NEGATIVE_CACHE) {
        val until = MOD_IMAGE_NEGATIVE_CACHE[url] ?: return false
        if (SystemClock.elapsedRealtime() < until) {
            true
        } else {
            MOD_IMAGE_NEGATIVE_CACHE.remove(url)
            false
        }
    }

private fun modMarkImageFailed(url: String) {
    synchronized(MOD_IMAGE_NEGATIVE_CACHE) {
        if (MOD_IMAGE_NEGATIVE_CACHE.size > 64) MOD_IMAGE_NEGATIVE_CACHE.clear()
        MOD_IMAGE_NEGATIVE_CACHE[url] =
            SystemClock.elapsedRealtime() + MOD_IMAGE_NEGATIVE_TTL_MS
    }
}

/** Só cache (memória do mod ou disco/memória do Glide): rápido, sem rede. */
private fun modCachedBitmap(context: Context, url: String): Bitmap? =
    MOD_NOTIFICATION_BITMAP_CACHE.get(url)
        ?: runCatching {
            Glide.with(context).asBitmap().load(url)
                .override(128, 128).circleCrop().onlyRetrieveFromCache(true).submit()
                .get(500, TimeUnit.MILLISECONDS)
        }.getOrNull()?.also { MOD_NOTIFICATION_BITMAP_CACHE.put(url, it) }

/** Rede, fora do caminho da notificação (atualização posterior). */
private fun modNetworkBitmap(context: Context, url: String): Bitmap? {
    if (modImageRecentlyFailed(url)) return null
    val bitmap = runCatching {
        Glide.with(context).asBitmap().load(url)
            .override(128, 128).circleCrop().submit()
            .get(5, TimeUnit.SECONDS)
    }.getOrNull()
    if (bitmap == null) {
        modMarkImageFailed(url)
    } else {
        MOD_NOTIFICATION_BITMAP_CACHE.put(url, bitmap)
    }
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
    channelName: String,
    isGroupConversation: Boolean,
    conversationIconUrl: String?,
    conversationFallbackName: String,
    allowNetworkImages: Boolean = true,
): ModPostResult {
    // stoat-mod (otimização): permissão primeiro; sem ela, zero trabalho.
    if ((Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ActivityCompat.checkSelfPermission(
                context,
                android.Manifest.permission.POST_NOTIFICATIONS,
            ) != PackageManager.PERMISSION_GRANTED) ||
        !NotificationManagerCompat.from(context).areNotificationsEnabled()
    ) {
        return ModPostResult.NO_PERMISSION
    }
    // Canal bloqueado pelo usuário nas configurações do Android, ou
    // canal que nunca foi registrado neste aparelho (wake frio antes
    // de qualquer abertura): notify() descartaria em silêncio.
    val notificationManager =
        context.getSystemService(NotificationManager::class.java)
    var androidChannel = notificationManager?.getNotificationChannel(
        ChannelRegistrator.CHANNEL_ID_GROUP_CONVERSATIONS_MESSAGES,
    )
    if (androidChannel == null) {
        runCatching { ChannelRegistrator(context).register() }
        androidChannel = notificationManager?.getNotificationChannel(
            ChannelRegistrator.CHANNEL_ID_GROUP_CONVERSATIONS_MESSAGES,
        )
        if (androidChannel == null) return ModPostResult.FAILED
    }
    if (androidChannel.importance == NotificationManager.IMPORTANCE_NONE) {
        return ModPostResult.CHANNEL_BLOCKED
    }

    return try {
        // Payload enxuto do relay pode não trazer id ULID de mensagem.
        val messageTimestamp = runCatching { ULID.asTimestamp(messageId) }
            .getOrDefault(System.currentTimeMillis())

        fun letterBitmap(name: String): Bitmap =
            MOD_NOTIFICATION_BITMAP_CACHE.get("letter:$name")
                ?: modLetterBitmap(name).also {
                    MOD_NOTIFICATION_BITMAP_CACHE.put("letter:$name", it)
                }

        // Uma carga por URL nesta notificação (autor e conversa costumam
        // ser a mesma foto), só de cache: a notificação sai na hora.
        val cachedByUrl = HashMap<String, Bitmap?>()
        fun cached(url: String?): Bitmap? {
            if (url == null) return null
            if (!cachedByUrl.containsKey(url)) {
                cachedByUrl[url] = modCachedBitmap(context, url)
            }
            return cachedByUrl[url]
        }
        val authorCached = cached(image)
        val conversationCached = cached(conversationIconUrl)
        val missingUrls = listOfNotNull(image, conversationIconUrl)
            .distinct()
            .filter { cachedByUrl[it] == null && !modImageRecentlyFailed(it) }

        fun publish(
            authorBitmap: Bitmap,
            conversationBitmap: Bitmap,
            addMessage: Boolean,
            forceShortcut: Boolean,
        ) {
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
            if (shortcutChanged || forceShortcut) {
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
            val replyIntent = Intent(context, ReplyReceiver::class.java).apply {
                putExtra("channelId", channelId)
            }
            val replyAction = NotificationCompat.Action.Builder(
                R.drawable.ic_reply_24dp,
                replyLabel,
                PendingIntent.getBroadcast(
                    context, channelId.hashCode(), replyIntent,
                    PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                ),
            ).addRemoteInput(remoteInput).build()

            val markAsReadIntent = Intent(context, MarkAsReadReceiver::class.java).apply {
                putExtra("channelId", channelId)
                putExtra("messageId", messageId)
            }
            val markAsReadAction = NotificationCompat.Action.Builder(
                R.drawable.ic_mark_chat_read_24dp,
                markReadLabel,
                PendingIntent.getBroadcast(
                    context, channelId.hashCode() xor 1, markAsReadIntent,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                ),
            ).build()

            val contentIntent = PendingIntent.getActivity(
                context,
                channelId.hashCode(),
                conversationIntent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )

            val nowElapsed = SystemClock.elapsedRealtime()
            val messagingStyle = synchronized(MOD_STYLE_CACHE) {
                val cachedStyle = MOD_STYLE_CACHE[channelId]
                val style = if (cachedStyle != null &&
                    nowElapsed - cachedStyle.first < MOD_STYLE_TTL_MS
                ) {
                    cachedStyle.second
                } else {
                    NotificationCompat.MessagingStyle(MOD_SELF_PERSON)
                }
                style.setGroupConversation(isGroupConversation)
                    .setConversationTitle(channelName)
                if (addMessage) {
                    style.addMessage(body, messageTimestamp, authorPerson)
                }
                if (MOD_STYLE_CACHE.size > 32) MOD_STYLE_CACHE.clear()
                MOD_STYLE_CACHE[channelId] = nowElapsed to style
                style
            }

            val builder = NotificationCompat.Builder(
                context,
                ChannelRegistrator.CHANNEL_ID_GROUP_CONVERSATIONS_MESSAGES,
            )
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
                // Karma (paridade web): som de mensagem configurável
                .setSilent(!chat.stoat.mod.Mod.soundMessage)

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                builder.setShortcutId(shortcutId)
                builder.setLocusId(LocusIdCompat(shortcutId))
                val bubbleIntent = PendingIntent.getActivity(
                    context,
                    channelId.hashCode(),
                    conversationIntent,
                    PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
                val bubbleMetadata = NotificationCompat.BubbleMetadata.Builder(
                    bubbleIntent, IconCompat.createWithBitmap(conversationBitmap),
                )
                    .setDesiredHeight(600)
                    .setAutoExpandBubble(false)
                    .setSuppressNotification(false)
                    .build()
                builder.setBubbleMetadata(bubbleMetadata)
            }

            NotificationManagerCompat.from(context)
                .notify(channelId, NotificationID.NEW_MESSAGE, builder.build())
        }

        publish(
            authorBitmap = authorCached ?: letterBitmap(authorName),
            conversationBitmap = conversationCached
                ?: letterBitmap(conversationFallbackName),
            addMessage = true,
            forceShortcut = false,
        )
        StoatAPI.ModPerf.notificationsPosted++

        // Foto fora de cache: busca em segundo plano e atualiza a MESMA
        // notificação (mesma tag/id, sem alertar de novo). Falhou, fica
        // a letra e a URL entra no cache negativo curto.
        if (allowNetworkImages && missingUrls.isNotEmpty()) {
            val appContext = context.applicationContext
            MOD_IMAGE_EXECUTOR.execute {
                val fetched = missingUrls.associateWith { modNetworkBitmap(appContext, it) }
                if (fetched.values.any { it != null }) {
                    runCatching {
                        publish(
                            authorBitmap = fetched[image] ?: authorCached
                                ?: letterBitmap(authorName),
                            conversationBitmap = fetched[conversationIconUrl]
                                ?: conversationCached
                                ?: letterBitmap(conversationFallbackName),
                            addMessage = false,
                            forceShortcut = true,
                        )
                    }
                }
            }
        }
        ModPostResult.POSTED
    } catch (t: Throwable) {
        co.touchlab.kermit.Logger.withTag("ModMessageNotification").w {
            "post failed: ${t.message}"
        }
        ModPostResult.FAILED
    }
}

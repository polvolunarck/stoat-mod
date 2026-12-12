package chat.stoat.c2dm

import android.Manifest
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import chat.stoat.api.StoatAPI
import chat.stoat.api.mentions.MentionInbox
import chat.stoat.api.routes.push.subscribePush
import chat.stoat.api.routes.push.unsubscribePush
import chat.stoat.core.model.schemas.ChannelType
import co.touchlab.kermit.Logger
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.SecureRandom
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * stoat-mod: push via relay cego (Cloudflare Worker + FCM), para
 * notificação sem serviço permanente.
 *
 * Fluxo: o aparelho gera o par Web Push (P-256) + segredo auth aqui;
 * a privada nunca sai do aparelho (guardada cifrada com chave do
 * AndroidKeyStore). O app registra o token FCM no relay, recebe um
 * endpoint único e inscreve esse endpoint na própria sessão do Stoat
 * (POST /push/subscribe). O Stoat manda Web Push criptografado
 * (RFC 8291 aes128gcm) ao relay, que guarda o pacote fechado e acorda
 * o app via FCM só com um id; aqui buscamos, descriptografamos
 * localmente e notificamos. O relay não vê senha, sessão nem conteúdo.
 *
 * Instalação nova já nasce pronta: a URL do relay do mod vem embutida
 * como padrão e o registro é automático ao logar — instalar e logar
 * basta. A URL pode ser trocada nas configurações (relay próprio) e
 * desativar manualmente é respeitado (não reativa sozinho). Sem relay
 * confirmado, o serviço permanente continua como reserva.
 */
object PushRelay {
    /** Relay do mod, já no ar: padrão de fábrica, trocável na tela. */
    const val DEFAULT_RELAY_URL = "https://stoat-mod-push-relay.hhgshsh29.workers.dev"

    private const val PREFS = "mod_push_relay"
    private const val KEYSTORE_ALIAS = "mod_push_relay_wrap"
    private const val TAG = "PushRelay"

    // --- estado persistido (só neste aparelho) ---
    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Desativado manualmente pelo usuário: nunca reativar sozinho. */
    fun isDisabled(context: Context): Boolean =
        prefs(context).getBoolean("relayDisabled", false)

    fun setDisabled(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean("relayDisabled", value).apply()
    }

    /** URL efetiva de operação: a do usuário ou a padrão; null se desativado. */
    fun relayUrl(context: Context): String? {
        if (isDisabled(context)) return null
        return displayUrl(context)
    }

    /** URL para mostrar na tela (mesmo desativado, para poder reativar). */
    fun displayUrl(context: Context): String =
        prefs(context).getString("relayUrl", null)?.takeIf { it.isNotBlank() }
            ?: DEFAULT_RELAY_URL

    fun isConfigured(context: Context): Boolean = relayUrl(context) != null

    /** Registro confirmado no relay + subscribe aceito pelo Stoat. */
    fun isConfirmed(context: Context): Boolean =
        isConfigured(context) && prefs(context).getBoolean("confirmed", false)

    fun preferKeepAlive(context: Context): Boolean =
        prefs(context).getBoolean("preferKeepAlive", false)

    fun setPreferKeepAlive(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean("preferKeepAlive", value).apply()
    }

    /** Serviço permanente só deixa de ser padrão com relay confirmado. */
    fun shouldUseKeepAlive(context: Context): Boolean =
        !isConfirmed(context) || preferKeepAlive(context)

    /** Sem permissão de notificações não fingimos que está ativo. */
    fun hasNotificationPermission(context: Context): Boolean =
        Build.VERSION.SDK_INT < 33 ||
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED

    fun statusCode(context: Context): String = when {
        // Desativado manualmente = caminho antigo (serviço permanente).
        isDisabled(context) -> "unconfigured"
        !hasNotificationPermission(context) -> "no_permission"
        isConfirmed(context) -> "active"
        else -> "pending"
    }

    /**
     * Salvar na tela: URL própria do usuário, ou em branco = padrão de
     * fábrica. Salvar também reativa quem tinha desativado manualmente.
     * Só reseta o registro se a URL efetiva mudou.
     */
    fun setRelayUrl(context: Context, url: String?) {
        val clean = url?.trim()?.trimEnd('/')?.takeIf { it.startsWith("https://") }
        val before = displayUrl(context)
        val after = clean ?: DEFAULT_RELAY_URL
        val edit = prefs(context).edit()
            .putBoolean("relayDisabled", false)
        if (clean == null) edit.remove("relayUrl") else edit.putString("relayUrl", clean)
        if (before != after) {
            edit.putBoolean("confirmed", false)
                .remove("deviceId").remove("deviceSecret").remove("endpoint")
                .remove("registeredFcmToken").remove("subscribedSelfId")
        }
        edit.apply()
    }

    // --- chaves Web Push no aparelho ---
    private fun wrapKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(KEYSTORE_ALIAS, null) as? KeyStore.SecretKeyEntry)?.let {
            return it.secretKey
        }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(
                KEYSTORE_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build(),
        )
        return gen.generateKey()
    }

    private fun encryptLocal(plain: ByteArray): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, wrapKey())
        val sealed = cipher.iv + cipher.doFinal(plain)
        return Base64.encodeToString(sealed, Base64.NO_WRAP)
    }

    private fun decryptLocal(encoded: String): ByteArray {
        val sealed = Base64.decode(encoded, Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.DECRYPT_MODE, wrapKey(),
            GCMParameterSpec(128, sealed.copyOfRange(0, 12)),
        )
        return cipher.doFinal(sealed.copyOfRange(12, sealed.size))
    }

    private fun b64u(bytes: ByteArray): String =
        Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)

    private fun b64uDecode(str: String): ByteArray =
        Base64.decode(str, Base64.URL_SAFE or Base64.NO_WRAP)

    /** Ponto público não comprimido (65 bytes) a partir do X.509. */
    private fun uncompressedPoint(publicKey: ECPublicKey): ByteArray {
        fun fixed(value: java.math.BigInteger): ByteArray {
            val raw = value.toByteArray()
            return when {
                raw.size == 32 -> raw
                raw.size > 32 -> raw.copyOfRange(raw.size - 32, raw.size)
                else -> ByteArray(32 - raw.size) + raw
            }
        }
        return byteArrayOf(0x04) + fixed(publicKey.w.affineX) + fixed(publicKey.w.affineY)
    }

    private class DeviceKeys(
        val privatePkcs8: ByteArray,
        val publicPoint: ByteArray,
        val authSecret: ByteArray,
    )

    private fun loadOrCreateKeys(context: Context): DeviceKeys {
        val p = prefs(context)
        val priv = p.getString("privateKey", null)
        val pub = p.getString("publicPoint", null)
        val auth = p.getString("authSecret", null)
        if (priv != null && pub != null && auth != null) {
            return DeviceKeys(decryptLocal(priv), b64uDecode(pub), decryptLocal(auth))
        }
        return rotateKeys(context)
    }

    /** Gera par novo (rotação: invalida a inscrição anterior). */
    private fun rotateKeys(context: Context): DeviceKeys {
        val gen = KeyPairGenerator.getInstance("EC")
        gen.initialize(ECGenParameterSpec("secp256r1"), SecureRandom())
        val pair = gen.generateKeyPair()
        val auth = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val keys = DeviceKeys(
            privatePkcs8 = pair.private.encoded,
            publicPoint = uncompressedPoint(pair.public as ECPublicKey),
            authSecret = auth,
        )
        prefs(context).edit()
            .putString("privateKey", encryptLocal(keys.privatePkcs8))
            .putString("publicPoint", b64u(keys.publicPoint))
            .putString("authSecret", encryptLocal(keys.authSecret))
            .putBoolean("confirmed", false)
            .apply()
        return keys
    }

    // --- HTTP simples com o relay (sem dependência nova) ---
    private fun httpJson(
        method: String,
        url: String,
        body: JSONObject?,
        deviceSecret: String? = null,
    ): JSONObject {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.requestMethod = method
        conn.connectTimeout = 10_000
        conn.readTimeout = 15_000
        deviceSecret?.let { conn.setRequestProperty("x-device-secret", it) }
        if (body != null) {
            conn.doOutput = true
            conn.setRequestProperty("content-type", "application/json")
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
        }
        val code = conn.responseCode
        val text = (if (code in 200..299) conn.inputStream else conn.errorStream)
            ?.bufferedReader()?.readText().orEmpty()
        if (code !in 200..299) throw IllegalStateException("relay HTTP $code")
        return if (text.isBlank()) JSONObject() else JSONObject(text)
    }

    /**
     * Registra no relay (se preciso) e inscreve o endpoint na sessão.
     * Automático ao logar/abrir e na renovação do token FCM; idempotente
     * (já confirmado para esta conta e token: retorna sem rede, para não
     * esquentar o celular). Sem sessão ou sem token: false, e o serviço
     * permanente continua como reserva.
     */
    suspend fun ensureRegistered(context: Context, fcmToken: String?): Boolean {
        val base = relayUrl(context) ?: return false
        val selfId = StoatAPI.selfId ?: return false
        if (fcmToken.isNullOrBlank()) return false
        val p0 = prefs(context)
        if (p0.getBoolean("confirmed", false) &&
            p0.getString("registeredFcmToken", null) == fcmToken &&
            p0.getString("subscribedSelfId", null) == selfId &&
            p0.getString("endpoint", null) != null
        ) {
            return true
        }
        return withContext(Dispatchers.IO) {
            runCatching {
                val p = prefs(context)
                var endpoint = p.getString("endpoint", null)
                if (endpoint == null || p.getString("registeredFcmToken", null) != fcmToken) {
                    val res = httpJson(
                        "POST", "$base/v1/register",
                        JSONObject().put("fcmToken", fcmToken),
                    )
                    endpoint = res.getString("endpoint")
                    p.edit()
                        .putString("deviceId", res.getString("deviceId"))
                        .putString("deviceSecret", encryptLocal(
                            res.getString("deviceSecret").toByteArray(Charsets.UTF_8),
                        ))
                        .putString("endpoint", endpoint)
                        .putString("registeredFcmToken", fcmToken)
                        .apply()
                }
                val keys = loadOrCreateKeys(context)
                subscribePush(
                    endpoint = endpoint,
                    auth = b64u(keys.authSecret),
                    p256diffieHellman = b64u(keys.publicPoint),
                )
                p.edit()
                    .putBoolean("confirmed", true)
                    .putString("subscribedSelfId", selfId)
                    .apply()
                true
            }.onFailure {
                Logger.withTag(TAG).w { "registro no relay falhou: ${it.message}" }
            }.getOrDefault(false)
        }
    }

    /** Logout/desativar: tira a inscrição, desregistra e apaga segredos. */
    suspend fun unregister(context: Context, rotate: Boolean) {
        // displayUrl: mesmo desativado agora, ainda desregistra no relay.
        val base = displayUrl(context)
        val p = prefs(context)
        runCatching { unsubscribePush() }
        if (base != null) {
            val deviceId = p.getString("deviceId", null)
            val secret = p.getString("deviceSecret", null)
                ?.let { runCatching { String(decryptLocal(it), Charsets.UTF_8) }.getOrNull() }
            if (deviceId != null && secret != null) {
                withContext(Dispatchers.IO) {
                    runCatching {
                        httpJson("DELETE", "$base/v1/register?deviceId=$deviceId", null, secret)
                    }
                }
            }
        }
        p.edit()
            .remove("deviceId").remove("deviceSecret").remove("endpoint")
            .remove("registeredFcmToken").remove("subscribedSelfId")
            .putBoolean("confirmed", false)
            .apply()
        if (rotate) rotateKeys(context)
    }

    // --- descriptografia RFC 8291 (aes128gcm, RFC 8188) ---
    private fun hkdfExpand(prk: ByteArray, info: ByteArray, length: Int): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(prk, "HmacSHA256"))
        mac.update(info)
        mac.update(0x01)
        return mac.doFinal().copyOf(length)
    }

    private fun hmac(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data)
    }

    /**
     * Descriptografa um corpo Web Push aes128gcm. Vetor da RFC 8291
     * §5/Apêndice A conferido em teste local (mesmos passos).
     */
    internal fun decryptWebPush(
        body: ByteArray,
        privatePkcs8: ByteArray,
        publicPoint: ByteArray,
        authSecret: ByteArray,
    ): ByteArray {
        require(body.size > 86) { "corpo curto demais" }
        val salt = body.copyOfRange(0, 16)
        val recordSize = ((body[16].toInt() and 0xff) shl 24) or
            ((body[17].toInt() and 0xff) shl 16) or
            ((body[18].toInt() and 0xff) shl 8) or
            (body[19].toInt() and 0xff)
        val idLen = body[20].toInt() and 0xff
        require(idLen == 65 && body.size > 21 + idLen) { "keyid inesperado" }
        val senderPoint = body.copyOfRange(21, 21 + idLen)

        val keyFactory = KeyFactory.getInstance("EC")
        val privateKey = keyFactory.generatePrivate(PKCS8EncodedKeySpec(privatePkcs8))
        // Reconstrói a pública do remetente via X.509 sintético P-256.
        val senderPublic = keyFactory.generatePublic(
            X509EncodedKeySpec(X509_P256_PREFIX + senderPoint),
        )
        val agreement = KeyAgreement.getInstance("ECDH")
        agreement.init(privateKey)
        agreement.doPhase(senderPublic, true)
        val ecdhSecret = agreement.generateSecret()

        val prkKey = hmac(authSecret, ecdhSecret)
        val info = "WebPush: info".toByteArray(Charsets.UTF_8) +
            byteArrayOf(0) + publicPoint + senderPoint
        val ikm = hkdfExpand(prkKey, info, 32)
        val prk = hmac(salt, ikm)
        val cek = hkdfExpand(
            prk, "Content-Encoding: aes128gcm".toByteArray(Charsets.UTF_8) + byteArrayOf(0), 16,
        )
        val nonce = hkdfExpand(
            prk, "Content-Encoding: nonce".toByteArray(Charsets.UTF_8) + byteArrayOf(0), 12,
        )

        val out = java.io.ByteArrayOutputStream()
        var offset = 21 + idLen
        var sequence = 0L
        while (offset < body.size) {
            val end = minOf(offset + recordSize, body.size)
            val recordNonce = nonce.copyOf()
            var seq = sequence
            for (i in 11 downTo 4) {
                recordNonce[i] = (recordNonce[i].toInt() xor (seq and 0xff).toInt()).toByte()
                seq = seq shr 8
            }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                Cipher.DECRYPT_MODE, SecretKeySpec(cek, "AES"),
                GCMParameterSpec(128, recordNonce),
            )
            val plain = cipher.doFinal(body, offset, end - offset)
            // Remove padding: zeros finais + delimitador 0x01/0x02.
            var last = plain.size - 1
            while (last >= 0 && plain[last] == 0.toByte()) last--
            require(last >= 0 && (plain[last] == 1.toByte() || plain[last] == 2.toByte())) {
                "delimitador de padding inválido"
            }
            out.write(plain, 0, last)
            offset = end
            sequence++
        }
        return out.toByteArray()
    }

    // Prefixo DER SubjectPublicKeyInfo para EC P-256 (ponto de 65 bytes).
    private val X509_P256_PREFIX = byteArrayOf(
        0x30, 0x59, 0x30, 0x13, 0x06, 0x07, 0x2a, 0x86.toByte(), 0x48, 0xce.toByte(),
        0x3d, 0x02, 0x01, 0x06, 0x08, 0x2a, 0x86.toByte(), 0x48, 0xce.toByte(), 0x3d,
        0x03, 0x01, 0x07, 0x03, 0x42, 0x00,
    )

    /**
     * Wake do relay: busca pacotes, descriptografa, notifica (dedupe
     * contra o websocket via RealtimeNotifier) e confirma (ack).
     * Retorna quantas notificações postou.
     */
    suspend fun handleWake(context: Context): Int {
        val base = relayUrl(context) ?: return 0
        val p = prefs(context)
        val deviceId = p.getString("deviceId", null) ?: return 0
        val secret = p.getString("deviceSecret", null)
            ?.let { runCatching { String(decryptLocal(it), Charsets.UTF_8) }.getOrNull() }
            ?: return 0
        return withContext(Dispatchers.IO) {
            val res = runCatching {
                httpJson("GET", "$base/v1/packets/$deviceId", null, secret)
            }.getOrNull() ?: return@withContext 0
            val packets = res.optJSONArray("packets") ?: JSONArray()
            val keys = loadOrCreateKeys(context)
            val ackIds = JSONArray()
            var posted = 0
            for (i in 0 until packets.length()) {
                val packet = packets.getJSONObject(i)
                val packetId = packet.optString("packetId")
                val plain = runCatching {
                    decryptWebPush(
                        b64uDecode(packet.getString("body")),
                        keys.privatePkcs8, keys.publicPoint, keys.authSecret,
                    )
                }.getOrNull()
                // Pacote ilegível não volta: ack mesmo assim para não
                // travar a fila (ex.: chave rotacionada depois do envio).
                if (packetId.isNotEmpty()) ackIds.put(packetId)
                if (plain == null) continue
                if (notifyFromPayload(context, String(plain, Charsets.UTF_8))) posted++
            }
            if (ackIds.length() > 0) {
                runCatching {
                    httpJson(
                        "POST", "$base/v1/packets/$deviceId/ack",
                        JSONObject().put("packetIds", ackIds), secret,
                    )
                }
            }
            posted
        }
    }

    private suspend fun notifyFromPayload(context: Context, payload: String): Boolean {
        val data = runCatching { JSONObject(payload) }.getOrNull() ?: return false
        if (data.optString("type") != "push.message") return false
        val messageId = data.optString("message").takeIf { it.isNotEmpty() } ?: return false
        val channelId = data.optString("channel").takeIf { it.isNotEmpty() } ?: return false
        val authorId = data.optString("author").takeIf { it.isNotEmpty() } ?: return false
        if (authorId == StoatAPI.selfId) return false
        // Dedupe compartilhado com o websocket: quem chegar primeiro notifica.
        if (!RealtimeNotifier.markSeenIfNew(messageId)) return false
        val authorName = data.optString("author_name").ifEmpty { "Unknown" }
        val body = data.optString("body").ifEmpty { "(message)" }
        val image = data.optString("image").takeIf { it.isNotEmpty() }
        val channel = StoatAPI.channelCache[channelId]
        val server = channel?.server?.let { StoatAPI.serverCache[it] }
        val channelName = when (channel?.channelType) {
            ChannelType.DirectMessage -> authorName
            ChannelType.TextChannel -> "#${channel.name ?: "channel"}"
                .let { if (server?.name != null) "${server.name} · $it" else it }
            else -> channel?.name ?: authorName
        }
        // Caixa de menções: só registra com menção explícita no payload;
        // sem esse campo não inventamos menção (DM entra pela lista de
        // não lidas do servidor ao abrir o app).
        val mentions = data.optJSONArray("mentions")?.let { arr ->
            List(arr.length()) { arr.optString(it) }
        }
        if (mentions != null) {
            runCatching {
                MentionInbox.recordIfRelevant(
                    messageId = messageId,
                    channelId = channelId,
                    authorId = authorId,
                    content = body,
                    mentions = mentions,
                    flags = null,
                    masqueradeName = null,
                )
            }
        }
        postMessageNotification(
            context = context,
            channelId = channelId,
            messageId = messageId,
            authorId = authorId,
            authorName = authorName,
            body = body,
            image = image,
            channelName = channelName,
            isGroupConversation = channel?.channelType != ChannelType.DirectMessage,
            conversationIconUrl = image,
            conversationFallbackName = server?.name ?: channelName,
            allowNetworkImages = false,
        )
        return true
    }
}

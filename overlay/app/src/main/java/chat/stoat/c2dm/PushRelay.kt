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
import chat.stoat.api.settings.ModNotificationDecision
import chat.stoat.api.settings.ModNotificationSettings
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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
 * (POST /push/subscribe). O Stoat manda Web Push criptografado ao
 * relay (o pushd oficial usa hoje o aesgcm antigo do
 * draft-ietf-webpush-encryption; aes128gcm/RFC 8291 também é aceito),
 * que guarda o pacote fechado e acorda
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

    /**
     * Registro confirmado no relay + subscribe aceito pelo Stoat PARA A
     * CONTA LOGADA AGORA. Confirmado para outra conta (troca de conta
     * sem passar pelo logout, ou estado antigo) não conta: a inscrição
     * no servidor é por sessão, então conta nova precisa inscrever de
     * novo — e a tela não pode ficar verde mentindo.
     */
    fun isConfirmed(context: Context): Boolean {
        if (!isConfigured(context)) return false
        val p = prefs(context)
        val selfId = StoatAPI.selfId ?: return false
        return p.getBoolean("confirmed", false) &&
            p.getString("subscribedSelfId", null) == selfId &&
            p.getString("endpoint", null) != null
    }

    /**
     * Conta para a qual o endpoint está inscrito. Num wake frio a
     * sessão pode não estar hidratada (StoatAPI.selfId nulo ou de uma
     * conta anterior); é este id que diz se o autor é a própria conta.
     */
    fun subscribedSelfId(context: Context): String? =
        prefs(context).getString("subscribedSelfId", null)

    /**
     * Diagnóstico discreto do último pacote: hora + resultado/motivo,
     * sem conteúdo, autor ou canal. Para a tela do relay responder
     * "chegou? notificou? por que não?" sem logcat.
     */
    fun recordDiagnostic(context: Context, code: String) {
        prefs(context).edit()
            .putLong("lastPacketAt", System.currentTimeMillis())
            .putString("lastPacketResult", code)
            .apply()
    }

    /** (hora formatada, código do resultado) ou null se nunca chegou. */
    fun lastDiagnostic(context: Context): Pair<String, String>? {
        val p = prefs(context)
        val at = p.getLong("lastPacketAt", 0L)
        val code = p.getString("lastPacketResult", null) ?: return null
        if (at <= 0L) return null
        val time = java.text.SimpleDateFormat("dd/MM HH:mm:ss", java.util.Locale.getDefault())
            .format(java.util.Date(at))
        return time to code
    }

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
    /**
     * Serializa registro e desregistro: na troca de conta, o
     * unregister do logout (assíncrono, com rede) não pode terminar
     * DEPOIS do registro da conta nova e apagar endpoint/confirmação
     * dela nem rotacionar as chaves por baixo da inscrição nova.
     */
    private val registrationMutex = Mutex()
    @Volatile private var registeredThisProcess = false

    suspend fun ensureRegistered(context: Context, fcmToken: String?): Boolean =
        registrationMutex.withLock { ensureRegisteredLocked(context, fcmToken) }

    private suspend fun ensureRegisteredLocked(context: Context, fcmToken: String?): Boolean {
        val base = relayUrl(context) ?: return false
        val selfId = StoatAPI.selfId ?: return false
        if (fcmToken.isNullOrBlank()) return false
        val p0 = prefs(context)
        // Registro no relay expira no KV (180 dias): renova a cada
        // 30 dias para qualquer instalação continuar funcionando sem
        // o usuário fazer nada, em vez de achar que está confirmado
        // para sempre apontando para um endpoint morto.
        val registeredAt = p0.getLong("registeredAt", 0L)
        val registrationFresh =
            System.currentTimeMillis() - registeredAt < 30L * 24 * 3600 * 1000
        // Atualizar o APK pode trocar o token FCM / invalidar a
        // inscrição no Stoat sem mudar nada aqui: versão nova força
        // re-registro + re-inscrição, senão a tela fica verde e a
        // notificação para de chegar a cada atualização.
        val versionCode = runCatching {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(context.packageName, 0).versionCode
        }.getOrDefault(0)
        val sameVersion = p0.getInt("registeredVersionCode", 0) == versionCode
        // Uma vez por processo re-registra/re-inscreve mesmo achando
        // que está tudo válido: atualização de APK pode matar a
        // inscrição sem mudar token/versão detectável, e abrir o
        // app tem que consertar sozinho.
        if (registrationFresh && sameVersion && registeredThisProcess &&
            p0.getBoolean("confirmed", false) &&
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
                if (endpoint == null || !registrationFresh || !sameVersion ||
                    p.getString("registeredFcmToken", null) != fcmToken
                ) {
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
                    .putInt("registeredVersionCode", versionCode)
                    .putLong("registeredAt", System.currentTimeMillis())
                    .apply()
                registeredThisProcess = true
                true
            }.onFailure {
                Logger.withTag(TAG).w { "registro no relay falhou: ${it.message}" }
            }.getOrDefault(false)
        }
    }

    /** Logout/desativar: tira a inscrição, desregistra e apaga segredos. */
    suspend fun unregister(context: Context, rotate: Boolean) =
        registrationMutex.withLock { unregisterLocked(context, rotate) }

    private suspend fun unregisterLocked(context: Context, rotate: Boolean) {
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

    // --- descriptografia Web Push (aesgcm draft + aes128gcm RFC 8291) ---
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

    private fun ecdhSecret(privatePkcs8: ByteArray, senderPoint: ByteArray): ByteArray {
        val keyFactory = KeyFactory.getInstance("EC")
        val privateKey = keyFactory.generatePrivate(PKCS8EncodedKeySpec(privatePkcs8))
        // Reconstrói a pública do remetente via X.509 sintético P-256.
        val senderPublic = keyFactory.generatePublic(
            X509EncodedKeySpec(X509_P256_PREFIX + senderPoint),
        )
        val agreement = KeyAgreement.getInstance("ECDH")
        agreement.init(privateKey)
        agreement.doPhase(senderPublic, true)
        return agreement.generateSecret()
    }

    /** Parâmetro de header tipo `salt="...";rs=4096` / `dh="...";p256ecdsa="..."`. */
    private fun headerParam(header: String?, name: String): String? {
        if (header.isNullOrBlank()) return null
        for (part in header.split(';')) {
            val eq = part.indexOf('=')
            if (eq < 0) continue
            if (part.substring(0, eq).trim().equals(name, ignoreCase = true)) {
                return part.substring(eq + 1).trim().trim('"')
            }
        }
        return null
    }

    /**
     * Descriptografa um pacote do relay escolhendo pela codificação:
     * aesgcm (draft-ietf-webpush-encryption, pushd oficial hoje; salt e
     * chave efêmera nos headers Encryption/Crypto-Key) ou aes128gcm
     * (RFC 8291; salt/chave no corpo). Sem headers, aesgcm falha —
     * pacote antigo guardado antes da correção não é recuperável.
     */
    internal fun decryptPacket(
        body: ByteArray,
        headers: JSONObject?,
        privatePkcs8: ByteArray,
        publicPoint: ByteArray,
        authSecret: ByteArray,
    ): ByteArray =
        when (headers?.optString("content-encoding")?.lowercase()) {
            "aesgcm" -> decryptAesGcm(
                body,
                salt = b64uDecode(
                    headerParam(headers.optString("encryption"), "salt")
                        ?: error("aesgcm sem salt"),
                ),
                senderPoint = b64uDecode(
                    headerParam(headers.optString("crypto-key"), "dh")
                        ?: error("aesgcm sem dh"),
                ),
                privatePkcs8, publicPoint, authSecret,
            )
            else -> decryptWebPush(body, privatePkcs8, publicPoint, authSecret)
        }

    /**
     * aesgcm do draft-ietf-webpush-encryption-04: HKDF com o segredo
     * auth ("Content-Encoding: auth"), contexto "P-256" com as duas
     * chaves públicas, AES-128-GCM registro único e padding com
     * comprimento de 2 bytes. Vetor do draft §5 ("I am the walrus")
     * conferido em teste local (mesmos passos, relay/test/).
     */
    internal fun decryptAesGcm(
        body: ByteArray,
        salt: ByteArray,
        senderPoint: ByteArray,
        privatePkcs8: ByteArray,
        publicPoint: ByteArray,
        authSecret: ByteArray,
    ): ByteArray {
        require(salt.size == 16 && senderPoint.size == 65) { "salt/dh inesperado" }
        require(body.size > 16) { "corpo curto demais" }
        val prkCombine = hmac(authSecret, ecdhSecret(privatePkcs8, senderPoint))
        val ikm = hkdfExpand(
            prkCombine,
            "Content-Encoding: auth".toByteArray(Charsets.UTF_8) + byteArrayOf(0), 32,
        )
        val context = "P-256".toByteArray(Charsets.UTF_8) + byteArrayOf(0) +
            byteArrayOf(0, publicPoint.size.toByte()) + publicPoint +
            byteArrayOf(0, senderPoint.size.toByte()) + senderPoint
        val prk = hmac(salt, ikm)
        val cek = hkdfExpand(
            prk,
            "Content-Encoding: aesgcm".toByteArray(Charsets.UTF_8) + byteArrayOf(0) + context,
            16,
        )
        val nonce = hkdfExpand(
            prk,
            "Content-Encoding: nonce".toByteArray(Charsets.UTF_8) + byteArrayOf(0) + context,
            12,
        )
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(cek, "AES"), GCMParameterSpec(128, nonce))
        val padded = cipher.doFinal(body)
        require(padded.size >= 2) { "padding ausente" }
        val padLen = ((padded[0].toInt() and 0xff) shl 8) or (padded[1].toInt() and 0xff)
        require(2 + padLen <= padded.size) { "padding inválido" }
        return padded.copyOfRange(2 + padLen, padded.size)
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

        val ecdhSecret = ecdhSecret(privatePkcs8, senderPoint)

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

    private enum class NotifyResult { POSTED, HANDLED, FAILED }

    /** Resultado + código de diagnóstico (sem conteúdo). */
    private data class NotifyOutcome(val result: NotifyResult, val code: String)

    /**
     * Wake do relay (e abertura do app): busca pacotes, descriptografa,
     * notifica (dedupe contra o websocket via RealtimeNotifier) e só
     * então confirma (ack). Pacote que falhou ao descriptografar ou
     * notificar NÃO é ackado: fica no relay para o próximo wake/abertura
     * (expira pelo TTL de 1h se for irrecuperável, como os pacotes
     * aesgcm guardados antes de o relay preservar os headers).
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
                val headers = packet.optJSONObject("headers")
                val plain = runCatching {
                    decryptPacket(
                        b64uDecode(packet.getString("body")), headers,
                        keys.privatePkcs8, keys.publicPoint, keys.authSecret,
                    )
                }.onFailure {
                    Logger.withTag(TAG).w {
                        "pacote ${headers?.optString("content-encoding")} não descriptografou; " +
                            "sem ack, tenta no próximo wake"
                    }
                    recordDiagnostic(context, "decrypt_failed")
                }.getOrNull() ?: continue
                val outcome = runCatching {
                    notifyFromPayload(context, String(plain, Charsets.UTF_8))
                }.getOrDefault(NotifyOutcome(NotifyResult.FAILED, "failed"))
                recordDiagnostic(context, outcome.code)
                // Ack só com postagem real ou descarte intencional
                // comprovado (própria conta, silenciado, duplicado já
                // postado, não-mensagem). Falha mantém o pacote no
                // relay para o próximo wake/abertura tentar de novo.
                if (outcome.result == NotifyResult.FAILED) continue
                if (packetId.isNotEmpty()) ackIds.put(packetId)
                if (outcome.result == NotifyResult.POSTED) posted++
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

    /**
     * Formatos de payload aceitos (o pushd mudou com o tempo):
     * - FCM-like: {type:"push.message", author, channel, message,
     *   author_name, body, image}
     * - Web Push antigo (aesgcm, PushNotification completo):
     *   {author:<nome>, icon, image?, body, tag, timestamp, url,
     *    message:{_id, channel, author, mentions?},
     *    channel:{channel_type, _id, name?, server?}}
     * - Web Push novo enxuto (aes128gcm): igual, sem message e com
     *   channel:{channel_type, name?}; canal vem do tag.
     * Outros tipos (pedido de amizade etc.) são consumidos sem
     * notificar, como no caminho FCM atual.
     *
     * Correção da DM que não notificava: dedupe só é MARCADO depois
     * de postar de verdade (antes, markSeenIfNew antes de permissão/
     * postagem envenenava o retry e o ack saía sem notificação);
     * autor compara com o subscribedSelfId (wake frio sem sessão);
     * DM notifica salvo silêncio explícito dela, sem exigir menção.
     */
    private suspend fun notifyFromPayload(context: Context, payload: String): NotifyOutcome {
        val data = runCatching { JSONObject(payload) }.getOrNull()
            ?: return NotifyOutcome(NotifyResult.FAILED, "invalid_payload")
        val message = data.optJSONObject("message")
        val channelObj = data.optJSONObject("channel")
        val isFcmShape = data.optString("type") == "push.message"
        val channelIdHint = when {
            isFcmShape -> data.optString("channel")
            message != null -> message.optString("channel")
            else -> data.optString("tag")
        }.takeIf { it.isNotEmpty() }
            ?: channelObj?.optString("_id")?.takeIf { it.isNotEmpty() }
        val cachedChannel = channelIdHint?.let { StoatAPI.channelCache[it] }
        val parsed = ModNotificationDecision.relayFields(
            isFcmShape = isFcmShape,
            hasMessage = message != null,
            tag = data.optString("tag").takeIf { it.isNotEmpty() },
            timestamp = data.optLong("timestamp"),
            fcmMessageId = data.optString("message"),
            fcmChannelId = data.optString("channel"),
            fcmAuthorId = data.optString("author"),
            messageId = message?.optString("_id"),
            messageChannelId = message?.optString("channel"),
            messageAuthorId = message?.optString("author"),
            channelObjectId = channelObj?.optString("_id"),
            channelType = channelObj?.optString("channel_type"),
            channelServerId = channelObj?.optString("server"),
            cachedChannelType = cachedChannel?.channelType?.value,
            cachedServerId = cachedChannel?.server,
        )
        if (!parsed.isMessage) return NotifyOutcome(NotifyResult.HANDLED, "not_message")
        val messageId = parsed.messageId
            ?: return NotifyOutcome(NotifyResult.FAILED, "invalid_payload")
        val channelId = parsed.channelId
            ?: return NotifyOutcome(NotifyResult.FAILED, "invalid_payload")
        val authorId = parsed.authorId ?: "relay-author"
        // Já postado pelo websocket: descarte comprovado, pode ack.
        if (RealtimeNotifier.isSeen(messageId)) {
            return NotifyOutcome(NotifyResult.HANDLED, "duplicate")
        }
        val selfIds = listOf(subscribedSelfId(context), StoatAPI.selfId)
        val mentions = (message?.optJSONArray("mentions") ?: data.optJSONArray("mentions"))
            ?.let { arr -> List(arr.length()) { arr.optString(it) } }
        val mentionsSelf = mentions?.any { it in selfIds } == true
        // Nível explícito só vale com os níveis sincronizados já
        // carregados; no frio, ausência não é silêncio.
        val channelLevel = if (ModNotificationSettings.levelsLoaded()) {
            ModNotificationSettings.channelLevel(channelId)
        } else {
            null
        }
        val decision = ModNotificationDecision.decide(
            authorId = parsed.authorId,
            selfIds = selfIds,
            kind = parsed.kind,
            channelLevel = channelLevel,
            serverLevel = null,
            mentionsSelf = mentionsSelf,
            unknownKindNotifies = true,
            // O pushd já aplicou os níveis; aqui só silêncio
            // explícito do canal ou própria conta descartam.
            serverAlreadyFiltered = true,
        )
        when (decision) {
            ModNotificationDecision.Outcome.DROP_SELF ->
                return NotifyOutcome(NotifyResult.HANDLED, "self")
            ModNotificationDecision.Outcome.DROP_MUTED ->
                return NotifyOutcome(NotifyResult.HANDLED, "muted")
            ModNotificationDecision.Outcome.DROP_LEVEL,
            ModNotificationDecision.Outcome.DROP_UNKNOWN ->
                return NotifyOutcome(NotifyResult.HANDLED, "level")
            ModNotificationDecision.Outcome.NOTIFY -> Unit
        }
        val authorName = message?.optJSONObject("masquerade")?.optString("name")
            ?.takeIf { it.isNotEmpty() }
            ?: data.optString("author_name").takeIf { it.isNotEmpty() }
            ?: data.optString("author").takeIf { it.isNotEmpty() && !isFcmShape }
            ?: "Unknown"
        val body = data.optString("body").ifEmpty { "(message)" }
        // icon = avatar do autor; image = anexo (no FCM, image é o avatar).
        val avatar = data.optString("icon").takeIf { it.isNotEmpty() }
            ?: data.optString("image").takeIf { it.isNotEmpty() }
        val channel = cachedChannel ?: StoatAPI.channelCache[channelId]
        val serverId = parsed.serverId
        val server = serverId?.let { StoatAPI.serverCache[it] }
        val payloadChannelName = channelObj?.optString("name")?.takeIf { it.isNotEmpty() }
        val channelType = channelObj?.optString("channel_type")
        val isDirectMessage =
            parsed.kind == ModNotificationDecision.Kind.DIRECT_MESSAGE
        val channelName = when {
            isDirectMessage -> authorName
            channel?.channelType == ChannelType.TextChannel || channelType == "TextChannel" ->
                "#${channel?.name ?: payloadChannelName ?: "channel"}"
                    .let { if (server?.name != null) "${server.name} · $it" else it }
            else -> channel?.name ?: payloadChannelName ?: authorName
        }
        // Caixa de menções: só com menção explícita no payload; sem esse
        // campo não inventamos menção (DM entra pela lista de não lidas
        // do servidor ao abrir o app).
        if (mentions != null && message != null) {
            runCatching {
                MentionInbox.recordIfRelevant(
                    messageId = messageId,
                    channelId = channelId,
                    authorId = authorId,
                    content = message.optString("content").ifEmpty { body },
                    mentions = mentions,
                    flags = null,
                    masqueradeName = null,
                )
            }
        }
        val postResult = postMessageNotification(
            context = context,
            channelId = channelId,
            messageId = messageId,
            authorId = authorId,
            authorName = authorName,
            body = body,
            image = avatar,
            channelName = channelName,
            isGroupConversation = !isDirectMessage,
            conversationIconUrl = avatar,
            conversationFallbackName = server?.name ?: channelName,
            // Avatar do autor (icon do payload): cache/fallback
            // imediato, foto atualiza a notificação depois — nunca
            // segura a notificação esperando download.
            allowNetworkImages = true,
        )
        return when (postResult) {
            ModPostResult.POSTED -> {
                // Dedupe só agora, com a notificação postada.
                RealtimeNotifier.markSeen(messageId)
                NotifyOutcome(NotifyResult.POSTED, "posted")
            }
            ModPostResult.NO_PERMISSION ->
                NotifyOutcome(NotifyResult.FAILED, "no_permission")
            ModPostResult.CHANNEL_BLOCKED ->
                NotifyOutcome(NotifyResult.FAILED, "channel_blocked")
            ModPostResult.FAILED ->
                NotifyOutcome(NotifyResult.FAILED, "failed")
        }
    }
}

package com.pocketlink.host.crypto

import android.content.Context
import android.os.Build
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

data class DerivedPairKeys(
    val roomId: String,
    val workerToken: ByteArray,
    val workerTokenB64Url: String,
    val sigE2eeKey: ByteArray,
    val dcAuthKey: ByteArray
)

data class E2eePayload(
    val ivB64Url: String,
    val ctB64Url: String
)

data class HostIdentity(
    val deviceId: String,
    val pairSecretB64Url: String,
    val deviceName: String,
    val signalingUrl: String,
    val accessPasscode: String
)

object PairCrypto {
    private val rng = SecureRandom()
    private val b64UrlEncoder = Base64.getUrlEncoder().withoutPadding()
    private val b64UrlDecoder = Base64.getUrlDecoder()

    fun randomBytes(size: Int): ByteArray = ByteArray(size).also { rng.nextBytes(it) }

    fun randomHex(byteCount: Int): String = hexEncode(randomBytes(byteCount))

    fun base64UrlEncode(bytes: ByteArray): String = b64UrlEncoder.encodeToString(bytes)

    fun base64UrlDecode(text: String): ByteArray = b64UrlDecoder.decode(text)

    fun hexEncode(bytes: ByteArray): String = buildString(bytes.size * 2) {
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            append("0123456789abcdef"[v ushr 4])
            append("0123456789abcdef"[v and 0x0F])
        }
    }

    fun constantTimeEquals(a: ByteArray, b: ByteArray): Boolean = MessageDigest.isEqual(a, b)

    fun hmacSha256(key: ByteArray, message: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(message)
    }

    /**
     * Single-block RFC 5869 HKDF-SHA256 (32-byte output).
     * Bit-for-bit identical to signaling-worker (TypeScript) and iOS (Swift CryptoKit).
     */
    fun hkdfDerive32(ikm: ByteArray, saltUtf8: String, infoUtf8: String): ByteArray {
        val prk = hmacSha256(saltUtf8.toByteArray(StandardCharsets.UTF_8), ikm)
        val infoBytes = infoUtf8.toByteArray(StandardCharsets.UTF_8)
        val expandInput = ByteArray(infoBytes.size + 1)
        System.arraycopy(infoBytes, 0, expandInput, 0, infoBytes.size)
        expandInput[infoBytes.size] = 0x01
        return hmacSha256(prk, expandInput)
    }

    fun derivePairKeys(pairSecretB64Url: String, deviceIdHex: String): DerivedPairKeys {
        val ikm = base64UrlDecode(pairSecretB64Url)
        require(ikm.size == 32) { "pairSecret must decode to 32 bytes" }
        val roomRaw = hkdfDerive32(ikm, deviceIdHex, "pl:v1:room-id")
        val workerToken = hkdfDerive32(ikm, deviceIdHex, "pl:v1:worker-auth")
        val sigE2eeKey = hkdfDerive32(ikm, deviceIdHex, "pl:v1:sig-e2ee")
        val dcAuthKey = hkdfDerive32(ikm, deviceIdHex, "pl:v1:dc-auth")
        return DerivedPairKeys(
            roomId = hexEncode(roomRaw.copyOfRange(0, 16)),
            workerToken = workerToken,
            workerTokenB64Url = base64UrlEncode(workerToken),
            sigE2eeKey = sigE2eeKey,
            dcAuthKey = dcAuthKey
        )
    }

    fun signWorkerRequest(
        workerToken: ByteArray,
        action: String,
        roomId: String,
        role: String,
        tsSec: Long,
        nonce: String
    ): String {
        val payload = "$action|$roomId|$role|$tsSec|$nonce"
        val mac = hmacSha256(workerToken, payload.toByteArray(StandardCharsets.UTF_8))
        return base64UrlEncode(mac)
    }

    fun encryptSignaling(
        sigE2eeKey: ByteArray,
        roomId: String,
        sessionId: String,
        plaintextUtf8: String
    ): E2eePayload {
        val iv = randomBytes(12)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(sigE2eeKey, "AES"), GCMParameterSpec(128, iv))
        cipher.updateAAD("$roomId|$sessionId".toByteArray(StandardCharsets.UTF_8))
        val ct = cipher.doFinal(plaintextUtf8.toByteArray(StandardCharsets.UTF_8))
        return E2eePayload(
            ivB64Url = base64UrlEncode(iv),
            ctB64Url = base64UrlEncode(ct)
        )
    }

    fun decryptSignaling(
        sigE2eeKey: ByteArray,
        roomId: String,
        sessionId: String,
        ivB64Url: String,
        ctB64Url: String
    ): String {
        val iv = base64UrlDecode(ivB64Url)
        val ct = base64UrlDecode(ctB64Url)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(sigE2eeKey, "AES"), GCMParameterSpec(128, iv))
        cipher.updateAAD("$roomId|$sessionId".toByteArray(StandardCharsets.UTF_8))
        val plain = cipher.doFinal(ct)
        return String(plain, StandardCharsets.UTF_8)
    }

    fun computeDcAuthMac(dcAuthKey: ByteArray, firstNonce: String, secondNonce: String): String {
        val mac = hmacSha256(dcAuthKey, "$firstNonce|$secondNonce".toByteArray(StandardCharsets.UTF_8))
        return base64UrlEncode(mac)
    }

    fun buildPairingUri(identity: HostIdentity): String {
        fun enc(v: String): String = URLEncoder.encode(v, "UTF-8").replace("+", "%20")
        val cleanUrl = identity.signalingUrl.trim().trimEnd('/')
        val sb = StringBuilder()
            .append("pocketlink://pair?v=1")
            .append("&u=").append(enc(cleanUrl))
            .append("&d=").append(identity.deviceId)
            .append("&k=").append(identity.pairSecretB64Url)
            .append("&n=").append(enc(identity.deviceName))
        if (identity.accessPasscode.isNotEmpty()) {
            sb.append("&p=").append(enc(identity.accessPasscode))
        }
        return sb.toString()
    }
}

class HostConfigStore(context: Context) {
    private val prefs = context.getSharedPreferences("pocketlink_host_prefs", Context.MODE_PRIVATE)

    fun loadOrCreateIdentity(): HostIdentity {
        var deviceId = prefs.getString("device_id", null)
        var pairSecret = prefs.getString("pair_secret", null)
        if (deviceId.isNullOrBlank() || pairSecret.isNullOrBlank()) {
            deviceId = PairCrypto.randomHex(16)
            pairSecret = PairCrypto.base64UrlEncode(PairCrypto.randomBytes(32))
            prefs.edit()
                .putString("device_id", deviceId)
                .putString("pair_secret", pairSecret)
                .apply()
        }
        val defaultName = listOf(Build.BRAND, Build.MODEL)
            .filter { it.isNotBlank() }
            .distinct()
            .joinToString(" ")
            .ifBlank { "Android Phone" }

        return HostIdentity(
            deviceId = deviceId,
            pairSecretB64Url = pairSecret,
            deviceName = prefs.getString("device_name", defaultName) ?: defaultName,
            signalingUrl = prefs.getString("signaling_url", "") ?: "",
            accessPasscode = prefs.getString("access_passcode", "") ?: ""
        )
    }

    fun resetPairingSecret(): HostIdentity {
        val newDeviceId = PairCrypto.randomHex(16)
        val newSecret = PairCrypto.base64UrlEncode(PairCrypto.randomBytes(32))
        prefs.edit()
            .putString("device_id", newDeviceId)
            .putString("pair_secret", newSecret)
            .apply()
        return loadOrCreateIdentity()
    }

    fun updateSettings(
        signalingUrl: String,
        accessPasscode: String,
        deviceName: String,
        maxSize: Int,
        bitrate: Int,
        maxFps: Int,
        notificationSyncEnabled: Boolean
    ) {
        prefs.edit()
            .putString("signaling_url", signalingUrl.trim().trimEnd('/'))
            .putString("access_passcode", accessPasscode.trim())
            .putString("device_name", deviceName.trim())
            .putInt("video_max_size", maxSize)
            .putInt("video_bitrate", bitrate)
            .putInt("video_max_fps", maxFps)
            .putBoolean("notif_sync_enabled", notificationSyncEnabled)
            .apply()
    }

    fun getVideoMaxSize(): Int = prefs.getInt("video_max_size", 1080)
    fun getVideoBitrate(): Int = prefs.getInt("video_bitrate", 4_000_000)
    fun getVideoMaxFps(): Int = prefs.getInt("video_max_fps", 60)
    fun isNotificationSyncEnabled(): Boolean = prefs.getBoolean("notif_sync_enabled", false)
    fun getPreferredBackend(): String = prefs.getString("preferred_backend", "auto") ?: "auto"
    fun setPreferredBackend(mode: String) {
        prefs.edit().putString("preferred_backend", mode).apply()
    }
    fun isOnboardingCompleted(): Boolean = prefs.getBoolean("onboarding_completed", false)
    fun setOnboardingCompleted(done: Boolean) {
        prefs.edit().putBoolean("onboarding_completed", done).apply()
    }
    fun setNotificationSyncEnabled(enabled: Boolean) {
        prefs.edit().putBoolean("notif_sync_enabled", enabled).apply()
    }
    fun getThemeMode(): String = prefs.getString("theme_mode", "system") ?: "system"
    fun setThemeMode(mode: String) {
        prefs.edit().putString("theme_mode", mode).apply()
    }
    fun getLanguageMode(): String = prefs.getString("language_mode", "system") ?: "system"
    fun setLanguageMode(mode: String) {
        prefs.edit().putString("language_mode", mode).apply()
    }
}

package com.pocketlink.host.crypto

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.util.Arrays
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class AutoUnlockStatus(
    val enabled: Boolean = false,
    val hasPin: Boolean = false,
    val stealthScreenOff: Boolean = true
) {
    val ready: Boolean get() = enabled && hasPin
}

object AutoUnlockPinValidator {
    const val MIN_LENGTH = 4
    const val MAX_LENGTH = 16

    fun validate(raw: String): String? {
        if (raw.length < MIN_LENGTH || raw.length > MAX_LENGTH) {
            return "锁屏密码长度需为 $MIN_LENGTH 至 $MAX_LENGTH 位"
        }
        if (raw.any { it.code !in 0x21..0x7E }) {
            return "仅支持数字、字母及常见英文符号，不含空格"
        }
        return null
    }
}

/**
 * Hardware-backed local vault for the Android lock-screen credential.
 * Encrypted at rest with AndroidKeyStore AES-256-GCM; never transmitted over the network,
 * never logged, and wiped from temporary buffers immediately after use.
 */
class AutoUnlockVault(context: Context) {
    companion object {
        private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        private const val KEY_ALIAS = "pocketlink_auto_unlock_v1"
        private const val PREFS_NAME = "pocketlink_auto_unlock_vault"
        private const val KEY_ENABLED = "enabled"
        private const val KEY_STEALTH_SCREEN_OFF = "stealth_screen_off"
        private const val KEY_IV = "iv"
        private const val KEY_CIPHERTEXT = "ct"
        private const val GCM_TAG_BITS = 128
    }

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val lock = Any()
    @Volatile
    private var keyConfirmed = false
    private val _status = MutableStateFlow(readStatusLocked())
    val status: StateFlow<AutoUnlockStatus> = _status.asStateFlow()

    fun isEnabled(): Boolean = synchronized(lock) { prefs.getBoolean(KEY_ENABLED, false) }

    fun hasPin(): Boolean = synchronized(lock) { hasValidStoredBlobLocked() }

    fun isReady(): Boolean = synchronized(lock) { readStatusLocked().ready }

    fun isStealthScreenOff(): Boolean = synchronized(lock) {
        prefs.getBoolean(KEY_STEALTH_SCREEN_OFF, true)
    }

    fun setStealthScreenOff(enabled: Boolean) {
        synchronized(lock) {
            prefs.edit().putBoolean(KEY_STEALTH_SCREEN_OFF, enabled).apply()
            _status.value = readStatusLocked()
        }
    }

    fun setEnabled(enabled: Boolean) {
        synchronized(lock) {
            val effective = enabled && hasValidStoredBlobLocked()
            prefs.edit().putBoolean(KEY_ENABLED, effective).apply()
            _status.value = readStatusLocked()
        }
    }

    fun savePin(pin: CharArray): Boolean = synchronized(lock) {
        val raw = String(pin)
        if (AutoUnlockPinValidator.validate(raw) != null) {
            Arrays.fill(pin, '\u0000')
            return false
        }
        val plainBytes = encodeCharsUtf8(pin)
        try {
            val secretKey = recreateUnlockedSafeKey()
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, secretKey)
            val iv = cipher.iv
            val encrypted = cipher.doFinal(plainBytes)
            prefs.edit()
                .putString(KEY_IV, Base64.encodeToString(iv, Base64.NO_WRAP))
                .putString(KEY_CIPHERTEXT, Base64.encodeToString(encrypted, Base64.NO_WRAP))
                .putBoolean(KEY_ENABLED, true)
                .apply()
            keyConfirmed = true
            _status.value = readStatusLocked()
            true
        } catch (_: Exception) {
            false
        } finally {
            Arrays.fill(plainBytes, 0.toByte())
            Arrays.fill(pin, '\u0000')
        }
    }

    fun clearPin() {
        synchronized(lock) {
            prefs.edit()
                .remove(KEY_IV)
                .remove(KEY_CIPHERTEXT)
                .putBoolean(KEY_ENABLED, false)
                .apply()
            _status.value = readStatusLocked()
        }
    }

    fun <T> withDecryptedPin(block: (CharArray) -> T): T? {
        val encryptedPair = synchronized(lock) {
            if (!prefs.getBoolean(KEY_ENABLED, false)) return null
            val ivB64 = prefs.getString(KEY_IV, null) ?: return null
            val ctB64 = prefs.getString(KEY_CIPHERTEXT, null) ?: return null
            ivB64 to ctB64
        }
        var plainBytes: ByteArray? = null
        var pinChars: CharArray? = null
        return try {
            val secretKey = loadExistingKey() ?: return null
            val iv = Base64.decode(encryptedPair.first, Base64.NO_WRAP)
            val ciphertext = Base64.decode(encryptedPair.second, Base64.NO_WRAP)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_BITS, iv))
            plainBytes = cipher.doFinal(ciphertext)
            pinChars = decodeUtf8ToChars(plainBytes)
            block(pinChars)
        } catch (_: Exception) {
            null
        } finally {
            plainBytes?.let { Arrays.fill(it, 0.toByte()) }
            pinChars?.let { Arrays.fill(it, '\u0000') }
        }
    }

    private fun readStatusLocked(): AutoUnlockStatus {
        val has = hasValidStoredBlobLocked()
        val enabled = has && prefs.getBoolean(KEY_ENABLED, false)
        val stealth = prefs.getBoolean(KEY_STEALTH_SCREEN_OFF, true)
        return AutoUnlockStatus(enabled = enabled, hasPin = has, stealthScreenOff = stealth)
    }

    private fun hasValidStoredBlobLocked(): Boolean {
        val hasBlob = !prefs.getString(KEY_IV, null).isNullOrBlank() &&
            !prefs.getString(KEY_CIPHERTEXT, null).isNullOrBlank()
        if (!hasBlob) return false
        if (keyConfirmed) return true
        val exists = runCatching { loadExistingKey() != null }.getOrDefault(false)
        if (exists) keyConfirmed = true
        // Avoid falsely reporting unconfigured if an OEM KeyMint momentarily rejects queries while locked.
        return exists || hasBlob
    }

    private fun loadExistingKey(): SecretKey? {
        val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        return ks.getKey(KEY_ALIAS, null) as? SecretKey
    }

    private fun recreateUnlockedSafeKey(): SecretKey {
        runCatching {
            val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
            if (ks.containsAlias(KEY_ALIAS)) ks.deleteEntry(KEY_ALIAS)
        }
        return getOrCreateKey()
    }

    private fun getOrCreateKey(): SecretKey {
        loadExistingKey()?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .setUserAuthenticationRequired(false)
            .setUnlockedDeviceRequired(false)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    private fun encodeCharsUtf8(chars: CharArray): ByteArray {
        val bb = StandardCharsets.UTF_8.encode(CharBuffer.wrap(chars))
        val out = ByteArray(bb.remaining())
        bb.get(out)
        if (bb.hasArray()) Arrays.fill(bb.array(), 0.toByte())
        return out
    }

    private fun decodeUtf8ToChars(bytes: ByteArray): CharArray {
        val cb = StandardCharsets.UTF_8.decode(ByteBuffer.wrap(bytes))
        val out = CharArray(cb.remaining())
        cb.get(out)
        if (cb.hasArray()) Arrays.fill(cb.array(), '\u0000')
        return out
    }
}

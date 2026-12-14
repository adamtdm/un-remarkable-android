package com.unremarkable.android.storage

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.unremarkable.android.companion.CompanionConfigStore
import com.unremarkable.core.cloud.TokenStorage
import com.unremarkable.core.model.AuthTokens
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class AndroidTokenStorage(context: Context) : TokenStorage, CompanionConfigStore {
    private val prefs = context.getSharedPreferences("rm_auth_prefs", Context.MODE_PRIVATE)
    private val companionPrefs = context.getSharedPreferences("rm_companion_auth_prefs", Context.MODE_PRIVATE)

    override fun loadTokens(): AuthTokens {
        val rawDevToken = prefs.getString(KEY_DEVICE_TOKEN, "").orEmpty()
        val rawUserToken = prefs.getString(KEY_USER_TOKEN, "").orEmpty()
        val devId = prefs.getString(KEY_DEVICE_ID, "").orEmpty()

        var needsMigration = false
        val devToken = decodeToken(rawDevToken) { needsMigration = true }
        val userToken = decodeToken(rawUserToken) { needsMigration = true }

        val tokens = AuthTokens(
            deviceToken = devToken,
            userToken = userToken,
            deviceId = devId
        )
        if (needsMigration) {
            // Transparently re-save legacy plaintext tokens using Keystore encryption
            saveTokens(tokens)
        }
        return tokens
    }

    override fun saveTokens(tokens: AuthTokens) {
        prefs.edit()
            .putString(KEY_DEVICE_TOKEN, encryptToken(tokens.deviceToken))
            .putString(KEY_USER_TOKEN, encryptToken(tokens.userToken))
            .putString(KEY_DEVICE_ID, tokens.deviceId)
            .apply()
    }

    override fun clearTokens() {
        prefs.edit().clear().apply()
    }

    override val companionUrl: String
        get() = companionPrefs.getString("url", "").orEmpty()

    override fun loadCompanionToken(): String =
        decryptToken(companionPrefs.getString(KEY_COMPANION_TOKEN, "").orEmpty())

    override fun saveCompanion(url: String, token: String): Boolean {
        // Keep the URL and its credential together. Never persist a plaintext companion token.
        val encrypted = if (token.isEmpty()) "" else encryptWithKeystore(token) ?: return false
        companionPrefs.edit().putString("url", url).putString(KEY_COMPANION_TOKEN, encrypted).apply()
        return true
    }

    private fun decodeToken(raw: String, onLegacyPlaintext: () -> Unit): String {
        if (raw.isEmpty()) return ""
        if (!raw.startsWith(ENC_PREFIX)) {
            onLegacyPlaintext()
            return raw
        }
        return decryptToken(raw)
    }

    private fun encryptToken(plaintext: String): String {
        if (plaintext.isEmpty()) return ""
        return encryptWithKeystore(plaintext) ?: plaintext
    }

    private fun encryptWithKeystore(plaintext: String): String? {
        return try {
            val key = getOrCreateSecretKey() ?: return null
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key)
            val iv = cipher.iv
            val ciphertext = cipher.doFinal(plaintext.toByteArray(StandardCharsets.UTF_8))
            val combined = ByteArray(iv.size + ciphertext.size)
            System.arraycopy(iv, 0, combined, 0, iv.size)
            System.arraycopy(ciphertext, 0, combined, iv.size, ciphertext.size)
            ENC_PREFIX + Base64.encodeToString(combined, Base64.NO_WRAP)
        } catch (_: Exception) {
            null
        }
    }

    private fun decryptToken(encoded: String): String {
        if (encoded.isEmpty()) return ""
        return try {
            val key = getOrCreateSecretKey() ?: return ""
            val payload = encoded.removePrefix(ENC_PREFIX)
            val combined = Base64.decode(payload, Base64.NO_WRAP)
            if (combined.size <= GCM_IV_LENGTH) return ""
            val iv = combined.copyOfRange(0, GCM_IV_LENGTH)
            val ciphertext = combined.copyOfRange(GCM_IV_LENGTH, combined.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            val plaintext = cipher.doFinal(ciphertext)
            String(plaintext, StandardCharsets.UTF_8)
        } catch (_: Exception) {
            ""
        }
    }

    private fun getOrCreateSecretKey(): SecretKey? {
        return try {
            val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
            val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
            if (existing != null) return existing

            val keyGenerator = KeyGenerator.getInstance(
                KeyProperties.KEY_ALGORITHM_AES,
                KEYSTORE_PROVIDER
            )
            val spec = KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
            keyGenerator.init(spec)
            keyGenerator.generateKey()
        } catch (_: Exception) {
            null
        }
    }

    companion object {
        private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        private const val KEY_ALIAS = "unremarkable_auth_key_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val ENC_PREFIX = "enc:"
        private const val GCM_IV_LENGTH = 12
        private const val GCM_TAG_BITS = 128

        private const val KEY_DEVICE_TOKEN = "device_token"
        private const val KEY_USER_TOKEN = "user_token"
        private const val KEY_DEVICE_ID = "device_id"
        private const val KEY_COMPANION_TOKEN = "companion_api_token"
    }
}

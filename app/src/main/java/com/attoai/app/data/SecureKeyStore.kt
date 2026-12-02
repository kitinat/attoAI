package com.attoai.app.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.attoai.app.BuildConfig
import com.attoai.app.core.ApiKeyResolutionPolicy
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class SecureKeyStore(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun saveApiKey(rawKey: String) {
        val trimmed = rawKey.trim()
        if (trimmed.isEmpty()) {
            clearApiKey()
            return
        }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(trimmed.toByteArray(Charsets.UTF_8))
        val packed = ByteArray(1 + iv.size + ciphertext.size).apply {
            this[0] = iv.size.toByte()
            System.arraycopy(iv, 0, this, 1, iv.size)
            System.arraycopy(ciphertext, 0, this, 1 + iv.size, ciphertext.size)
        }
        prefs.edit()
            .putString(KEY_GEMINI, Base64.encodeToString(packed, Base64.NO_WRAP))
            .putBoolean(KEY_USER_CLEARED, false)
            .apply()
    }

    private fun loadStoredUserKey(): String? {
        val encoded = prefs.getString(KEY_GEMINI, null) ?: return null
        return runCatching {
            val packed = Base64.decode(encoded, Base64.NO_WRAP)
            val ivLen = packed[0].toInt() and 0xFF
            val iv = packed.copyOfRange(1, 1 + ivLen)
            val ciphertext = packed.copyOfRange(1 + ivLen, packed.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
            String(cipher.doFinal(ciphertext), Charsets.UTF_8)
        }.getOrNull()
    }

    private fun resolveActive(): ApiKeyResolutionPolicy.ResolvedKey =
        ApiKeyResolutionPolicy.resolve(
            storedUserKey = loadStoredUserKey(),
            userExplicitlyCleared = prefs.getBoolean(KEY_USER_CLEARED, false),
            isDebugBuild = BuildConfig.DEBUG,
            debugBuildKey = BuildConfig.DEBUG_GEMINI_API_KEY
        )

    fun loadApiKey(): String? = resolveActive().key

    fun hasApiKey(): Boolean = !loadApiKey().isNullOrBlank()

    fun maskedHint(): String = ApiKeyResolutionPolicy.maskedHint(resolveActive())

    fun clearApiKey() {
        prefs.edit()
            .remove(KEY_GEMINI)
            .putBoolean(KEY_USER_CLEARED, true)
            .apply()
    }

    private fun getOrCreateKey(): SecretKey {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (ks.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        gen.init(spec)
        return gen.generateKey()
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "attoai_gemini_key_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val PREFS_NAME = "attoai_secure_prefs"
        private const val KEY_GEMINI = "gemini_api_key_gcm"
        private const val KEY_USER_CLEARED = "gemini_api_key_user_cleared"
    }
}

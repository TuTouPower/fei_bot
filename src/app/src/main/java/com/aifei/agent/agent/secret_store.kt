package com.aifei.agent.agent

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Log
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Abstraction so persistence tests can run on the JVM without a device keystore. */
internal interface SecretStore {
    fun read(key: String): String?
    fun write(key: String, value: String)
}

/** AES-GCM framing, kept pure so the JVM tests exercise the real cipher logic. */
internal object AesGcmCodec {
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128

    fun encrypt(key: SecretKey, plain: String): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val iv = cipher.iv
        val encrypted = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        val payload = ByteArray(iv.size + encrypted.size)
        System.arraycopy(iv, 0, payload, 0, iv.size)
        System.arraycopy(encrypted, 0, payload, iv.size, encrypted.size)
        return payload
    }

    fun decrypt(key: SecretKey, payload: ByteArray): String? {
        if (payload.size <= IV_BYTES) return null
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, payload.copyOfRange(0, IV_BYTES)))
            String(cipher.doFinal(payload.copyOfRange(IV_BYTES, payload.size)), Charsets.UTF_8)
        } catch (_: Exception) {
            null
        }
    }
}

/** AES-GCM with a hardware-backed Android Keystore key; only ciphertext hits SharedPreferences. */
internal class AndroidKeystoreSecretStore(context: Context) : SecretStore {
    private val prefs: SharedPreferences = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val keyStore: KeyStore by lazy { KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) } }

    override fun read(key: String): String? {
        val encoded = prefs.getString(key, null) ?: return null
        return try {
            AesGcmCodec.decrypt(secretKey(), Base64.getDecoder().decode(encoded))
        } catch (e: Exception) {
            Log.w(TAG, "读取加密配置失败：${e.javaClass.simpleName}")
            null
        }
    }

    override fun write(key: String, value: String) {
        val payload = AesGcmCodec.encrypt(secretKey(), value)
        prefs.edit().putString(key, Base64.getEncoder().encodeToString(payload)).apply()
    }

    private fun secretKey(): SecretKey {
        if (!keyStore.containsAlias(ALIAS)) {
            val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
            generator.init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build()
            )
            generator.generateKey()
        }
        return keyStore.getKey(ALIAS, null) as SecretKey
    }

    private companion object {
        const val PREFS = "local_agent_secrets"
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val ALIAS = "aifei_local_agent_key"
        const val TAG = "LocalAgentSecrets"
    }
}

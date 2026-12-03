package com.aifei.agent.agent

import java.security.SecureRandom
import java.util.Base64
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import org.json.JSONObject

/** Portable encrypted backup, independent of the device-bound Android Keystore key. */
internal object AgentBackup {
    const val MAX_BYTES = 16L * 1024 * 1024
    const val MIN_PASSPHRASE_LENGTH = 12
    private const val FORMAT = "aifei-agent-backup-v1"
    private const val SALT_BYTES = 16
    private const val ITERATIONS = 600_000

    fun seal(state: String, passphrase: CharArray): String {
        require(passphrase.size >= MIN_PASSPHRASE_LENGTH) { "备份口令至少需要 12 个字符" }
        val salt = ByteArray(SALT_BYTES).also(SecureRandom()::nextBytes)
        val encoder = Base64.getEncoder()
        val cipher = AesGcmCodec.encrypt(deriveKey(passphrase, salt), state)
        return JSONObject()
            .put("format", FORMAT)
            .put("salt", encoder.encodeToString(salt))
            .put("payload", encoder.encodeToString(cipher))
            .toString()
            .also { require(it.length <= MAX_BYTES) { "备份文件超限" } }
    }

    fun open(backup: String, passphrase: CharArray): String {
        require(backup.length <= MAX_BYTES) { "备份文件超限" }
        val json = JSONObject(backup)
        require(json.getString("format") == FORMAT) { "无法识别备份格式" }
        val decoder = Base64.getDecoder()
        val salt = decoder.decode(json.getString("salt"))
        require(salt.size == SALT_BYTES) { "备份文件损坏" }
        return requireNotNull(AesGcmCodec.decrypt(
            deriveKey(passphrase, salt),
            decoder.decode(json.getString("payload")),
        )) { "备份口令错误或文件已损坏" }
    }

    private fun deriveKey(passphrase: CharArray, salt: ByteArray): SecretKey {
        val parameters = PBEKeySpec(passphrase, salt, ITERATIONS, 256)
        try {
            val bytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(parameters).encoded
            try {
                return SecretKeySpec(bytes, "AES")
            } finally {
                bytes.fill(0)
            }
        } finally {
            parameters.clearPassword()
        }
    }
}

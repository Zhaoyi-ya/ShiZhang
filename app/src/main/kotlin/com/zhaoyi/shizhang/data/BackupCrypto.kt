package com.zhaoyi.shizhang.data

import android.util.Base64
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * 备份文件加密：PBKDF2WithHmacSHA256 派生密钥 + AES-256-GCM。
 *
 * 密钥完全来自用户口令，不依赖设备 Keystore —— 换机、刷机、清库后，
 * 只要有口令就能解开已经上传的密文备份。
 *
 * 密文格式（Base64 后写文件）：
 *   "MENC"(4) + salt(16) + iv(12) + ciphertext(含 GCM 16 字节 tag)
 */
object BackupCrypto {
    private const val MAGIC = "MENC"
    private const val SALT_LEN = 16
    private const val IV_LEN = 12
    private const val ITERATIONS = 120_000
    private const val KEY_BITS = 256
    private const val TAG_BITS = 128

    /** 加密备份的文件后缀（区别于明文 .json） */
    const val SUFFIX = ".json.enc"

    fun encrypt(plain: String, password: String): String {
        val salt = ByteArray(SALT_LEN).also { SecureRandom().nextBytes(it) }
        val iv = ByteArray(IV_LEN).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, deriveKey(password, salt), GCMParameterSpec(TAG_BITS, iv))
        val cipherText = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))

        val raw = ByteArray(MAGIC.length + SALT_LEN + IV_LEN + cipherText.size)
        MAGIC.toByteArray(Charsets.US_ASCII).copyInto(raw, 0)
        salt.copyInto(raw, MAGIC.length)
        iv.copyInto(raw, MAGIC.length + SALT_LEN)
        cipherText.copyInto(raw, MAGIC.length + SALT_LEN + IV_LEN)
        return Base64.encodeToString(raw, Base64.NO_WRAP)
    }

    fun decrypt(text: String, password: String): String {
        val raw = Base64.decode(text.trim(), Base64.DEFAULT)
        require(raw.size > MAGIC.length + SALT_LEN + IV_LEN) { "备份内容不完整" }
        require(String(raw, 0, MAGIC.length, Charsets.US_ASCII) == MAGIC) { "不是加密备份" }
        val salt = raw.copyOfRange(MAGIC.length, MAGIC.length + SALT_LEN)
        val iv = raw.copyOfRange(MAGIC.length + SALT_LEN, MAGIC.length + SALT_LEN + IV_LEN)
        val cipherText = raw.copyOfRange(MAGIC.length + SALT_LEN + IV_LEN, raw.size)

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, deriveKey(password, salt), GCMParameterSpec(TAG_BITS, iv))
        return String(cipher.doFinal(cipherText), Charsets.UTF_8)
    }

    private fun deriveKey(password: String, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(password.toCharArray(), salt, ITERATIONS, KEY_BITS)
        val key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        return SecretKeySpec(key, "AES")
    }
}

package com.zhaoyi.shizhang

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Field names and file names are authenticated to prevent swapping ciphertexts. */
class SecurePrefs private constructor(
    private val context: Context,
    private val file: String,
    private val raw: SharedPreferences,
) : SharedPreferences by raw {
    companion object {
        const val KEY_ERROR = "无法访问本机密钥，原配置已保留。请恢复原密钥环境（含 OMK 托管状态）并重启拾账"
        private var warnedAt = -60_000L
        private const val PREFIX = "ks1:"
        private const val ALIAS = "shizhang.credentials.v1"
        private val stores = mutableMapOf<String, SecurePrefs>()
        private val fields = setOf("api_key", "api_url", "session", "webdav_password",
            "webdav_encrypt_password", "webdav_url", "webdav_user", "webdav_dir",
            "webdav_last_sync_url", "webdav_auto_backup_failure")
        @Synchronized fun open(ctx: Context, file: String): SecurePrefs =
            stores.getOrPut(file) {
                val app = ctx.applicationContext
                SecurePrefs(app, file, app.getSharedPreferences(file, Context.MODE_PRIVATE))
            }

        fun dropCaches() {
            val current = synchronized(this) { stores.values.toList() }
            current.forEach { it.cache.clear() }
        }

        @Synchronized private fun key(create: Boolean): SecretKey {
            val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
            check(create && !store.containsAlias(ALIAS))
            val spec = KeyGenParameterSpec.Builder(ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build()
            return KeyGenerator.getInstance("AES", "AndroidKeyStore").apply { init(spec) }.generateKey()
        }
    }

    // Only reuse a value while the corresponding ciphertext is unchanged.
    private class Entry(val ciphertext: String, val plain: String)
    private val cache = java.util.concurrent.ConcurrentHashMap<String, Entry>()
    private val handler = Handler(Looper.getMainLooper())
    private val expire = Runnable { cache.clear() }

    private fun cacheValue(name: String, ciphertext: String, value: String) {
        cache[name] = Entry(ciphertext, value)
        handler.removeCallbacks(expire)
        handler.postDelayed(expire, 300_000L)
    }

    private val failed = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    fun locked() = failed.isNotEmpty()
    @Synchronized private fun warn(name: String) {
        if (failed.add(name)) Handler(Looper.getMainLooper()).post {
            val now = android.os.SystemClock.elapsedRealtime()
            if (now - warnedAt >= 60_000L) {
                warnedAt = now
                Toast.makeText(context, KEY_ERROR, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun seal(name: String, value: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key(true))
        cipher.updateAAD("$file:$name".toByteArray())
        check(cipher.iv.size == 12)
        return PREFIX + Base64.getEncoder().encodeToString(cipher.iv + cipher.doFinal(value.toByteArray()))
    }

    override fun getString(key: String?, defValue: String?): String? {
        if (key == null || key !in fields) return raw.getString(key, defValue)
        return readSecret(key, defValue)
    }

    @Synchronized private fun readSecret(key: String, defValue: String?): String? {
        val stored = raw.getString(key, null) ?: return defValue
        if (stored.isEmpty()) return stored
        cache[key]?.takeIf { it.ciphertext == stored }?.let { return it.plain }
        return try {
            val value = if (!stored.startsWith(PREFIX)) {
                // Replace a legacy value only after encryption succeeds.
                raw.edit().putString(key, seal(key, stored)).apply()
                stored
            } else {
                val bytes = Base64.getDecoder().decode(stored.removePrefix(PREFIX))
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.DECRYPT_MODE, Companion.key(false), GCMParameterSpec(128, bytes, 0, 12))
                cipher.updateAAD("$file:$key".toByteArray())
                cipher.doFinal(bytes, 12, bytes.size - 12).toString(Charsets.UTF_8)
            }
            raw.getString(key, null)?.let { cacheValue(key, it, value) }
            failed.remove(key)
            value
        } catch (_: Exception) {
            warn(key)
            defValue
        }
    }

    @Synchronized override fun getAll(): MutableMap<String, *> = raw.all.toMutableMap<String, Any?>().apply {
        for (name in fields) if (containsKey(name)) this[name] = getString(name, null)
    }

    override fun edit(): SharedPreferences.Editor {
        val delegate = raw.edit()
        return object : SharedPreferences.Editor by delegate {
            val changes = mutableMapOf<String, String?>()
            override fun putString(key: String?, value: String?) = this.apply {
                if (key != null && key in fields) changes[key] = value else delegate.putString(key, value)
            }
            override fun putBoolean(key: String?, value: Boolean) = this.apply { delegate.putBoolean(key, value) }
            override fun putInt(key: String?, value: Int) = this.apply { delegate.putInt(key, value) }
            override fun putLong(key: String?, value: Long) = this.apply { delegate.putLong(key, value) }
            override fun putFloat(key: String?, value: Float) = this.apply { delegate.putFloat(key, value) }
            override fun putStringSet(key: String?, values: MutableSet<String>?) = this.apply { delegate.putStringSet(key, values) }
            override fun remove(key: String?) = this.apply { changes.remove(key); delegate.remove(key) }
            override fun clear() = this.apply { changes.clear(); delegate.clear() }
            private fun save(sync: Boolean): Boolean = synchronized(this@SecurePrefs) {
                for ((name, value) in changes) {
                    try {
                        delegate.putString(name, if (value.isNullOrEmpty()) value else seal(name, value))
                    } catch (_: Exception) {
                        warn(name)
                        return@synchronized false
                    }
                }
                val ok = if (sync) delegate.commit() else { delegate.apply(); true }
                for (field in cache.keys) if (field in changes || !raw.contains(field)) cache.remove(field)
                if (ok) for (field in failed) if (field in changes || !raw.contains(field)) failed.remove(field)
                changes.clear()
                ok
            }
            override fun apply() { save(false) }
            override fun commit() = save(true)
        }
    }
}

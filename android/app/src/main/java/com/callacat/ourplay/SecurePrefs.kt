package com.callacat.ourplay

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import java.security.KeyStore
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * 敏感配置的落盘加密。
 *
 * 密钥由 Android Keystore 生成并保管（AES-256-GCM，材料不出系统密钥库），
 * 密文以 `v1:<base64(iv)>:<base64(ciphertext)>` 存进 SharedPreferences。
 * 读到旧版明文值时就地加密回写，迁移只发生一次；解密失败（密钥被清除/损坏）
 * 直接丢弃该键，宁可让用户重登订阅，也不把明文或旧密钥留在盘上。
 *
 * 只用于含凭据的配置（节点密码、订阅链接里的 token 等），普通 UI 偏好仍走明文。
 */
object SecurePrefs {

    private const val TAG = "ourplay-secure"
    private const val PREFS = "ourplay"
    private const val ALIAS = "ourplay.config.v1"
    private const val VERSION = "v1"
    private const val IV_SIZE = 12
    private const val TAG_BITS = 128

    /** 解密结果按进程缓存：节点列表在 UI 与内核启动路径里都会被频繁读取。 */
    private val cache = ConcurrentHashMap<String, String>()

    fun get(ctx: Context, key: String): String? {
        cache[key]?.let { return it }
        val raw = prefs(ctx).getString(key, null) ?: return null
        if (isEncrypted(raw)) {
            return runCatching { decrypt(raw) }
                .onSuccess { cache[key] = it }
                .onFailure {
                    Log.w(TAG, "decrypt failed for $key, dropping: ${it.javaClass.simpleName}")
                    prefs(ctx).edit().remove(key).apply()
                }
                .getOrNull()
        }
        // 旧版明文：原地加密，保留原值返回，调用方无感。
        runCatching { put(ctx, key, raw) }
            .onFailure { Log.w(TAG, "migration failed for $key: ${it.javaClass.simpleName}") }
        return raw
    }

    fun put(ctx: Context, key: String, value: String) {
        val sealed = encrypt(value)
        cache[key] = value
        prefs(ctx).edit().putString(key, sealed).apply()
    }

    fun remove(ctx: Context, key: String) {
        cache.remove(key)
        prefs(ctx).edit().remove(key).apply()
    }

    /** 只给自检/诊断用：判断某个键当前是否已是密文。 */
    fun isEncrypted(value: String?): Boolean =
        value != null && value.startsWith("$VERSION:")

    private fun encrypt(value: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val body = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        return "$VERSION:" +
            Base64.encodeToString(cipher.iv, Base64.NO_WRAP) + ":" +
            Base64.encodeToString(body, Base64.NO_WRAP)
    }

    private fun decrypt(value: String): String {
        val parts = value.split(':', limit = 3)
        require(parts.size == 3 && parts[0] == VERSION) { "unexpected format" }
        val iv = Base64.decode(parts[1], Base64.NO_WRAP)
        require(iv.size == IV_SIZE) { "bad iv length" }
        val body = Base64.decode(parts[2], Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(TAG_BITS, iv))
        return String(cipher.doFinal(body), Charsets.UTF_8)
    }

    private fun secretKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(
                KeyGenParameterSpec.Builder(
                    ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                )
                    .setKeySize(256)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build(),
            )
            generateKey()
        }
    }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
package com.petrel.token.net

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * 账号凭据的安全存储。
 *
 * 用 Android Keystore 生成 AES-GCM 密钥加密后落到普通 SharedPreferences：
 * - 密钥不落盘，卸载重装/清除凭据后数据自然作废（解密失败返回 null，不会崩）
 * - 文件是 app 私有的，且 Manifest 里 allowBackup=false，不会进云备份
 *
 * 一个账号一个条目，key 就是 login_account.id。多账号时各存各的，
 * 因此不再依赖系统 WebView 的 CookieManager —— 那个域下永远只有一份登录态。
 */
object CredentialStore {

    private const val PREFS = "petrel_cred"
    private const val KEY_ALIAS = "petrel_cred_key"
    private const val PREFIX = "acct:"
    private const val UA_PREFIX = "ua:"

    /** v4 及以前只有一个 Trae 条目，保留 key 名以便升级时迁移 */
    private const val LEGACY_TRAE = "trae_cookie"

    private fun secretKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build()
        )
        return generator.generateKey()
    }

    private fun save(context: Context, name: String, plain: String) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            .apply { init(Cipher.ENCRYPT_MODE, secretKey()) }
        val packed = Base64.encodeToString(
            cipher.iv + cipher.doFinal(plain.toByteArray(Charsets.UTF_8)),
            Base64.NO_WRAP
        )
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(name, packed).apply()
    }

    private fun load(context: Context, name: String): String? {
        val packed = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(name, null) ?: return null
        val raw = runCatching { Base64.decode(packed, Base64.NO_WRAP) }.getOrNull() ?: return null
        if (raw.size <= 12) return null
        return runCatching {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, raw.copyOfRange(0, 12)))
            }
            String(cipher.doFinal(raw.copyOfRange(12, raw.size)), Charsets.UTF_8)
        }.getOrNull()
    }

    private fun clear(context: Context, name: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(name).apply()
    }

    /* ---------- 按账号 ---------- */

    fun credential(context: Context, accountId: String): String? = load(context, PREFIX + accountId)

    fun setCredential(context: Context, accountId: String, value: String) =
        save(context, PREFIX + accountId, value)

    fun clearCredential(context: Context, accountId: String) {
        clear(context, PREFIX + accountId)
        clear(context, UA_PREFIX + accountId)
    }

    /**
     * Cookie 粘贴登录时，会话是和浏览器 User-Agent 绑定的（实测：UA 差一个版本号就 401）。
     * 因此把登录时用的 UA 一起存下来，同步/签到必须用同一串。
     * 为空表示用 App 默认（WebView）UA —— 手机号登录的老账号就是这种。
     */
    fun userAgent(context: Context, accountId: String): String? =
        load(context, UA_PREFIX + accountId)?.takeIf { it.isNotBlank() }

    fun setUserAgent(context: Context, accountId: String, value: String) =
        save(context, UA_PREFIX + accountId, value)

    /** 升级迁移用：v4 的 Trae 凭据 */
    fun legacyTraeCookie(context: Context): String? = load(context, LEGACY_TRAE)

    fun clearLegacyTraeCookie(context: Context) = clear(context, LEGACY_TRAE)
}

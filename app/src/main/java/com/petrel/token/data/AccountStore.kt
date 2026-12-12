package com.petrel.token.data

import android.content.Context
import com.petrel.token.net.CredentialStore
import com.petrel.token.net.Endpoints
import com.petrel.token.net.Profiles
import com.petrel.token.net.SiteCookies
import com.petrel.token.net.WorkBuddyEndpoints
import com.petrel.token.net.normalizeCookieHeader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 账号的增删与数据清理。
 *
 * 账号 = login_account 行（展示信息）+ CredentialStore 里的凭据（真正的登录态）。
 * 两者必须同生共死：删账号时漏掉凭据，就会出现"看不见但还能同步"的幽灵账号。
 */
object AccountStore {

    private const val PREFS = "petrel_state"
    private const val KEY_BOOTSTRAPPED = "legacy_accounts_bootstrapped"

    /**
     * 保存一个新账号。
     *
     * cookie 直接传整串，由这里负责加密；
     * 顺便去服务端取一次昵称和手机号（取不到就用本地默认名，不影响保存）。
     *
     * userAgent：粘贴登录时必须带上浏览器 UA（服务端按 UA 校验会话），
     * 手机号登录传 null，用 App 默认 UA。
     */
    suspend fun save(
        context: Context,
        provider: String,
        cookie: String,
        userAgent: String? = null,
    ): LoginAccountEntity {
        val db = AppDatabase.get(context)
        val id = Providers.newAccountId(provider)
        val header = normalizeCookieHeader(cookie)
        CredentialStore.setCredential(context, id, header)
        if (!userAgent.isNullOrBlank()) {
            CredentialStore.setUserAgent(context, id, userAgent)
        }

        val info = Profiles.fetch(context, provider, header, userAgent)
        val row = LoginAccountEntity(
            id = id,
            provider = provider,
            nickname = info?.nickname?.takeIf { it.isNotBlank() }
                ?: defaultNickname(context, provider),
            phone = info?.phone.orEmpty(),
            avatarUrl = info?.avatarUrl.orEmpty(),
            createdAt = System.currentTimeMillis(),
        )
        db.logins().upsert(row)
        return row
    }

    /** 同步时顺手刷新一次昵称/手机号，用户改了头像昵称这边能跟上 */
    suspend fun refreshProfile(
        context: Context,
        login: LoginAccountEntity,
        cookie: String,
        userAgent: String? = null,
    ) {
        val info = Profiles.fetch(context, login.provider, cookie, userAgent) ?: return
        if (info.nickname.isBlank() && info.phone.isBlank() && info.avatarUrl.isBlank()) return
        AppDatabase.get(context).logins().upsert(
            login.copy(
                nickname = info.nickname.ifBlank { login.nickname },
                phone = info.phone.ifBlank { login.phone },
                avatarUrl = info.avatarUrl.ifBlank { login.avatarUrl },
            )
        )
    }

    /** 同类账号的默认昵称：CodeBuddy 1 / CodeBuddy 2 … */
    suspend fun defaultNickname(context: Context, provider: String): String {
        val index = AppDatabase.get(context).logins().countByProvider(provider) + 1
        return Providers.label(provider) + " " + index
    }

    /** 探针页的调试按钮用：某个产品下第一个可用凭据 */
    suspend fun firstCredentialOf(context: Context, provider: String): String? =
        AppDatabase.get(context).logins().all()
            .filter { it.provider == provider }
            .firstNotNullOfOrNull { CredentialStore.credential(context, it.id) }

    /** 删账号：凭据 + 该账号下所有同步数据一起清掉 */
    suspend fun delete(context: Context, accountId: String) {
        val db = AppDatabase.get(context)
        db.usage().deleteByAccount(accountId)
        db.packages().deleteByAccount(accountId)
        db.buckets().deleteByAccount(accountId)
        db.accounts().delete(accountId)
        db.logins().delete(accountId)
        CredentialStore.clearCredential(context, accountId)
    }

    data class CacheCleared(val usage: Int)

    /**
     * 清缓存：除了账号（login_account + 凭据）之外，本地一切数据都删掉。
     * 下次同步会重新拉回来，所以不需要备份。
     */
    suspend fun clearCache(context: Context): CacheCleared {
        val db = AppDatabase.get(context)
        val usage = db.usage().clearAll()
        db.packages().clearAll()
        db.buckets().clearAll()
        db.accounts().clearAll()
        db.syncLogs().clearAll()
        // SQLite 删行只释放页、不缩文件；不 vacuum 的话「本地数据」清完还是原来的大小
        runCatching { db.openHelper.writableDatabase.execSQL("VACUUM") }
        return CacheCleared(usage)
    }

    /**
     * 升级迁移：v4 之前登录态只存在于 WebView 的 CookieManager（以及一个旧的 Trae 条目），
     * 没有账号表。这里把它们登记成正式账号，避免老数据变成孤儿。
     *
     * 只跑一次（标志位落 SharedPreferences）：否则用户删光账号后重启，
     * 残留的站点 Cookie 会把账号又"复活"一遍。
     */
    suspend fun bootstrapLegacy(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY_BOOTSTRAPPED, false)) return

        val db = AppDatabase.get(context)
        if (db.logins().all().isNotEmpty()) {
            prefs.edit().putBoolean(KEY_BOOTSTRAPPED, true).apply()
            return
        }

        val now = System.currentTimeMillis()

        // 老账号同样补一次资料，昵称/手机号能对上就对上
        suspend fun upsertLegacy(id: String, provider: String, cookie: String, at: Long) {
            CredentialStore.setCredential(context, id, cookie)
            val info = Profiles.fetch(context, provider, cookie)
            db.logins().upsert(
                LoginAccountEntity(
                    id = id,
                    provider = provider,
                    nickname = info?.nickname?.takeIf { it.isNotBlank() } ?: Providers.label(provider),
                    phone = info?.phone.orEmpty(),
                    createdAt = at,
                )
            )
        }

        SiteCookies.read(Endpoints.origin)?.let { upsertLegacy(LEGACY_CODEBUDDY, Providers.CODEBUDDY, it, now) }

        SiteCookies.read(WorkBuddyEndpoints.origin)?.let {
            upsertLegacy(LEGACY_WORKBUDDY, Providers.WORKBUDDY, it, now + 1)
        }

        CredentialStore.legacyTraeCookie(context)?.let { cookie ->
            CredentialStore.clearLegacyTraeCookie(context)
            upsertLegacy(LEGACY_TRAE, Providers.TRAE, cookie, now + 2)
        }

        prefs.edit().putBoolean(KEY_BOOTSTRAPPED, true).apply()
    }

    /** 本地库（db + wal + shm）占用的字节数，「清除缓存」入口展示用 */
    suspend fun localDataBytes(context: Context): Long = withContext(Dispatchers.IO) {
        val dir = context.getDatabasePath("petrel-token.db").parentFile ?: return@withContext 0L
        dir.listFiles()
            ?.filter { it.name.startsWith("petrel-token.db") }
            ?.sumOf { it.length() }
            ?: 0L
    }

    /** 这些 id 是 v4 之前写死的老账号，迁移后继续沿用，老数据不用搬家 */
    const val LEGACY_CODEBUDDY = "codebuddy:personal"
    const val LEGACY_WORKBUDDY = "workbuddy:personal"
    const val LEGACY_TRAE = "trae:personal"
}

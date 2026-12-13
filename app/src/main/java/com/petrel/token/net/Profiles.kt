package com.petrel.token.net

import android.content.Context
import android.webkit.WebSettings
import com.petrel.token.data.Providers
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * 账号信息（昵称 / 手机号）。
 *
 * 三个产品各有自己的接口，但都是"带登录态 + 返回一个人的资料"：
 * - CodeBuddy / WorkBuddy：GET /console/accounts，取 accounts[0]
 * - Trae：POST /cloudide/api/v3/trae/GetUserInfo，取 Result
 *
 * 这些都是**可选增强**：拿不到就退回本地默认名，绝不能让保存账号失败。
 */
object Profiles {

    data class Info(
        val nickname: String,
        val phone: String,
        val avatarUrl: String = "",
        /** 平台账号唯一标识：CodeBuddy / WorkBuddy 是 UID，Trae 是 UserID */
        val uid: String = "",
    )

    private const val ACCOUNTS_PATH = "/console/accounts"
    private const val TRAE_USER_INFO = "/cloudide/api/v3/trae/GetUserInfo"
    private const val TRAE_USER_INFO_BODY = "{\"GetUIDFusionInfo\":true}"

    suspend fun fetch(
        context: Context,
        provider: String,
        cookie: String,
        userAgent: String? = null,
    ): Info? =
        withContext(Dispatchers.IO) {
            runCatching {
                if (Providers.isCodeBuddyFamily(provider)) {
                    fetchCodeBuddy(context, provider, cookie, userAgent)
                } else {
                    fetchTrae(cookie)
                }
            }.getOrNull()
        }

    private fun fetchCodeBuddy(
        context: Context,
        provider: String,
        cookie: String,
        userAgent: String?,
    ): Info? {
        val ua = userAgent ?: WebSettings.getDefaultUserAgent(context).replace("; wv", "")
        val endpoints = endpointsOf(provider)
        val text = CodeBuddyClient(ua, endpoints.origin, cookie).get(ACCOUNTS_PATH)
        val root = JSONObject(text)
        if (root.optInt("code", -1) != 0) return null
        val data = root.optJSONObject("data")
        val accounts = data?.optJSONArray("accounts") ?: return null
        val me = accounts.optJSONObject(0) ?: return null

        return Info(
            nickname = me.optString("nickname").trim(),
            phone = me.optString("phoneNumber").trim(),
            avatarUrl = normalizeAvatarUrl(
                listOf("avatarUrl", "avatar", "headImg", "headUrl", "portrait")
                    .firstNotNullOfOrNull { me.optString(it).trim().ifBlank { null } }
                    .orEmpty()
            ),
            uid = firstUid(me, data),
        )
    }

    /**
     * 取平台侧的账号标识。
     *
     * 两个产品的字段名不统一（UID / userId / user_id 都出现过），按优先级取第一个非空值；
     * 取不到就返回空串 —— 此时不做判重，行为退回旧版（允许重复添加）。
     */
    private fun firstUid(vararg sources: JSONObject?): String =
        sources.filterNotNull()
            .firstNotNullOfOrNull { obj ->
                listOf("uid", "UID", "userId", "userID", "user_id", "UserId", "id")
                    .firstNotNullOfOrNull { key ->
                        obj.optString(key).trim().ifBlank { null }?.takeIf { it != "0" }
                    }
            }
            .orEmpty()

    private fun fetchTrae(cookie: String): Info? {
        val client = TraeClient(cookie)
        val resp = client.post(TRAE_USER_INFO, TRAE_USER_INFO_BODY)
        if (resp.code != 200) return null
        val root = runCatching { JSONObject(resp.body) }.getOrNull() ?: return null
        val result = root.optJSONObject("Result") ?: return null

        return Info(
            nickname = result.optString("ScreenName").trim(),
            phone = result.optString("NonPlainTextMobile").trim(),
            // 实测 Result.AvatarUrl 就是 passport 头像全地址，带 ~128x128.image 规格后缀
            avatarUrl = normalizeAvatarUrl(result.optString("AvatarUrl")),
            // JWT 里的 data.id 就是 UserID（签到接口的 x-user-id 用的也是它）
            uid = client.userId()
                ?: listOf("UserID", "userID", "UserId", "UID", "uid", "user_id")
                    .firstNotNullOfOrNull { result.optString(it).trim().ifBlank { null } }
                    .orEmpty(),
        )
    }

    /**
     * 统一头像规格。
     *
     * 字节 passport 的 PVC 地址必须带 `~宽x高.image` 结尾，去掉反而 400；
     * 列表里用 300x300 足够清晰，也省流量。
     */
    fun normalizeAvatarUrl(url: String): String {
        val value = url.trim()
        if (value.isBlank()) return ""
        if (!value.contains("byteacctimg.com")) return value
        return SIZE_SUFFIX.replace(value, "~300x300.image")
    }

    private val SIZE_SUFFIX = Regex("~\\d+x\\d+\\.image$")

    /**
     * Cookie 是否不可用。
     *
     * 只看资料接口的 HTTP 码不够：Cookie 失效时 /console/accounts 会被重定向到
     * 登录页，跟随重定向后是 200 + HTML；而同步用的计费接口会直接回 401
     * （invalid_token）。所以两处都要探：
     * 1. 资料接口拿不到 JSON（HTML / 业务码 401/403）→ 无效；
     * 2. 余额接口（同步的第一个请求）返回 401/403 → 无效。
     *
     * 网络异常、5xx 一律放行：离线或服务抖动时不应该挡住保存。
     */
    suspend fun cookieRejected(
        context: Context,
        provider: String,
        cookie: String,
        userAgent: String? = null,
    ): Boolean =
        withContext(Dispatchers.IO) {
            if (!Providers.isCodeBuddyFamily(provider)) return@withContext false
            val ua = userAgent ?: WebSettings.getDefaultUserAgent(context).replace("; wv", "")
            val endpoints = endpointsOf(provider)
            val client = CodeBuddyClient(ua, endpoints.origin, cookie)

            val profile = runCatching { client.get(ACCOUNTS_PATH) }
            val profileError = profile.exceptionOrNull()?.message.orEmpty()
            if (profileError.contains("HTTP 401") || profileError.contains("HTTP 403")) {
                return@withContext true
            }
            profile.getOrNull()?.let { text ->
                val json = runCatching { JSONObject(text) }.getOrNull()
                    ?: return@withContext true
                val profileCode = json.optInt("code", 0)
                if (profileCode == 401 || profileCode == 403) return@withContext true
            }

            val probe = runCatching { client.postRaw(endpoints.summary, "{}") }.getOrNull()
                ?: return@withContext false
            val (status, body) = probe
            if (status == 401 || status == 403) return@withContext true
            val bodyCode = runCatching { JSONObject(body).optInt("code", 0) }.getOrDefault(0)
            bodyCode == 401 || bodyCode == 403
        }

    /** 探针页诊断用：把响应裁剪成可读片段，不含 Cookie */
    fun rawPreview(context: Context, provider: String, cookie: String): String {        return runCatching {
            if (Providers.isCodeBuddyFamily(provider)) {
                val ua = WebSettings.getDefaultUserAgent(context).replace("; wv", "")
                CodeBuddyClient(ua, endpointsOf(provider).origin, cookie).get(ACCOUNTS_PATH)
            } else {
                TraeClient(cookie).post(TRAE_USER_INFO, TRAE_USER_INFO_BODY).body
            }
        }.map { it.take(600) }.getOrElse { "请求失败：${it.message}" }
    }

}

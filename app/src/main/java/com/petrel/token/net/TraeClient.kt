package com.petrel.token.net

import android.util.Base64
import android.util.Log
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

object TraeEndpoints {
    const val ORIGIN = "https://api.trae.cn"

    /** 用 Cookie 换 JWT。浏览器进控制台时先调这个 */
    const val USER_TOKEN = "/cloudide/api/v3/common/GetUserToken"

    /** body `{}`：积分计费状态开关 */
    const val BILLING_STATUS = "/trae/api/v2/pay/cn_credits_billing_status"

    /** body `{"require_usage":true,"full_data":true}`：权益/积分包账本 */
    const val ENTITLEMENTS = "/trae/api/v2/pay/user_current_entitlement_list"

    /** body `{}`：已到期权益 */
    const val EXPIRED = "/trae/api/v2/pay/expired_ents"

    /**
     * 用量明细（按会话聚合）。2026-12 起官网改用这套新接口：
     * body `{"start_date":"yyyy-MM-dd","end_date":"yyyy-MM-dd","sort_order":"desc","page_size":20}`，
     * 单页上限 20、单次范围上限 31 天，翻页用响应里的 `next_cursor` 回传 `cursor`。
     */
    const val USAGE_PRIMARY = "/trae/api/v1/pay/query_user_usage_primary"

    /** 每日签到状态。body `{"req_source":1}`，响应是扁平结构（没有 code/data 包裹） */
    const val CHECKIN_STATUS = "/trae/api/v2/ug/checkin_credits/status"

    /** 每日签到领取。body 与状态接口一致；部分实现用空 body，失败时会回退重试 */
    const val CHECKIN_CLAIM = "/trae/api/v2/ug/checkin_credits/claim"
}

/**
 * JWT 缓存：一个 Cookie 一份。
 *
 * 必须按 Cookie 隔离：服务端优先认 `Authorization` 里的 JWT，而不是 Cookie。
 * 缓存做成全局单例时，第二个 Trae 账号会拿着第一个账号的 JWT 去请求，
 * 服务端返回的就是第一个账号的余额/积分包（实测踩过：两个 Trae 账号数据串号）。
 */
private object TokenCache {
    private val tokens = java.util.concurrent.ConcurrentHashMap<String, Pair<String, Long>>()

    fun valid(cookie: String): String? =
        tokens[cookie]?.takeIf { System.currentTimeMillis() < it.second }?.first

    fun put(cookie: String, token: String) {
        tokens[cookie] = token to (parseExp(token) ?: (System.currentTimeMillis() + 90 * 60 * 1000))
    }

    private fun parseExp(jwt: String): Long? = runCatching {
        val parts = jwt.split(".")
        if (parts.size < 2) return@runCatching null
        val payload = String(
            Base64.decode(parts[1], Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP),
            Charsets.UTF_8
        )
        JSONObject(payload).optLong("exp", 0L) * 1000
    }.getOrNull()?.takeIf { it > 0 }
}

/**
 * Trae 客户端。
 *
 * 鉴权是两段式的：
 * 1. Cookie（手动从 PC 浏览器导入，Keystore 加密存储）
 * 2. 用 Cookie 调 GetUserToken 换 JWT，之后所有请求带
 *    `Authorization: Cloud-IDE-JWT <jwt>`
 *
 * 只带 Cookie 不带 JWT 时，部分接口会命中另一个身份（实测踩过：余额读到 0，
 * 而官方控制台同一时刻余额正常），所以 JWT 必须带上。
 * JWT 从 GetUserToken 的响应头 X-Jwt-Token 或响应体里自动找。
 */
class TraeClient(private val cookie: String) {

    data class Resp(val code: Int, val body: String, val headers: Map<String, String>)

    private val media = "application/json; charset=utf-8".toMediaType()
    private var jwt: String? = null

    /**
     * 业务接口调用：第一次会自动去换 JWT。
     *
     * extraHeaders 用于个别要求额外的接口（签到要 `x-user-id`，缺了必回 9004）。
     */
    fun post(
        path: String,
        bodyJson: String,
        extraHeaders: Map<String, String> = emptyMap(),
    ): Resp {
        if (jwt == null) ensureToken()
        return raw(path, bodyJson, authorized = true, extraHeaders = extraHeaders)
    }

    /**
     * 桌面客户端谱系的接口（签到）专用请求。
     *
     * 官方桌面端只带 Authorization / X-Device-Id / X-User-Region 等最小头集合，
     * 不带网页端的 Origin / Referer / 浏览器 UA / Cookie；沿用网页端请求头
     * 会让 claim 返回 9004/9074。
     */
    fun postUg(
        path: String,
        bodyJson: String,
        extraHeaders: Map<String, String> = emptyMap(),
    ): Resp {
        if (jwt == null) ensureToken()
        val builder = Request.Builder()
            .url(TraeEndpoints.ORIGIN + path)
            .header("Content-Type", "application/json")
            .header("Accept", "application/json")
            .header("User-Agent", DESKTOP_UA)
            .post(bodyJson.toRequestBody(media))
        jwt?.let { builder.header("Authorization", "Cloud-IDE-JWT $it") }
        extraHeaders.forEach { (k, v) -> builder.header(k, v) }
        return execute(builder.build())
    }

    /** 诊断用：JWT 载荷的字段路径（只回键名，不回值） */
    fun jwtClaimKeys(): String = jwt?.let { claimsOf(it) }?.let { dumpKeys(it, "", 0) } ?: "-"

    /** 诊断用：Cookie 的键名（只回名字，不回值） */
    fun cookieKeys(): String = cookie.split(";")
        .mapNotNull { it.substringBefore("=").trim().ifBlank { null } }
        .joinToString(",")

    private fun dumpKeys(obj: JSONObject, prefix: String, depth: Int): String {
        if (depth > 3) return prefix + "…"
        val out = mutableListOf<String>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val path = if (prefix.isEmpty()) key else prefix + "." + key
            val child = obj.optJSONObject(key)
            out.add(if (child != null) dumpKeys(child, path, depth + 1) else path)
        }
        return out.joinToString(",")
    }

    /**
     * JWT 载荷里的用户标识；签到接口的 `x-user-id` 用这个值。
     *
     * 实测载荷是 `data, exp, iat`，用户信息在 `data` 下面而不是顶层，
     * 所以要递归找，不能只读第一层。
     */
    fun userId(): String? = jwt?.let { claimsOf(it) }?.let { findUid(it, 0) }

    private fun findUid(obj: JSONObject, depth: Int): String? {
        if (depth > 3) return null
        // 实测载荷只有 data.id / data.source_id / data.tenant_id，
        // 用户标识是 data.id，所以要连 id 一起找（最后一个兜底）
        for (key in listOf("user_id", "userId", "uid", "sub", "id")) {
            val v = obj.optString(key)
            if (v.isNotBlank() && v != "null" && v != "0") return v
        }
        val keys = obj.keys()
        while (keys.hasNext()) {
            val child = obj.optJSONObject(keys.next()) ?: continue
            findUid(child, depth + 1)?.let { return it }
        }
        return null
    }

    /** 主动取 JWT（探针页的测试按钮会用它来诊断鉴权链路） */
    fun ensureToken(): String? {
        TokenCache.valid(cookie)?.let {
            jwt = it
            return it
        }
        return runCatching {
            val resp = raw(TraeEndpoints.USER_TOKEN, "{}", authorized = false)
            var token = resp.headers["x-jwt-token"] ?: resp.headers["authorization"]
            if (token.isNullOrBlank()) token = findJwtInBody(resp.body)
            if (token.isNullOrBlank()) {
                Log.d(
                    TAG,
                    "trae jwt 未找到：code=${resp.code} body=${resp.body.take(200)} cookie_keys=${cookieKeys()}"
                )
                return null
            }
            if (token.startsWith("Cloud-IDE-JWT")) token = token.substringAfter(" ").trim()
            TokenCache.put(cookie, token)
            jwt = token
            Log.d(TAG, "trae jwt ok len=${token.length}")
            token
        }.getOrNull()
    }

    private fun raw(
        path: String,
        bodyJson: String,
        authorized: Boolean,
        extraHeaders: Map<String, String> = emptyMap(),
    ): Resp {
        val builder = Request.Builder()
            .url(TraeEndpoints.ORIGIN + path)
            .header("Cookie", cookie)
            .header("User-Agent", PC_UA)
            .header("Content-Type", "application/json")
            .header("Accept", "application/json, text/plain, */*")
            .header("Origin", "https://www.trae.cn")
            .header("Referer", "https://www.trae.cn/")
            .post(bodyJson.toRequestBody(media))

        if (authorized) {
            jwt?.let { builder.header("Authorization", "Cloud-IDE-JWT $it") }
        }
        extraHeaders.forEach { (k, v) -> builder.header(k, v) }

        return execute(builder.build())
    }

    private fun execute(request: Request): Resp =
        HTTP.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            val headers = response.headers.toMap().mapKeys { it.key.lowercase() }
            Resp(response.code, text, headers)
        }

    private fun claimsOf(jwt: String): JSONObject? = runCatching {
        val parts = jwt.split(".")
        if (parts.size < 2) return@runCatching null
        val bytes = Base64.decode(parts[1], Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
        JSONObject(String(bytes, Charsets.UTF_8))
    }.getOrNull()

    /** 在响应体里递归找长得像 JWT 的字符串字段 */
    private fun findJwtInBody(json: String): String? {
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return null
        return findJwt(root)
    }

    private fun findJwt(obj: JSONObject): String? {
        val keys = obj.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            when (val value = obj.opt(key)) {
                is String -> if (key.contains("token", ignoreCase = true) &&
                    value.length > 100 && value.contains('.')
                ) return value
                is JSONObject -> findJwt(value)?.let { return it }
            }
        }
        return null
    }

    private companion object {
        const val TAG = "Petrel"

        /**
         * 从抓包环境抄来的 PC UA。Cookie 是从这个浏览器导出的，
         * UA 必须一致，否则会被判 401（CodeBuddy 实测踩过）。
         */
        const val PC_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/156.0.0.0 Safari/537.36 Edg/156.0.0.0"

        /** 桌面客户端 UA：签到接口按客户端谱系校验，浏览器 UA 会被判为参数错误 */
        const val DESKTOP_UA = "Trae/0.1.43"

        val HTTP: OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
    }
}

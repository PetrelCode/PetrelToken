package com.petrel.token.net

import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * 手机号 + 短信验证码登录（腾讯统一身份 OneID）。
 *
 * CodeBuddy 和 WorkBuddy 用的是同一个 OneID 应用（client_code 都是 codebuddy），
 * 只有站点域名和回调地址不同，所以这里按 origin 参数化，一套流程两边复用。
 *
 * 网页端流程（抓包确认）：
 * 1. OneID 发码 / 验码，拿到一次性的 OAuth code；
 * 2. 站点的 signin BFF 用这个 code 换 ticket；
 * 3. ticket 换回调 code，再把 code 换成会话 Cookie。
 *
 * 全部请求都走同一个 CookieJar，最后只把目标站点域的 Cookie 交给
 * AccountStore —— 和网页登录保存的是同一种凭据。
 */
class OneIdPhoneLogin(
    private val origin: String,
    private val userAgent: String,
) {

    data class Result(val cookie: String, val nickname: String, val phone: String)

    class LoginException(message: String) : Exception(message)

    private val jar = Jar()

    private val http = OkHttpClient.Builder()
        .cookieJar(jar)
        .followRedirects(true)
        .followSslRedirects(true)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .build()

    private val json = "application/json; charset=utf-8".toMediaType()

    private val bff = origin + "/auth-v2/realms/copilot"

    private val callback = origin + "/login/signin-callback?platform=usercenter" +
        "&redirect_uri=" + enc(origin + "/profile/plans-usage")

    /** 发验证码，返回 state_token */
    fun sendCode(mobile: String): String {
        val spi = JSONObject()
            .put("v", 1)
            .put("state", UUID.randomUUID().toString())
            .put("src", "oneid_pc")
            .put("biz", "login")
        val body = JSONObject()
            .put("spi_extra", spi.toString())
            .put("client_code", CLIENT_CODE)
            .put("mobile", "+86 $mobile")
            .put("scopes", JSONArray(listOf("openid", "mobile", "profile")))

        val text = postJson(SEND_URL, body.toString(), oneId = true)
        val root = JSONObject(text)
        if (root.opt("captcha") != null && root.opt("captcha") != JSONObject.NULL) {
            throw LoginException("需要先完成安全验证，请改用 Cookie 登录")
        }
        return root.optString("state_token")
            .ifBlank { throw LoginException("没有拿到验证码票据，请稍后重试") }
    }

    /** 校验验证码，返回 OneID 的一次性 code */
    fun verifyCode(stateToken: String, code: String): String {
        val body = JSONObject()
            .put("state_token", stateToken)
            .put("code", code)
        JSONObject(postJson(VERIFY_URL, body.toString(), oneId = true))

        val accounts = getJson(ACCOUNTS_URL + stateToken + "&manual_create_personal=true", oneId = true)
        return JSONObject(accounts).optString("code").ifBlank {
            throw LoginException("登录信息不完整，请改用 Cookie 登录")
        }
    }

    /** 用 OneID code 完成站点会话，返回可直接保存的 Cookie */
    fun complete(onIdCode: String): Result {
        val sessionState = signinStart()

        val exchange = JSONObject(
            getJson(
                bff + "/signin/oneid/exchange?session_state=" + enc(sessionState) +
                    "&code=" + enc(onIdCode) + "&callback_uri=" + enc(callback),
            )
        )
        val ticket = exchange.optString("ticket")
            .ifBlank { throw LoginException(friendly(exchange, "登录票据换取失败，请改用 Cookie 登录")) }

        val finalize = JSONObject(
            getJson(
                bff + "/signin/finalize?ticket=" + enc(ticket) +
                    "&response_type=code&session_state=" + enc(sessionState) +
                    "&redirect_uri=" + enc(callback),
            )
        )
        val callbackCode = finalize.optString("code")
            .ifBlank { throw LoginException(friendly(finalize, "登录回调换取失败，请改用 Cookie 登录")) }
        val issuer = finalize.optString("iss")

        val sessionBody = JSONObject()
            .put("code", callbackCode)
            .put("issuer", issuer)
            .put("redirect_uri", callback)
        val sessionText = postJson(bff + "/signin/session", sessionBody.toString(), oneId = false)

        val profile = JSONObject(getJson(origin + "/console/account", oneId = false))
        if (profile.optInt("code", -1) != 0) {
            val message = runCatching { JSONObject(sessionText) }.getOrNull()
                ?.let { friendly(it, "登录态校验失败，请改用 Cookie 登录") }
                ?: "登录态校验失败，请改用 Cookie 登录"
            throw LoginException(message)
        }
        val cookie = jar.header(origin + "/profile/plans-usage")
        if (cookie.isBlank()) throw LoginException("没有拿到登录态，请改用 Cookie 登录")
        val data = profile.optJSONObject("data")
        return Result(
            cookie = cookie,
            nickname = data?.optString("nickname").orEmpty(),
            phone = data?.optString("phoneNumber").orEmpty(),
        )
    }

    private fun signinStart(): String {
        val url = bff + "/signin/phone/login?platform=web&redirect_uri=" + enc(callback) + "&state=0"
        val root = JSONObject(getJson(url))
        return root.optString("session_state")
            .ifBlank { throw LoginException(friendly(root, "登录会话创建失败，请改用 Cookie 登录")) }
    }

    private fun getJson(url: String, oneId: Boolean = false): String {
        val request = baseRequest(url, oneId).get().build()
        return http.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw LoginException(errorOf(text, response.code))
            text
        }
    }

    private fun postJson(url: String, body: String, oneId: Boolean): String {
        val request = baseRequest(url, oneId)
            .header("Content-Type", "application/json")
            .post(body.toRequestBody(json))
            .build()
        return http.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw LoginException(errorOf(text, response.code))
            text
        }
    }

    private fun baseRequest(url: String, oneId: Boolean): Request.Builder {
        val builder = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .header("Accept-Language", "zh-CN,zh;q=0.9")
            .header("User-Agent", userAgent)
        if (oneId) {
            builder.header("X-TOA-LANG", "zh-CN")
        } else {
            builder.header("Origin", origin)
            builder.header("Referer", "$origin/login")
            builder.header("X-Client-Platform", "web")
        }
        return builder
    }

    private fun errorOf(body: String, status: Int): String {
        val root = runCatching { JSONObject(body) }.getOrNull()
        val message = root?.optString("errMessage")
            ?.ifBlank { null }
            ?: root?.optString("error_description")?.ifBlank { null }
            ?: root?.optString("message")?.ifBlank { null }
            ?: root?.optString("msg")?.ifBlank { null }
        return message ?: "请求失败（HTTP $status）"
    }

    private fun friendly(root: JSONObject, fallback: String): String =
        root.optString("error_description")
            .ifBlank { root.optString("message") }
            .ifBlank { root.optString("msg") }
            .ifBlank { fallback }

    private fun enc(value: String): String = java.net.URLEncoder.encode(value, "UTF-8")

    /** 只保留“能发给目标站点”的 Cookie */
    private class Jar : CookieJar {
        private val cookies = mutableListOf<Cookie>()

        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            cookies.forEach { incoming ->
                this.cookies.removeAll {
                    it.name == incoming.name && it.domain == incoming.domain && it.path == incoming.path
                }
                this.cookies += incoming
            }
        }

        override fun loadForRequest(url: HttpUrl): List<Cookie> {
            val now = System.currentTimeMillis()
            return cookies.filter { it.matches(url) && it.expiresAt > now }
        }

        fun header(url: String): String {
            val target = url.toHttpUrlOrNull() ?: return ""
            return loadForRequest(target).joinToString("; ") { "${it.name}=${it.value}" }
        }
    }

    private companion object {
        /** 两个产品共用同一个 OneID 应用 */
        const val CLIENT_CODE = "codebuddy"

        const val SEND_URL = "https://oauth2.account.tencent.com/v1/auth/sms/code/send"
        const val VERIFY_URL = "https://oauth2.account.tencent.com/v1/auth/sms/code/verify"
        const val ACCOUNTS_URL =
            "https://oauth2.account.tencent.com/v1/auth/accounts?state_token="
    }
}

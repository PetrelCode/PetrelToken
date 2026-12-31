package com.petrel.token.net

import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * Trae 手机号 + 短信验证码登录（字节跳动通行证网页端协议）。
 *
 * 流程与网页端 passport SDK 一致：
 * 1. 打开 www.trae.cn/login 拿 passport_csrf_token；
 * 2. 表单提交 send_code（手机号、type 经 mix_mode 混淆）；
 * 3. 表单提交 sms_login 校验验证码，拿到会话 Cookie；
 * 4. 用会话 Cookie 调 GetUserToken 验证登录态，最后把 Cookie 交给 AccountStore。
 *
 * 验证码接口按家庭宽带 IP 风控，要求滑块时会返回 1105，此时引导用户改用
 * 官方登录或 Cookie 登录。
 */
class TraePhoneLogin {

    data class Result(val cookie: String)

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

    private val form = "application/x-www-form-urlencoded".toMediaType()
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    /** 发验证码 */
    fun sendCode(mobile: String) {
        warmup()
        val body = listOf(
            "mobile" to obf(mobile),
            "type" to obf(TYPE_SMS),
            "is6Digits" to "true",
            "mix_mode" to "1",
            "fixed_mix_mode" to "1",
        )
        checkPassport(passport(SEND_CODE, body), "验证码发送失败")
    }

    /** 校验验证码并拿到可保存的会话 Cookie */
    fun complete(mobile: String, code: String): Result {
        warmup()
        val body = listOf(
            "mobile" to obf(mobile),
            "code" to obf(code),
            "mix_mode" to "1",
            "fixed_mix_mode" to "1",
        )
        checkPassport(passport(SMS_LOGIN, body), "登录失败")
        if (userToken().isNullOrBlank()) {
            throw LoginException("登录会话换取失败，请重新登录")
        }
        val cookie = jar.header(API_HOST + "/")
        if (cookie.isBlank()) throw LoginException("没有拿到登录态，请重试")
        return Result(cookie)
    }

    private fun warmup() {
        val csrf = csrfToken()
        if (csrf.isNotBlank()) return
        val request = Request.Builder()
            .url(SITE + "/login")
            .header("User-Agent", TraeEndpoints.PC_UA)
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .get()
            .build()
        http.newCall(request).execute().use { response ->
            response.body?.string()
        }
    }

    private fun csrfToken(): String =
        jar.value(SITE + "/", "passport_csrf_token")
            .ifBlank { jar.value(SITE + "/", "passport_csrf_token_default") }

    private fun passport(path: String, params: List<Pair<String, String>>): JSONObject {
        val body = params.joinToString("&") { (k, v) -> enc(k) + "=" + enc(v) }
            .toRequestBody(form)
        val builder = Request.Builder()
            .url(SITE + path + "?" + QUERY)
            .header("User-Agent", TraeEndpoints.PC_UA)
            .header("Accept", "application/json, text/javascript, */*")
            .header("Content-Type", "application/x-www-form-urlencoded")
            .header("Referer", SITE + "/")
            .header("Origin", SITE)
            .post(body)
        csrfToken().takeIf { it.isNotBlank() }?.let {
            builder.header("x-tt-passport-csrf-token", it)
        }
        val text = execute(builder.build(), "登录请求失败")
        return runCatching { JSONObject(text) }.getOrNull()
            ?: throw LoginException("登录服务返回异常，请稍后重试")
    }

    private fun userToken(): String? {
        val request = Request.Builder()
            .url(API_HOST + USER_TOKEN)
            .header("User-Agent", TraeEndpoints.PC_UA)
            .header("Content-Type", "application/json")
            .header("Referer", SITE + "/")
            .post("{}".toRequestBody(jsonMedia))
            .build()
        val text = runCatching { execute(request, "登录会话换取失败") }.getOrNull() ?: return null
        val root = runCatching { JSONObject(text) }.getOrNull() ?: return null
        val result = root.optJSONObject("Result") ?: root.optJSONObject("result") ?: return null
        return result.optString("Token").ifBlank { result.optString("token") }
    }

    private fun execute(request: Request, fallback: String): String =
        http.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw LoginException(errorOf(text) ?: "$fallback（HTTP ${response.code}）")
            }
            text
        }

    private fun checkPassport(root: JSONObject, fallback: String) {
        val data = root.optJSONObject("data")
        val code = intOf(data?.opt("error_code")) ?: intOf(root.opt("error_code"))
        val desc = firstMessage(data) ?: firstMessage(root)
        if (code != null && code != 0) throw LoginException(friendlyError(code, desc, fallback))
    }

    private fun intOf(value: Any?): Int? = when (value) {
        is Number -> value.toInt()
        is String -> value.trim().toIntOrNull()
        else -> null
    }

    private fun firstMessage(obj: JSONObject?): String? {
        if (obj == null) return null
        for (key in listOf("description", "error_description", "message", "msg", "errMessage")) {
            val text = obj.optString(key).trim()
            if (text.isNotBlank() && text != "null") return text
        }
        return null
    }

    private fun errorOf(body: String): String? =
        runCatching { JSONObject(body) }.getOrNull()?.let { firstMessage(it) }

    private fun friendlyError(code: Int, desc: String?, fallback: String): String = when (code) {
        1105 -> "需要先完成安全验证，请改用官方登录或 Cookie 登录"
        1204 -> "验证码请求过于频繁，请稍后再试"
        1203 -> "验证码错误或已过期，请重新获取"
        1003 -> "手机号填写有误或未注册"
        22 -> "登录请求被服务端拒绝（22），请稍后重试"
        else -> desc?.takeIf { it.isNotBlank() } ?: fallback
    }

    /** 网页端 mix_mode 混淆：UTF-8 每个字节与 0x05 异或后转十六进制 */
    private fun obf(value: String): String {
        val bytes = value.toByteArray(Charsets.UTF_8)
        val sb = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            sb.append(Integer.toHexString((b.toInt() and 0xFF) xor 5))
        }
        return sb.toString()
    }

    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")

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

        fun value(url: String, name: String): String {
            val target = url.toHttpUrlOrNull() ?: return ""
            return loadForRequest(target).firstOrNull { it.name == name }?.value.orEmpty()
        }

        fun header(url: String): String {
            val target = url.toHttpUrlOrNull() ?: return ""
            return loadForRequest(target).joinToString("; ") { "${it.name}=${it.value}" }
        }
    }

    private companion object {
        const val SITE = "https://www.trae.cn"
        const val API_HOST = "https://api.trae.cn"
        const val USER_TOKEN = "/cloudide/api/v3/common/GetUserToken"

        const val AID = "711126"
        const val SDK_VER = "3.0.11"
        const val TYPE_SMS = "24"

        const val QUERY =
            "aid=$AID&account_sdk_source=web&passport_jssdk_version=$SDK_VER&passport_jssdk_type=normal"
        const val SEND_CODE = "/passport/web/send_code/"
        const val SMS_LOGIN = "/passport/web/sms_login/"
    }
}

package com.petrel.token.net

import android.content.Context
import android.util.Log
import android.webkit.CookieManager
import android.webkit.WebSettings
import com.petrel.token.data.Providers
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/**
 * 一条计费链路需要的东西。两个产品的接口路径恰好同名，
 * 但不能因此共用一个对象 —— 域不同就是两套凭据。
 */
interface BillingEndpoints {
    /** 站点根域，同时决定 Referer/Origin */
    val origin: String

    /** body 为 `{}`，无需任何参数 */
    val summary: String

    /** body 必须带 startTime/endTime/pageNum/pageSize，注意是 camelCase */
    val usage: String

    /** 积分包账本。PackageCodes 是必填白名单，漏了某个 code 就查不到对应的包 */
    val packages: String
}

object Endpoints : BillingEndpoints {
    override val origin = "https://www.codebuddy.cn"
    override val summary = "/billing/meter/get-user-resource-summary"
    override val usage = "/billing/meter/get-user-request-usage"
    override val packages = "/billing/meter/get-user-resource-free-packages"
}

/**
 * WorkBuddy 是**另一个产品**，不是 CodeBuddy 的别名：
 * 域不同（workbuddy.cn）、登录态是另一份、包的 code 白名单也是另一份。
 * 因此这里单独一套端点，绝不会拿 CodeBuddy 的凭据去请求它，反之亦然。
 */
object WorkBuddyEndpoints : BillingEndpoints {
    override val origin = "https://www.workbuddy.cn"
    override val summary = "/billing/meter/get-user-resource-summary"
    override val usage = "/billing/meter/get-user-request-usage"
    override val packages = "/billing/meter/get-user-resource-free-packages"

    /** 付费包账本走另一条路径，白名单与免费包不重叠 */
    const val PAID_PACKAGES = "/billing/meter/get-user-resource-paid-packages"
}

/** 按账号类型选接口族；以后加产品只改这里 */
fun endpointsOf(provider: String): BillingEndpoints =
    if (provider == Providers.WORKBUDDY) WorkBuddyEndpoints else Endpoints

/**
 * WebView 侧的 Cookie 读写。
 *
 * 系统 WebView 每个域只有一份登录态，所以"添加账号"的流程是：
 * 登录 → 把这一串 Cookie 拷出来加密存进 CredentialStore → 立刻清空该域，
 * 才登得进下一个账号。清空只影响本 App 的 WebView（app 私有目录），不碰系统浏览器。
 */
object SiteCookies {

    fun read(origin: String): String? =
        CookieManager.getInstance().getCookie(origin)?.takeIf { it.isNotBlank() }

    fun clearAllSites() {
        val manager = CookieManager.getInstance()
        manager.removeAllCookies(null)
        manager.flush()
    }
}

/**
 * 把用户从浏览器里复制的 Cookie 串整理成规范格式。
 *
 * 常见粘贴问题：带 `Cookie:` 前缀、换行/制表符、`=` 两边有空格；
 * 这些都会让 HTTP 头非法或让服务端解析不到登录态。
 */
fun normalizeCookieHeader(raw: String): String =
    raw.trim()
        .let { if (it.startsWith("Cookie:", true)) it.substringAfter(':').trim() else it }
        .split(';', '\n', '\r')
        .mapNotNull { part ->
            val p = part.trim()
            val eq = p.indexOf('=')
            if (eq <= 0) null
            else p.substring(0, eq).trim() + "=" + p.substring(eq + 1).trim()
        }
        .filter { it.length > 2 }
        .joinToString("; ")

/** Cookie 头里的字段名。只用于诊断提示，不涉及值。 */
fun cookieNames(header: String): List<String> =
    header.split(';').mapNotNull { part ->
        part.substringBefore('=').trim().ifBlank { null }
    }

/**
 * 账号请求应使用的 User-Agent。
 *
 * 粘贴登录的会话和浏览器 UA 是**精确绑定**的（实测差一个版本号就 401），
 * 所以有存下来的浏览器 UA 就必须原样使用；手机号登录的账号没有单独存，用 App 默认。
 */
fun codeBuddyUserAgent(context: Context, accountId: String?): String =
    accountId?.let { CredentialStore.userAgent(context, it) }
        ?: WebSettings.getDefaultUserAgent(context).replace("; wv", "")

data class PastedAuth(val cookie: String, val userAgent: String?)

/**
 * 解析粘贴内容。
 *
 * 支持三种来源：
 * 1. 请求标头块（每行 `name: value`）；
 * 2. cURL 命令（网络面板右键 → 复制 → 复制为 cURL，必有此选项）；
 * 3. 纯 Cookie 串（老用法，但拿不到 UA，多数情况下会被服务端拒绝）。
 *
 * 重点是 `cookie` 和 `user-agent`：会话和 UA 精确绑定，两者必须一起拿到。
 */
fun parsePastedHeaders(raw: String): PastedAuth {
    var cookie: String? = null
    var userAgent: String? = null

    raw.lineSequence().forEach { line ->
        val text = line.trim()
        val colon = text.indexOf(':')
        if (colon <= 0) return@forEach
        val key = text.substring(0, colon).trim().lowercase()
        val value = text.substring(colon + 1).trim()
        if (value.isEmpty()) return@forEach
        when (key) {
            "cookie" -> cookie = value
            "user-agent" -> userAgent = value
        }
    }

    if (cookie == null) cookie = cookieOption(raw)
    if (cookie == null) cookie = quotedHeader(raw, "cookie")
    if (userAgent == null) userAgent = quotedHeader(raw, "user-agent")
    return PastedAuth(cookie ?: raw.trim(), userAgent)
}

/**
 * cURL 并不总是用 `-H 'cookie: ...'`：浏览器复制出来的命令会把 Cookie 放在
 * `-b "..."` / `--cookie "..."` 里（不带 `cookie:` 前缀）。
 */
private fun cookieOption(raw: String): String? {
    val value = Regex("(?i)(?:-b|--cookie)\\s+\\^?[\"']([^\"']*)[\"']")
        .find(raw)?.groupValues?.get(1) ?: return null
    return cleanCurlValue(raw, value)
}

/**
 * cURL 里的 `-H 'cookie: ...'` / `-H ^"user-agent: ...^"`，以及 fetch 里的 `"cookie": "..."`。
 *
 * cmd 版 cURL 的转义和 bash 不同：含 `%` 的值会被包成 `^"..."^"`，`%` 写成 `%%`，
 * 括号、引号、管道等前面都会加 `^`。不解开这些转义，Cookie/UA 就和服务端看到的原文不一致。
 */
private fun quotedHeader(raw: String, name: String): String? {
    val sameQuoted = Regex("(?i)[\"']" + Regex.escape(name) + ":\\s*([^\"']*)[\"']")
        .find(raw)?.groupValues?.get(1)
    val separateQuoted = Regex("(?i)[\"']?" + Regex.escape(name) + "[\"']?\\s*:\\s*[\"']([^\"']*)[\"']")
        .find(raw)?.groupValues?.get(1)
    val value = (sameQuoted ?: separateQuoted) ?: return null
    return cleanCurlValue(raw, value)
}

/** 还原 cmd 版 cURL 的转义；bash 版没有这层转义，原样返回 */
private fun cleanCurlValue(raw: String, value: String): String? {
    var plain = value.trim()
    if (raw.contains("^\"")) {
        plain = plain.replace("%%", "%")
        // `^` 在 cmd 里转义下一个字符，括号/引号/管道/百分号都会被它包一层
        plain = Regex("\\^([\\s\\S])").replace(plain) { it.groupValues[1] }
    }
    return plain.removeSuffix("^").trim().takeIf { it.isNotEmpty() }
}

/**
 * L3 直连客户端。
 *
 * 已实测确认：这些接口是纯 Cookie 鉴权，没有签名头、没有 CSRF token。
 * 因此可以完全脱离 WebView 在后台静默同步 —— WorkManager 里也能跑。
 *
 * 凭据由调用方传入（来自 CredentialStore），不再从 CookieManager 现取：
 * 多账号要求同域能同时持有 N 份登录态。
 */
class CodeBuddyClient(
    private val userAgent: String,
    private val origin: String,
    private val cookie: String,
) {

    private val media = "application/json; charset=utf-8".toMediaType()

    /** 账号资料这类只读接口是 GET，不带 body */
    fun get(path: String): String {
        val request = Request.Builder()
            .url(origin + path)
            .header("Cookie", cookie)
            .header("User-Agent", userAgent)
            .header("Accept", "*/*")
            .header("Accept-Language", "zh-CN,zh;q=0.9")
            .header("Origin", origin)
            .header("Referer", origin + "/profile/plans-usage")
            .header("Sec-Fetch-Site", "same-origin")
            .header("Sec-Fetch-Mode", "cors")
            .header("Sec-Fetch-Dest", "empty")
            .get()
            .build()

        HTTP.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw IllegalStateException("HTTP ${response.code}（$path）：${text.take(160)}")
            }
            return text
        }
    }

    fun post(path: String, bodyJson: String): String {
        val (code, text) = postRaw(path, bodyJson)
        if (code !in 200..299) {
            throw IllegalStateException("HTTP $code（$path）：${text.take(160)}")
        }
        return text
    }

    /**
     * 原始响应：非 2xx 也照常返回。
     *
     * 签到接口用业务码表达结果（网关还会用 HTTP 400 包 code=10001），
     * 调用方需要看到 401 / 404 的原始 body，不能在这里直接抛。
     */
    fun postRaw(path: String, bodyJson: String): Pair<Int, String> {
        Log.d(TAG, "POST $origin$path cookie_len=${cookie.length} names=${cookieNames(cookie)}")

        val request = Request.Builder()
            .url(origin + path)
            .header("Cookie", cookie)
            .header("User-Agent", userAgent)
            .header("Content-Type", "application/json")
            .header("Accept", "application/json, text/plain, */*")
            .header("Accept-Language", "zh-CN,zh;q=0.9")
            .header("Origin", origin)
            .header("Referer", origin + "/profile/plans-usage")
            .header("X-Requested-With", "XMLHttpRequest")
            .header("Sec-Fetch-Site", "same-origin")
            .header("Sec-Fetch-Mode", "cors")
            .header("Sec-Fetch-Dest", "empty")
            .post(bodyJson.toRequestBody(media))
            .build()

        HTTP.newCall(request).execute().use { response ->
            return response.code to response.body?.string().orEmpty()
        }
    }

    private companion object {
        const val TAG = "Petrel"

        val HTTP: OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()
    }
}

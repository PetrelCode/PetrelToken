package com.petrel.token

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.json.JSONObject

/**
 * M0 的核心：一个"会拍照"的 WebView。
 *
 * 请求签名、Cookie 刷新、风控全部由页面自己的 JS 完成，
 * 我们只在 document 开头挂两个钩子，把响应体旁路拷贝出来。
 */
object ProbeWebView {

    private const val TAG = "Petrel"
    private const val BRIDGE_NAME = "PetrelBridge"

    /** 只接受这些站点的回传，防止任意页面往我们的仓库写脏数据 */
    private val TRUSTED_DOMAINS = listOf(
        "codebuddy.cn", "workbuddy.cn", "trae.cn", "trae.ai", "trae.com.cn"
    )

    private fun mobileUa(ctx: android.content.Context): String =
        android.webkit.WebSettings.getDefaultUserAgent(ctx).replace("; wv", "")

    /**
     * 构造桌面 UA：平台标识换成 Windows，但 **内核版本必须保留真实值**。
     *
     * 踩过的坑：直接把整条 UA 换成抓包里的 Edg/156，站点会按 Chromium 156 做特性探测，
     * 而手机 WebView 内核通常低得多，于是用了不存在的 API，页面直接白/黑屏。
     * 只伪装平台、不伪造版本才不会漏。
     */
    private fun desktopUa(ctx: android.content.Context): String {
        val real = mobileUa(ctx)
        val version = Regex("Chrome/([0-9.]+)").find(real)?.groupValues?.getOrNull(1)
            ?: "120.0.0.0"
        return "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/$version Safari/537.36"
    }

    private fun isDesktopSite(url: String): Boolean =
        url.contains("trae.cn") || url.contains("doubao.com")

    /**
     * 按站点切换 UA 与视口策略。
     * 桌面站点用桌面 UA + 宽视口缩放，其余保持手机模式。
     */
    fun applyProfile(wv: WebView, url: String) {
        val desktop = isDesktopSite(url)
        val ua = if (desktop) desktopUa(wv.context) else mobileUa(wv.context)
        wv.settings.apply {
            userAgentString = ua
            useWideViewPort = desktop
            loadWithOverviewMode = desktop
        }
        Log.d(TAG, "profile desktop=$desktop ua=$ua")
    }

    @SuppressLint("SetJavaScriptEnabled")
    fun create(
        ctx: Context,
        captureEnabled: Boolean = true,
        onPageFinished: ((WebView, String?) -> Unit)? = null,
    ): WebView {
        val wv = WebView(ctx)
        // Compose AndroidView 默认给子 View 的 LayoutParams 是 WRAP_CONTENT，
        // WebView 会据此告诉 Blink 视口高度为 0，页面里的 100vh 全部变成 0（整页被裁成空白）。
        wv.layoutParams = android.view.ViewGroup.LayoutParams(
            android.view.ViewGroup.LayoutParams.MATCH_PARENT,
            android.view.ViewGroup.LayoutParams.MATCH_PARENT,
        )

        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(wv, true)
        }

        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            javaScriptCanOpenWindowsAutomatically = true
            setSupportMultipleWindows(false)
            // 视口与 UA 由 applyProfile() 按站点设置，这里只给手机模式的默认值
            useWideViewPort = false
            loadWithOverviewMode = false
            // 去掉 "; wv"：部分微信 OAuth 页面据此判定"非标准浏览器"并拒绝授权
            userAgentString = mobileUa(ctx)
        }

        wv.webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(msg: ConsoleMessage): Boolean {
                Log.d(TAG, "console[${msg.messageLevel()}] ${msg.message()} @${msg.lineNumber()}")
                ProbeLog.log("CONSOLE", "L${msg.messageLevel()} ${msg.message()} @${msg.lineNumber()}")
                return true
            }
        }

        if (captureEnabled) {
            installHooks(wv)
        } else {
            Log.d(TAG, "capture disabled, hooks skipped")
        }

        wv.webViewClient = object : WebViewClient() {

            override fun shouldOverrideUrlLoading(
                view: WebView,
                request: WebResourceRequest
            ): Boolean {
                val uri = request.url ?: return false
                val scheme = uri.scheme?.lowercase() ?: return false
                Log.d(TAG, "nav -> $uri")
                ProbeLog.log("NAV", uri.toString())
                if (scheme == "http" || scheme == "https") return false

                // weixin:// 之类的外部 App scheme 交给系统处理
                return runCatching {
                    ctx.startActivity(
                        Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                    true
                }.getOrDefault(false)
            }

            override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                super.onPageStarted(view, url, favicon)
                if (captureEnabled) {
                    // 兜底：不支持 DOCUMENT_START_SCRIPT 的老 WebView 靠这里补救。
                    // 脚本自带幂等守卫，重复注入无副作用。
                    view.evaluateJavascript(HOOK_SCRIPT, null)
                }
            }

            override fun onPageFinished(view: WebView, url: String?) {
                super.onPageFinished(view, url)
                // 把 Cookie 落盘，否则进程被杀后登录态丢失
                CookieManager.getInstance().flush()
                Log.d(TAG, "loaded -> $url")
                ProbeLog.log("PAGE", url.orEmpty())
                onPageFinished?.invoke(view, url)
            }
        }

        return wv
    }

    private fun installHooks(wv: WebView) {

        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            WebViewCompat.addWebMessageListener(wv, BRIDGE_NAME, setOf("*")) { _, message, source, _, _ ->
                val host = source?.host.orEmpty()
                val trusted = TRUSTED_DOMAINS.any { host == it || host.endsWith(".$it") }
                val raw = message.data
                if (!trusted) {
                    Log.w(TAG, "drop message from untrusted origin: $host")
                } else if (raw != null) {
                    runCatching {
                        val obj = JSONObject(raw)
                        CaptureStore.addFromBridge(
                            url = obj.optString("url"),
                            status = obj.optInt("status"),
                            body = obj.optString("body"),
                            method = obj.optString("method"),
                            headers = obj.optString("headers"),
                            reqBody = obj.optString("reqBody")
                        )
                    }.onFailure { Log.w(TAG, "bad bridge payload: ${it.message}") }
                }
            }
        } else {
            Log.w(TAG, "WebView 不支持 WEB_MESSAGE_LISTENER，M0 无法采集，请升级 Android System WebView")
        }

        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            // "*" 是刻意的：探索阶段要看到 OAuth 跳转、登录态刷新等全链路请求
            WebViewCompat.addDocumentStartJavaScript(wv, HOOK_SCRIPT, setOf("*"))
        } else {
            Log.w(TAG, "WebView 不支持 DOCUMENT_START_SCRIPT，退化为 onPageStarted 注入（可能丢首屏请求）")
        }
    }
}

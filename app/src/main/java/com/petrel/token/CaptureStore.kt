package com.petrel.token

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Toast
import androidx.compose.runtime.mutableStateListOf
import androidx.core.content.FileProvider
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class Capture(
    val id: Long,
    val ts: Long,
    val url: String,
    val status: Int,
    val body: String,
    val method: String = "",
    val headers: String = "",
    val reqBody: String = "",
) {
    /** 只取路径部分，方便在列表里扫读 */
    val shortUrl: String
        get() = url.replace(Regex("^https?://"), "")
            .substringBefore('?')
            .take(120)

    val sizeLabel: String
        get() = if (body.length < 1024) "${body.length} B" else String.format(Locale.US, "%.1f KB", body.length / 1024f)

    val timeLabel: String
        get() = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(ts))

    val isJson: Boolean
        get() = body.trimStart().let { it.startsWith("{") || it.startsWith("[") }

    val isProbe: Boolean
        get() = url.startsWith("probe://")

    /** 缩进格式化；不是 JSON 就原样返回 */
    fun pretty(): String {
        val t = body.trim()
        if (t.isEmpty()) return body
        return runCatching {
            when {
                t.startsWith("{") -> JSONObject(t).toString(2)
                t.startsWith("[") -> JSONArray(t).toString(2)
                else -> body
            }
        }.getOrDefault(body)
    }
}

/**
 * M0 阶段的极简采集仓库：内存持有 + 导出文件。
 * 走 M2 时会换成 Room，此处刻意不做持久化。
 */
object CaptureStore {

    private val main = Handler(Looper.getMainLooper())

    private val _items = mutableStateListOf<Capture>()
    val items: List<Capture> get() = _items

    private var seq = 0L

    /** 必须切主线程：桥回调在 WebView 线程上触发，直接改状态会崩 Compose */
    fun addFromBridge(
        url: String,
        status: Int,
        body: String,
        method: String,
        headers: String,
        reqBody: String,
    ) {
        main.post { add(url, status, body, method, headers, reqBody) }
    }

    private fun add(
        url: String,
        status: Int,
        body: String,
        method: String,
        headers: String,
        reqBody: String,
    ) {
        // 同一 URL 只保留最新一份，减少噪音
        val exist = _items.indexOfFirst { it.url == url }
        if (exist >= 0) _items.removeAt(exist)
        _items.add(0, Capture(++seq, System.currentTimeMillis(), url, status, body, method, headers, reqBody))
        // 探测结果同时打到 logcat，便于不接 UI 也能看结论
        if (url.startsWith("probe://")) {
            Log.d("Petrel", "PROBE $url\n${body.take(2000)}")
            ProbeLog.log("PROBE", "$url ${body.take(4000)}")
        } else {
            Log.d(
                "Petrel",
                "CAP ${method.ifBlank { "?" }} $status ${url.take(140)} req=${reqBody.take(400).replace("\n", " ")}"
            )
            ProbeLog.log(
                "CAP",
                "${method.ifBlank { "?" }} $status ${url.take(300)} req=${reqBody.take(1000)} resp=${body.take(4000)}"
            )
        }
        while (_items.size > 200) _items.removeAt(_items.lastIndex)
    }

    /** 供探针页本地发起的测试请求使用，结果同样出现在捕获列表里 */
    fun addLocal(
        url: String,
        status: Int,
        body: String,
        method: String = "POST",
        headers: String = "",
        reqBody: String = "",
    ) = addFromBridge(url, status, body, method, headers, reqBody)

    fun clear() = _items.clear()

    private fun render(c: Capture, withMeta: Boolean): String {
        val sb = StringBuilder()
        sb.append("// ").append(c.timeLabel).append("  ")
            .append(if (c.method.isBlank()) "?" else c.method).append("  ")
            .append("HTTP ").append(c.status).append("  ").append(c.url)
        if (withMeta) {
            if (c.reqBody.isNotBlank()) sb.append("\n// request: ").append(c.reqBody)
            if (c.headers.isNotBlank()) sb.append("\n// headers: ").append(c.headers)
        }
        sb.append("\n").append(c.pretty())
        return sb.toString()
    }

    fun copyAll(ctx: Context) {
        if (_items.isEmpty()) {
            toast(ctx, "还没有捕获到任何数据")
            return
        }
        val txt = _items.sortedBy { it.ts }.joinToString("\n\n========== 8< ==========\n\n") { render(it, true) }
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("petrel-m0", txt))
        toast(ctx, "已复制 ${_items.size} 条（${txt.length} 字符）")
    }

    fun copyOne(ctx: Context, c: Capture) {
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("petrel-m0", render(c, true)))
        toast(ctx, "已复制")
    }

    /** 导出到外部私有目录并拉起分享，方便直接把 JSON 发出来分析 */
    fun exportAndShare(ctx: Context) {
        if (_items.isEmpty()) {
            toast(ctx, "还没有捕获到任何数据")
            return
        }
        val root = ctx.getExternalFilesDir(null) ?: ctx.filesDir
        val dir = File(root, "m0-captures").apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val file = File(dir, "petrel-m0-$stamp.json")

        val arr = JSONArray()
        _items.sortedBy { it.ts }.forEach {
            arr.put(JSONObject().apply {
                put("ts", it.ts)
                put("method", it.method)
                put("status", it.status)
                put("url", it.url)
                put("reqBody", it.reqBody)
                put("headers", it.headers)
                put("body", it.body)
            })
        }
        val rootObj = JSONObject().apply {
            put("exportedAt", stamp)
            put("count", arr.length())
            put("captures", arr)
        }
        file.writeText(rootObj.toString(2))

        runCatching {
            val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", file)
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "application/json"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, "PetrelToken M0 采集结果")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            ctx.startActivity(Intent.createChooser(send, "导出采集结果").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
        }.onFailure {
            toast(ctx, "已写入 ${file.absolutePath}，但分享失败：${it.message}")
        }
    }

    private fun toast(ctx: Context, msg: String) {
        main.post { Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show() }
    }
}

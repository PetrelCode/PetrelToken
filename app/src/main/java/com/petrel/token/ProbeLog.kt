package com.petrel.token

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 探针页的日志记录：把抓包、控制台、导航、调试操作落到本机文件，便于导出给别人分析。
 *
 * 只写应用私有目录，不采集业务数据；默认关闭，用户在探针页手动打开才记录。
 * 单文件超过 2MB 自动滚动一份 probe.1.log，避免无限增长。
 */
object ProbeLog {

    private const val PREFS = "petrel_probe"
    private const val K_RECORDING = "recording"
    private const val MAX_BYTES = 2L * 1024 * 1024
    private const val FILE_NAME = "probe.log"

    private val lock = Any()
    private var app: Context? = null

    /** 当前是否在记录，UI 直接读这个状态 */
    var recording by mutableStateOf(false)
        private set

    /** 本次进程内追加的行数，配合文件大小一起展示 */
    var lines by mutableIntStateOf(0)
        private set

    var sizeKb by mutableFloatStateOf(0f)
        private set

    /** 必须在有 Context 的地方调用一次（探针页进入时） */
    fun install(ctx: Context) {
        if (app != null) return
        val application = ctx.applicationContext
        app = application
        recording = prefs(application).getBoolean(K_RECORDING, false)
        val file = fileOf(application)
        sizeKb = file.length() / 1024f
        lines = if (file.exists()) file.readLines().size else 0
    }

    fun setRecording(ctx: Context, on: Boolean) {
        install(ctx)
        val application = ctx.applicationContext
        // 停止前先写一行，否则 recording 已经为 false，这行会被 log() 丢掉
        if (!on) log("SYS", "停止记录日志")
        recording = on
        prefs(application).edit().putBoolean(K_RECORDING, on).apply()
        if (on) {
            log("SYS", "开始记录日志 ${fileOf(application).absolutePath}")
        }
    }

    /** 记录一行；未开启或未初始化时静默丢弃 */
    fun log(tag: String, message: String) {
        if (!recording) return
        val ctx = app ?: return
        val file = fileOf(ctx)
        val line = "${timeLabel()} [$tag] ${message.replace("\n", " ⏎ ")}\n"
        synchronized(lock) {
            runCatching {
                file.parentFile?.mkdirs()
                if (file.length() > MAX_BYTES) {
                    val old = File(file.parentFile, "probe.1.log")
                    old.delete()
                    file.renameTo(old)
                }
                file.appendText(line)
                lines += 1
                sizeKb = file.length() / 1024f
            }
        }
    }

    fun fileOf(ctx: Context): File = File(File(ctx.filesDir, "logs"), FILE_NAME)

    fun clear(ctx: Context) {
        synchronized(lock) {
            fileOf(ctx).delete()
            File(ctx.filesDir, "logs/probe.1.log").delete()
            lines = 0
            sizeKb = 0f
        }
    }

    /** 把日志作为文本文件分享出去，接不上分享面板时提示路径 */
    fun exportAndShare(ctx: Context): String {
        val file = fileOf(ctx)
        if (!file.exists() || file.length() == 0L) return "还没有日志，先打开「记录日志」再操作"
        return runCatching {
            val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", file)
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, "PetrelToken 探针日志")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            ctx.startActivity(Intent.createChooser(send, "导出探针日志").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
            "已导出 ${file.name}"
        }.getOrElse { "已写入 ${file.absolutePath}，分享失败：${it.message}" }
    }

    fun pathLabel(ctx: Context): String = fileOf(ctx).absolutePath

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun timeLabel(): String =
        SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US).format(Date())
}

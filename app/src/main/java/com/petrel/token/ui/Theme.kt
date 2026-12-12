package com.petrel.token.ui

import android.content.Context
import android.content.res.Configuration
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.petrel.token.data.Settings

/** 显示模式：跟随系统 / 浅色 / 深色 */
internal enum class ThemeMode(val key: String, val label: String, val summary: String) {
    SYSTEM("system", "自动切换", "跟随系统深浅色"),
    LIGHT("light", "浅色模式", "始终使用浅色界面"),
    DARK("dark", "深色模式", "始终使用深色界面");

    companion object {
        fun of(key: String): ThemeMode = entries.firstOrNull { it.key == key } ?: SYSTEM
    }
}

/**
 * 全局深浅色开关。
 *
 * Design.kt 里的颜色是顶层常量、被各个页面直接引用，改成 CompositionLocal
 * 要动所有调用点；这里用快照状态当开关，常量 getter 读到它，
 * 切换时 Compose 能追踪到读取并自动重组。
 */
internal object AppTheme {

    var dark by mutableStateOf(false)
        private set

    fun currentMode(context: Context): ThemeMode = ThemeMode.of(Settings.themeMode(context))

    fun apply(context: Context, mode: ThemeMode = currentMode(context)) {
        dark = when (mode) {
            ThemeMode.DARK -> true
            ThemeMode.LIGHT -> false
            ThemeMode.SYSTEM -> systemInDark(context)
        }
    }

    /** 跟随系统时，系统深浅色变化由 Compose 的 [isSystemInDarkTheme] 通知 */
    fun apply(mode: ThemeMode, systemDark: Boolean) {
        dark = when (mode) {
            ThemeMode.DARK -> true
            ThemeMode.LIGHT -> false
            ThemeMode.SYSTEM -> systemDark
        }
    }

    private fun systemInDark(context: Context): Boolean =
        (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
}

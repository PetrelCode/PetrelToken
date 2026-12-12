package com.petrel.token.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * 「我的」页里的提醒与自动化开关。
 *
 * 只有几个布尔值和时间，用 SharedPreferences 就够：后台闹钟和通知接收器
 * 也要直接读它，走序列化的状态流反而更绕。
 */
object Settings {

    private const val PREFS = "petrel_settings"
    private const val K_EXPIRY = "expiry_reminder"
    private const val K_CHECKIN = "checkin_reminder"
    private const val K_CHECKIN_MINUTE = "checkin_minute"
    private const val K_AUTO_CHECKIN = "auto_checkin"
    private const val K_LAST_EXPIRY = "last_expiry_notify"
    private const val K_AUTO_DAY = "auto_checkin_day"
    private const val K_NOTIF_ASKED = "notification_asked"
    private const val K_AUTO_MINUTE = "auto_checkin_minute"
    /** 语义与旧的 checkin_on_launch 相反（旧值 false 恰好等于新的「补签」），换新键避免沿用歧义状态 */
    private const val K_MAKEUP = "auto_makeup"
    private const val K_LAST_RUN_AT = "auto_checkin_last_at"
    private const val K_LAST_RUN_TEXT = "auto_checkin_last_text"
    private const val K_ALARM_CAN_EXACT = "alarm_can_exact"
    private const val K_ALARM_IS_EXACT = "alarm_is_exact"
    private const val K_ALARM_CLOCK = "auto_checkin_alarm_clock"
    private const val K_CHECKIN_LOG = "checkin_log"
    private const val K_THEME_MODE = "theme_mode"

    /** 执行记录最多留 60 条，够翻，也不会把 prefs 撑大 */
    private const val LOG_LIMIT = 60

    /** 积分包到期前多少天提醒，先固定 7 天 */
    const val EXPIRY_LEAD_DAYS = 7

    private fun p(ctx: Context) =
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** 显示模式：system / light / dark，默认跟随系统 */
    fun themeMode(ctx: Context): String = p(ctx).getString(K_THEME_MODE, "system").orEmpty()
    fun setThemeMode(ctx: Context, mode: String) =
        p(ctx).edit().putString(K_THEME_MODE, mode).apply()

    fun expiryReminder(ctx: Context): Boolean = p(ctx).getBoolean(K_EXPIRY, true)
    fun setExpiryReminder(ctx: Context, on: Boolean) =
        p(ctx).edit().putBoolean(K_EXPIRY, on).apply()

    fun checkinReminder(ctx: Context): Boolean = p(ctx).getBoolean(K_CHECKIN, false)
    fun setCheckinReminder(ctx: Context, on: Boolean) =
        p(ctx).edit().putBoolean(K_CHECKIN, on).apply()

    /** 每天提醒的分钟数（0–1439），默认 09:00 */
    fun checkinMinute(ctx: Context): Int = p(ctx).getInt(K_CHECKIN_MINUTE, 9 * 60)
    fun setCheckinMinute(ctx: Context, minute: Int) =
        p(ctx).edit().putInt(K_CHECKIN_MINUTE, minute).apply()

    /** 自动签到的触发时间，默认 09:00 */
    fun autoCheckinMinute(ctx: Context): Int = p(ctx).getInt(K_AUTO_MINUTE, 9 * 60)
    fun setAutoCheckinMinute(ctx: Context, minute: Int) =
        p(ctx).edit().putInt(K_AUTO_MINUTE, minute).apply()

    fun autoCheckin(ctx: Context): Boolean = p(ctx).getBoolean(K_AUTO_CHECKIN, false)
    fun setAutoCheckin(ctx: Context, on: Boolean) =
        p(ctx).edit().putBoolean(K_AUTO_CHECKIN, on).apply()

    /**
     * 自动补签（默认开）。
     *
     * 开着：过了「签到时间」之后再打开 App，会把今天还没签的账号补上；
     * 关掉：打开 App 不做任何签到，只等签到时间的闹钟或手动点。
     * 到点的闹钟不受这个开关影响，照常在设定时间跑。
     */
    fun autoMakeupCheckin(ctx: Context): Boolean = p(ctx).getBoolean(K_MAKEUP, true)
    fun setAutoMakeupCheckin(ctx: Context, on: Boolean) =
        p(ctx).edit().putBoolean(K_MAKEUP, on).apply()

    /**
     * 自动签到是否用「系统闹钟」方式触发（默认开）。
     *
     * 换成 setAlarmClock 后系统会当作用户闹钟对待，ColorOS 的深度睡眠一般不会压；
     * 代价是状态栏会显示闹钟图标。
     */
    fun alarmClockCheckin(ctx: Context): Boolean = p(ctx).getBoolean(K_ALARM_CLOCK, true)
    fun setAlarmClockCheckin(ctx: Context, on: Boolean) =
        p(ctx).edit().putBoolean(K_ALARM_CLOCK, on).apply()

    /** 上一次自动签到的执行时间（毫秒），0 表示还没跑过 */
    fun autoCheckinLastAt(ctx: Context): Long = p(ctx).getLong(K_LAST_RUN_AT, 0L)

    /** 上一次自动签到的结果摘要，如「成功 2 · 已签 1 · 失败 0」 */
    fun autoCheckinLastText(ctx: Context): String = p(ctx).getString(K_LAST_RUN_TEXT, "").orEmpty()

    fun setAutoCheckinLastRun(ctx: Context, at: Long, text: String) =
        p(ctx).edit().putLong(K_LAST_RUN_AT, at).putString(K_LAST_RUN_TEXT, text).apply()

    /** 一条执行记录里某个账号的结果 */
    data class CheckinLogAccount(
        val provider: String,
        val account: String,
        /** CLAIMED / ALREADY / FAILED */
        val state: String,
        val message: String,
        /** 本次真的领到的积分，已签与失败都是 0 */
        val credit: Int = 0,
        /** 账号头像，老记录没有这个字段，缺省回退产品图标 */
        val avatarUrl: String = "",
    )

    /** 一条自动签到执行记录 */
    data class CheckinLogEntry(
        val at: Long,
        val text: String,
        val claimed: Int = 0,
        val already: Int = 0,
        val failed: Int = 0,
        val credit: Int = 0,
        val durationMs: Long = 0,
        val accounts: List<CheckinLogAccount> = emptyList(),
    )

    /**
     * 追加一条执行记录（新的在前）。
     *
     * 只记真的跑过请求的那次，打开 App 空跑不写；最多留 [LOG_LIMIT] 条。
     */
    fun appendCheckinLog(
        ctx: Context,
        at: Long,
        text: String,
        claimed: Int,
        already: Int,
        failed: Int,
        credit: Int,
        durationMs: Long,
        accounts: List<CheckinLogAccount>,
    ) {
        val entry = CheckinLogEntry(at, text, claimed, already, failed, credit, durationMs, accounts)
        val list = listOf(entry) + checkinLog(ctx)
        val arr = JSONArray()
        list.take(LOG_LIMIT).forEach { item ->
            arr.put(
                JSONObject()
                    .put("at", item.at)
                    .put("text", item.text)
                    .put("claimed", item.claimed)
                    .put("already", item.already)
                    .put("failed", item.failed)
                    .put("credit", item.credit)
                    .put("duration", item.durationMs)
                    .put("accounts", JSONArray().apply {
                        item.accounts.forEach { acc ->
                            put(
                                JSONObject()
                                    .put("provider", acc.provider)
                                    .put("account", acc.account)
                                    .put("state", acc.state)
                                    .put("message", acc.message)
                                    .put("credit", acc.credit)
                                    .put("avatarUrl", acc.avatarUrl)
                            )
                        }
                    })
            )
        }
        p(ctx).edit().putString(K_CHECKIN_LOG, arr.toString()).apply()
    }

    /** 自动签到执行记录，新的在前；解析失败时当作没有记录 */
    fun checkinLog(ctx: Context): List<CheckinLogEntry> = runCatching {
        val raw = p(ctx).getString(K_CHECKIN_LOG, "").orEmpty()
        if (raw.isBlank()) return@runCatching emptyList()
        val arr = JSONArray(raw)
        (0 until arr.length()).mapNotNull { i ->
            val obj = arr.optJSONObject(i) ?: return@mapNotNull null
            val accounts = obj.optJSONArray("accounts")
            val text = obj.optString("text", "")
            var claimed = obj.optInt("claimed", 0)
            var already = obj.optInt("already", 0)
            var failed = obj.optInt("failed", 0)
            // 旧版记录只有一句摘要：从文案里还原数量，至少让历史行显示得对
            if (claimed + already + failed == 0) {
                val full = Regex("成功\\s*(\\d+)\\s*·\\s*已签\\s*(\\d+)\\s*·\\s*失败\\s*(\\d+)").find(text)
                val part = Regex("已签\\s*(\\d+)\\s*·\\s*失败\\s*(\\d+)").find(text)
                when {
                    full != null -> {
                        claimed = full.groupValues[1].toInt()
                        already = full.groupValues[2].toInt()
                        failed = full.groupValues[3].toInt()
                    }

                    part != null -> {
                        already = part.groupValues[1].toInt()
                        failed = part.groupValues[2].toInt()
                    }
                }
            }
            CheckinLogEntry(
                at = obj.optLong("at", 0L),
                text = text,
                claimed = claimed,
                already = already,
                failed = failed,
                credit = obj.optInt("credit", 0),
                durationMs = obj.optLong("duration", 0L),
                accounts = if (accounts == null) emptyList() else (0 until accounts.length()).mapNotNull { k ->
                    val a = accounts.optJSONObject(k) ?: return@mapNotNull null
                    CheckinLogAccount(
                        provider = a.optString("provider", ""),
                        account = a.optString("account", ""),
                        state = a.optString("state", "FAILED"),
                        message = a.optString("message", ""),
                        credit = a.optInt("credit", 0),
                        avatarUrl = a.optString("avatarUrl", ""),
                    )
                },
            )
        }
    }.getOrDefault(emptyList())

    /** 上次排自动签到闹钟时，系统是否允许精确闹钟 */
    fun alarmCanExact(ctx: Context): Boolean = p(ctx).getBoolean(K_ALARM_CAN_EXACT, false)

    /** 上次自动签到闹钟最终有没有排成精确（false = 退回了非精确） */
    fun alarmScheduledExact(ctx: Context): Boolean = p(ctx).getBoolean(K_ALARM_IS_EXACT, false)

    fun setAlarmSchedule(ctx: Context, canExact: Boolean, exact: Boolean) =
        p(ctx).edit()
            .putBoolean(K_ALARM_CAN_EXACT, canExact)
            .putBoolean(K_ALARM_IS_EXACT, exact)
            .apply()

    /** 上一次发过期提醒的日期（yyyy-MM-dd），用来保证一天最多一条 */
    internal fun lastExpiryNotifyDay(ctx: Context): String =
        p(ctx).getString(K_LAST_EXPIRY, "").orEmpty()

    internal fun setLastExpiryNotifyDay(ctx: Context, day: String) =
        p(ctx).edit().putString(K_LAST_EXPIRY, day).apply()

    /** 是否已经弹过一次通知权限申请，避免每次启动都打扰 */
    fun notificationAsked(ctx: Context): Boolean = p(ctx).getBoolean(K_NOTIF_ASKED, false)
    fun setNotificationAsked(ctx: Context, asked: Boolean) =
        p(ctx).edit().putBoolean(K_NOTIF_ASKED, asked).apply()

    /**
     * 某个产品自动签到成功的日期，同一天不重复调用。
     * 按产品分开记：签到一个产品不能把其它产品也标成"今天已完成"。
     */
    fun autoCheckinDay(ctx: Context, provider: String): String =
        p(ctx).getString(K_AUTO_DAY + "_" + provider, "").orEmpty()

    fun setAutoCheckinDay(ctx: Context, provider: String, day: String) =
        p(ctx).edit().putString(K_AUTO_DAY + "_" + provider, day).apply()
}

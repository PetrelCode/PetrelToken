package com.petrel.token.reminder

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings as AndroidSettings
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.petrel.token.MainActivity
import com.petrel.token.R
import com.petrel.token.data.AppDatabase
import com.petrel.token.data.Providers
import com.petrel.token.data.Settings
import com.petrel.token.net.CodeBuddyCheckin
import com.petrel.token.net.CodeBuddyClient
import com.petrel.token.net.CredentialStore
import com.petrel.token.net.TraeCheckin
import com.petrel.token.net.TraeClient
import com.petrel.token.net.codeBuddyUserAgent
import com.petrel.token.net.endpointsOf
import com.petrel.token.sync.SyncEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime
import java.util.Locale

/**
 * 本地提醒：积分包到期、每日签到。
 *
 * 没引 WorkManager —— 需求只是"某个时间点弹一条"，闹钟 + 广播就够，
 * 也省掉一个后台任务调度器。
 */
object Reminders {

    private const val CHANNEL_ID = "petrel_reminders"
    private const val ID_EXPIRY = 2001
    private const val ID_CHECKIN = 2002
    private const val ID_CHECKIN_RESULT = 2003
    private const val DAY_MS = 86_400_000L

    fun ensureChannel(ctx: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "提醒", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "积分包到期、每日签到"
            }
        )
    }

    /** Android 13+ 没授权就不弹，避免每天静默失败 */
    fun canNotify(ctx: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                ctx, Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return false
        }
        return NotificationManagerCompat.from(ctx).areNotificationsEnabled()
    }

    /** @return 是否真的弹出来了；没通知权限时返回 false，调用方可以退化成 toast */
    private fun post(ctx: Context, id: Int, title: String, text: String): Boolean {
        if (!canNotify(ctx)) return false
        ensureChannel(ctx)
        val open = PendingIntent.getActivity(
            ctx,
            0,
            Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(ctx, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        return runCatching { NotificationManagerCompat.from(ctx).notify(id, notification) }.isSuccess
    }

    /**
     * 启动时检查一次即将到期的积分包。
     * 同一天只提醒一次：启动频率可能很高，不能每次都弹。
     */
    suspend fun checkExpiry(ctx: Context) {
        if (!Settings.expiryReminder(ctx)) return
        val today = LocalDate.now().toString()
        if (Settings.lastExpiryNotifyDay(ctx) == today) return

        val now = System.currentTimeMillis()
        val soon = AppDatabase.get(ctx).packages()
            .expiringSoon(now, now + Settings.EXPIRY_LEAD_DAYS * DAY_MS)
        if (soon.isEmpty()) return

        Settings.setLastExpiryNotifyDay(ctx, today)
        val total = soon.sumOf { it.remain }
        post(
            ctx,
            ID_EXPIRY,
            "积分包即将过期",
            "${soon.size} 个积分包将在 ${Settings.EXPIRY_LEAD_DAYS} 天内到期，共 " +
                "${String.format(Locale.US, "%.2f", total)} 积分"
        )
    }

    /** 按设置里的时间，排下一次签到提醒；关掉时取消已有闹钟 */
    fun scheduleCheckinReminder(ctx: Context) {
        scheduleDaily(ctx, 0, CheckinReminderReceiver::class.java, Settings.checkinReminder(ctx)) {
            Settings.checkinMinute(ctx)
        }
    }

    /** 自动签到的时间闹钟。和提醒分开排，两边互不影响 */
    fun scheduleAutoCheckin(ctx: Context) {
        scheduleDaily(
            ctx = ctx,
            requestCode = 1,
            receiver = AutoCheckinReceiver::class.java,
            enabled = Settings.autoCheckin(ctx),
            minuteOfDay = { Settings.autoCheckinMinute(ctx) },
            useAlarmClock = Settings.alarmClockCheckin(ctx),
            track = true,
        )
    }

    /**
     * Android 12+ 是否允许精确闹钟。
     *
     * `SCHEDULE_EXACT_ALARM` 在 13+ 默认是关的，得用户去「闹钟和提醒」里允许；
     * 没允许时只能退回非精确闹钟，系统允许晚到最多 1 小时。
     */
    fun canScheduleExact(ctx: Context): Boolean =
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            true
        } else {
            runCatching {
                ctx.getSystemService(AlarmManager::class.java)?.canScheduleExactAlarms() == true
            }.getOrDefault(false)
        }

    /**
     * 系统里是否已经允许「完全允许后台行为 / 不限制电量」。
     *
     * 没开时 Doze 会掐后台网络、延迟闹钟，自动签到到点可能因为进程被冻结而整段跳过。
     */
    fun ignoringBatteryOptimizations(ctx: Context): Boolean = runCatching {
        ctx.getSystemService(PowerManager::class.java)
            ?.isIgnoringBatteryOptimizations(ctx.packageName) == true
    }.getOrDefault(false)

    /**
     * 弹系统授权框申请「不限制电量」。
     *
     * 部分 ROM 没有这个弹窗入口，或系统认为不该弹时 startActivity 会失败，
     * 返回 false 交给调用方退回电池优化列表。
     */
    fun requestIgnoreBatteryOptimizations(ctx: Context): Boolean = runCatching {
        ctx.startActivity(
            Intent(
                AndroidSettings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                Uri.parse("package:" + ctx.packageName),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        true
    }.getOrDefault(false)

    /** 打不开申请弹窗、或用户要撤销时，退回到系统的电池优化列表自己找 */
    fun openBatteryOptimizationSettings(ctx: Context) {
        runCatching {
            ctx.startActivity(
                Intent(AndroidSettings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }

    private fun scheduleDaily(
        ctx: Context,
        requestCode: Int,
        receiver: Class<*>,
        enabled: Boolean,
        /** 记录本次有没有排成精确闹钟，供签到页自愈和排查 */
        track: Boolean = false,
        /** 用 setAlarmClock 排：系统当用户闹钟对待，OEM 省电策略一般不会延迟 */
        useAlarmClock: Boolean = false,
        minuteOfDay: () -> Int,
    ) {
        val am = ctx.getSystemService(AlarmManager::class.java) ?: return
        val pending = PendingIntent.getBroadcast(
            ctx,
            requestCode,
            Intent(ctx, receiver),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        am.cancel(pending)
        if (!enabled) return

        val minute = minuteOfDay()
        val now = ZonedDateTime.now()
        var next = now.toLocalDate()
            .atTime(LocalTime.of(minute / 60, minute % 60))
            .atZone(now.zone)
        if (!next.isAfter(now)) next = next.plusDays(1)

        val triggerAt = next.toInstant().toEpochMilli()
        // 有精确闹钟权限就准点，没有就退回非精确（最多晚 1 小时），至少不会漏
        val canExact = canScheduleExact(ctx)
        var exact = false
        runCatching {
            when {
                !canExact -> Unit
                useAlarmClock -> {
                    // 状态栏会显示闹钟图标，点它打开 App
                    val show = PendingIntent.getActivity(
                        ctx,
                        requestCode,
                        Intent(ctx, MainActivity::class.java)
                            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                    )
                    am.setAlarmClock(AlarmManager.AlarmClockInfo(triggerAt, show), pending)
                    exact = true
                }

                else -> {
                    am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pending)
                    exact = true
                }
            }
        }
        if (!exact) {
            runCatching { am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pending) }
        }
        if (track) Settings.setAlarmSchedule(ctx, canExact = canExact, exact = exact)
    }

    fun notifyCheckin(ctx: Context) {
        post(
            ctx,
            ID_CHECKIN,
            "该签到了",
            "打开 PetrelToken，去概览页把今天的积分领了"
        )
    }

    /**
     * 启动/到点时的静默签到。
     *
     * 三个产品都是纯接口调用：CodeBuddy / WorkBuddy 共用 /v2/billing/meter 的签到接口，
     * Trae 走自己的直连客户端。两次实测（2026-12-06 / 12-08）都确认只吃 Cookie，
     * 所以不需要 WebView，后台直接跑。每个产品单独记日期，互不遮挡。
     *
     * @param fromAlarm 是否是「签到时间」的闹钟触发的。闹钟那次不受
     * [Settings.autoMakeupCheckin] 限制；启动时只有开了「自动补签」且已过签到时间才跑。
     *
     * 只要真的跑了签到（成功 / 失败 / 已签）就弹一条通知；闹钟到点但今天已全部签完
     * 也会发一条，避免看起来"没执行"。没有通知权限时返回一句话，交给调用方用 toast 兜底。
     *
     * @return 需要 toast 兜底的一句话；已经用通知告知、或启动时无事可做时返回 null
     */
    suspend fun autoCheckin(ctx: Context, fromAlarm: Boolean = false): String? =
        withContext(Dispatchers.IO) {
            if (!Settings.autoCheckin(ctx)) return@withContext null

            // 启动时：没开「自动补签」就什么都不做；开了也要过了签到时间才补
            if (!fromAlarm) {
                if (!Settings.autoMakeupCheckin(ctx)) return@withContext null
                val now = LocalTime.now()
                if (now.hour * 60 + now.minute < Settings.autoCheckinMinute(ctx)) {
                    return@withContext null
                }
            }

            val today = LocalDate.now().toString()
            val logins = AppDatabase.get(ctx).logins().all()
            val accounts = logins.filter { it.provider in AUTO_PROVIDERS }
            val startedAt = System.currentTimeMillis()
            val details = mutableListOf<Settings.CheckinLogAccount>()
            var claimedCredit = 0
            val claimed = mutableListOf<String>()
            val failures = mutableListOf<String>()
            var claimedCount = 0
            var alreadyCount = 0
            var failedCount = 0

            for (provider in AUTO_PROVIDERS) {
                if (Settings.autoCheckinDay(ctx, provider) == today) continue
                val providerAccounts = accounts.filter { it.provider == provider }
                if (providerAccounts.isEmpty()) continue

                var definitive = false
                for (account in providerAccounts) {
                    val cookie = CredentialStore.credential(ctx, account.id)
                    if (cookie.isNullOrBlank()) {
                        failedCount++
                        failures += Providers.label(provider) + " · " + account.nickname +
                            "：登录态已失效，请重新登录"
                        details += Settings.CheckinLogAccount(
                            provider = provider,
                            account = account.nickname,
                            state = "FAILED",
                            message = "登录态已失效",
                            avatarUrl = account.avatarUrl,
                        )
                        continue
                    }
                    val result = runCatching {
                        checkin(provider, codeBuddyUserAgent(ctx, account.id), cookie)
                    }.getOrNull()
                    if (result == null) {
                        failedCount++
                        failures += Providers.label(provider) + " · " + account.nickname + "：请求失败"
                        details += Settings.CheckinLogAccount(
                            provider = provider,
                            account = account.nickname,
                            state = "FAILED",
                            message = "请求失败",
                            avatarUrl = account.avatarUrl,
                        )
                        continue
                    }
                    when (result.state) {
                        CheckinState.CLAIMED -> {
                            definitive = true
                            claimedCount++
                            val credit = result.credit ?: 0
                            claimedCredit += credit
                            details += Settings.CheckinLogAccount(
                                provider = provider,
                                account = account.nickname,
                                state = "CLAIMED",
                                message = result.message,
                                credit = credit,
                                avatarUrl = account.avatarUrl,
                            )
                            claimed += Providers.label(provider) + " " + result.message
                            runCatching { SyncEngine(ctx).syncAccount(account.id) }
                        }

                        CheckinState.ALREADY -> {
                            definitive = true
                            alreadyCount++
                            details += Settings.CheckinLogAccount(
                                provider = provider,
                                account = account.nickname,
                                state = "ALREADY",
                                message = result.message,
                                avatarUrl = account.avatarUrl,
                            )
                        }

                        CheckinState.FAILED -> {
                            failedCount++
                            failures += Providers.label(provider) + " · " + account.nickname +
                                "：" + result.message
                            details += Settings.CheckinLogAccount(
                                provider = provider,
                                account = account.nickname,
                                state = "FAILED",
                                message = result.message,
                                avatarUrl = account.avatarUrl,
                            )
                        }
                    }
                }

                // 全部失败（多半是断网）就不记日子，下次启动再试
                if (definitive) Settings.setAutoCheckinDay(ctx, provider, today)
            }

            // 只有真的发过请求（至少一个账号）才更新「上次自动签到」。
            // 今天各产品都已签到时这里什么都不做，避免每次打开 App 都把时间刷成"刚刚"。
            val total = claimedCount + alreadyCount + failedCount
            if (total > 0) {
                val record = if (claimedCount > 0) {
                    "成功 $claimedCount · 已签 $alreadyCount · 失败 $failedCount"
                } else {
                    "已签 $alreadyCount · 失败 $failedCount"
                }
                val now = System.currentTimeMillis()
                Settings.setAutoCheckinLastRun(ctx, now, record)
                Settings.appendCheckinLog(
                    ctx = ctx,
                    at = now,
                    text = record,
                    claimed = claimedCount,
                    already = alreadyCount,
                    failed = failedCount,
                    credit = claimedCredit,
                    durationMs = now - startedAt,
                    accounts = details,
                )
            }

            // 只有真的发过请求才发通知。闹钟到点但今天早已全部签完时保持安静：
            // 再发一条「全部账号都已签到」，它的时间会和记录页里上一轮的执行时间对不上，
            // 看起来像另一次签到（14:17 的记录 + 14:22 的通知就是这么来的）。
            if (total == 0 && !(fromAlarm && accounts.isEmpty())) return@withContext null

            val counts = "成功 $claimedCount · 已签 $alreadyCount · 失败 $failedCount"
            val title = when {
                claimedCount > 0 -> "自动签到完成"
                failedCount > 0 && alreadyCount == 0 -> "自动签到失败"
                else -> "自动签到"
            }
            val text = when {
                total == 0 -> "还没有添加账号，暂时无法自动签到"
                claimed.isEmpty() && failures.isEmpty() -> "今天已签到过 $alreadyCount 个账号，余额无变化"
                else -> counts + (claimed + failures).joinToString("") { "\n" + it }
            }
            // 闹钟触发时用户看不到界面，结果一律走通知；没通知权限才退回 toast
            val posted = post(ctx, ID_CHECKIN_RESULT, title, text)
            if (posted) null else "$title：$text"
        }

    /** 手动一键签到的单条结果 */
    data class CheckinReport(
        val provider: String,
        val account: String,
        val ok: Boolean,
        /** 本次真的领到了积分（不是"今天已签"） */
        val claimed: Boolean,
        val message: String,
        /** 本次领到的积分，已签/失败为 null */
        val credit: Int? = null,
        /** 账号头像，写进签到记录用 */
        val avatarUrl: String = "",
    )

    /**
     * 手动一键签到：不看「自动签到」开关，也不写日期标记，点一次就把所有账号打一遍。
     *
     * claim 本身幂等，重复点最多拿到 10001「今天已签到」；领到积分的账号顺手刷一次余额。
     */
    suspend fun checkinNow(ctx: Context): List<CheckinReport> = withContext(Dispatchers.IO) {
        val accounts = AppDatabase.get(ctx).logins().all()
            .filter { it.provider in AUTO_PROVIDERS }

        accounts.map { account ->
            val cookie = CredentialStore.credential(ctx, account.id)
            if (cookie.isNullOrBlank()) {
                return@map CheckinReport(
                    provider = account.provider,
                    account = account.nickname,
                    ok = false,
                    claimed = false,
                    message = "缺少登录态，请重新登录",
                    avatarUrl = account.avatarUrl,
                )
            }

            val result = runCatching {
                checkin(account.provider, codeBuddyUserAgent(ctx, account.id), cookie)
            }.getOrNull()
                ?: return@map CheckinReport(
                    provider = account.provider,
                    account = account.nickname,
                    ok = false,
                    claimed = false,
                    message = "请求失败，检查网络后重试",
                    avatarUrl = account.avatarUrl,
                )

            if (result.state == CheckinState.CLAIMED) {
                runCatching { SyncEngine(ctx).syncAccount(account.id) }
            }
            CheckinReport(
                provider = account.provider,
                account = account.nickname,
                ok = result.state != CheckinState.FAILED,
                claimed = result.state == CheckinState.CLAIMED,
                message = result.message,
                credit = result.credit,
                avatarUrl = account.avatarUrl,
            )
        }
    }

    /** 一个账号当前的签到状态 */
    enum class CheckinStatus {
        /** 今天已领取 */
        DONE,

        /** 今天还能领 */
        PENDING,

        /** 活动没开在这个账号上 */
        UNAVAILABLE,

        /** 查询失败（登录态、网络、接口变更） */
        UNKNOWN,
    }

    data class AccountStatus(
        val provider: String,
        val account: String,
        val status: CheckinStatus,
        /** 连签天数 / 今日额度这类展示信息，或失败原因 */
        val detail: String,
        /** 连签天数，Trae 没有这个字段 */
        val streak: Int? = null,
        /** 今天已经领到的额度 */
        val todayCredit: Int? = null,
        /** 今天的总额度（CodeBuddy 是 100/100 的后者） */
        val dailyCredit: Int? = null,
        /** 账号头像，没有就用产品图标 */
        val avatarUrl: String = "",
    )

    /**
     * 查所有账号当前的签到状态（只查不领）。
     *
     * 状态接口只做展示：CodeBuddy 那边 `today_checked_in` 有快照延迟，
     * 刚签完的账号由 UI 用 claim 结果覆盖，不靠它判断。
     */
    /**
     * 参与自动签到的账号数。
     *
     * 签到页用它判断缓存还能不能用：新增/删除账号后数量一定变，必须重查，
     * 否则页面会一直显示旧的名单。
     */
    suspend fun autoAccountCount(ctx: Context): Int = withContext(Dispatchers.IO) {
        AppDatabase.get(ctx).logins().all().count { it.provider in AUTO_PROVIDERS }
    }

    suspend fun checkinStatuses(ctx: Context): List<AccountStatus> = withContext(Dispatchers.IO) {
        AppDatabase.get(ctx).logins().all()
            .filter { it.provider in AUTO_PROVIDERS }
            .map { account ->
                val cookie = CredentialStore.credential(ctx, account.id)
                when {
                    cookie.isNullOrBlank() -> AccountStatus(
                        provider = account.provider,
                        account = account.nickname,
                        status = CheckinStatus.UNKNOWN,
                        detail = "缺少登录态，请重新登录",
                        avatarUrl = account.avatarUrl,
                    )

                    account.provider == Providers.TRAE ->
                        traeStatus(account.provider, account.nickname, cookie, account.avatarUrl)

                    else ->
                        codeBuddyStatus(
                            account.provider,
                            account.nickname,
                            codeBuddyUserAgent(ctx, account.id),
                            cookie,
                            account.avatarUrl,
                        )
                }
            }
    }

    private fun codeBuddyStatus(
        provider: String,
        name: String,
        ua: String,
        cookie: String,
        avatar: String = "",
    ): AccountStatus {
        val client = CodeBuddyClient(ua, endpointsOf(provider).origin, cookie)
        val snapshot = runCatching { CodeBuddyCheckin.snapshot(client) }.getOrElse { e ->
            return AccountStatus(provider, name, CheckinStatus.UNKNOWN, "查询失败：${e.message}", avatarUrl = avatar)
        }
        snapshot.error?.let {
            return AccountStatus(provider, name, CheckinStatus.UNKNOWN, it, avatarUrl = avatar)
        }

        val detail = buildList {
            snapshot.streak?.let { add("连签 $it 天") }
            if (snapshot.todayCredit != null || snapshot.dailyCredit != null) {
                add("今日 ${snapshot.todayCredit ?: "?"}/${snapshot.dailyCredit ?: "?"}")
            }
        }.joinToString(" · ").ifBlank { "—" }

        val status = when {
            !snapshot.active -> CheckinStatus.UNAVAILABLE
            snapshot.checkedIn -> CheckinStatus.DONE
            else -> CheckinStatus.PENDING
        }
        return AccountStatus(
            provider = provider,
            account = name,
            status = status,
            detail = detail,
            streak = snapshot.streak,
            todayCredit = snapshot.todayCredit,
            dailyCredit = snapshot.dailyCredit,
            avatarUrl = avatar,
        )
    }

    private fun traeStatus(provider: String, name: String, cookie: String, avatar: String = ""): AccountStatus {
        val status = runCatching { TraeCheckin.status(TraeClient(cookie)) }.getOrElse { e ->
            return AccountStatus(provider, name, CheckinStatus.UNKNOWN, "查询失败：${e.message}", avatarUrl = avatar)
        }
        val checkedIn = status.checkedIn
            ?: return AccountStatus(provider, name, CheckinStatus.UNKNOWN, status.message, avatarUrl = avatar)

        // 只展示 credits：接口里的 extra_credits 和实发不一致（页面会出现 100+100，实际只到账 100）
        val detail = status.credits?.let { "今日 $it 积分" } ?: "—"

        return AccountStatus(
            provider = provider,
            account = name,
            status = if (checkedIn) CheckinStatus.DONE else CheckinStatus.PENDING,
            detail = detail,
            todayCredit = status.credits,
            dailyCredit = status.credits,
            avatarUrl = avatar,
        )
    }

    /** 自动签到覆盖的产品：CodeBuddy / WorkBuddy 共用一套接口，Trae 单独一套 */
    private val AUTO_PROVIDERS =
        listOf(Providers.CODEBUDDY, Providers.WORKBUDDY, Providers.TRAE)

    private enum class CheckinState { CLAIMED, ALREADY, FAILED }

    private data class CheckinMessage(val state: CheckinState, val message: String, val credit: Int? = null)

    /** 两个客户端的结论类型不同，在这里归一成提交给 UI 的三态 */
    private fun checkin(provider: String, ua: String, cookie: String): CheckinMessage =
        if (provider == Providers.TRAE) {
            val outcome = TraeCheckin.run(TraeClient(cookie))
            CheckinMessage(
                state = when (outcome.state) {
                    TraeCheckin.State.CLAIMED -> CheckinState.CLAIMED
                    TraeCheckin.State.ALREADY -> CheckinState.ALREADY
                    TraeCheckin.State.FAILED -> CheckinState.FAILED
                },
                message = outcome.message,
                credit = outcome.credits,
            )
        } else {
            val outcome = CodeBuddyCheckin.claim(
                CodeBuddyClient(ua, endpointsOf(provider).origin, cookie)
            )
            CheckinMessage(
                state = when (outcome.state) {
                    CodeBuddyCheckin.State.CLAIMED -> CheckinState.CLAIMED
                    CodeBuddyCheckin.State.ALREADY -> CheckinState.ALREADY
                    CodeBuddyCheckin.State.FAILED -> CheckinState.FAILED
                },
                message = outcome.message,
                credit = outcome.credits,
            )
        }
}

/** 每天到点弹一条签到提醒，然后把自己排到明天 */
class CheckinReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Reminders.notifyCheckin(context)
        Reminders.scheduleCheckinReminder(context)
    }
}

/**
 * 每天到点跑一次自动签到（CodeBuddy / WorkBuddy / Trae）。
 *
 * 接收器本身不能久等，所以用 goAsync + 协程把网络调用挪出去，
 * 20 秒还没结束就放弃（下次启动或明天再补），避免被系统判定超时。
 */
class AutoCheckinReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                withTimeoutOrNull(20_000) { Reminders.autoCheckin(context, fromAlarm = true) }
            } finally {
                Reminders.scheduleAutoCheckin(context)
                pending.finish()
            }
        }
    }
}

/**
 * 开机后重排闹钟。
 *
 * 系统重启会清空所有 AlarmManager 闹钟，没有这个接收器就得等用户下次打开 App
 * 才会重新排上，期间整段自动签到都失效。这里只排期、不签到：
 * 开机时通常还没到签到时间，过点补签交给「打开应用即签到」。
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        Reminders.scheduleCheckinReminder(context)
        Reminders.scheduleAutoCheckin(context)
    }
}

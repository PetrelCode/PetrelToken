package com.petrel.token.ui

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.petrel.token.R
import com.petrel.token.data.Providers
import com.petrel.token.data.Settings
import com.petrel.token.reminder.Reminders
import java.text.SimpleDateFormat
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** 本次进程内的签到状态缓存：进页面时按"账号数 + 时间"判断还能不能直接用 */
private object CheckinStatusCache {
    var statuses: List<Reminders.AccountStatus>? = null
    /** 上次成功查询的时间，0 表示没查过 */
    var at: Long = 0L
}

/** 缓存保质期：一分钟后进页面会重新查一次 */
private const val CACHE_TTL_MS = 60_000L

/** 一键签到后浮窗要显示的内容 */
private data class RunReceipt(val status: String, val detail: String)

/**
 * 签到页（底部导航第二个页签）。
 *
 * 版式来自 design-demos/checkin-tab/dir-1.html：一张每日点名册。
 * 日期与「到齐数」在上，四列表格在下，合计用会计双线收口；
 * 自动签到的时间与权限不放这里，这一页只回答「今天签没签」。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CheckinTabScreen() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()

    val cached = CheckinStatusCache.statuses
    var statuses by remember { mutableStateOf(cached ?: emptyList()) }
    var loading by remember { mutableStateOf(cached == null) }
    var refreshing by remember { mutableStateOf(false) }
    val pullState = rememberPullToRefreshState()
    var running by remember { mutableStateOf(false) }
    /** 刚手动领到的账号：状态接口有快照延迟，先按结果盖成已签 */
    var freshDone by remember { mutableStateOf<Set<String>>(emptySet()) }
    var lastRunAt by remember { mutableStateOf(Settings.autoCheckinLastAt(ctx)) }
    var showLog by remember { mutableStateOf(false) }
    var receipt by remember { mutableStateOf<RunReceipt?>(null) }
    /** 本次进入页面时查询失败：不要误显示成"还没有账号" */
    var loadFailed by remember { mutableStateOf(false) }

    // 浮窗展示 2.4 秒后自动收起，和概览页的同步回执一致
    LaunchedEffect(receipt) {
        if (receipt != null) {
            delay(2400)
            receipt = null
        }
    }

    LaunchedEffect(Unit) {
        // 进页面时缓存还新鲜就直接用；否则重查。判"新鲜"要同时满足三条：
        // 有缓存、账号数没变（新增/删除账号后必须重查）、离上次查询不到一分钟。
        val hit = CheckinStatusCache.statuses
        val count = runCatching { Reminders.autoAccountCount(ctx) }.getOrDefault(-1)
        val fresh = hit != null &&
            hit.size == count &&
            System.currentTimeMillis() - CheckinStatusCache.at < CACHE_TTL_MS
        if (fresh) {
            loading = false
            return@LaunchedEffect
        }
        val r = runCatching { Reminders.checkinStatuses(ctx) }
        r.onSuccess {
            statuses = it
            CheckinStatusCache.statuses = it
            CheckinStatusCache.at = System.currentTimeMillis()
            loadFailed = false
        }.onFailure {
            // 查询失败不要把已有内容清空，也不要把空结果写进缓存，否则下次进来还是空的
            loadFailed = hit.isNullOrEmpty()
        }
        loading = false
    }

    fun refreshStatuses() {
        if (refreshing) return
        refreshing = true
        scope.launch {
            val r = runCatching { Reminders.checkinStatuses(ctx) }
            val next = r.getOrDefault(statuses)
            statuses = next
            if (r.isSuccess) {
                CheckinStatusCache.statuses = next
                CheckinStatusCache.at = System.currentTimeMillis()
                loadFailed = false
            }
            freshDone = emptySet()
            loading = false
            refreshing = false
        }
    }

    fun runNow() {
        if (running) return
        running = true
        scope.launch {
            val startedAt = System.currentTimeMillis()
            val reports = runCatching { Reminders.checkinNow(ctx) }.getOrDefault(emptyList())
            val elapsed = System.currentTimeMillis() - startedAt
            freshDone = reports.filter { it.claimed }
                .map { it.provider + "|" + it.account }
                .toSet()

            val claimed = reports.count { it.claimed }
            val already = reports.count { it.ok && !it.claimed }
            val failed = reports.count { !it.ok }
            val hint = if (reports.isEmpty()) {
                "还没有账号，先去「我的 → 账号管理」添加"
            } else {
                "成功 $claimed · 已签 $already · 失败 $failed"
            }
            receipt = RunReceipt(
                status = when {
                    reports.isEmpty() -> "无法签到"
                    failed > 0 -> "签到结束"
                    claimed == 0 -> "今日已签过"
                    else -> "签到完成"
                },
                detail = hint,
            )

            if (reports.isNotEmpty()) {
                Settings.appendCheckinLog(
                    ctx = ctx,
                    at = System.currentTimeMillis(),
                    text = "成功 $claimed · 已签 $already · 失败 $failed",
                    claimed = claimed,
                    already = already,
                    failed = failed,
                    credit = reports.filter { it.claimed }.sumOf { it.credit ?: 0 },
                    durationMs = elapsed,
                    accounts = reports.map { report ->
                        Settings.CheckinLogAccount(
                            provider = report.provider,
                            account = report.account,
                            state = when {
                                report.claimed -> "CLAIMED"
                                report.ok -> "ALREADY"
                                else -> "FAILED"
                            },
                            message = report.message,
                            credit = if (report.claimed) report.credit ?: 0 else 0,
                            avatarUrl = report.avatarUrl,
                        )
                    },
                )
            }

            val r = runCatching { Reminders.checkinStatuses(ctx) }
            val next = r.getOrDefault(statuses)
            statuses = next
            if (r.isSuccess) {
                CheckinStatusCache.statuses = next
                CheckinStatusCache.at = System.currentTimeMillis()
            }
            lastRunAt = Settings.autoCheckinLastAt(ctx)
            running = false
        }
    }

    if (showLog) {
        CheckinLogScreen(onBack = { showLog = false })
        return
    }

    val today = LocalDate.now()
    fun isDone(status: Reminders.AccountStatus) =
        status.status == Reminders.CheckinStatus.DONE || keyOf(status) in freshDone

    val doneCount = statuses.count { isDone(it) }
    val credit = statuses.filter { isDone(it) }.sumOf { it.todayCredit ?: 0 }
    val nextRun = nextRunLabel(ctx)

    Box(Modifier.fillMaxSize().background(PAGE_BG)) {
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = { refreshStatuses() },
            state = pullState,
            modifier = Modifier.fillMaxSize(),
            indicator = {
                PullToRefreshDefaults.Indicator(
                    state = pullState,
                    isRefreshing = refreshing,
                    modifier = Modifier.align(Alignment.TopCenter),
                    containerColor = CARD_BG,
                    color = TEXT,
                )
            },
        ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 20.dp,
                end = 20.dp,
                top = 6.dp,
                bottom = FLOATING_BAR_CLEARANCE,
            ),
        ) {
            item { CheckinHeader(today, doneCount, statuses.size) }

            item { RosterHeader() }

            when {
                loading && statuses.isEmpty() -> item { HintRow("正在查询签到状态…") }
                statuses.isEmpty() && loadFailed -> item { HintRow("查询签到状态失败，下拉重试") }
                statuses.isEmpty() -> item { HintRow("还没有账号，先去「我的 → 账号管理」添加") }
                else -> itemsIndexed(statuses) { index, status ->
                    RosterRow(
                        status = status,
                        done = isDone(status),
                        divider = index != statuses.lastIndex,
                    )
                }
            }

            item { TotalBlock(credit) }

            item {
                CheckinActions(
                    lastRunAt = lastRunAt,
                    nextRun = nextRun,
                    running = running,
                    onOpenLog = { showLog = true },
                    onRun = { runNow() },
                )
            }
        }
        }

        // 签到回执浮窗：走 App 自己的配色，系统 Toast 在深色模式下不会跟着变
        AnimatedVisibility(
            visible = receipt != null,
            enter = fadeIn() + slideInVertically { it / 2 },
            exit = fadeOut() + slideOutVertically { it / 2 },
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
        ) {
            receipt?.let { r ->
                ReceiptToast(
                    status = r.status,
                    detail = AnnotatedString(r.detail),
                    // leading 已经给了图标，barColor 不会绘制，保留参数只为对齐组件签名
                    barColor = TEXT_MUTED,
                    leading = {
                        Image(
                            painter = painterResource(R.drawable.ic_logo_mark),
                            contentDescription = "PetrelToken",
                            modifier = Modifier
                                .size(22.dp)
                                .clip(RoundedCornerShape(5.5.dp)),
                        )
                    },
                )
            }
        }
    }
}

@Composable
private fun CheckinHeader(today: LocalDate, done: Int, total: Int) {
    Column {
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 20.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    "${today.year} · ${weekdayCn(today.dayOfWeek)}",
                    fontSize = 10.5.sp,
                    letterSpacing = 0.8.sp,
                    color = TEXT_MUTED,
                )
                Text(
                    String.format(Locale.US, "%02d.%02d", today.monthValue, today.dayOfMonth),
                    fontSize = 42.sp,
                    lineHeight = 42.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-1).sp,
                    color = TEXT,
                    modifier = Modifier.padding(top = 9.dp),
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    "今日点名",
                    fontSize = 10.5.sp,
                    letterSpacing = 0.8.sp,
                    color = TEXT_MUTED,
                )
                Row(modifier = Modifier.padding(top = 6.dp)) {
                    Text(
                        "$done",
                        fontSize = 32.sp,
                        lineHeight = 34.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = TEXT,
                        modifier = Modifier.alignByBaseline(),
                    )
                    Text(
                        "/ $total 到齐",
                        fontSize = 11.sp,
                        color = TEXT_MUTED,
                        modifier = Modifier.alignByBaseline().padding(start = 6.dp),
                    )
                }
            }
        }
        HorizontalDivider(color = TEXT, thickness = 1.dp)
    }
}

@Composable
private fun RosterHeader() {
    Column {
        Row(Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 10.dp)) {
            Text("产品", Modifier.weight(1f), style = labelStyle)
            Text("连签", Modifier.width(52.dp), style = labelStyle, textAlign = TextAlign.End)
            Text("今日", Modifier.width(52.dp), style = labelStyle, textAlign = TextAlign.End)
            Text("状态", Modifier.width(68.dp), style = labelStyle, textAlign = TextAlign.End)
        }
        HorizontalDivider(color = CARD_BORDER, thickness = 1.dp)
    }
}

@Composable
private fun RosterRow(status: Reminders.AccountStatus, done: Boolean, divider: Boolean) {
    Column {
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                AccountAvatar(status.provider, status.avatarUrl, 24.dp)
                Spacer(Modifier.width(10.dp))
                Column {
                    Text(
                        text = Providers.label(status.provider),
                        style = TextStyle(
                            fontSize = 13.sp,
                            lineHeight = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = TEXT,
                            platformStyle = PlatformTextStyle(includeFontPadding = false),
                        ),
                    )
                    Text(
                        text = status.account,
                        style = TextStyle(
                            fontSize = 10.sp,
                            lineHeight = 12.sp,
                            color = TEXT_MUTED,
                            platformStyle = PlatformTextStyle(includeFontPadding = false),
                        ),
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }
            NumberCell(status.streak?.toString() ?: "—", 52.dp)
            NumberCell(status.todayCredit?.toString() ?: "—", 52.dp)
            Box(Modifier.width(68.dp), contentAlignment = Alignment.CenterEnd) {
                CheckinStamp(status.status, done)
            }
        }
        if (divider) HorizontalDivider(color = DIVIDER, thickness = 1.dp)
    }
}

@Composable
private fun NumberCell(value: String, width: Dp) {
    Text(
        text = value,
        modifier = Modifier.width(width),
        textAlign = TextAlign.End,
        style = TextStyle(
            fontSize = 13.sp,
            color = TEXT_BODY,
            fontFeatureSettings = "tnum",
        ),
    )
}

/** 印章：统一墨色、同一角度；未签只换红墨 */
@Composable
private fun CheckinStamp(state: Reminders.CheckinStatus, done: Boolean) {
    val effective = if (done) Reminders.CheckinStatus.DONE else state
    val color = when (effective) {
        Reminders.CheckinStatus.DONE -> KEEP_INK
        Reminders.CheckinStatus.PENDING -> DANGER_INK
        else -> TEXT_MUTED
    }
    val label = when (effective) {
        Reminders.CheckinStatus.DONE -> "已签"
        Reminders.CheckinStatus.PENDING -> "未签"
        Reminders.CheckinStatus.UNAVAILABLE -> "未开放"
        Reminders.CheckinStatus.UNKNOWN -> "未知"
    }
    Box(
        Modifier
            .rotate(-7f)
            .border(1.5.dp, color.copy(alpha = 0.90f), RoundedCornerShape(3.dp))
            .padding(2.5.dp)
            .border(0.75.dp, color.copy(alpha = 0.42f), RoundedCornerShape(1.5.dp))
            .padding(horizontal = 4.dp, vertical = 2.dp)
    ) {
        Text(
            text = label,
            style = TextStyle(
                fontSize = 10.sp,
                lineHeight = 12.sp,
                letterSpacing = 2.4.sp,
                fontWeight = FontWeight.Medium,
                color = color.copy(alpha = 0.94f),
                platformStyle = PlatformTextStyle(includeFontPadding = false),
            ),
        )
    }
}

@Composable
private fun TotalBlock(credit: Int) {
    Column(Modifier.padding(top = 4.dp)) {
        HorizontalDivider(color = TEXT, thickness = 1.dp)
        Spacer(Modifier.height(3.dp))
        HorizontalDivider(color = TEXT, thickness = 1.dp)
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 18.dp),
            horizontalArrangement = Arrangement.End,
        ) {
            Text(
                "今日合计",
                fontSize = 11.sp,
                color = TEXT_MUTED,
                modifier = Modifier.alignByBaseline().padding(end = 6.dp),
            )
            Text(
                text = credit.toString(),
                fontSize = 19.sp,
                fontWeight = FontWeight.SemiBold,
                color = TEXT,
                modifier = Modifier.alignByBaseline(),
            )
            Text(
                "积分",
                fontSize = 11.sp,
                color = TEXT_MUTED,
                modifier = Modifier.alignByBaseline().padding(start = 4.dp),
            )
        }
    }
}

@Composable
private fun CheckinActions(
    lastRunAt: Long,
    nextRun: String,
    running: Boolean,
    onOpenLog: () -> Unit,
    onRun: () -> Unit,
) {
    Column(Modifier.padding(top = 24.dp)) {
        RecordRow("上次自动签到", lastRunLabel(lastRunAt))
        RecordRow("下次自动签到", nextRun)

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onOpenLog)
                .padding(vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("签到记录", Modifier.weight(1f), fontSize = 13.sp, color = TEXT_BODY)
            Text("›", fontSize = 16.sp, color = TEXT_MUTED)
        }
        HorizontalDivider(color = DIVIDER, thickness = 1.dp)

        Button(
            onClick = onRun,
            enabled = !running,
            modifier = Modifier.fillMaxWidth().padding(top = 18.dp).height(44.dp),
            shape = RoundedCornerShape(22.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = TEXT,
                contentColor = ON_INK,
            ),
            contentPadding = PaddingValues(0.dp),
        ) {
            Text(
                if (running) "签到中…" else "一键签到",
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
private fun RecordRow(label: String, value: String) {
    Column {
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, Modifier.weight(1f), fontSize = 11.5.sp, color = TEXT_MUTED)
            Text(
                text = value,
                style = TextStyle(
                    fontSize = 12.sp,
                    color = TEXT_BODY,
                    fontFeatureSettings = "tnum",
                ),
            )
        }
        HorizontalDivider(color = DIVIDER, thickness = 1.dp)
    }
}

@Composable
private fun HintRow(text: String) {
    Text(
        text = text,
        modifier = Modifier.fillMaxWidth().padding(top = 24.dp),
        fontSize = 11.sp,
        color = TEXT_MUTED,
    )
}

/* ---------- 签到记录 ---------- */

private val LogBg: Color
    get() = PAGE_BG
private val LogInk: Color
    get() = TEXT
private val LogBody: Color
    get() = TEXT_BODY
private val LogMuted: Color
    get() = TEXT_MUTED
private val LogFaint: Color
    get() = TEXT_MUTED
private val LogLine: Color
    get() = CARD_BORDER
private val LogDivider: Color
    get() = DIVIDER
private val LogBlue: Color
    get() = TEXT
private val LogGreen: Color
    get() = KEEP_INK
private val LogWarn: Color
    get() = DANGER_INK
private val LogWarnBg: Color
    get() = DANGER_BUTTON_BG

private enum class LogKind { OK, PARTIAL, FAIL }

/** 签到记录：摘要条 + 倒序时间轴，最新一条默认展开；下拉可重读记录 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CheckinLogScreen(onBack: () -> Unit) {
    // 系统返回键/手势回到签到页
    BackHandler { onBack() }

    val ctx = LocalContext.current
    var entries by remember { mutableStateOf(Settings.checkinLog(ctx)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        entries = Settings.checkinLog(ctx)
    }
    val scope = rememberCoroutineScope()
    var refreshing by remember { mutableStateOf(false) }
    val pullState = rememberPullToRefreshState()
    val today = LocalDate.now()
    var openAt by remember(entries) {
        mutableStateOf(entries.firstOrNull()?.let { setOf(it.at) } ?: emptySet())
    }

    Box(Modifier.fillMaxSize().background(LogBg)) {
        PullToRefreshBox(
            isRefreshing = refreshing,
            state = pullState,
            onRefresh = {
                refreshing = true
                scope.launch {
                    entries = Settings.checkinLog(ctx)
                    delay(320)
                    refreshing = false
                }
            },
            modifier = Modifier.fillMaxSize(),
            indicator = {
                PullToRefreshDefaults.Indicator(
                    state = pullState,
                    isRefreshing = refreshing,
                    modifier = Modifier.align(Alignment.TopCenter),
                    containerColor = CARD_BG,
                    color = TEXT,
                )
            },
        ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 18.dp, end = 18.dp, bottom = FLOATING_BAR_CLEARANCE),
        ) {
            item { LogHeader(today, onBack) }

            if (entries.isEmpty()) {
                item {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(top = 120.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text("还没有签到记录", fontSize = 13.sp, color = LogBody)
                        Text(
                            "自动或手动签到后都会记在这里",
                            fontSize = 10.5.sp,
                            color = LogMuted,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                }
            } else {
                item { LogSummary(entries, today) }

                item { Spacer(Modifier.height(16.dp)) }

                itemsIndexed(entries) { index, entry ->
                    LogTimelineRow(
                        entry = entry,
                        today = today,
                        last = index == entries.lastIndex,
                        open = entry.at in openAt,
                        onToggle = {
                            openAt = if (entry.at in openAt) openAt - entry.at else openAt + entry.at
                        },
                    )
                }
            }
        }
        }
    }
}

@Composable
private fun LogHeader(today: LocalDate, onBack: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 0.dp, end = 0.dp, top = 6.dp, bottom = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BackButton(onClick = onBack)
        Spacer(Modifier.width(4.dp))
        Text(
            "签到记录",
            style = TextStyle(
                fontSize = 21.sp,
                lineHeight = 23.sp,
                fontWeight = FontWeight.SemiBold,
                color = LogInk,
                platformStyle = PlatformTextStyle(includeFontPadding = false),
            ),
        )
        Spacer(Modifier.weight(1f))
        Text(
            String.format(
                Locale.US,
                "%02d.%02d %s",
                today.monthValue,
                today.dayOfMonth,
                weekdayCn(today.dayOfWeek),
            ),
            fontSize = 10.5.sp,
            color = LogMuted,
        )
    }
}

@Composable
private fun LogSummary(entries: List<Settings.CheckinLogEntry>, today: LocalDate) {
    val monthEntries = entries.filter { entry ->
        val date = Instant.ofEpochMilli(entry.at).atZone(ZoneId.systemDefault()).toLocalDate()
        date.year == today.year && date.month == today.month
    }
    val signedDays = monthEntries
        .filter { it.claimed + it.already > 0 }
        .map { Instant.ofEpochMilli(it.at).atZone(ZoneId.systemDefault()).toLocalDate() }
        .distinct()
        .size
    val credit = monthEntries.sumOf { it.credit }
    val failed = monthEntries.count { it.failed > 0 }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(CARD_BG)
            .border(1.dp, LogLine, RoundedCornerShape(14.dp))
            .padding(vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LogSummaryCell("本月签到", signedDays.toString(), "/${today.dayOfMonth}", Modifier.weight(1f))
        Box(Modifier.width(1.dp).height(30.dp).background(LogDivider))
        LogSummaryCell("本月积分", String.format(Locale.US, "%,d", credit), null, Modifier.weight(1f))
        Box(Modifier.width(1.dp).height(30.dp).background(LogDivider))
        LogSummaryCell(
            "本月失败",
            failed.toString(),
            null,
            Modifier.weight(1f),
            warn = failed > 0,
        )
    }
}

@Composable
private fun LogSummaryCell(
    label: String,
    value: String,
    suffix: String?,
    modifier: Modifier = Modifier,
    warn: Boolean = false,
) {
    Column(modifier.padding(horizontal = 14.dp)) {
        Text(label, fontSize = 9.5.sp, letterSpacing = 1.sp, color = LogMuted)
        Row(Modifier.padding(top = 5.dp)) {
            Text(
                value,
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (warn) LogWarn else LogInk,
                modifier = Modifier.alignByBaseline(),
            )
            suffix?.let {
                Text(it, fontSize = 10.5.sp, color = LogMuted, modifier = Modifier.alignByBaseline())
            }
        }
    }
}

@Composable
private fun LogTimelineRow(
    entry: Settings.CheckinLogEntry,
    today: LocalDate,
    last: Boolean,
    open: Boolean,
    onToggle: () -> Unit,
) {
    val kind = kindOf(entry)
    val date = Instant.ofEpochMilli(entry.at).atZone(ZoneId.systemDefault()).toLocalDate()
    val isToday = date == today
    val dotColor = if (kind == LogKind.OK) LogGreen else LogWarn

    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
        Column(
            modifier = Modifier.width(44.dp).padding(top = 2.dp, end = 6.dp),
            horizontalAlignment = Alignment.End,
        ) {
            Text(
                logDateLabel(date, today),
                style = TextStyle(
                    fontSize = 8.5.sp,
                    lineHeight = 10.sp,
                    fontWeight = if (isToday) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (isToday) LogBlue else LogFaint,
                    platformStyle = PlatformTextStyle(includeFontPadding = false),
                ),
                modifier = Modifier.padding(bottom = 2.dp),
            )
            Text(
                SimpleDateFormat("HH:mm", Locale.US).format(Date(entry.at)),
                style = TextStyle(
                    fontSize = 9.5.sp,
                    lineHeight = 11.sp,
                    color = if (isToday) LogInk else LogMuted,
                    platformStyle = PlatformTextStyle(includeFontPadding = false),
                ),
            )
        }

        Box(
            Modifier
                .width(18.dp)
                .fillMaxHeight()
                .drawBehind {
                    val x = size.width / 2
                    val dotY = 6.dp.toPx()
                    if (!last) {
                        drawLine(LogDivider, Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
                    }
                    drawCircle(dotColor, 3.5.dp.toPx(), Offset(x, dotY))
                }
        )

        Box(Modifier.weight(1f).padding(top = 1.dp, bottom = 16.dp)) {
            LogCard(entry, kind, open, onToggle)
        }
    }
}

@Composable
private fun LogCard(
    entry: Settings.CheckinLogEntry,
    kind: LogKind,
    open: Boolean,
    onToggle: () -> Unit,
) {
    val shape = RoundedCornerShape(14.dp)
    val expandable = entry.accounts.isNotEmpty()
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(CARD_BG)
            .border(1.dp, LogLine, shape)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (expandable) Modifier.clickable(onClick = onToggle) else Modifier)
                .padding(horizontal = 13.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LogStatusIcon(kind)
            Spacer(Modifier.width(8.dp))
            Text(
                when (kind) {
                    LogKind.OK -> "全部签到"
                    LogKind.PARTIAL -> "部分签到"
                    LogKind.FAIL -> "签到失败"
                },
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = LogInk,
            )
            Spacer(Modifier.width(8.dp))
            Text(
                logSubtitle(entry, kind),
                fontSize = 10.5.sp,
                color = if (kind == LogKind.OK) LogMuted else LogWarn,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (entry.credit > 0) {
                Text(
                    "+${entry.credit}",
                    fontSize = 11.5.sp,
                    color = LogInk,
                    style = TextStyle(fontSize = 11.5.sp, color = LogInk, fontFeatureSettings = "tnum"),
                    modifier = Modifier.padding(start = 6.dp),
                )
            }
            if (expandable) {
                Icon(
                    Icons.Filled.KeyboardArrowDown,
                    contentDescription = null,
                    tint = LogFaint,
                    modifier = Modifier.size(14.dp).rotate(if (open) 180f else 0f),
                )
            }
        }

        if (open) {
            HorizontalDivider(color = LogDivider, thickness = 1.dp)
            Column(Modifier.padding(start = 13.dp, end = 13.dp, top = 2.dp, bottom = 9.dp)) {
                entry.accounts.forEach { account ->
                    LogAccountRow(account)
                }
            }
        }
    }
}

@Composable
private fun LogStatusIcon(kind: LogKind) {
    Box(
        modifier = Modifier
            .size(16.dp)
            .clip(CircleShape)
            .background(if (kind == LogKind.OK) LogGreen else LogWarnBg),
        contentAlignment = Alignment.Center,
    ) {
        if (kind == LogKind.OK) {
            Icon(
                Icons.Filled.Check,
                contentDescription = null,
                tint = ON_INK,
                modifier = Modifier.size(10.dp),
            )
        } else {
            Text("!", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = LogWarn)
        }
    }
}

@Composable
private fun LogAccountRow(account: Settings.CheckinLogAccount) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AccountAvatar(account.provider, account.avatarUrl, 18.dp)
        Spacer(Modifier.width(7.dp))
        Text(
            account.account,
            fontSize = 11.5.sp,
            color = LogBody,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (account.state == "FAILED") {
            Text(
                account.message,
                fontSize = 10.5.sp,
                color = LogWarn,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        } else {
            if (account.credit > 0) {
                Text(
                    "+${account.credit}",
                    style = TextStyle(
                        fontSize = 11.5.sp,
                        color = LogInk,
                        fontFeatureSettings = "tnum",
                    ),
                    modifier = Modifier.padding(end = 6.dp),
                )
            }
            Icon(
                Icons.Filled.Check,
                contentDescription = null,
                tint = LogGreen,
                modifier = Modifier.size(13.dp),
            )
        }
    }
}

private fun kindOf(entry: Settings.CheckinLogEntry): LogKind {
    val ok = entry.claimed + entry.already
    return when {
        entry.failed > 0 && ok > 0 -> LogKind.PARTIAL
        entry.failed > 0 -> LogKind.FAIL
        else -> LogKind.OK
    }
}

private fun logSubtitle(entry: Settings.CheckinLogEntry, kind: LogKind): String {
    val accounts = entry.claimed + entry.already
    if (kind == LogKind.OK) {
        val seconds = (entry.durationMs / 1000).toInt().coerceAtLeast(1)
        return "$accounts 个账号 · 耗时 ${seconds}s"
    }
    val failed = entry.accounts.firstOrNull { it.state == "FAILED" }
    val message = failed?.message?.removePrefix("签到失败：")?.trim().orEmpty()
    return when {
        failed == null -> "失败 ${entry.failed} 个"
        message.isBlank() -> Providers.label(failed.provider) + " 失败"
        else -> Providers.label(failed.provider) + " " + message
    }
}

private fun logDateLabel(date: LocalDate, today: LocalDate): String = when {
    date == today -> "今天"
    date == today.minusDays(1) -> "昨天"
    else -> String.format(Locale.US, "%02d.%02d", date.monthValue, date.dayOfMonth)
}

private val labelStyle: TextStyle
    @Composable get() = TextStyle(
        fontSize = 10.5.sp,
        letterSpacing = 0.8.sp,
        color = TEXT_MUTED,
    )

private fun keyOf(status: Reminders.AccountStatus) = status.provider + "|" + status.account

private fun weekdayCn(day: DayOfWeek): String = when (day) {
    DayOfWeek.MONDAY -> "周一"
    DayOfWeek.TUESDAY -> "周二"
    DayOfWeek.WEDNESDAY -> "周三"
    DayOfWeek.THURSDAY -> "周四"
    DayOfWeek.FRIDAY -> "周五"
    DayOfWeek.SATURDAY -> "周六"
    DayOfWeek.SUNDAY -> "周日"
}

private fun lastRunLabel(at: Long): String =
    if (at <= 0L) "还没有执行过"
    else SimpleDateFormat("MM-dd HH:mm", Locale.US).format(Date(at))

/** 「今天 09:34」「明天 09:34」——按设置里的签到时间算下一次 */
private fun nextRunLabel(ctx: Context): String {
    val minute = Settings.autoCheckinMinute(ctx)
    val now = LocalDateTime.now()
    var next = now.toLocalDate().atTime(minute / 60, minute % 60)
    if (!next.isAfter(now)) next = next.plusDays(1)
    val prefix = if (next.toLocalDate() == now.toLocalDate()) "今天" else "明天"
    return prefix + " " + next.format(DateTimeFormatter.ofPattern("HH:mm"))
}

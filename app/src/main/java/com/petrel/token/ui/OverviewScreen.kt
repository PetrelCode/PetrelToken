package com.petrel.token.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.petrel.token.data.AccountEntity
import com.petrel.token.data.BalanceBucketEntity
import com.petrel.token.data.CreditPackageEntity
import com.petrel.token.data.DailyAgg
import com.petrel.token.data.LoginAccountEntity
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.time.YearMonth
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.delay

/* ---------- 色板/卡片/格式化：见 Design.kt，与「我的」页共用同一套 ---------- */

/* 过期告警专用的暖色，只在概览页出现，所以留在这里 */
private val WARN_CARD_BG: Color
    get() = if (AppTheme.dark) Color(0xFF2A2117) else Color(0xFFFDF6EC)
private val WARN_CARD_BORDER: Color
    get() = if (AppTheme.dark) Color(0xFF3F3320) else Color(0xFFF1E0C6)
private val WARN_LABEL: Color
    get() = if (AppTheme.dark) Color(0xFFD8B075) else Color(0xFF9A6412)
private val WARN_VALUE: Color
    get() = if (AppTheme.dark) Color(0xFFF0AA55) else Color(0xFFB25E09)
private val WARN_SUB: Color
    get() = if (AppTheme.dark) Color(0xFFC0A173) else Color(0xFFA98545)
private val WARN_SUB_VALUE: Color
    get() = if (AppTheme.dark) Color(0xFFD9BC88) else Color(0xFF8A6A2E)

/* 紧迫度三档：与品牌色无关，跨平台一致 */
private data class TierColors(val bg: Color, val fg: Color, val border: Color)

private val TIER_1: TierColors
    get() = if (AppTheme.dark) TierColors(Color(0xFF3A211F), Color(0xFFF0A199), Color(0xFF5A302B))
    else TierColors(Color(0xFFFDECEA), Color(0xFFB3261E), Color(0xFFF5C7C1))
private val TIER_3: TierColors
    get() = if (AppTheme.dark) TierColors(Color(0xFF3A2C1A), Color(0xFFE7B871), Color(0xFF59452A))
    else TierColors(Color(0xFFFDF0DC), Color(0xFFA9610C), Color(0xFFF2DDBA))
private val TIER_7: TierColors
    get() = if (AppTheme.dark) TierColors(Color(0xFF34301C), Color(0xFFD8C878), Color(0xFF4E4729))
    else TierColors(Color(0xFFFBF5D9), Color(0xFF7C6210), Color(0xFFEDE1AE))

private const val DAY_MS = 24L * 3600 * 1000
private const val PACK_PAGE = 10

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OverviewScreen(vm: OverviewViewModel = viewModel()) {
    val logins by vm.logins.collectAsStateWithLifecycle()
    val provider by vm.provider.collectAsStateWithLifecycle()
    val login by vm.login.collectAsStateWithLifecycle()
    val account by vm.account.collectAsStateWithLifecycle()
    val buckets by vm.buckets.collectAsStateWithLifecycle()
    val daily by vm.daily.collectAsStateWithLifecycle()
    val monthly by vm.monthly.collectAsStateWithLifecycle()
    val packages by vm.packages.collectAsStateWithLifecycle()
    val monthDays by vm.monthDays.collectAsStateWithLifecycle()

    val palette = paletteOf(login?.provider ?: "")
    val now = System.currentTimeMillis()

    val todayKey = LocalDate.now().toString()
    val todayCredits = daily.firstOrNull { it.dayKey == todayKey }?.credits ?: 0.0
    val last7 = daily.take(7)
    val avg7 = if (last7.isEmpty()) 0.0 else last7.sumOf { it.credits } / last7.size
    val monthCredits = monthly.firstOrNull { it.monthKey == todayKey.take(7) }?.credits ?: 0.0

    // 兜底再过滤一次：DAO 里的 now 是页面创建那一刻取的，跨过零点后可能有包过期
    val activePackages = packages.filter { it.cycleEndAt > now && it.remain > 0 }

    // 7 天内到期的总额与其中最近的一笔。
    // 注意 nearest 必须从 dueSoon 里取——取全部包的最早到期会出现
    // "7 天内 98.41 分 / 最近一笔 12-13"这种自相矛盾的组合。
    val dueSoon = activePackages.filter { it.cycleEndAt <= now + 7 * DAY_MS }
    val in7 = dueSoon.sumOf { it.remain }
    val nearest = dueSoon.minByOrNull { it.cycleEndAt }

    var expanded by remember(provider) { mutableStateOf(false) }

    // 下拉刷新和余额卡上的刷新按钮走同一个入口，都是同步当前账号
    val pullState = rememberPullToRefreshState()

    // 同步入口跟当前看的账号绑定：切到哪个账号就同步哪个
    val syncing = vm.syncing
    val feedback = vm.feedback

    // 账本回执浮窗：展示 2.2 秒后自动收起，不占卡片空间
    LaunchedEffect(feedback) {
        if (feedback != null) {
            delay(2200)
            vm.clearFeedback()
        }
    }

    Box(Modifier.fillMaxSize().background(PAGE_BG)) {
        PullToRefreshBox(
            isRefreshing = syncing,
            onRefresh = { if (!syncing) vm.sync() },
            state = pullState,
            modifier = Modifier.fillMaxSize(),
            indicator = {
                PullToRefreshDefaults.Indicator(
                    state = pullState,
                    isRefreshing = syncing,
                    modifier = Modifier.align(Alignment.TopCenter),
                    containerColor = CARD_BG,
                    color = TEXT,
                )
            },
        ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 14.dp, bottom = FLOATING_BAR_CLEARANCE),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item { AccountChipsRow(logins, provider, onSelect = vm::select) }
            item {
                BalanceCard(
                    account = account,
                    palette = palette
                )
            }
            item { KpiRow(todayCredits, avg7, monthCredits) }

            if (in7 > 0 && nearest != null) {
                item { ExpiryReminderCard(in7, nearest.cycleEndAt) }
            }

            item { CalendarCard(monthDays, palette) }
            item { BucketCard(buckets, palette) }
            item {
                PackageCard(
                    packages = activePackages,
                    now = now,
                    expanded = expanded,
                    onToggle = { expanded = !expanded }
                )
            }
        }
        }

        AnimatedVisibility(
            visible = feedback != null,
            enter = fadeIn() + slideInVertically { it / 2 },
            exit = fadeOut() + slideOutVertically { it / 2 },
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
        ) {
            feedback?.let { SyncReceiptToast(it) }
        }
    }
}

/** 刷新后的账本回执：白卡双行 + 品牌图标，2.2 秒后自动收起 */
@Composable
private fun SyncReceiptToast(feedback: SyncFeedback) {
    var leading: (@Composable () -> Unit)? = null
    val barColor: Color
    val status: String
    val detail: AnnotatedString
    when (feedback) {
        is SyncFeedback.Success -> {
            barColor = TEXT_MUTED
            status = toastAccountPrefix(feedback.account) + "已同步"
            leading = { BrandIcon(feedback.provider, 22.dp) }
            detail = buildAnnotatedString {
                append("余额 ")
                withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = TEXT)) {
                    append(fmt(feedback.credits))
                }
                append(" · 明细新增 ")
                withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = TEXT)) {
                    append(feedback.newEvents.toString())
                }
                append("（库内 ")
                withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = TEXT)) {
                    append(feedback.totalEvents.toString())
                }
                append("）")
            }
        }
        is SyncFeedback.Failure -> {
            barColor = DANGER_DOT
            status = toastAccountPrefix(feedback.account) + "同步失败"
            if (feedback.provider.isNotBlank()) {
                leading = { BrandIcon(feedback.provider, 22.dp) }
            }
            detail = AnnotatedString(feedback.reason)
        }
        SyncFeedback.NoAccount -> {
            barColor = TEXT_MUTED
            status = "无法同步"
            detail = AnnotatedString("还没有账号，去「我的」里添加。")
        }
    }

    ReceiptToast(status, detail, barColor, leading = leading)
}

private fun toastAccountPrefix(account: String): String =
    if (account.isBlank()) "" else "$account · "

/* ---------- 余额 ---------- */

@Composable
private fun BalanceCard(
    account: AccountEntity?,
    palette: BrandPalette
) {
    Column(Modifier.fillMaxWidth()) {
        SectionCard {
            Column(Modifier.fillMaxWidth()) {
                CardHeader(
                    title = "可用积分",
                    trailing = {
                        Text(
                            text = account?.planName?.ifBlank { "免费版" } ?: "--",
                            fontSize = 10.5.sp,
                            color = palette.accentInk,
                            modifier = Modifier
                                .clip(RoundedCornerShape(20.dp))
                                .background(palette.accentSoft)
                                .border(1.dp, palette.accentLine, RoundedCornerShape(20.dp))
                                .padding(horizontal = 9.dp, vertical = 4.dp)
                        )
                    }
                )
                Row(
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp),
                    verticalAlignment = Alignment.Bottom
                ) {
                    Text(
                        text = account?.let { fmt(it.totalCredits) } ?: "--",
                        fontSize = 42.sp,
                        lineHeight = 42.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = (-1).sp,
                        color = TEXT
                    )
                    Text(
                        "分",
                        fontSize = 13.sp,
                        color = TEXT_MUTED,
                        modifier = Modifier.padding(start = 7.dp, bottom = 5.dp)
                    )
                }
                Text(
                    "最后同步 " + fullTime(account?.lastSyncAt ?: 0L),
                    fontSize = 10.5.sp,
                    color = TEXT_MUTED,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 9.dp, bottom = 16.dp)
                )
            }
        }
    }
}

/* ---------- 三张指标卡 ---------- */

@Composable
private fun KpiRow(today: Double, avg7: Double, month: Double) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        KpiCard("今日", today, Modifier.weight(1f))
        KpiCard("近 7 日均", avg7, Modifier.weight(1f))
        KpiCard("本月", month, Modifier.weight(1f))
    }
}

@Composable
private fun KpiCard(label: String, value: Double, modifier: Modifier) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = CARD_BG),
        border = BorderStroke(1.dp, CARD_BORDER),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 12.dp)) {
            Text(label, fontSize = 10.5.sp, color = TEXT_MUTED, lineHeight = 12.sp)
            Spacer(Modifier.height(3.dp))
            Text(fmt(value), fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

/* ---------- 过期提醒 ---------- */

@Composable
private fun ExpiryReminderCard(in7: Double, nearestAt: Long) {
    SectionCard(container = WARN_CARD_BG, borderColor = WARN_CARD_BORDER) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalAlignment = Alignment.Bottom
        ) {
            Column {
                Text("7 天内到期", fontSize = 11.sp, color = WARN_LABEL)
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        fmt(in7),
                        fontSize = 26.sp,
                        lineHeight = 30.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = (-0.5).sp,
                        color = WARN_VALUE
                    )
                    Text(
                        "分",
                        fontSize = 12.sp,
                        color = WARN_VALUE.copy(alpha = 0.75f),
                        modifier = Modifier.padding(start = 3.dp, bottom = 3.dp)
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            Column(horizontalAlignment = Alignment.End) {
                Text("最近一笔", fontSize = 10.sp, color = WARN_SUB)
                Text(
                    fullTime(nearestAt),
                    fontSize = 10.5.sp,
                    color = WARN_SUB_VALUE,
                    modifier = Modifier.padding(top = 1.dp)
                )
            }
        }
    }
}

/* ---------- 用量日历 ---------- */

@Composable
private fun CalendarCard(monthDays: List<DailyAgg>, palette: BrandPalette) {
    val today = LocalDate.now()
    val ym = YearMonth.from(today)
    val offset = (ym.atDay(1).dayOfWeek.value + 6) % 7   // 周一为第一列
    val dayCount = ym.lengthOfMonth()

    val cells = buildList<Int?> {
        repeat(offset) { add(null) }
        for (d in 1..dayCount) add(d)
        while (size % 7 != 0) add(null)
    }
    val weeks = cells.chunked(7)

    val byDay = monthDays.associate { it.dayKey to it.credits }
    fun valueOf(day: Int): Double =
        byDay[String.format(Locale.US, "%04d-%02d-%02d", ym.year, ym.monthValue, day)] ?: 0.0

    val max = (1..dayCount).maxOfOrNull { valueOf(it) }?.coerceAtLeast(1e-6) ?: 1.0

    SectionCard {
        CardHeader("用量日历") {
            Text("${ym.year} 年 ${ym.monthValue} 月", fontSize = 11.sp, color = TEXT_MUTED)
        }

        Column(
            modifier = Modifier.padding(start = 16.dp, end = 16.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                listOf("一", "二", "三", "四", "五", "六", "日").forEach {
                    Text(
                        it,
                        fontSize = 9.5.sp,
                        color = TEXT_MUTED,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
            weeks.forEach { week ->
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    week.forEach { day ->
                        if (day == null) {
                            Spacer(Modifier.weight(1f).height(33.dp))
                        } else {
                            DayCell(
                                day = day,
                                value = valueOf(day),
                                max = max,
                                isToday = day == today.dayOfMonth,
                                isFuture = day > today.dayOfMonth,
                                palette = palette,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }
        }

        // 图例
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 11.dp, bottom = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("浅 → 深：当天消耗", fontSize = 10.sp, color = TEXT_MUTED)
            Spacer(Modifier.weight(1f))
            Text("少", fontSize = 10.sp, color = TEXT_MUTED)
            Spacer(Modifier.width(4.dp))
            LegendChip(TRACK)
            LegendChip(palette.heat1)
            LegendChip(palette.heat2)
            LegendChip(palette.heat3)
            LegendChip(palette.heat4)
            Spacer(Modifier.width(3.dp))
            Text("多", fontSize = 10.sp, color = TEXT_MUTED)
        }
    }
}

@Composable
private fun DayCell(
    day: Int,
    value: Double,
    max: Double,
    isToday: Boolean,
    isFuture: Boolean,
    palette: BrandPalette,
    modifier: Modifier
) {
    val level = when {
        value <= 0.0 -> 0
        value >= max * 0.55 -> 4
        value >= max * 0.25 -> 3
        value >= max * 0.08 -> 2
        else -> 1
    }

    // 未来：不铺底色，只剩一个很淡的日期数字，一眼看出"还没到"
    // 过去的 0 分：留一层更淡的灰，和"有消耗"的色阶、和未来的空白都区分开
    val bg = when {
        isFuture -> Color.Transparent
        level == 0 -> if (AppTheme.dark) TRACK.copy(alpha = 0.72f) else TRACK.copy(alpha = 0.55f)
        level == 1 -> palette.heat1
        level == 2 -> palette.heat2
        level == 3 -> palette.heat3
        else -> palette.heat4
    }
    val fg = when (level) {
        0 -> if (AppTheme.dark) TEXT_MUTED else Color(0xFF5A5A55)
        1 -> palette.accentInk
        2 -> if (AppTheme.dark) TEXT else Color(0xFF1F2430)
        3 -> if (AppTheme.dark) TEXT else Color.White
        else -> palette.onAccent
    }

    val shape = RoundedCornerShape(8.dp)
    Box(
        modifier = modifier
            .height(33.dp)
            .clip(shape)
            .background(bg)
            .then(
                if (isToday) Modifier.border(1.5.dp, TEXT, shape) else Modifier
            ),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                day.toString(),
                fontSize = 9.sp,
                lineHeight = 10.sp,
                color = if (isFuture) TEXT_MUTED.copy(alpha = 0.38f)
                else fg.copy(alpha = if (level >= 3) 0.85f else 0.72f)
            )
            if (!isFuture) {
                Text(
                    Math.round(value).toString(),
                    fontSize = 10.5.sp,
                    lineHeight = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = fg.copy(alpha = if (value <= 0.0) 0.32f else 1f)
                )
            }
        }
    }
}

@Composable
private fun LegendChip(color: Color) {
    Box(
        Modifier
            .padding(start = 3.dp)
            .width(9.dp)
            .height(9.dp)
            .clip(RoundedCornerShape(2.dp))
            .background(color)
    )
}

/* ---------- 积分构成 ---------- */

@Composable
private fun BucketCard(buckets: List<BalanceBucketEntity>, palette: BrandPalette) {
    SectionCard {
        CardHeader("积分构成") {
            Text("${buckets.size} 个来源", fontSize = 11.sp, color = TEXT_MUTED)
        }
        Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
            if (buckets.isEmpty()) {
                Text("同步后显示", fontSize = 12.sp, color = TEXT_MUTED)
            } else {
                // 余额多的排前面，比按 kind 字典序更符合阅读习惯
                buckets.sortedByDescending { it.remain }.forEachIndexed { index, bucket ->
                    if (index > 0) HorizontalDivider(color = DIVIDER, thickness = 1.dp)
                    BucketRow(bucket, palette)
                }
            }
        }
    }
}

@Composable
private fun BucketRow(bucket: BalanceBucketEntity, palette: BrandPalette) {
    val fraction = if (bucket.total <= 0.0) 0f
    else (bucket.remain / bucket.total).toFloat().coerceIn(0f, 1f)

    Column(Modifier.fillMaxWidth().padding(vertical = 9.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
            Text(bucket.name, fontSize = 12.sp, color = TEXT_BODY)
            Spacer(Modifier.weight(1f))
            Text(fmt(bucket.remain), fontSize = 12.sp, color = TEXT)
            Text(
                " / ${fmt(bucket.total)}",
                fontSize = 10.sp,
                color = TEXT_MUTED
            )
        }
        Spacer(Modifier.height(6.dp))
        LinearProgressIndicator(
            progress = { fraction },
            modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)),
            color = palette.accent,
            trackColor = TRACK,
            // M3 1.3 起进度条末端默认画一个停止圆点，这里不需要
            drawStopIndicator = {},
            gapSize = 0.dp
        )
    }
}

/* ---------- 积分包 ---------- */

@Composable
private fun PackageCard(
    packages: List<CreditPackageEntity>,
    now: Long,
    expanded: Boolean,
    onToggle: () -> Unit
) {
    val shown = if (expanded) packages else packages.take(PACK_PAGE)

    SectionCard {
        CardHeader("积分包") {
            Text(
                "共 ${packages.size} 个 · 按到期时间排序",
                fontSize = 11.sp,
                color = TEXT_MUTED
            )
        }
        Column(Modifier.padding(start = 16.dp, end = 16.dp)) {
            if (packages.isEmpty()) {
                Text("同步后显示，扣减按先到期先扣", fontSize = 12.sp, color = TEXT_MUTED)
            } else {
                shown.forEachIndexed { index, pkg ->
                    if (index > 0) HorizontalDivider(color = DIVIDER, thickness = 1.dp)
                    PackageRow(pkg, now)
                }
            }
        }
        if (packages.size > PACK_PAGE) {
            HorizontalDivider(color = DIVIDER, thickness = 1.dp)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggle)
                    .padding(vertical = 11.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    if (expanded) "收起" else "显示全部 ${packages.size} 个",
                    fontSize = 12.sp,
                    color = TEXT_MUTED
                )
            }
        } else {
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun PackageRow(pkg: CreditPackageEntity, now: Long) {
    val millis = pkg.cycleEndAt - now
    val days = Math.ceil(millis.toDouble() / DAY_MS).toInt().coerceAtLeast(0)
    val tier = when {
        days <= 1 -> TIER_1
        days <= 3 -> TIER_3
        else -> TIER_7
    }
    val showTag = millis > 0 && days <= 7

    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    pkg.grantReason.ifBlank { pkg.packageName },
                    fontSize = 12.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (showTag) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "$days 天内过期",
                        fontSize = 9.5.sp,
                        lineHeight = 11.sp,
                        color = tier.fg,
                        modifier = Modifier
                            .clip(RoundedCornerShape(5.dp))
                            .background(tier.bg)
                            .border(1.dp, tier.border, RoundedCornerShape(5.dp))
                            .padding(horizontal = 6.dp, vertical = 3.dp)
                    )
                }
            }
            Text(
                "${fullTime(pkg.cycleEndAt)} 到期",
                fontSize = 10.sp,
                color = TEXT_MUTED,
                modifier = Modifier.padding(top = 1.dp)
            )
        }
        // 剩余 / 总量，两个都要，否则看不出这包本来给了多少
        Row(
            modifier = Modifier.width(102.dp),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.Bottom
        ) {
            Text(fmt(pkg.remain), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Text(
                " / ${fmt(pkg.total)}",
                fontSize = 10.sp,
                color = TEXT_MUTED
            )
        }
    }
}



package com.petrel.token.ui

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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.petrel.token.data.Providers
import java.time.LocalDate
import java.time.YearMonth
import java.util.Locale

/** 数字统一等宽显示，避免切换数值时整行抖动 */
private val Tabular = TextStyle(fontFeatureSettings = "tnum")

private val FaintInk: Color
    get() = TEXT_MUTED
private val RangeTint: Color
    get() = if (AppTheme.dark) Color(0xFF2E2E2A) else Color(0xFFF1F0E9)
private val RangeBoxBg: Color
    get() = SOFT_BG
private val RangeBoxLine: Color
    get() = SOFT_LINE
private val DisabledDay: Color
    get() = if (AppTheme.dark) Color(0xFF5A5A55) else Color(0xFFC9C8C1)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DataScreen(vm: DataViewModel = viewModel()) {
    val logins by vm.logins.collectAsStateWithLifecycle()
    val current by vm.current.collectAsStateWithLifecycle()
    val state by vm.state.collectAsStateWithLifecycle()
    val range by vm.range.collectAsStateWithLifecycle()
    val palette = paletteOf(logins.firstOrNull { it.id == current }?.provider ?: "")
    val byRequests = vm.modelByRequests

    // 下拉刷新：和概览页同一个指示器语言，同步完成后 Room 的 Flow 会让本页自动重算
    val pullState = rememberPullToRefreshState()

    Box(Modifier.fillMaxSize().background(PAGE_BG)) {
        PullToRefreshBox(
            isRefreshing = vm.syncing,
            onRefresh = { vm.refresh() },
            state = pullState,
            modifier = Modifier.fillMaxSize(),
            indicator = {
                PullToRefreshDefaults.Indicator(
                    state = pullState,
                    isRefreshing = vm.syncing,
                    modifier = Modifier.align(Alignment.TopCenter),
                    containerColor = CARD_BG,
                    color = TEXT,
                )
            },
        ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 14.dp, bottom = FLOATING_BAR_CLEARANCE),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item { AccountChipsRow(logins, current, onSelect = vm::select) }
            item { RangeHeader(range, onPreset = vm::selectRange, onCustom = vm::openSheet) }

            if (state.requests == 0) {
                item { EmptyData() }
            } else {
                item { KpiBlock(state) }
                item {
                    ModelSection(
                        models = state.models,
                        byRequests = byRequests,
                        zeroModels = state.zeroModels,
                        zeroRequests = state.zeroRequests,
                        palette = palette,
                        onToggleMetric = vm::toggleModelMetric,
                    )
                }
                item { ClientSection(state.clients) }
                item { HourSection(state, palette) }
            }
        }
        }
    }

    if (vm.sheetOpen) {
        ModalBottomSheet(
            onDismissRequest = vm::closeSheet,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = CARD_BG,
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
            dragHandle = {
                Box(
                    Modifier
                        .padding(top = 8.dp)
                        .size(width = 38.dp, height = 4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(SHEET_HANDLE)
                )
            }
        ) {
            RangeSheet(vm)
        }
    }
}

/* ---------- 顶栏 ---------- */

@Composable
private fun RangeHeader(
    range: DataRange,
    onPreset: (DataRange) -> Unit,
    onCustom: () -> Unit,
) {
    Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp), verticalAlignment = Alignment.Bottom) {
        PresetTab("今天", range is DataRange.Today) { onPreset(DataRange.Today) }
        Spacer(Modifier.width(18.dp))
        PresetTab("7 天", range is DataRange.Last7) { onPreset(DataRange.Last7) }
        Spacer(Modifier.width(18.dp))
        PresetTab("30 天", range is DataRange.Last30) { onPreset(DataRange.Last30) }
        Spacer(Modifier.weight(1f))

        val custom = range as? DataRange.Custom
        Text(
            text = custom?.let { "${it.start.mmdd()} – ${it.end.mmdd()}" } ?: "自定义区间",
            fontSize = 12.5.sp,
            fontWeight = if (custom != null) FontWeight.Medium else FontWeight.Normal,
            color = if (custom != null) TEXT else TEXT_BODY,
            modifier = Modifier
                .clickable(onClick = onCustom)
                .drawBehind {
                    val y = size.height + 3.dp.toPx()
                    drawLine(
                        color = TEXT_MUTED.copy(alpha = 0.7f),
                        start = Offset(0f, y),
                        end = Offset(size.width, y),
                        strokeWidth = 1.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx()))
                    )
                }
                .padding(top = 3.dp, bottom = 3.dp)
        )
    }
}

@Composable
private fun PresetTab(label: String, selected: Boolean, onClick: () -> Unit) {
    Text(
        label,
        fontSize = 12.5.sp,
        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        color = if (selected) TEXT else TEXT_MUTED,
        modifier = Modifier
            .clickable(onClick = onClick)
            .padding(bottom = 6.dp, top = 3.dp)
            .drawBehind {
                if (!selected) return@drawBehind
                val line = 1.5.dp.toPx()
                drawRect(
                    color = TEXT,
                    topLeft = Offset(0f, size.height - line),
                    size = Size(size.width, line)
                )
            }
    )
}

/* ---------- 合计 ---------- */

@Composable
private fun KpiBlock(state: DataUiState) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 2.dp)) {
        Row(verticalAlignment = Alignment.Bottom) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        fmt(state.credits),
                        style = Tabular,
                        fontSize = 41.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = (-0.5).sp,
                        color = TEXT
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("积分", fontSize = 11.5.sp, color = TEXT_MUTED, modifier = Modifier.padding(bottom = 5.dp))
                }
                Spacer(Modifier.height(5.dp))
                Text(
                    buildString {
                        append(state.label)
                        state.delta?.let {
                            append("　较上期 ")
                            append(if (it >= 0) "+" else "")
                            append(String.format(Locale.US, "%.1f%%", it * 100))
                        }
                    },
                    style = Tabular,
                    fontSize = 10.5.sp,
                    color = TEXT_MUTED
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                MetricLine(state.requests.toString(), "次请求")
                Spacer(Modifier.height(9.dp))
                MetricLine(fmt(state.credits / state.days.coerceAtLeast(1)), "日均")
            }
        }
        Spacer(Modifier.height(14.dp))
        HorizontalDivider(color = CARD_BORDER, thickness = 1.dp)
    }
}

@Composable
private fun MetricLine(value: String, label: String) {
    // 单位垂直居中在数字上，并禁止折行。
    // 走基线对齐时 CJK 字形底部会压到数字基线以下，看起来偏沉；居中更稳。
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(value, style = Tabular, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = TEXT)
        Spacer(Modifier.width(6.dp))
        Text(
            label,
            fontSize = 10.5.sp,
            color = TEXT_MUTED,
            maxLines = 1,
            softWrap = false
        )
    }
}

/* ---------- 模型 ---------- */

@Composable
private fun ModelSection(
    models: List<ModelRow>,
    byRequests: Boolean,
    zeroModels: Int,
    zeroRequests: Int,
    palette: BrandPalette,
    onToggleMetric: () -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        ModelHeader(byRequests, onToggleMetric)

        val shown = remember(models, byRequests) {
            val sorted = if (byRequests) {
                models.sortedWith(
                    compareByDescending<ModelRow> { it.requests }.thenByDescending { it.credits }
                )
            } else {
                models.sortedByDescending { it.credits }
            }
            sorted.filter { if (byRequests) it.requests > 0 else it.credits > 0 }.take(6)
        }

        if (shown.isEmpty()) {
            Text(
                if (byRequests) "这段时间没有请求记录" else "这段时间没有产生积分消耗",
                fontSize = 11.sp,
                color = TEXT_MUTED,
                modifier = Modifier.padding(vertical = 8.dp)
            )
        }

        shown.forEachIndexed { index, model ->
            if (index > 0) HorizontalDivider(color = DIVIDER, thickness = 1.dp)
            val share = if (byRequests) model.requestShare else model.creditShare
            Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        model.name,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                        color = TEXT,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        if (byRequests) "${model.requests} 次" else fmt(model.credits),
                        style = Tabular,
                        fontSize = 12.5.sp,
                        color = TEXT
                    )
                    Spacer(Modifier.width(9.dp))
                    Text(
                        String.format(Locale.US, "%.1f%%", share * 100),
                        style = Tabular,
                        fontSize = 10.5.sp,
                        color = TEXT_MUTED,
                        textAlign = TextAlign.End,
                        modifier = Modifier.width(44.dp)
                    )
                }
                Spacer(Modifier.height(7.dp))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(TRACK)
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth(share.coerceIn(0f, 1f))
                            .fillMaxHeight()
                            .background(palette.accent)
                    )
                }
            }
        }

        // 按积分排时 0 积分的模型不占行，用一句话交代它们还在
        if (!byRequests && zeroModels > 0) {
            Text(
                "另有 $zeroModels 个模型未计积分 · $zeroRequests 次请求，切到「按请求」可查看",
                style = Tabular,
                fontSize = 10.sp,
                color = FaintInk,
                modifier = Modifier.padding(top = 10.dp, start = 2.dp)
            )
        }
    }
}

@Composable
private fun ModelHeader(byRequests: Boolean, onToggleMetric: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("模型用量", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.6.sp, color = TEXT_BODY)
        Spacer(Modifier.weight(1f))
        MetricLabel("按积分", !byRequests) { if (byRequests) onToggleMetric() }
        Spacer(Modifier.width(10.dp))
        MetricLabel("按请求", byRequests) { if (!byRequests) onToggleMetric() }
    }
}

@Composable
private fun MetricLabel(label: String, active: Boolean, onClick: () -> Unit) {
    // 文字本身只有十几 dp 高，套一个 28dp 的盒子把热区撑开；
    // 左右不再留 padding，最后一个标签的文字右边缘才能和「日均」对齐
    Box(
        modifier = Modifier
            .height(28.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            fontSize = 10.5.sp,
            fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
            color = if (active) TEXT_BODY else TEXT_MUTED
        )
    }
}

/* ---------- 使用端 ---------- */

@Composable
private fun ClientSection(clients: List<ClientRow>) {
    Column(Modifier.fillMaxWidth()) {
        SectionHead("使用端", "请求占比")
        clients.chunked(2).forEachIndexed { index, pair ->
            if (index > 0) Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                pair.forEach { client -> ClientTile(client, Modifier.weight(1f)) }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun ClientTile(client: ClientRow, modifier: Modifier) {
    val provider = when {
        client.client.contains("trae", ignoreCase = true) -> Providers.TRAE
        client.client.contains("workbuddy", ignoreCase = true) -> Providers.WORKBUDDY
        else -> Providers.CODEBUDDY
    }
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier = modifier
            .clip(shape)
            .background(CARD_BG)
            .border(1.dp, CARD_BORDER, shape)
            .padding(13.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            BrandIcon(provider, size = 18.dp)
            Spacer(Modifier.width(7.dp))
            Text(client.client, fontSize = 11.5.sp, color = TEXT, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(
            String.format(Locale.US, "%.1f%%", client.share * 100),
            style = Tabular,
            fontSize = 24.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = (-0.2).sp,
            color = TEXT,
            modifier = Modifier.padding(top = 11.dp)
        )
        Text(
            "${client.requests} 次 · ${fmt(client.credits)} 积分",
            style = Tabular,
            fontSize = 10.sp,
            color = TEXT_MUTED,
            maxLines = 1,
            modifier = Modifier.padding(top = 3.dp)
        )
        if (client.peakDay.isNotBlank()) {
            Text(
                "峰值日 ${client.peakDay.takeLast(5).replace('-', '.')} · ${fmt(client.peakCredits)} 积分",
                style = Tabular,
                fontSize = 10.sp,
                color = FaintInk,
                maxLines = 1,
                modifier = Modifier.padding(top = 9.dp)
            )
        }
    }
}

/* ---------- 时段 ---------- */

@Composable
private fun HourSection(state: DataUiState, palette: BrandPalette) {
    val max = state.hours.maxOrNull() ?: 0.0
    Column(Modifier.fillMaxWidth()) {
        SectionHead("时段分布", "0 – 23 时")

        Row(
            modifier = Modifier.fillMaxWidth().height(58.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            verticalAlignment = Alignment.Bottom
        ) {
            state.hours.forEachIndexed { hour, value ->
                val fraction = if (max > 0) (value / max).toFloat() else 0f
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight(fraction.coerceIn(0.02f, 1f))
                        .clip(RoundedCornerShape(topStart = 1.dp, topEnd = 1.dp))
                        .background(
                            if (hour == state.peakHour) palette.accent
                            else if (AppTheme.dark) palette.heat1
                            else Color(0xFFD9D6E8)
                        )
                )
            }
        }
        HorizontalDivider(color = CARD_BORDER, thickness = 1.dp, modifier = Modifier.padding(top = 2.dp))
        AxisRow()

        if (state.peakHour >= 0) {
            Spacer(Modifier.height(9.dp))
            Text(
                buildString {
                    append("峰值 ")
                    append(String.format(Locale.US, "%02d:00", state.peakHour))
                    append(" · ")
                    append(fmt(state.hours[state.peakHour]))
                    append(" 积分")
                    if (state.eveningShare > 0) {
                        append("　晚间 20–22 时占 ")
                        append(String.format(Locale.US, "%.0f%%", state.eveningShare * 100))
                    }
                },
                style = Tabular,
                fontSize = 10.5.sp,
                color = TEXT_BODY
            )
        }
        Spacer(Modifier.height(10.dp))
        Text("统计来自本机已同步的用量明细", fontSize = 10.sp, color = FaintInk)
    }
}

@Composable
private fun AxisRow() {
    Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
        repeat(24) { hour ->
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                val label = when (hour) {
                    0 -> "0"
                    6 -> "6"
                    12 -> "12"
                    18 -> "18"
                    23 -> "23"
                    else -> null
                }
                if (label != null) Text(label, style = Tabular, fontSize = 10.sp, color = TEXT_MUTED)
            }
        }
    }
}

/* ---------- 空态 ---------- */

@Composable
private fun EmptyData() {
    SectionCard {
        Column(Modifier.padding(16.dp)) {
            Text("还没有用量数据", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = TEXT)
            Text(
                "回概览页点一次同步，明细入库后这里就有图表了。",
                fontSize = 11.sp,
                color = TEXT_MUTED,
                modifier = Modifier.padding(top = 6.dp)
            )
        }
    }
}

/* ---------- 自定义区间弹层 ---------- */

@Composable
private fun RangeSheet(vm: DataViewModel) {
    val start = vm.draftStart
    val end = vm.draftEnd
    val month = vm.windowMonth

    Column(
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .padding(horizontal = 20.dp)
            .padding(bottom = 18.dp)
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("自定义区间", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = TEXT)
            Spacer(Modifier.weight(1f))
            Box(
                Modifier
                    .size(30.dp)
                    .clip(CircleShape)
                    .background(TRACK)
                    .clickable(onClick = vm::closeSheet),
                contentAlignment = Alignment.Center
            ) {
                Text("✕", fontSize = 14.sp, color = TEXT_MUTED)
            }
        }
        Spacer(Modifier.height(12.dp))
        RangeSummary(start, end)

        Spacer(Modifier.height(14.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "${month.year} 年 ${month.monthValue} 月",
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = TEXT_BODY
            )
            Spacer(Modifier.weight(1f))
            MonthArrow("‹") { vm.shiftWindow(-1) }
            Spacer(Modifier.width(4.dp))
            MonthArrow("›") { vm.shiftWindow(1) }
        }
        Spacer(Modifier.height(4.dp))

        MonthGrid(month, start, end, vm::pickDay)

        Spacer(Modifier.height(12.dp))
        Text(
            "最长可选 $MAX_RANGE_DAYS 天，超出按 $MAX_RANGE_DAYS 天截断",
            fontSize = 10.sp,
            color = TEXT_MUTED,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(10.dp))
        Button(
            onClick = vm::applyDraft,
            enabled = start != null && end != null,
            modifier = Modifier.fillMaxWidth().height(44.dp),
            shape = RoundedCornerShape(22.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = TEXT,
                contentColor = ON_INK,
                disabledContainerColor = SWITCH_OFF_BORDER,
                disabledContentColor = TEXT_MUTED
            )
        ) {
            Text("应用区间", fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun MonthArrow(label: String, onClick: () -> Unit) {
    Box(
        Modifier
            .size(30.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(label, fontSize = 16.sp, color = TEXT_BODY)
    }
}

@Composable
private fun RangeSummary(start: LocalDate?, end: LocalDate?) {
    val shape = RoundedCornerShape(14.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .clip(shape)
            .background(RangeBoxBg)
            .border(1.dp, RangeBoxLine, shape)
    ) {
        SummaryHalf("开始", start, null, Modifier.weight(1f))
        Box(Modifier.width(1.dp).fillMaxHeight().background(RangeBoxLine))
        val span = if (start != null && end != null) "共 ${daysBetweenInclusive(start, end)} 天" else null
        SummaryHalf("结束", end, span, Modifier.weight(1f))
    }
}

@Composable
private fun SummaryHalf(label: String, date: LocalDate?, extra: String?, modifier: Modifier) {
    Column(modifier.padding(horizontal = 14.dp, vertical = 9.dp)) {
        Text(label, fontSize = 9.5.sp, color = FaintInk)
        Text(
            date?.ymd() ?: "----.--.--",
            style = Tabular,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (date != null) TEXT else TEXT_MUTED,
            modifier = Modifier.padding(top = 1.dp)
        )
        Text(
            listOfNotNull(date?.weekdayZh(), extra).joinToString(" · "),
            fontSize = 9.5.sp,
            color = FaintInk
        )
    }
}

@Composable
private fun MonthGrid(month: YearMonth, start: LocalDate?, end: LocalDate?, onPick: (LocalDate) -> Unit) {
    val today = LocalDate.now()
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth()) {
            listOf("日", "一", "二", "三", "四", "五", "六").forEach {
                Text(
                    it,
                    fontSize = 10.sp,
                    color = FaintInk,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f)
                )
            }
        }
        Spacer(Modifier.height(3.dp))

        val lead = month.atDay(1).dayOfWeek.value % 7
        val total = month.lengthOfMonth()
        val rows = (lead + total + 6) / 7
        repeat(rows) { row ->
            Row(Modifier.fillMaxWidth()) {
                repeat(7) { col ->
                    val day = row * 7 + col - lead + 1
                    if (day in 1..total) {
                        DayCell(month.atDay(day), start, end, today, onPick, Modifier.weight(1f))
                    } else {
                        Box(Modifier.weight(1f).height(34.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun DayCell(
    date: LocalDate,
    start: LocalDate?,
    end: LocalDate?,
    today: LocalDate,
    onPick: (LocalDate) -> Unit,
    modifier: Modifier = Modifier,
) {
    val isStart = start != null && date == start
    val isEnd = end != null && date == end
    val inRange = start != null && end != null && date.isAfter(start) && date.isBefore(end)
    val future = date.isAfter(today)

    Box(
        modifier = modifier
            .height(34.dp)
            .clickable(enabled = !future) { onPick(date) }
            .drawBehind {
                val w = size.width
                val h = size.height
                when {
                    // 起点只填右半格、终点只填左半格，中间的格子整格填，
                    // 这样跨行的条带能连起来，也不会把起止的圆点包成方块
                    isStart -> {
                        drawRect(RangeTint, topLeft = Offset(w / 2f, 0f), size = Size(w / 2f, h))
                        drawCircle(TEXT, radius = 16.dp.toPx(), center = Offset(w / 2f, h / 2f))
                    }

                    isEnd -> {
                        drawRect(RangeTint, size = Size(w / 2f, h))
                        drawCircle(TEXT, radius = 16.dp.toPx(), center = Offset(w / 2f, h / 2f))
                    }

                    inRange -> drawRect(RangeTint, size = Size(w, h))
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Text(
            date.dayOfMonth.toString(),
            style = Tabular,
            fontSize = 12.5.sp,
            fontWeight = if (isStart || isEnd) FontWeight.SemiBold else FontWeight.Normal,
            color = when {
                isStart || isEnd -> ON_INK
                future -> DisabledDay
                else -> TEXT
            }
        )
    }
}

@Composable
private fun SectionHead(title: String, trailing: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp, vertical = 8.dp),
        verticalAlignment = Alignment.Bottom
    ) {
        Text(title, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.6.sp, color = TEXT_BODY)
        Spacer(Modifier.weight(1f))
        Text(trailing, style = Tabular, fontSize = 10.5.sp, color = TEXT_MUTED)
    }
}

package com.petrel.token.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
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
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.petrel.token.data.Settings
import com.petrel.token.reminder.Reminders
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs

/**
 * 提醒设置二级页。
 *
 * 只放"到点提醒"这一类：过期提醒、签到提醒、提醒时间。
 * 自动签到和签到时间在 [CheckinScreen]，两件事互不影响，放在一起只会互相干扰。
 */
@Composable
fun ReminderSettingsScreen(onBack: () -> Unit) {
    // 系统返回键/手势回到「我的」
    BackHandler { onBack() }

    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }

    var expiryReminder by remember { mutableStateOf(Settings.expiryReminder(ctx)) }
    var checkinReminder by remember { mutableStateOf(Settings.checkinReminder(ctx)) }
    var checkinMinute by remember { mutableStateOf(Settings.checkinMinute(ctx)) }
    var editingTime by remember { mutableStateOf(false) }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (!granted) {
            scope.launch {
                snackbar.showSnackbar("没有通知权限，提醒不会弹出", duration = SnackbarDuration.Short)
            }
        }
    }

    fun askNotificationPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val granted = ContextCompat.checkSelfPermission(
            ctx, Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    Box(Modifier.fillMaxSize().background(PAGE_BG)) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, bottom = FLOATING_BAR_CLEARANCE),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item { SubPageHeader("通知设置", onBack) }

            item {
                SectionCard {
                    CardHeader("通知")
                    Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp)) {
                        SettingSwitchRow(
                            title = "过期提醒",
                            subtitle = "积分包到期前 ${Settings.EXPIRY_LEAD_DAYS} 天提醒一次",
                            checked = expiryReminder
                        ) { on ->
                            expiryReminder = on
                            Settings.setExpiryReminder(ctx, on)
                            if (on) {
                                askNotificationPermission()
                                scope.launch { runCatching { Reminders.checkExpiry(ctx) } }
                            }
                        }

                        HorizontalDivider(color = DIVIDER, thickness = 1.dp)

                        SettingSwitchRow(
                            title = "签到提醒",
                            subtitle = "到点提醒一次，点开 App 去签到",
                            checked = checkinReminder
                        ) { on ->
                            checkinReminder = on
                            Settings.setCheckinReminder(ctx, on)
                            Reminders.scheduleCheckinReminder(ctx)
                            if (on) askNotificationPermission()
                        }

                        HorizontalDivider(color = DIVIDER, thickness = 1.dp)

                        TimeRow(
                            label = "提醒时间",
                            enabled = checkinReminder,
                            time = minuteText(checkinMinute)
                        ) {
                            editingTime = true
                        }
                    }
                }
            }
        }

        SnackbarHost(
            hostState = snackbar,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = 14.dp, vertical = 14.dp)
        )
    }

    if (editingTime) {
        TimeWheelSheet(
            title = "提醒时间",
            hint = "保存后会重新安排每天的提醒。",
            initial = checkinMinute,
            onDismiss = { editingTime = false },
            onSave = { total ->
                checkinMinute = total
                Settings.setCheckinMinute(ctx, total)
                Reminders.scheduleCheckinReminder(ctx)
                editingTime = false
            },
        )
    }
}

/* ---------- 滚轮时间弹层 ---------- */

/**
 * 与数据页「自定义区间」弹层同一套壳子：M3 [ModalBottomSheet] + 24dp 顶圆角 + 同款把手。
 * 之前用自绘 [androidx.compose.ui.window.Dialog] 做全屏弹层，窗口会被系统按内容区摆，
 * 卡片会顶出屏幕底边，遮罩也盖不到状态栏，这里直接沿用数据页的实现。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TimeWheelSheet(
    title: String,
    hint: String,
    initial: Int,
    onDismiss: () -> Unit,
    onSave: (Int) -> Unit,
) {
    var hour by remember { mutableIntStateOf(initial / 60) }
    var minute by remember { mutableIntStateOf(initial % 60) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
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
        },
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(start = 20.dp, end = 20.dp, bottom = 18.dp)
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = TEXT)
                Spacer(Modifier.weight(1f))
                Box(
                    Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(TRACK)
                        .clickableQuiet { onDismiss() },
                    contentAlignment = Alignment.Center,
                ) {
                    Text("✕", fontSize = 14.sp, color = TEXT_MUTED)
                }
            }

            Spacer(Modifier.height(12.dp))
            val summaryShape = RoundedCornerShape(14.dp)
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Min)
                    .clip(summaryShape)
                    .background(SOFT_BG)
                    .border(1.dp, SOFT_LINE, summaryShape)
            ) {
                Column(Modifier.weight(1f).padding(horizontal = 14.dp, vertical = 9.dp)) {
                    Text("当前", fontSize = 9.5.sp, color = TEXT_MUTED)
                    Text(
                        minuteText(hour * 60 + minute),
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = TEXT,
                    )
                    Text("每天", fontSize = 9.5.sp, color = TEXT_MUTED)
                }
                Box(Modifier.width(1.dp).fillMaxHeight().background(SOFT_LINE))
                Column(Modifier.weight(1f).padding(horizontal = 14.dp, vertical = 9.dp)) {
                    Text("制式", fontSize = 9.5.sp, color = TEXT_MUTED)
                    Text("24 小时", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = TEXT)
                    Text("本机时间", fontSize = 9.5.sp, color = TEXT_MUTED)
                }
            }

            // 「小时/分钟」标签到提示文案这一整块都不参与弹层的下拉关闭：
            // 手指落在这里只可能是想调时间，往上/下拖不该把弹窗带走。
            Box(
                Modifier
                    .fillMaxWidth()
                    // 空白处（标签、间距、提示文字）的竖向拖动自己吃掉，弹层收不到
                    .pointerInput(Unit) {
                        detectVerticalDragGestures { change, _ -> change.consume() }
                    }
                    // 滚轮到两端后的余量也走不了嵌套滚动，弹层不会把它当成下拉手势
                    .nestedScroll(WheelDragGuard)
            ) {
                Column(Modifier.fillMaxWidth()) {
                    Row(
                        Modifier.fillMaxWidth().padding(top = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Text(
                            "小时",
                            fontSize = 10.5.sp,
                            color = TEXT_MUTED,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            "分钟",
                            fontSize = 10.5.sp,
                            color = TEXT_MUTED,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Row(
                        Modifier.fillMaxWidth().padding(top = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        NumberWheel((0..23).toList(), hour, { hour = it }, Modifier.weight(1f))
                        NumberWheel((0..59).toList(), minute, { minute = it }, Modifier.weight(1f))
                    }
                    Text(
                        hint,
                        fontSize = 10.sp,
                        color = TEXT_MUTED,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                    )
                }
            }
            Button(
                onClick = { onSave(hour * 60 + minute) },
                modifier = Modifier
                    .fillMaxWidth()
                    // 先留出与提示文字的 10dp 间距再定高，否则 44dp 里被扣掉 10dp，药丸只剩 34dp
                    .padding(top = 10.dp)
                    .height(44.dp),
                shape = RoundedCornerShape(22.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = TEXT,
                    contentColor = ON_INK,
                ),
                // 高度和宽度都由外面定死，默认 24dp 横向内边距只会把文字挤窄
                contentPadding = PaddingValues(0.dp),
            ) {
                Text("保存时间", fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

/**
 * 滚轮区的拖动守卫。
 *
 * 小时/分钟两个滚轮是独立的 LazyColumn：滚到两端后剩余的那段拖动会沿嵌套滚动
 * 传给底部弹层，弹层把它当成"向下拖拽"就关闭了 —— 转个轮子弹窗就没了。
 * 这里把滚轮子树消费完剩下的位移全部吃掉，弹层收不到，只有 ✕ 和点遮罩能关。
 */
private val WheelDragGuard = object : NestedScrollConnection {
    override fun onPostScroll(
        consumed: Offset,
        available: Offset,
        source: NestedScrollSource,
    ): Offset = available
}

/** iOS 式滚轮：高亮带 + 上下渐隐，吸附到整行 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun NumberWheel(
    values: List<Int>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val state = rememberLazyListState(initialFirstVisibleItemIndex = selected)
    val fling = rememberSnapFlingBehavior(state)

    LaunchedEffect(selected) {
        if (state.firstVisibleItemIndex != selected) state.scrollToItem(selected)
    }
    LaunchedEffect(state.firstVisibleItemIndex) {
        values.getOrNull(state.firstVisibleItemIndex)?.let { value ->
            if (value != selected) onSelect(value)
        }
    }

    Box(modifier.height(176.dp)) {
        Box(
            Modifier
                .align(Alignment.Center)
                .fillMaxWidth()
                .height(44.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(TRACK)
        )
        LazyColumn(
            state = state,
            flingBehavior = fling,
            horizontalAlignment = Alignment.CenterHorizontally,
            contentPadding = PaddingValues(vertical = 66.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            items(values.size) { index ->
                val distance = abs(index - state.firstVisibleItemIndex)
                val alpha = if (distance == 0) 1f else if (distance == 1) 0.72f else 0.42f
                val scale = if (distance == 0) 1f else if (distance == 1) 0.96f else 0.9f
                Text(
                    text = "%02d".format(values[index]),
                    fontSize = if (distance == 0) 24.sp else 19.sp,
                    fontWeight = if (distance == 0) FontWeight.SemiBold else FontWeight.Normal,
                    color = TEXT.copy(alpha = alpha),
                    modifier = Modifier
                        .height(44.dp)
                        .wrapContentHeight(Alignment.CenterVertically)
                        .graphicsLayer {
                            this.alpha = alpha
                            scaleX = scale
                            scaleY = scale
                        },
                )
            }
        }
        Box(
            Modifier
                .fillMaxWidth()
                .height(24.dp)
                .align(Alignment.TopCenter)
                .background(Brush.verticalGradient(listOf(CARD_BG, Color.Transparent)))
        )
        Box(
            Modifier
                .fillMaxWidth()
                .height(24.dp)
                .align(Alignment.BottomCenter)
                .background(Brush.verticalGradient(listOf(Color.Transparent, CARD_BG)))
        )
    }
}

@Composable
internal fun SettingSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(
                title,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = if (enabled) TEXT else TEXT_MUTED,
            )
            Text(
                subtitle,
                fontSize = 10.sp,
                color = TEXT_MUTED,
                modifier = Modifier.padding(top = 1.dp)
            )
        }
        InkSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
        )
    }
}

@Composable
internal fun TimeRow(label: String, enabled: Boolean, time: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickableQuiet(enabled = enabled) { onClick() }
            .padding(vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, fontSize = 13.sp, color = if (enabled) TEXT else TEXT_MUTED)
        Spacer(Modifier.weight(1f))
        Text(time, fontSize = 12.sp, color = if (enabled) TEXT_BODY else TEXT_MUTED)
    }
}

/** 09:00 这种写法，设置页和「我的」页的摘要共用 */
internal fun minuteText(minute: Int): String =
    String.format(Locale.US, "%02d:%02d", minute / 60, minute % 60)

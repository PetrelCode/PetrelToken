package com.petrel.token.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings as AndroidSettings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.petrel.token.data.Settings
import com.petrel.token.reminder.Reminders
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 签到二级页。
 *
 * 和「提醒」分开：那边是"到点弹一条通知"，这边是"真的去把积分领了"，
 * 两者的开关、时间、失败原因都不一样，混在一页里看的人要来回猜。
 */
@Composable
fun CheckinScreen(onBack: () -> Unit) {
    // 系统返回键/手势回到「我的」
    BackHandler { onBack() }

    val ctx = LocalContext.current

    var autoCheckin by remember { mutableStateOf(Settings.autoCheckin(ctx)) }
    var makeup by remember { mutableStateOf(Settings.autoMakeupCheckin(ctx)) }
    var autoMinute by remember { mutableStateOf(Settings.autoCheckinMinute(ctx)) }
    var alarmClock by remember { mutableStateOf(Settings.alarmClockCheckin(ctx)) }
    var editingTime by remember { mutableStateOf(false) }

    var exactOk by remember { mutableStateOf(Reminders.canScheduleExact(ctx)) }
    var backgroundAllowed by remember { mutableStateOf(Reminders.ignoringBatteryOptimizations(ctx)) }
    var lastRun by remember { mutableStateOf(lastAutoCheckinLabel(ctx)) }

    // 从系统设置返回时刷新：刚允许精确闹钟、或上次排期被降级，都在这里补排一次
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        val exact = Reminders.canScheduleExact(ctx)
        val degraded = Settings.autoCheckin(ctx) && !Settings.alarmScheduledExact(ctx)
        if (exact && (degraded || !exactOk)) {
            Reminders.scheduleAutoCheckin(ctx)
            Reminders.scheduleCheckinReminder(ctx)
        }
        exactOk = exact
        backgroundAllowed = Reminders.ignoringBatteryOptimizations(ctx)
        lastRun = lastAutoCheckinLabel(ctx)
    }

    LaunchedEffect(Unit) {
        lastRun = lastAutoCheckinLabel(ctx)
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    fun askNotificationPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val granted = ContextCompat.checkSelfPermission(
            ctx, Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    fun openExactAlarmSettings() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        val intent = Intent(
            AndroidSettings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
            Uri.parse("package:" + ctx.packageName),
        )
        runCatching { ctx.startActivity(intent) }.onFailure {
            Toast.makeText(ctx, "请在系统设置 → 特殊权限 → 闹钟和提醒里允许", Toast.LENGTH_LONG).show()
        }
    }

    Box(Modifier.fillMaxSize().background(PAGE_BG)) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, bottom = FLOATING_BAR_CLEARANCE),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item { SubPageHeader("签到设置", onBack) }

            item {
                SectionCard {
                    CardHeader("自动签到")
                    Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp)) {
                        SettingSwitchRow(
                            title = "自动签到",
                            subtitle = "到点自动签到全部账号",
                            checked = autoCheckin
                        ) { on ->
                            autoCheckin = on
                            Settings.setAutoCheckin(ctx, on)
                            Reminders.scheduleAutoCheckin(ctx)
                            // 签到结果走通知，没权限就只剩静默，顺手要一次
                            if (on) askNotificationPermission()
                        }

                        HorizontalDivider(color = DIVIDER, thickness = 1.dp)

                        SettingSwitchRow(
                            title = "自动补签",
                            subtitle = if (makeup) {
                                "过了签到时间再打开 App 会自动补签"
                            } else {
                                "打开 App 不补签，只等签到时间"
                            },
                            checked = makeup,
                            enabled = autoCheckin,
                        ) { on ->
                            makeup = on
                            Settings.setAutoMakeupCheckin(ctx, on)
                        }

                        HorizontalDivider(color = DIVIDER, thickness = 1.dp)

                        TimeRow(
                            label = "签到时间",
                            enabled = autoCheckin,
                            time = minuteText(autoMinute)
                        ) {
                            editingTime = true
                        }

                        HorizontalDivider(color = DIVIDER, thickness = 1.dp)

                        Column(Modifier.fillMaxWidth().padding(vertical = 9.dp)) {
                            Text(lastRun, fontSize = 10.sp, color = TEXT_MUTED)
                            if (autoCheckin && !exactOk) {
                                Row(
                                    Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        "精确提醒未开启，到点可能晚 1 小时",
                                        fontSize = 10.sp,
                                        color = DANGER_INK,
                                        modifier = Modifier.weight(1f),
                                    )
                                    TextButton(
                                        onClick = { openExactAlarmSettings() },
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                    ) {
                                        Text("去允许", fontSize = 11.sp, color = TEXT_BODY)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            item {
                SectionCard {
                    CardHeader("后台与触发")
                    Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp)) {
                        SettingSwitchRow(
                            title = "完全允许后台行为",
                            subtitle = if (backgroundAllowed) {
                                "系统已不限制电量，到点更可靠"
                            } else {
                                "不限制电量，避免闹钟被延迟或进程被清理"
                            },
                            checked = backgroundAllowed,
                        ) { on ->
                            if (on) {
                                if (!Reminders.ignoringBatteryOptimizations(ctx) &&
                                    !Reminders.requestIgnoreBatteryOptimizations(ctx)
                                ) {
                                    Toast.makeText(
                                        ctx,
                                        "请在系统设置里允许「不限制电量」",
                                        Toast.LENGTH_LONG,
                                    ).show()
                                    Reminders.openBatteryOptimizationSettings(ctx)
                                }
                            } else {
                                Toast.makeText(
                                    ctx,
                                    "请在系统设置里取消「不限制电量」",
                                    Toast.LENGTH_LONG,
                                ).show()
                                Reminders.openBatteryOptimizationSettings(ctx)
                            }
                            // 弹窗返回后系统才会真正生效，这里先按当前值刷新，ON_RESUME 还会再同步一次
                            backgroundAllowed = Reminders.ignoringBatteryOptimizations(ctx)
                        }

                        HorizontalDivider(color = DIVIDER, thickness = 1.dp)

                        SettingSwitchRow(
                            title = "闹钟式触发",
                            subtitle = if (alarmClock) {
                                "按系统闹钟触发，不易被省电策略延迟（状态栏会显示闹钟图标）"
                            } else {
                                "普通精确闹钟，可能被系统深度睡眠延迟"
                            },
                            checked = alarmClock,
                            enabled = autoCheckin,
                        ) { on ->
                            alarmClock = on
                            Settings.setAlarmClockCheckin(ctx, on)
                            Reminders.scheduleAutoCheckin(ctx)
                        }
                    }
                }
            }
        }
    }

    if (editingTime) {
        TimeWheelSheet(
            title = "签到时间",
            hint = "保存后会重新安排自动签到。",
            initial = autoMinute,
            onDismiss = { editingTime = false },
            onSave = { total ->
                autoMinute = total
                Settings.setAutoCheckinMinute(ctx, total)
                Reminders.scheduleAutoCheckin(ctx)
                editingTime = false
            },
        )
    }
}

/** 「上次自动签到」的文案，读自动签到执行后落盘的时间与结果摘要 */
private fun lastAutoCheckinLabel(ctx: Context): String {
    val at = Settings.autoCheckinLastAt(ctx)
    if (at <= 0L) return "还没有执行过自动签到"
    val time = SimpleDateFormat("MM-dd HH:mm", Locale.US).format(Date(at))
    val result = Settings.autoCheckinLastText(ctx)
    return if (result.isBlank()) "上次自动签到 $time" else "上次自动签到 $time · $result"
}

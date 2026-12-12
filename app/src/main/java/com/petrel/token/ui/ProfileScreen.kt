package com.petrel.token.ui

import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.petrel.token.data.Providers
import com.petrel.token.data.Settings
import java.util.Locale
import kotlinx.coroutines.delay

/**
 * 「我的」页：四个入口。
 *
 * 账号和提醒都收进二级页了 —— 两处内容都长（账号可能十几个、提醒有五个开关），
 * 留在首屏会把"每天要看的入口"挤到折叠线以下。
 */
@Composable
fun ProfileScreen(
    onAddAccount: (provider: String) -> Unit,
    /** 关于页版本号连点 7 次的隐藏入口 */
    onOpenProbe: () -> Unit = {},
    /** 添加账号成功后回到这里时，直接落在账号管理页 */
    openAccounts: Boolean = false,
    onAccountsOpened: () -> Unit = {},
    vm: ProfileViewModel = viewModel()
) {
    val accounts by vm.accounts.collectAsStateWithLifecycle()
    val cacheBytes by vm.cacheBytes.collectAsStateWithLifecycle()
    val usageCount by vm.usageCount.collectAsStateWithLifecycle()
    val ctx = LocalContext.current

    LaunchedEffect(Unit) { vm.refreshCacheStats() }
    LaunchedEffect(Unit) { if (openAccounts) onAccountsOpened() }

    val message = vm.message

    var showAbout by remember { mutableStateOf(false) }
    var showAccounts by remember { mutableStateOf(openAccounts) }
    var showReminders by remember { mutableStateOf(false) }
    var showCheckin by remember { mutableStateOf(false) }
    var showTheme by remember { mutableStateOf(false) }
    var themeMode by remember { mutableStateOf(AppTheme.currentMode(ctx)) }
    var pendingClear by remember { mutableStateOf(false) }

    LaunchedEffect(message) {
        if (message != null) {
            delay(2200)
            vm.clearMessage()
        }
    }

    if (showAbout) {
        AboutScreen(
            onBack = { showAbout = false },
            onOpenProbe = {
                showAbout = false
                onOpenProbe()
            }
        )
        return
    }

    if (showAccounts) {
        AccountsScreen(
            onBack = { showAccounts = false },
            onAddAccount = { provider ->
                // Trae 的 Cookie 弹窗盖在账号管理上，保存后继续留在这个列表；
                // 其余产品进探针页，先退回「我的」页。
                if (provider != Providers.TRAE) showAccounts = false
                onAddAccount(provider)
            }
        )
        return
    }

    if (showReminders) {
        ReminderSettingsScreen(onBack = { showReminders = false })
        return
    }

    if (showCheckin) {
        CheckinScreen(onBack = { showCheckin = false })
        return
    }

    if (showTheme) {
        ThemeModeScreen(
            current = themeMode,
            onBack = { showTheme = false },
            onPick = { mode ->
                themeMode = mode
                Settings.setThemeMode(ctx, mode.key)
                AppTheme.apply(ctx, mode)
            },
        )
        return
    }

    Box(Modifier.fillMaxSize().background(PAGE_BG)) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 14.dp, bottom = FLOATING_BAR_CLEARANCE),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item { PageHeader() }

            item {
                SectionCard {
                    Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 8.dp)) {
                        ToolRow(
                            title = "账号管理",
                            subtitle = if (accounts.isEmpty()) "还没有账号" else "已添加 ${accounts.size} 个账号",
                            onClick = { showAccounts = true }
                        )
                        HorizontalDivider(color = DIVIDER, thickness = 1.dp)
                        ToolRow(
                            title = "通知设置",
                            subtitle = reminderSummary(ctx),
                            onClick = { showReminders = true }
                        )
                        HorizontalDivider(color = DIVIDER, thickness = 1.dp)
                        ToolRow(
                            title = "签到设置",
                            subtitle = checkinSummary(ctx),
                            onClick = { showCheckin = true }
                        )
                        HorizontalDivider(color = DIVIDER, thickness = 1.dp)
                        ToolRow(
                            title = "显示模式",
                            subtitle = themeMode.summary,
                            onClick = { showTheme = true }
                        )
                        HorizontalDivider(color = DIVIDER, thickness = 1.dp)
                        ToolRow(
                            title = "清除缓存",
                            subtitle = "本地数据 ${formatBytes(cacheBytes)} · 用量 ${usageCount} 条",
                            onClick = { pendingClear = true }
                        )
                        HorizontalDivider(color = DIVIDER, thickness = 1.dp)
                        ToolRow("关于", "版本与开发者信息") { showAbout = true }
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = message != null,
            enter = fadeIn() + slideInVertically { it / 2 },
            exit = fadeOut() + slideOutVertically { it / 2 },
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
        ) {
            message?.let { m ->
                val (status, detail, barColor) = receiptFor(m)
                ReceiptToast(status, detail, barColor)
            }
        }
    }

    if (pendingClear) {
        ClearCacheDialog(
            cacheBytes = cacheBytes,
            usageCount = usageCount,
            onDismiss = { pendingClear = false },
            onConfirm = {
                vm.clearCache()
                pendingClear = false
            },
        )
    }
}

/**
 * 清除缓存确认弹窗。
 *
 * 对齐设计稿：白卡 + 1px 描边 + 18dp 圆角，内容保持原来的顺序——
 * 当前占用说明、「将清除」列表、细分隔线、「将保留」列表、取消 / 清除。
 */
@Composable
private fun ClearCacheDialog(
    cacheBytes: Long,
    usageCount: Int,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = CARD_BG),
            border = BorderStroke(1.dp, CARD_BORDER),
            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        ) {
            Column(Modifier.padding(start = 18.dp, end = 18.dp, top = 20.dp, bottom = 16.dp)) {
                Text("清除缓存", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = TEXT)
                Text(
                    "当前占用 ${formatBytes(cacheBytes)}。账号与登录态不受影响，下次同步会重新拉取。",
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    color = TEXT_BODY,
                    modifier = Modifier.padding(top = 6.dp),
                )

                CacheItemList(
                    modifier = Modifier.padding(top = 16.dp),
                    title = "将清除",
                    boldTitle = true,
                    items = listOf(
                        "余额、积分包与积分桶",
                        "用量明细 $usageCount 条",
                        "同步记录",
                    ),
                    boldItems = true,
                    dot = DANGER_DOT,
                )

                HorizontalDivider(
                    modifier = Modifier.padding(top = 16.dp),
                    color = DIVIDER,
                    thickness = 1.dp,
                )

                CacheItemList(
                    modifier = Modifier.padding(top = 16.dp),
                    title = "将保留",
                    boldTitle = false,
                    items = listOf("账号与登录态", "提醒、签到与显示设置"),
                    boldItems = false,
                    dot = KEEP_DOT,
                )

                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 18.dp),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = onDismiss, modifier = Modifier.padding(end = 4.dp)) {
                        Text("取消", fontSize = 13.sp, color = TEXT_BODY)
                    }
                    TextButton(onClick = onConfirm) {
                        Text("清除", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = DANGER_INK)
                    }
                }
            }
        }
    }
}

/** 弹窗里的「将清除 / 将保留」列表：小圆点 + 项目文字 */
@Composable
private fun CacheItemList(
    modifier: Modifier,
    title: String,
    boldTitle: Boolean,
    items: List<String>,
    boldItems: Boolean,
    dot: Color,
) {
    Column(modifier) {
        Text(
            title,
            fontSize = 10.5.sp,
            fontWeight = if (boldTitle) FontWeight.SemiBold else FontWeight.Medium,
            letterSpacing = 0.6.sp,
            color = TEXT_MUTED,
        )
        items.forEachIndexed { index, item ->
            Row(
                modifier = Modifier.padding(top = if (index == 0) 6.dp else 5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .padding(end = 8.dp)
                        .size(4.dp)
                        .clip(CircleShape)
                        .background(dot)
                )
                Text(
                    item,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    fontWeight = if (boldItems) FontWeight.SemiBold else FontWeight.Normal,
                    color = TEXT_BODY,
                )
            }
        }
    }
}

/** 把 ViewModel 的结果文案拆成回执的状态行、数据行和竖条颜色 */
private fun receiptFor(message: String): Triple<String, AnnotatedString, Color> = when {
    message.startsWith("已清除 ") -> {
        val n = Regex("已清除 (\\d+) 条").find(message)?.groupValues?.get(1)
        val detail = if (n != null) buildAnnotatedString {
            append("用量明细 ")
            withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = TEXT)) { append(n) }
            append(" 条 · 账号保留")
        } else AnnotatedString(message.removePrefix("已清除 "))
        Triple("已清除", detail, CodeBuddyPalette.accent)
    }
    message.startsWith("清除失败") -> Triple(
        "清除失败",
        AnnotatedString(message.removePrefix("清除失败：")),
        DANGER_DOT,
    )
    message.startsWith("删除失败") -> Triple(
        "删除失败",
        AnnotatedString(message.removePrefix("删除失败：")),
        DANGER_DOT,
    )
    message.startsWith("已删除 ") -> Triple(
        "已删除",
        AnnotatedString(message.removePrefix("已删除 ")),
        CodeBuddyPalette.accent,
    )
    else -> Triple("提示", AnnotatedString(message), TEXT_MUTED)
}

/** 12.4 MB / 860 KB 这种写法 */
internal fun formatBytes(bytes: Long): String = when {
    bytes >= 1L shl 30 -> String.format(Locale.US, "%.1f GB", bytes / 1073741824.0)
    bytes >= 1L shl 20 -> String.format(Locale.US, "%.1f MB", bytes / 1048576.0)
    bytes >= 1L shl 10 -> String.format(Locale.US, "%.0f KB", bytes / 1024.0)
    else -> "$bytes B"
}

@Composable
private fun PageHeader() {
    Text(
        "我的",
        fontSize = 17.sp,
        fontWeight = FontWeight.SemiBold,
        color = TEXT,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp, vertical = 2.dp)
    )
}

@Composable
private fun ToolRow(
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            // 不要点击水波纹：这一页是静态入口列表，涟漪在暖灰底上像一层脏阴影
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            )
            .padding(vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 13.sp, color = TEXT)
            Text(
                subtitle,
                fontSize = 10.sp,
                color = TEXT_MUTED,
                modifier = Modifier.padding(top = 1.dp)
            )
        }
        Text("›", fontSize = 16.sp, color = TEXT_MUTED)
    }
}

/** 「提醒」入口的摘要，从二级页回来会重新读一次 */
private fun reminderSummary(ctx: Context): String {
    val parts = ArrayList<String>(2)
    if (Settings.expiryReminder(ctx)) parts += "过期提醒"
    if (Settings.checkinReminder(ctx)) parts += "签到提醒 " + minuteText(Settings.checkinMinute(ctx))
    return if (parts.isEmpty()) "全部关闭" else parts.joinToString(" · ")
}

/** 「签到」入口的摘要 */
private fun checkinSummary(ctx: Context): String = when {
    !Settings.autoCheckin(ctx) -> "仅手动签到"
    Settings.autoMakeupCheckin(ctx) ->
        "自动签到 " + minuteText(Settings.autoCheckinMinute(ctx)) + " · 可补签"
    else -> "自动签到 " + minuteText(Settings.autoCheckinMinute(ctx)) + " · 不补签"
}

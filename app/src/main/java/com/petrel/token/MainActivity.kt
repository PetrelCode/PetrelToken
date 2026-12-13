package com.petrel.token

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import com.petrel.token.data.AccountStore
import com.petrel.token.data.Providers
import com.petrel.token.data.Settings
import com.petrel.token.reminder.Reminders
import com.petrel.token.sync.SyncEngine
import com.petrel.token.ui.AppTheme
import com.petrel.token.ui.AppToast
import com.petrel.token.ui.CARD_BG
import com.petrel.token.ui.CARD_BORDER
import com.petrel.token.ui.CheckinTabScreen
import com.petrel.token.ui.FLOATING_BAR_CLEARANCE
import com.petrel.token.ui.PetrelSnackbar
import com.petrel.token.ui.SmsLoginScreen
import com.petrel.token.ui.TraeLoginScreen
import com.petrel.token.ui.DataScreen
import com.petrel.token.ui.OverviewScreen
import com.petrel.token.ui.PAGE_BG
import com.petrel.token.ui.ProfileScreen
import com.petrel.token.ui.TEXT
import com.petrel.token.ui.TEXT_BODY
import com.petrel.token.ui.TEXT_MUTED
import com.petrel.token.ui.ThemeMode
import com.petrel.token.ui.paletteOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

private val PetrelColors = lightColorScheme(
    primary = Color(0xFF1F6FEB),
    onPrimary = Color.White,
    surface = Color(0xFFF7F8FA),
    background = Color(0xFFF7F8FA)
)

private val PetrelDarkColors = darkColorScheme(
    primary = Color(0xFF8AB4FF),
    onPrimary = Color(0xFF0A2A5E),
    surface = Color(0xFF1D1D1B),
    background = Color(0xFF131312)
)

private const val TAB_OVERVIEW = 0
private const val TAB_CHECKIN = 1
private const val TAB_DATA = 2
private const val TAB_PROFILE = 3

/** 底部导航的「数据」图标：三根柱 + 一条基线，和页面里的时段柱图同形 */
private val DataIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "data",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.8f,
            strokeLineCap = StrokeCap.Round
        ) {
            moveTo(4f, 20f); verticalLineTo(10f)
            moveTo(10f, 20f); verticalLineTo(4f)
            moveTo(16f, 20f); verticalLineTo(13f)
            moveTo(22f, 20f); horizontalLineTo(2f)
        }
    }.build()
}

class MainActivity : ComponentActivity() {

    /** Activity 级作用域：签到请求期间用户切到别的页签也不会把结果丢掉 */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val engine by lazy { SyncEngine(applicationContext) }

    /** 首次启动申请一次通知权限；被拒后不再反复弹，用户可去系统设置里开 */
    private val notificationPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // 老版本把登录态留在 WebView 里，这里登记成正式账号（只跑一次）
        scope.launch { AccountStore.bootstrapLegacy(applicationContext) }

        // 调试入口：adb shell am start -n com.petrel.token/.MainActivity --es url "https://..."
        // 带 url 时直接进登录页，省得每次手点
        val startUrl = intent?.getStringExtra("url")
        val noCapture = intent?.getBooleanExtra("nocap", false) ?: false

        // 首帧就按保存的显示模式着色，避免先闪一帧浅色
        AppTheme.apply(this)

        setContent {
            val dark = AppTheme.dark
            val pageBg = PAGE_BG
            val view = LocalView.current
            SideEffect {
                val window = (view.context as? Activity)?.window ?: return@SideEffect
                WindowCompat.getInsetsController(window, view).apply {
                    isAppearanceLightStatusBars = !dark
                    isAppearanceLightNavigationBars = !dark
                }
                // 系统栏现在透出窗口底色，跟着页面一起切换
                window.decorView.setBackgroundColor(pageBg.toArgb())
                @Suppress("DEPRECATION")
                run {
                    // Android 15 起被忽略，低版本还要这两行才不留下浅色条
                    window.statusBarColor = pageBg.toArgb()
                    window.navigationBarColor = pageBg.toArgb()
                }
            }
            MaterialTheme(colorScheme = if (dark) PetrelDarkColors else PetrelColors) {
                PetrelApp(
                    startUrl = startUrl,
                    startCapture = !noCapture,
                    onAccountSaved = { provider -> syncAfterSave(provider) }
                )
            }
        }
        startReminders()
    }

    /**
     * 启动时的提醒与自动化：
     * 过期检查一天一次、签到闹钟重新排、三个产品的静默签到一天一次。
     */
    private fun startReminders() {
        askNotificationOnce()
        scope.launch {
            runCatching { Reminders.checkExpiry(applicationContext) }
            Reminders.scheduleCheckinReminder(applicationContext)
            Reminders.scheduleAutoCheckin(applicationContext)
            val msg = runCatching { Reminders.autoCheckin(applicationContext) }.getOrNull()
            if (msg != null) toast(msg)
        }
    }

    private fun askNotificationOnce() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        if (Settings.notificationAsked(this)) return
        val granted = ContextCompat.checkSelfPermission(
            this, Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) return
        Settings.setNotificationAsked(this, true)
        notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    /** 新账号落库后立刻拉一次，用户切到概览就有数据 */
    private fun syncAfterSave(provider: String) {
        scope.launch {
            val ok = runCatching { engine.syncProvider(provider) }.getOrDefault(0)
            AppToast.show(
                if (ok > 0) "已添加并同步 ${Providers.label(provider)} 账号"
                else "账号已添加，同步失败，可在概览页重试"
            )
        }
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }
}

@Composable
private fun PetrelApp(
    startUrl: String?,
    startCapture: Boolean = true,
    onAccountSaved: (String) -> Unit = {}
) {
    // 系统深浅色变化时只有「自动切换」模式需要跟着走
    val ctx = LocalContext.current
    val systemDark = isSystemInDarkTheme()
    LaunchedEffect(systemDark) {
        val mode = AppTheme.currentMode(ctx)
        if (mode == ThemeMode.SYSTEM) AppTheme.apply(mode, systemDark)
    }

    // Activity 里发起的提示（如账号添加结果）也走界面上的统一浮窗，避免系统 Toast 在深色下发白
    val toastHost = remember { SnackbarHostState() }
    LaunchedEffect(Unit) {
        // 注意：不能把消息当 LaunchedEffect 的 key —— 消费时置空会立刻取消协程，
        // 导致 showSnackbar 还没来得及显示就被打断
        AppToast.message.collect { msg ->
            if (msg == null) return@collect
            toastHost.showSnackbar(msg, duration = SnackbarDuration.Short)
            if (AppToast.message.value == msg) AppToast.consume()
        }
    }

    val debugProvider = startUrl?.takeIf { it.isNotBlank() }?.let { url ->
        when {
            url.contains("workbuddy.cn") -> Providers.WORKBUDDY
            url.contains("trae.cn") || url.contains("trae.ai") -> Providers.TRAE
            else -> Providers.CODEBUDDY
        }
    }

    var tab by remember { mutableIntStateOf(TAB_OVERVIEW) }
    /** 非空表示正在登录页，覆盖整个界面（登录页不是页签） */
    var probeProvider by remember { mutableStateOf(debugProvider) }

    /** Trae 走独立的 Cookie 登录页 */
    var traeLogin by remember { mutableStateOf(false) }

    /** CodeBuddy / WorkBuddy 走原生短信登录；失败可退回探针页 */
    var smsLoginProvider by remember { mutableStateOf<String?>(null) }

    /** 添加账号成功后回到「我的」，并直接打开账号管理页 */
    var backToAccounts by remember { mutableStateOf(false) }

    /**
     * 这次登录是从账号管理页点进来的。
     *
     * 登录页会整屏覆盖、把「我的」页整块移出组合，账号管理页的显隐状态跟着丢掉；
     * 不记这一笔，返回时就只剩「我的」首屏，等于把用户从列表里踢了出去。
     */
    var loginFromAccounts by remember { mutableStateOf(false) }

    if (traeLogin) {
        TraeLoginScreen(
            onExit = {
                traeLogin = false
                tab = TAB_PROFILE
                backToAccounts = loginFromAccounts
                loginFromAccounts = false
            },
            onSaved = {
                traeLogin = false
                loginFromAccounts = false
                backToAccounts = true
                tab = TAB_PROFILE
                onAccountSaved(Providers.TRAE)
            },
        )
        return
    }

    smsLoginProvider?.let { loginProvider ->
        SmsLoginScreen(
            provider = loginProvider,
            onExit = {
                smsLoginProvider = null
                tab = TAB_PROFILE
                backToAccounts = loginFromAccounts
                loginFromAccounts = false
            },
            onSaved = {
                smsLoginProvider = null
                loginFromAccounts = false
                backToAccounts = true
                tab = TAB_PROFILE
                onAccountSaved(loginProvider)
            },
        )
        return
    }

    val current = probeProvider
    if (current != null) {
        ProbeScreen(
            provider = current,
            captureDefault = startCapture,
            overrideUrl = if (debugProvider == current) startUrl else null,
            onExit = {
                probeProvider = null
                tab = TAB_PROFILE
                backToAccounts = loginFromAccounts
                loginFromAccounts = false
            },
            onSaved = {
                probeProvider = null
                loginFromAccounts = false
                tab = TAB_PROFILE
                backToAccounts = true
                onAccountSaved(current)
            }
        )
        return
    }

    Scaffold(
        containerColor = PAGE_BG,
        // 内容要一直铺到屏幕底部，导航条才浮得起来，所以这里只让状态栏占位
        contentWindowInsets = WindowInsets.statusBars
    ) { pad ->
        Box(Modifier.fillMaxSize().padding(pad)) {
            when (tab) {
                TAB_PROFILE -> ProfileScreen(
                    onAddAccount = { provider ->
                        loginFromAccounts = true
                        when (provider) {
                            Providers.TRAE -> traeLogin = true
                            Providers.CODEBUDDY, Providers.WORKBUDDY -> smsLoginProvider = provider
                            else -> probeProvider = provider
                        }
                    },
                    onOpenProbe = {
                        // 版本号进的是调试工具，退出回「我的」首屏即可
                        loginFromAccounts = false
                        probeProvider = Providers.CODEBUDDY
                    },
                    openAccounts = backToAccounts,
                    onAccountsOpened = { backToAccounts = false },
                )
                TAB_CHECKIN -> CheckinTabScreen()
                TAB_DATA -> DataScreen()
                else -> OverviewScreen()
            }
            PetrelBottomBar(
                current = tab,
                onSelect = { tab = it },
                modifier = Modifier.align(Alignment.BottomCenter)
            )
            SnackbarHost(
                hostState = toastHost,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(start = 14.dp, end = 14.dp, bottom = FLOATING_BAR_CLEARANCE),
                snackbar = { PetrelSnackbar(it.visuals.message) },
            )
        }
    }
}



/**
 * 底部导航做成悬浮的圆角条，而不是贴边的系统 NavigationBar。
 *
 * 两个页签用 Material 自带图标就够（房子=概览、人=我的）。
 * 选中态只切颜色、不加底色胶囊：条形本身已经很轻，再加一层色块会显得比内容还重。
 * 颜色固定用墨黑，不跟随账号品牌色 —— 否则导航栏一会儿紫一会儿青，反而干扰阅读。
 */
@Composable
private fun PetrelBottomBar(
    current: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(26.dp)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(58.dp)
                .shadow(3.dp, shape, clip = false)
                .clip(shape)
                .background(CARD_BG)
                .border(1.dp, CARD_BORDER, shape)
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            BottomBarItem(
                label = "概览",
                icon = Icons.Filled.Home,
                selected = current == TAB_OVERVIEW,
                modifier = Modifier.weight(1f)
            ) { onSelect(TAB_OVERVIEW) }
            BottomBarItem(
                label = "签到",
                icon = Icons.Filled.CheckCircle,
                selected = current == TAB_CHECKIN,
                modifier = Modifier.weight(1f)
            ) { onSelect(TAB_CHECKIN) }
            BottomBarItem(
                label = "数据",
                icon = DataIcon,
                selected = current == TAB_DATA,
                modifier = Modifier.weight(1f)
            ) { onSelect(TAB_DATA) }
            BottomBarItem(
                label = "我的",
                icon = Icons.Filled.Person,
                selected = current == TAB_PROFILE,
                modifier = Modifier.weight(1f)
            ) { onSelect(TAB_PROFILE) }
        }
    }
}

@Composable
private fun BottomBarItem(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    Column(
        modifier = modifier
            .fillMaxHeight()
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick,
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = if (selected) TEXT else TEXT_MUTED,
            modifier = Modifier.size(21.dp)
        )
        // 只留 2dp：字体自带的上下留白去掉后，再叠大间距会显得图标和文字分家
        Spacer(Modifier.height(2.dp))
        Text(
            text = label,
            style = TextStyle(
                fontSize = 10.5.sp,
                lineHeight = 12.sp,
                // 去掉系统字体的额外内边距，否则 10.5sp 的字实际占 24dp 高，缝就有 7dp
                platformStyle = PlatformTextStyle(includeFontPadding = false)
            ),
            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
            color = if (selected) TEXT else TEXT_MUTED
        )
    }
}

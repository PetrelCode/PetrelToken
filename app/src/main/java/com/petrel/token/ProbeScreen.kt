package com.petrel.token

import android.webkit.WebView
import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.petrel.token.data.AccountStore
import com.petrel.token.data.Providers
import com.petrel.token.net.Endpoints
import com.petrel.token.net.SiteCookies
import com.petrel.token.net.WorkBuddyEndpoints
import com.petrel.token.ui.AccountDuplicateDialog
import com.petrel.token.ui.BrandIcon
import com.petrel.token.ui.CARD_BORDER
import com.petrel.token.ui.DIVIDER
import com.petrel.token.ui.InkSwitch
import com.petrel.token.ui.ON_INK
import com.petrel.token.ui.PAGE_BG
import com.petrel.token.ui.PetrelSnackbar
import com.petrel.token.ui.SectionCard
import com.petrel.token.ui.SOFT_BG
import com.petrel.token.ui.SubPageHeader
import com.petrel.token.ui.TEXT
import com.petrel.token.ui.TEXT_BODY
import com.petrel.token.ui.TEXT_MUTED
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

private const val URL_CREDITS = "https://www.codebuddy.cn/profile/credits-usage"
private const val URL_WB_PLANS = "https://www.workbuddy.cn/profile/plans-usage"
private const val URL_TRAE = "https://www.trae.cn/dashboard"

/** 通用网页调试的起始页：按入口产品给一个对应站点，其余地址在页面里自己输 */
private fun defaultUrlOf(provider: String): String = when (provider) {
    Providers.WORKBUDDY -> URL_WB_PLANS
    Providers.TRAE -> URL_TRAE
    else -> URL_CREDITS
}

/** 页面所属产品：保存账号、取 Cookie 都按站点域名判断，不再依赖入口参数 */
private fun providerOf(url: String): String = when {
    url.contains("workbuddy.cn") -> Providers.WORKBUDDY
    url.contains("trae.cn") || url.contains("trae.ai") -> Providers.TRAE
    else -> Providers.CODEBUDDY
}

/** 该产品登录所在域，保存账号时从这里的 CookieManager 取 Cookie */
private fun originOf(provider: String): String = when (provider) {
    Providers.WORKBUDDY -> WorkBuddyEndpoints.origin
    else -> Endpoints.origin
}

/**
 * 调试工具（探针页）。
 *
 * 只保留还会用到的能力：网页登录抓接口、采集与导出、日志记录与导出。
 * 已经验证并落进正式流程的测试（Trae 接口自检、各产品签到探测、分页探测）全部移除。
 *
 * 版式对齐「我的」页：二级页标题 + 卡片分组，网页抓包是其中一个入口。
 */
@Composable
fun ProbeScreen(
    /** 从「我的」页进入时的产品，决定默认打开的站点；版本号隐藏入口默认 CodeBuddy */
    provider: String,
    captureDefault: Boolean = true,
    /** 调试用：`am start --es url` 指定的地址，直接进网页并优先于默认站点 */
    overrideUrl: String? = null,
    onExit: () -> Unit = {},
    onSaved: (String) -> Unit = {},
) {
    val ctx = LocalContext.current
    var target by remember { mutableStateOf(overrideUrl?.takeIf { it.isNotBlank() }) }
    var captureOn by remember { mutableStateOf(captureDefault) }
    var hint by remember { mutableStateOf<String?>(null) }
    val captures = CaptureStore.items

    LaunchedEffect(Unit) {
        ProbeLog.install(ctx)
        ProbeLog.log("SYS", "进入调试工具 provider=$provider")
    }
    LaunchedEffect(hint) {
        if (hint != null) {
            delay(2400)
            hint = null
        }
    }

    fun note(message: String) {
        hint = message
        ProbeLog.log("UI", message)
    }

    // 网页里按返回先回列表，再按才退出，避免误触直接丢掉页面
    BackHandler(enabled = true) {
        if (target != null) target = null else onExit()
    }

    Box(Modifier.fillMaxSize().background(PAGE_BG)) {
        val current = target
        if (current == null) {
            ProbeHub(
                captureOn = captureOn,
                captures = captures,
                defaultUrl = defaultUrlOf(provider),
                onCaptureToggle = {
                    captureOn = !captureOn
                    ProbeLog.log("SYS", "采集" + if (captureOn) "开启" else "关闭")
                },
                onOpen = {
                    ProbeLog.log("NAV", "打开 $it")
                    target = it
                },
                onExit = onExit,
                note = ::note,
            )
        } else {
            ProbeWebPage(
                url = current,
                captureOn = captureOn,
                captures = captures,
                onToggleCapture = {
                    captureOn = !captureOn
                    ProbeLog.log("SYS", "采集" + if (captureOn) "开启" else "关闭")
                },
                onBack = { target = null },
                onSaved = onSaved,
                note = ::note,
            )
        }

        hint?.let {
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 24.dp)
            ) {
                PetrelSnackbar(it)
            }
        }
    }
}

/* ---------- 列表页 ---------- */

@Composable
private fun ProbeHub(
    captureOn: Boolean,
    captures: List<Capture>,
    defaultUrl: String,
    onCaptureToggle: () -> Unit,
    onOpen: (String) -> Unit,
    onExit: () -> Unit,
    note: (String) -> Unit,
) {
    var showCaptures by remember { mutableStateOf(false) }
    var showLogs by remember { mutableStateOf(false) }
    var detail by remember { mutableStateOf<Capture?>(null) }
    val ctx = LocalContext.current

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        SubPageHeader("调试工具", onBack = onExit, modifier = Modifier.padding(start = 14.dp))

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                SectionCard {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                        ProbeRow(
                            title = "网页调试",
                            subtitle = "内置浏览器 · 登录、抓接口、保存账号",
                            onClick = { onOpen(defaultUrl) },
                        )
                    }
                }
            }

            item {
                SectionCard {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                        ProbeSwitchRow(
                            title = "请求采集",
                            subtitle = if (captureOn) "已开启，页面请求会进入捕获列表" else "已关闭，页面不再注入采集脚本",
                            checked = captureOn,
                            onCheckedChange = { onCaptureToggle() },
                        )
                        HorizontalDivider(color = DIVIDER, thickness = 1.dp)
                        ProbeRow(
                            title = "已捕获 ${captures.size} 条",
                            subtitle = "查看、复制或导出原始响应",
                            onClick = { showCaptures = true },
                        )
                    }
                }
            }

            item {
                SectionCard {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                        ProbeSwitchRow(
                            title = "记录日志",
                            subtitle = "抓包、控制台、导航与操作都写入本机文件",
                            checked = ProbeLog.recording,
                            onCheckedChange = {
                                ProbeLog.setRecording(ctx, it)
                                note(if (it) "日志记录已开启" else "日志记录已停止")
                            },
                        )
                        HorizontalDivider(color = DIVIDER, thickness = 1.dp)
                        ProbeRow(
                            title = "日志文件",
                            subtitle = "${ProbeLog.lines} 行 · " +
                                String.format(Locale.US, "%.1f", ProbeLog.sizeKb) + " KB",
                            onClick = { showLogs = true },
                        )
                    }
                }
            }

            item {
                Text(
                    "调试工具只在本机抓取接口响应和运行日志，不会上传任何数据。" +
                        "捕获与日志都可在对应入口导出，清空后不可恢复。",
                    fontSize = 10.5.sp,
                    lineHeight = 15.sp,
                    color = TEXT_MUTED,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp)
                )
            }
        }
    }

    if (showCaptures) {
        CaptureSheet(captures = captures, onDismiss = { showCaptures = false }) { detail = it }
    }

    if (showLogs) {
        LogSheet(
            path = ProbeLog.pathLabel(ctx),
            onToggle = {
                ProbeLog.setRecording(ctx, it)
                note(if (it) "日志记录已开启" else "日志记录已停止")
            },
            onExport = { note(ProbeLog.exportAndShare(ctx)) },
            onClear = {
                ProbeLog.clear(ctx)
                note("日志已清空")
            },
            onDismiss = { showLogs = false },
        )
    }

    detail?.let { c -> CaptureDetailDialog(c) { detail = null } }
}

/* ---------- 网页抓包 ---------- */

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProbeWebPage(
    url: String,
    captureOn: Boolean,
    captures: List<Capture>,
    onToggleCapture: () -> Unit,
    onBack: () -> Unit,
    onSaved: (String) -> Unit,
    note: (String) -> Unit,
) {
    val ctx = LocalContext.current
    var webView by remember { mutableStateOf<WebView?>(null) }
    var address by remember { mutableStateOf(url) }
    var showCaptures by remember { mutableStateOf(false) }
    var detail by remember { mutableStateOf<Capture?>(null) }
    var showSave by remember { mutableStateOf(false) }
    var cookieText by remember { mutableStateOf("") }
    /** 平台返回同一个账号时的待定结果：合并还是取消，由用户决定 */
    var duplicate by remember { mutableStateOf<AccountStore.SaveResult.Duplicate?>(null) }
    val scope = rememberCoroutineScope()
    val siteProvider = providerOf(address)

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        SubPageHeader(
            title = "网页调试",
            onBack = onBack,
            modifier = Modifier.padding(start = 14.dp)
        )

        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp)) {
            SectionCard {
                Column(Modifier.padding(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = address,
                            onValueChange = { address = it },
                            singleLine = true,
                            textStyle = TextStyle(fontSize = 12.sp),
                            shape = RoundedCornerShape(12.dp),
                            leadingIcon = { BrandIcon(siteProvider, 18.dp) },
                            trailingIcon = {
                                IconButton(onClick = {
                                    ProbeLog.log("NAV", "刷新 ${webView?.url.orEmpty()}")
                                    webView?.reload()
                                }) {
                                    Icon(
                                        Icons.Filled.Refresh,
                                        contentDescription = "刷新",
                                        tint = TEXT_MUTED,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            },
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedContainerColor = SOFT_BG,
                                unfocusedContainerColor = SOFT_BG,
                                focusedBorderColor = TEXT_MUTED,
                                unfocusedBorderColor = CARD_BORDER,
                                cursorColor = TEXT,
                                focusedTextColor = TEXT,
                                unfocusedTextColor = TEXT,
                            ),
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(Modifier.width(8.dp))
                        Box(
                            Modifier
                                .height(48.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(TEXT)
                                .clickable {
                                    val wv = webView
                                    if (wv == null) {
                                        note("页面还没加载好")
                                    } else {
                                        ProbeLog.log("NAV", "手动打开 $address")
                                        ProbeWebView.applyProfile(wv, address)
                                        wv.loadUrl(address)
                                    }
                                }
                                .padding(horizontal = 14.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("前往", fontSize = 12.sp, color = ON_INK)
                        }
                    }

                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(top = 10.dp)
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        ProbePill(
                            text = if (captureOn) "采集 · 开" else "采集 · 关",
                            active = captureOn,
                            onClick = onToggleCapture,
                        )
                        ProbePill(text = "已捕获 ${captures.size}", onClick = { showCaptures = true })
                        if (address.contains("codebuddy.cn") ||
                            address.contains("workbuddy.cn") ||
                            address.contains("trae.cn") || address.contains("trae.ai")
                        ) {
                            ProbePill(
                                text = "保存账号",
                                primary = true,
                                onClick = {
                                    if (siteProvider != Providers.TRAE &&
                                        SiteCookies.read(originOf(siteProvider)).isNullOrBlank()
                                    ) {
                                        note("还没登录：先在页面里登录，再点保存")
                                    } else {
                                        showSave = true
                                    }
                                },
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
        }

        key(captureOn) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { c ->
                    ProbeWebView.create(c, captureOn).also {
                        webView = it
                        ProbeWebView.applyProfile(it, address)
                        it.loadUrl(address)
                    }
                },
                onRelease = { wv ->
                    wv.stopLoading()
                    wv.destroy()
                }
            )
        }
    }

    if (showCaptures) {
        CaptureSheet(captures = captures, onDismiss = { showCaptures = false }) { detail = it }
    }

    detail?.let { c -> CaptureDetailDialog(c) { detail = null } }

    if (showSave) {
        SaveAccountDialog(
            provider = siteProvider,
            cookieText = cookieText,
            onCookieChange = { cookieText = it },
            onDismiss = { showSave = false },
            onConfirm = {
                val cookie = if (siteProvider == Providers.TRAE) {
                    cookieText.trim()
                } else {
                    SiteCookies.read(originOf(siteProvider)).orEmpty()
                }
                if (cookie.isBlank()) {
                    note("没有拿到登录态")
                } else {
                    scope.launch {
                        val result = withContext(Dispatchers.IO) {
                            runCatching { AccountStore.save(ctx, siteProvider, cookie) }
                        }
                        result.onSuccess { saved ->
                            // 存完立刻清站点登录态，否则下一个账号登不进来
                            SiteCookies.clearAllSites()
                            showSave = false
                            cookieText = ""
                            when (saved) {
                                is AccountStore.SaveResult.Added -> {
                                    note("已保存「${saved.account.nickname}」")
                                    onSaved(saved.account.nickname)
                                }
                                // 同一个账号已经存在：先问用户合并还是取消
                                is AccountStore.SaveResult.Duplicate -> duplicate = saved
                            }
                        }.onFailure {
                            note("保存失败：${it.message}")
                        }
                    }
                }
            }
        )
    }

    duplicate?.let { dup ->
        AccountDuplicateDialog(
            existingName = dup.existing.nickname,
            onMerge = {
                duplicate = null
                scope.launch {
                    val merged = withContext(Dispatchers.IO) {
                        runCatching { AccountStore.merge(ctx, dup.pending, dup.existing) }
                    }
                    merged.onSuccess {
                        note("已合并到「${it.nickname}」")
                        onSaved(it.nickname)
                    }.onFailure { note("合并失败：${it.message}") }
                }
            },
            onDismiss = {
                duplicate = null
                note("已取消添加")
            },
        )
    }
}

/* ---------- 通用行与弹层 ---------- */

/** 网页调试页的小药丸：采集开关与入口共用，避开 M3 Chip 自带的紫色 */
@Composable
private fun ProbePill(
    text: String,
    onClick: () -> Unit,
    active: Boolean = false,
    primary: Boolean = false,
) {
    val filled = active || primary
    Box(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(if (filled) TEXT else SOFT_BG)
            .border(1.dp, if (filled) TEXT else CARD_BORDER, RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
    ) {
        Text(text, fontSize = 11.sp, color = if (filled) ON_INK else TEXT_BODY)
    }
}

@Composable
private fun ProbeRow(title: String, subtitle: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 13.sp, color = TEXT)
            Text(subtitle, fontSize = 10.sp, color = TEXT_MUTED, modifier = Modifier.padding(top = 1.dp))
        }
        Text("›", fontSize = 16.sp, color = TEXT_MUTED)
    }
}

@Composable
private fun ProbeSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 13.sp, color = TEXT)
            Text(subtitle, fontSize = 10.sp, color = TEXT_MUTED, modifier = Modifier.padding(top = 1.dp))
        }
        Spacer(Modifier.width(10.dp))
        InkSwitch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CaptureSheet(
    captures: List<Capture>,
    onDismiss: () -> Unit,
    onOpenDetail: (Capture) -> Unit,
) {
    val ctx = LocalContext.current
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = 620.dp)
                .padding(horizontal = 16.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("已捕获 ${captures.size}", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { CaptureStore.copyAll(ctx) }) { Text("复制全部", fontSize = 12.sp) }
                TextButton(onClick = { CaptureStore.exportAndShare(ctx) }) { Text("导出", fontSize = 12.sp) }
                TextButton(onClick = { CaptureStore.clear() }) { Text("清空", fontSize = 12.sp) }
            }
            HorizontalDivider()
            if (captures.isEmpty()) {
                Box(Modifier.fillMaxWidth().height(200.dp), contentAlignment = Alignment.Center) {
                    Text(
                        "还没有捕获到请求。\n先打开网页并开启「请求采集」。",
                        fontSize = 13.sp,
                        color = Color.Gray
                    )
                }
            } else {
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 520.dp)) {
                    items(captures, key = { it.id }) { c ->
                        CaptureRow(c) { onOpenDetail(c) }
                        HorizontalDivider(color = Color(0x11000000))
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun CaptureDetailDialog(c: Capture, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                "${if (c.method.isBlank()) "?" else c.method}  HTTP ${c.status} · ${c.sizeLabel}",
                fontSize = 15.sp
            )
        },
        text = {
            Column(
                Modifier
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                Text(c.url, fontSize = 11.sp, color = Color.Gray)
                if (c.reqBody.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text("request", fontSize = 10.sp, color = Color(0xFF1F6FEB))
                    Text(c.reqBody, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                }
                if (c.headers.isNotBlank() && c.headers != "{}") {
                    Spacer(Modifier.height(6.dp))
                    Text("headers", fontSize = 10.sp, color = Color(0xFF1F6FEB))
                    Text(c.headers, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                }
                Spacer(Modifier.height(8.dp))
                SelectionContainer {
                    Text(
                        c.pretty(),
                        fontSize = 10.sp,
                        lineHeight = 14.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { CaptureStore.copyOne(ctx, c) }) { Text("复制") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("关闭") }
        }
    )
}

@Composable
private fun SaveAccountDialog(
    provider: String,
    cookieText: String,
    onCookieChange: (String) -> Unit,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("保存为账号", fontSize = 15.sp) },
        text = {
            Column(
                Modifier
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                if (provider == Providers.TRAE) {
                    Text(
                        "PC 浏览器登录 trae.cn → F12 → Network → 点任意 api.trae.cn 请求 → 复制请求头里 Cookie 的整串值。",
                        fontSize = 11.sp,
                        color = Color.Gray
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = cookieText,
                        onValueChange = onCookieChange,
                        singleLine = false,
                        minLines = 4,
                        placeholder = { Text("Cookie 整串", fontSize = 11.sp) },
                        textStyle = TextStyle(fontSize = 10.sp, fontFamily = FontFamily.Monospace),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 110.dp)
                    )
                    Spacer(Modifier.height(10.dp))
                } else {
                    Text(
                        "会把当前页面这一串登录态加密存到本机，并退出该站点登录，方便接着添加下一个账号。",
                        fontSize = 11.sp,
                        color = Color.Gray
                    )
                }
                Text(
                    "账号昵称、手机号和头像会自动从${Providers.label(provider)}读取。",
                    fontSize = 11.sp,
                    color = Color.Gray,
                    modifier = Modifier.padding(top = 8.dp)
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm) { Text("保存") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

@Composable
private fun CaptureRow(c: Capture, onClick: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (c.method.isNotBlank()) {
                Text(
                    c.method,
                    fontSize = 10.sp,
                    color = if (c.isProbe) Color(0xFF8B5CF6) else Color(0xFF6B7280)
                )
                Spacer(Modifier.width(6.dp))
            }
            Text(
                "HTTP ${c.status}",
                fontSize = 11.sp,
                color = if (c.status in 200..299) Color(0xFF1A7F37) else Color(0xFFB42318)
            )
            Spacer(Modifier.width(8.dp))
            Text(c.timeLabel, fontSize = 11.sp, color = Color.Gray)
            if (c.isJson && !c.isProbe) {
                Spacer(Modifier.width(8.dp))
                Text("JSON", fontSize = 10.sp, color = Color(0xFF1F6FEB))
            }
            Spacer(Modifier.weight(1f))
            Text(c.sizeLabel, fontSize = 11.sp, color = Color.Gray)
        }
        Spacer(Modifier.height(3.dp))
        Text(
            if (c.isProbe) c.url else c.shortUrl,
            fontSize = 12.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            color = if (c.isProbe) Color(0xFF8B5CF6) else Color.Unspecified
        )
    }
}

/** 日志记录开关 + 文件信息 + 导出 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LogSheet(
    path: String,
    onToggle: (Boolean) -> Unit,
    onExport: () -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp)
        ) {
            Text("运行日志", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("记录日志", fontSize = 13.sp, color = TEXT_BODY)
                    Text(
                        "抓包、控制台、导航和操作都会写入本机文件",
                        fontSize = 10.5.sp,
                        color = Color.Gray
                    )
                }
                InkSwitch(checked = ProbeLog.recording, onCheckedChange = onToggle)
            }
            Spacer(Modifier.height(12.dp))
            Text(
                "${ProbeLog.lines} 行 · ${String.format(Locale.US, "%.1f", ProbeLog.sizeKb)} KB",
                fontSize = 12.sp
            )
            Text(path, fontSize = 10.sp, color = Color.Gray, modifier = Modifier.padding(top = 2.dp))
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = onExport,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                ) {
                    Text("导出日志", fontSize = 12.sp)
                }
                TextButton(onClick = onClear) { Text("清空", fontSize = 12.sp) }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "单文件超过 2MB 会自动滚动为 probe.1.log；关掉开关后不再写入。",
                fontSize = 10.sp,
                color = Color.Gray
            )
        }
    }
}

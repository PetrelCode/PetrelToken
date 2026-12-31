package com.petrel.token.ui

import android.net.Uri
import android.webkit.WebView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.petrel.token.ProbeWebView
import com.petrel.token.R
import com.petrel.token.data.AccountStore
import com.petrel.token.data.Providers
import com.petrel.token.net.Profiles
import com.petrel.token.net.SiteCookies
import com.petrel.token.net.TraePhoneLogin
import com.petrel.token.net.normalizeCookieHeader
import com.petrel.token.net.parsePastedHeaders
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val TRAE_HOME = "https://www.trae.cn/dashboard"
private const val TRAE_API = "https://api.trae.cn"

private enum class TraeLoginMode { PHONE, COOKIE, WEB }

/**
 * Trae 登录页。
 *
 * 与 WorkBuddy / WorkBuddy Code 登录页一致：默认展示手机号 + 短信验证码表单，
 * 下方「其他登录方式」提供 Cookie 和官方网页登录两个选项。
 *
 * 手机号登录直接调用 Trae 网页端通行证接口；官方网页登录走内置 WebView 打开
 * Trae 真实登录页，由页面自己的 JS 生成风控参数；Cookie 用于手动兜底。
 */
@Composable
internal fun TraeLoginScreen(
    onExit: () -> Unit,
    onSaved: () -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val palette = paletteOf(Providers.TRAE)

    var mode by remember { mutableStateOf(TraeLoginMode.PHONE) }
    var webView by remember { mutableStateOf<WebView?>(null) }
    var text by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var webError by remember { mutableStateOf<String?>(null) }

    // 手机号 + 短信验证码状态
    var phone by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var codeSent by remember { mutableStateOf(false) }
    var cooldown by remember { mutableIntStateOf(0) }
    var sending by remember { mutableStateOf(false) }
    var loggingIn by remember { mutableStateOf(false) }
    val phoneLogin = remember { TraePhoneLogin() }

    /** 已经进入过保存流程：避免 onPageFinished 多次触发重复保存 */
    var webHandled by remember { mutableStateOf(false) }

    /** 平台返回同一个账号时的待定结果：合并还是取消，由用户决定 */
    var duplicate by remember { mutableStateOf<AccountStore.SaveResult.Duplicate?>(null) }

    val phoneOk = phone.length == 11 && phone.startsWith("1")
    val codeOk = code.length == 6

    fun exit() {
        SiteCookies.clearAllSites()
        onExit()
    }

    fun switchMode(to: TraeLoginMode) {
        if (mode != to) {
            error = null
            if (mode == TraeLoginMode.WEB || to == TraeLoginMode.WEB) {
                SiteCookies.clearAllSites()
                webHandled = false
                webError = null
            }
        }
        mode = to
    }

    // 离开页面时清掉 WebView 里的 Trae 登录态，避免残留到下一个账号
    DisposableEffect(Unit) {
        onDispose { SiteCookies.clearAllSites() }
    }

    LaunchedEffect(cooldown) {
        if (cooldown > 0) {
            delay(1000)
            cooldown -= 1
        }
    }

    /** 网页登录成功后从 CookieManager 取 api.trae.cn 的 Cookie 并保存 */
    fun handleWebPageFinished(url: String?) {
        if (url == null || webHandled || saving) return
        val uri = Uri.parse(url)
        if (!"www.trae.cn".equals(uri.host, ignoreCase = true)) return
        val path = uri.path.orEmpty()
        // 登录页 / SSO 回调 / 接口页不算登录完成
        if (path.startsWith("/login") || path.startsWith("/sso-callback") || path.startsWith("/api")) return

        webHandled = true
        webError = null
        scope.launch {
            // 先静默探测是否真的登录成功（Cookie 可能比页面 onPageFinished 略晚落盘），
            // 确认拿到用户资料后才显示「正在保存账号」，避免一进登录页就误报
            var cookie = ""
            var loggedIn = false
            for (attempt in 0 until 5) {
                cookie = SiteCookies.read(TRAE_API).orEmpty()
                val info = if (cookie.isNotBlank()) {
                    Profiles.fetch(ctx, Providers.TRAE, cookie, null)
                } else {
                    null
                }
                if (info != null) {
                    loggedIn = true
                    break
                }
                // Cookie 落盘可能比 onPageFinished 略晚，稍等再试
                if (attempt < 4) delay(600)
            }
            if (!loggedIn || mode != TraeLoginMode.WEB) {
                // 还没登录成功：不显示保存遮罩，静默等待下一次页面加载
                webHandled = false
                return@launch
            }
            saving = true
            val result = runCatching {
                AccountStore.save(ctx, Providers.TRAE, cookie, null)
            }
            saving = false
            val saved = result.getOrNull()
            if (saved == null) {
                webHandled = false
                result.exceptionOrNull()?.let { webError = it.message ?: "保存失败" }
                return@launch
            }
            // 存完立刻清站点登录态，否则下一个账号登不进来
            SiteCookies.clearAllSites()
            when (saved) {
                is AccountStore.SaveResult.Added -> onSaved()
                // 同 UserID 已经有账号：问用户合并还是取消
                is AccountStore.SaveResult.Duplicate -> duplicate = saved
            }
        }
    }

    BackHandler { exit() }

    Column(Modifier.fillMaxSize().background(PAGE_BG).statusBarsPadding()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, top = 6.dp, end = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BackButton(::exit)
            Spacer(Modifier.width(4.dp))
            Text("Trae 登录", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = TEXT)
            Spacer(Modifier.weight(1f))
            if (mode == TraeLoginMode.WEB) {
                TextButton(
                    onClick = { switchMode(TraeLoginMode.COOKIE) },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                ) {
                    Text("Cookie", fontSize = 12.sp, color = palette.accentInk)
                }
                TextButton(
                    onClick = { switchMode(TraeLoginMode.PHONE) },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                ) {
                    Text("手机号", fontSize = 12.sp, color = palette.accentInk)
                }
            }
        }

        when (mode) {
            TraeLoginMode.PHONE -> {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .navigationBarsPadding()
                        .padding(horizontal = 22.dp)
                ) {
                    Spacer(Modifier.height(10.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        Image(
                            painter = painterResource(R.drawable.ic_trae_login),
                            contentDescription = "Trae",
                            modifier = Modifier.size(112.dp),
                        )
                    }

                    Spacer(Modifier.height(16.dp))

                    SectionCard {
                        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 18.dp)) {
                            Text("手机号", fontSize = 10.5.sp, color = TEXT_MUTED)
                            OutlinedTextField(
                                value = phone,
                                onValueChange = {
                                    val digits = it.filter { ch -> ch.isDigit() }.take(11)
                                    if (digits != phone) codeSent = false
                                    phone = digits
                                    error = null
                                },
                                singleLine = true,
                                placeholder = { Text("11 位手机号", fontSize = 12.5.sp) },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                                shape = RoundedCornerShape(12.dp),
                                colors = fieldColors(palette.accentInk),
                                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                            )

                            Text(
                                "验证码",
                                fontSize = 10.5.sp,
                                color = TEXT_MUTED,
                                modifier = Modifier.padding(top = 16.dp),
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                OutlinedTextField(
                                    value = code,
                                    onValueChange = {
                                        code = it.filter { ch -> ch.isDigit() }.take(6)
                                        error = null
                                    },
                                    singleLine = true,
                                    placeholder = { Text("6 位验证码", fontSize = 12.5.sp) },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    shape = RoundedCornerShape(12.dp),
                                    colors = fieldColors(palette.accentInk),
                                    modifier = Modifier.weight(1f),
                                )
                                Spacer(Modifier.width(8.dp))
                                TextButton(
                                    onClick = {
                                        sending = true
                                        error = null
                                        scope.launch {
                                            val result = withContext(Dispatchers.IO) {
                                                runCatching { phoneLogin.sendCode(phone) }
                                            }
                                            sending = false
                                            result.onSuccess {
                                                codeSent = true
                                                cooldown = 60
                                            }.onFailure {
                                                error = it.message ?: "验证码发送失败"
                                            }
                                        }
                                    },
                                    enabled = phoneOk && cooldown == 0 && !sending,
                                    contentPadding = PaddingValues(horizontal = 8.dp),
                                ) {
                                    Text(
                                        if (cooldown > 0) "重新获取 ${cooldown}s"
                                        else if (sending) "发送中…"
                                        else "获取验证码",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = if (phoneOk && cooldown == 0 && !sending) palette.accentInk
                                        else TEXT_MUTED,
                                    )
                                }
                            }

                            error?.let {
                                Text(
                                    it,
                                    fontSize = 11.sp,
                                    lineHeight = 16.sp,
                                    color = DANGER_INK,
                                    modifier = Modifier.padding(top = 10.dp),
                                )
                            }

                            TraePrimaryButton(
                                text = if (loggingIn) "正在登录…" else "登录并保存",
                                enabled = phoneOk && codeSent && codeOk && !loggingIn,
                                modifier = Modifier.padding(top = 18.dp),
                                onClick = {
                                    loggingIn = true
                                    error = null
                                    scope.launch {
                                        val result = withContext(Dispatchers.IO) {
                                            runCatching {
                                                val session = phoneLogin.complete(phone, code)
                                                AccountStore.save(
                                                    ctx, Providers.TRAE, session.cookie, null
                                                )
                                            }
                                        }
                                        loggingIn = false
                                        result.onSuccess { saved ->
                                            when (saved) {
                                                is AccountStore.SaveResult.Added -> onSaved()
                                                is AccountStore.SaveResult.Duplicate -> duplicate = saved
                                            }
                                        }.onFailure { error = it.message ?: "登录失败" }
                                    }
                                },
                            )
                        }
                    }

                    Text(
                        "验证码由字节跳动通行证发送，请放心使用。\n登录数据只保存在本机。",
                        fontSize = 10.5.sp,
                        lineHeight = 16.sp,
                        color = TEXT_MUTED,
                        modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 12.dp),
                    )

                    Spacer(Modifier.height(18.dp))
                    OtherLoginDivider()
                    Spacer(Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.Top,
                    ) {
                        OtherLoginOption(
                            label = "Cookie",
                            onClick = { switchMode(TraeLoginMode.COOKIE) },
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_cookie),
                                contentDescription = null,
                                tint = palette.accentInk,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                        Spacer(Modifier.width(28.dp))
                        OtherLoginOption(
                            label = "官方登录",
                            onClick = { switchMode(TraeLoginMode.WEB) },
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_trae_wordmark),
                                contentDescription = null,
                                tint = palette.accentInk,
                                modifier = Modifier.width(38.dp).height(11.dp),
                            )
                        }
                    }
                    Spacer(Modifier.height(20.dp))
                }
            }

            TraeLoginMode.COOKIE -> {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .navigationBarsPadding()
                        .padding(horizontal = 22.dp)
                ) {
                    Spacer(Modifier.height(10.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        Image(
                            painter = painterResource(R.drawable.ic_trae_login),
                            contentDescription = "Trae",
                            modifier = Modifier.size(112.dp),
                        )
                    }

                    Spacer(Modifier.height(16.dp))

                    SectionCard {
                        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 18.dp)) {
                            Text("Cookie", fontSize = 10.5.sp, color = TEXT_MUTED)
                            OutlinedTextField(
                                value = text,
                                onValueChange = {
                                    text = it
                                    error = null
                                },
                                placeholder = { Text("粘贴 Cookie 或整段 cURL", fontSize = 12.sp) },
                                minLines = 5,
                                colors = fieldColors(palette.accentInk),
                                modifier = Modifier.fillMaxWidth().padding(top = 6.dp).height(158.dp),
                            )

                            error?.let {
                                Text(
                                    it,
                                    fontSize = 11.sp,
                                    lineHeight = 16.sp,
                                    color = DANGER_INK,
                                    modifier = Modifier.padding(top = 10.dp),
                                )
                            }

                            TraePrimaryButton(
                                text = if (saving) "正在保存…" else "登录并保存",
                                enabled = text.isNotBlank() && !saving,
                                modifier = Modifier.padding(top = 18.dp),
                                onClick = {
                                    if (saving) return@TraePrimaryButton
                                    saving = true
                                    error = null
                                    scope.launch {
                                        val result = withContext(Dispatchers.IO) {
                                            runCatching {
                                                val pasted = parsePastedHeaders(text)
                                                val header = normalizeCookieHeader(pasted.cookie)
                                                if (header.isBlank()) {
                                                    throw IllegalStateException(
                                                        "粘贴内容里没有 Cookie：请复制整段请求标头"
                                                    )
                                                }
                                                AccountStore.save(
                                                    ctx, Providers.TRAE, header, pasted.userAgent
                                                )
                                            }
                                        }
                                        saving = false
                                        result.onSuccess { saved ->
                                            when (saved) {
                                                is AccountStore.SaveResult.Added -> onSaved()
                                                // 同 UserID 已经有账号：问用户合并还是取消
                                                is AccountStore.SaveResult.Duplicate -> duplicate = saved
                                            }
                                        }.onFailure { error = it.message ?: "保存失败" }
                                    }
                                },
                            )
                        }
                    }

                    Text(
                        "Cookie只保存在本机。\n获取：浏览器登录 www.trae.cn → F12 → 网络 → " +
                            "点任意 api.trae.cn 请求 → 右键 → 复制 → 复制为 cURL，整段粘贴。",
                        fontSize = 10.5.sp,
                        lineHeight = 16.sp,
                        color = TEXT_MUTED,
                        modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 12.dp),
                    )

                    Spacer(Modifier.height(18.dp))
                    OtherLoginDivider()
                    Spacer(Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.Top,
                    ) {
                        OtherLoginOption(
                            label = "手机号",
                            onClick = { switchMode(TraeLoginMode.PHONE) },
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Phone,
                                contentDescription = null,
                                tint = palette.accentInk,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                        Spacer(Modifier.width(28.dp))
                        OtherLoginOption(
                            label = "官方登录",
                            onClick = { switchMode(TraeLoginMode.WEB) },
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_trae_wordmark),
                                contentDescription = null,
                                tint = palette.accentInk,
                                modifier = Modifier.width(38.dp).height(11.dp),
                            )
                        }
                    }
                    Spacer(Modifier.height(20.dp))
                }
            }

            TraeLoginMode.WEB -> {
                Column(Modifier.fillMaxWidth().weight(1f).navigationBarsPadding()) {
                    webError?.let { msg ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 18.dp, end = 8.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                msg,
                                fontSize = 11.sp,
                                lineHeight = 16.sp,
                                color = DANGER_INK,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(
                                onClick = {
                                    webError = null
                                    webHandled = false
                                    SiteCookies.clearAllSites()
                                    webView?.let {
                                        ProbeWebView.applyProfile(it, TRAE_HOME)
                                        it.loadUrl(TRAE_HOME)
                                    }
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                            ) {
                                Text("重新登录", fontSize = 12.sp, color = palette.accentInk)
                            }
                        }
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .background(Color.White)
                    ) {
                        AndroidView(
                            modifier = Modifier.fillMaxSize(),
                            factory = { c ->
                                ProbeWebView.create(
                                    c,
                                    captureEnabled = false,
                                    onPageFinished = { _, url -> handleWebPageFinished(url) },
                                ).also {
                                    webView = it
                                    ProbeWebView.applyProfile(it, TRAE_HOME)
                                    it.loadUrl(TRAE_HOME)
                                }
                            },
                            onRelease = { wv ->
                                webView = null
                                wv.stopLoading()
                                wv.destroy()
                            },
                        )
                        if (saving) {
                            Column(
                                modifier = Modifier
                                    .align(Alignment.Center)
                                    .background(Color(0xCCFFFFFF), RoundedCornerShape(12.dp))
                                    .padding(horizontal = 18.dp, vertical = 14.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(22.dp),
                                    strokeWidth = 2.dp,
                                    color = palette.accentInk,
                                )
                                Spacer(Modifier.height(8.dp))
                                Text("正在保存账号…", fontSize = 12.sp, color = TEXT)
                            }
                        }
                    }
                }
            }
        }
    }

    duplicate?.let { dup ->
        AccountDuplicateDialog(
            existingName = dup.existing.nickname.ifBlank { Providers.label(Providers.TRAE) },
            onMerge = {
                duplicate = null
                saving = true
                scope.launch {
                    val merged = withContext(Dispatchers.IO) {
                        runCatching { AccountStore.merge(ctx, dup.pending, dup.existing) }
                    }
                    saving = false
                    merged.onSuccess { onSaved() }
                        .onFailure {
                            if (mode == TraeLoginMode.WEB) webError = it.message ?: "合并失败"
                            else error = it.message ?: "合并失败"
                        }
                }
            },
            onDismiss = { duplicate = null },
        )
    }
}

@Composable
private fun TraePrimaryButton(
    text: String,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.fillMaxWidth().height(46.dp),
        shape = RoundedCornerShape(23.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = TEXT,
            contentColor = ON_INK,
            disabledContainerColor = DIVIDER,
            disabledContentColor = TEXT_MUTED,
        ),
        contentPadding = PaddingValues(0.dp),
    ) {
        Text(text, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun OtherLoginDivider() {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HorizontalDivider(Modifier.weight(1f), thickness = 1.dp, color = DIVIDER)
        Text(
            "其他登录方式",
            fontSize = 10.5.sp,
            color = TEXT_MUTED,
            modifier = Modifier.padding(horizontal = 12.dp),
        )
        HorizontalDivider(Modifier.weight(1f), thickness = 1.dp, color = DIVIDER)
    }
}

@Composable
private fun OtherLoginOption(
    label: String,
    onClick: () -> Unit,
    icon: @Composable () -> Unit,
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            modifier = Modifier
                .size(52.dp)
                .clip(CircleShape)
                .background(CARD_BG)
                .border(1.dp, CARD_BORDER, CircleShape)
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            icon()
        }
        Text(
            label,
            fontSize = 10.5.sp,
            color = TEXT_MUTED,
            modifier = Modifier.padding(top = 7.dp),
        )
    }
}

@Composable
private fun fieldColors(accent: Color) = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = accent,
    unfocusedBorderColor = CARD_BORDER,
    focusedContainerColor = Color.Transparent,
    unfocusedContainerColor = Color.Transparent,
    cursorColor = accent,
    focusedTextColor = TEXT,
    unfocusedTextColor = TEXT,
    focusedPlaceholderColor = TEXT_MUTED,
    unfocusedPlaceholderColor = TEXT_MUTED,
)

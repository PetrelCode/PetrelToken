package com.petrel.token.ui

import android.webkit.WebSettings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.petrel.token.R
import com.petrel.token.data.AccountStore
import com.petrel.token.data.Providers
import com.petrel.token.net.OneIdPhoneLogin
import com.petrel.token.net.Profiles
import com.petrel.token.net.endpointsOf
import com.petrel.token.net.normalizeCookieHeader
import com.petrel.token.net.parsePastedHeaders
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 手机号 + 短信验证码登录（CodeBuddy / WorkBuddy 共用）。
 *
 * 验证码直接调 OneID 的接口，登录态由各站点自己的 signin BFF 换取；
 * 同页还提供 Cookie 模式，给拿不到验证码时兜底。
 */
@Composable
internal fun SmsLoginScreen(
    provider: String,
    onExit: () -> Unit,
    onSaved: (String) -> Unit,
) {
    // 系统返回键/手势和左上角箭头同一个出口
    BackHandler { onExit() }

    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val palette = paletteOf(provider)
    val isWorkBuddy = provider == Providers.WORKBUDDY
    val site = if (isWorkBuddy) "www.workbuddy.cn" else "www.codebuddy.cn"
    val ua = remember { WebSettings.getDefaultUserAgent(ctx).replace("; wv", "") }
    val login = remember(provider) { OneIdPhoneLogin(endpointsOf(provider).origin, ua) }

    var phone by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var stateToken by remember { mutableStateOf("") }
    var cooldown by remember { mutableIntStateOf(0) }
    var sending by remember { mutableStateOf(false) }
    var loggingIn by remember { mutableStateOf(false) }
    var cookieMode by remember { mutableStateOf(false) }
    var cookieText by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    /** 平台返回同一个账号时的待定结果：合并还是取消，由用户决定 */
    var duplicate by remember { mutableStateOf<AccountStore.SaveResult.Duplicate?>(null) }

    LaunchedEffect(cooldown) {
        if (cooldown > 0) {
            delay(1000)
            cooldown -= 1
        }
    }

    val phoneOk = phone.length == 11 && phone.startsWith("1")
    val codeOk = code.length == 6

    Column(Modifier.fillMaxSize().background(PAGE_BG).statusBarsPadding()) {
        BackButton(onExit, Modifier.padding(start = 14.dp, top = 6.dp))

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 22.dp)
        ) {
            Spacer(Modifier.height(16.dp))

            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (isWorkBuddy) {
                    Image(
                        painter = painterResource(R.drawable.ic_brand_workbuddy),
                        contentDescription = null,
                        modifier = Modifier.size(56.dp),
                    )
                    Spacer(Modifier.width(14.dp))
                    Image(
                        painter = painterResource(R.drawable.ic_workbuddy_wordmark),
                        contentDescription = "WorkBuddy",
                        colorFilter = ColorFilter.tint(TEXT),
                        modifier = Modifier.height(42.dp),
                    )
                } else {
                    Image(
                        painter = painterResource(
                            if (AppTheme.dark) R.drawable.ic_workbuddy_code_logo_dark
                            else R.drawable.ic_workbuddy_code_logo
                        ),
                        contentDescription = "Workbuddy Code",
                        modifier = Modifier
                            .height(56.dp)
                            .aspectRatio(450.32f / 140f),
                    )
                }
            }

            Spacer(Modifier.height(26.dp))

            SectionCard {
                Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 18.dp)) {
                    if (cookieMode) {
                        Text("Cookie", fontSize = 10.5.sp, color = TEXT_MUTED)
                        OutlinedTextField(
                            value = cookieText,
                            onValueChange = {
                                cookieText = it
                                error = null
                            },
                            placeholder = { Text("粘贴请求标头或 cURL（含 cookie 与 user-agent）", fontSize = 12.sp) },
                            minLines = 5,
                            colors = fieldColors(palette.accentInk),
                            modifier = Modifier.fillMaxWidth().padding(top = 6.dp).height(158.dp),
                        )
                    } else {
                        Text("手机号", fontSize = 10.5.sp, color = TEXT_MUTED)
                        OutlinedTextField(
                            value = phone,
                            onValueChange = {
                                phone = it.filter { ch -> ch.isDigit() }.take(11)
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
                                            runCatching { login.sendCode(phone) }
                                        }
                                        sending = false
                                        result.onSuccess {
                                            stateToken = it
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

                    PrimaryAction(
                        text = if (loggingIn) "正在登录…" else "登录并保存",
                        enabled = if (cookieMode) cookieText.isNotBlank() && !loggingIn
                        else stateToken.isNotBlank() && codeOk && !loggingIn,
                        modifier = Modifier.padding(top = 18.dp),
                    ) {
                        loggingIn = true
                        error = null
                        scope.launch {
                            val result = withContext(Dispatchers.IO) {
                                runCatching {
                                    if (cookieMode) {
                                        val pasted = parsePastedHeaders(cookieText)
                                        val header = normalizeCookieHeader(pasted.cookie)
                                        if (header.isBlank()) {
                                            throw IllegalStateException(
                                                "粘贴内容里没有 Cookie：请复制整段请求标头"
                                            )
                                        }
                                        if (Profiles.cookieRejected(
                                                ctx, provider, header, pasted.userAgent
                                            )
                                        ) {
                                            throw IllegalStateException(
                                                if (pasted.userAgent == null) {
                                                    "登录态和浏览器 UA 绑定：请在网络面板右键该请求 → 复制 → 复制为 cURL，整段粘贴（其中含 user-agent）"
                                                } else {
                                                    "这份登录态已失效：请在网页端刷新确认仍处于登录后，重新复制"
                                                }
                                            )
                                        }
                                        AccountStore.save(
                                            ctx, provider, header, pasted.userAgent
                                        )
                                    } else {
                                        val oneIdCode = login.verifyCode(stateToken, code)
                                        val session = login.complete(oneIdCode)
                                        AccountStore.save(ctx, provider, session.cookie, ua)
                                    }
                                }
                            }
                            loggingIn = false
                            result.onSuccess { saved ->
                                when (saved) {
                                    is AccountStore.SaveResult.Added ->
                                        onSaved(saved.account.nickname)

                                    // 同一个平台账号已经加过：停下来问用户合并还是取消
                                    is AccountStore.SaveResult.Duplicate ->
                                        duplicate = saved
                                }
                            }.onFailure { error = it.message ?: "登录失败" }
                        }
                    }
                }
            }

            Text(
                if (cookieMode) {
                    "Cookie只保存在本机。\n获取：浏览器登录 $site → F12 → 网络 → 右键任意请求 → " +
                        "复制 → 复制为 cURL，整段粘贴（服务端按 user-agent 校验会话，必须一起复制）。"
                } else {
                    "验证码由腾讯发送，请放心使用。\n登录数据只保存在本机。"
                },
                fontSize = 10.5.sp,
                lineHeight = 16.sp,
                color = TEXT_MUTED,
                modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 12.dp),
            )

            Spacer(Modifier.height(18.dp))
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

            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(
                        modifier = Modifier
                            .size(52.dp)
                            .clip(CircleShape)
                            .background(CARD_BG)
                            .border(1.dp, CARD_BORDER, CircleShape)
                            .clickable {
                                cookieMode = !cookieMode
                                error = null
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (cookieMode) {
                            Icon(
                                imageVector = Icons.Filled.Phone,
                                contentDescription = null,
                                tint = palette.accentInk,
                                modifier = Modifier.size(22.dp),
                            )
                        } else {
                            Icon(
                                painter = painterResource(R.drawable.ic_cookie),
                                contentDescription = null,
                                tint = palette.accentInk,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    }
                    Text(
                        if (cookieMode) "手机号" else "Cookie",
                        fontSize = 10.5.sp,
                        color = TEXT_MUTED,
                        modifier = Modifier.padding(top = 7.dp),
                    )
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    duplicate?.let { dup ->
        AccountDuplicateDialog(
            existingName = dup.existing.nickname.ifBlank { Providers.label(provider) },
            onMerge = {
                duplicate = null
                loggingIn = true
                scope.launch {
                    val merged = withContext(Dispatchers.IO) {
                        runCatching { AccountStore.merge(ctx, dup.pending, dup.existing) }
                    }
                    loggingIn = false
                    merged.onSuccess { onSaved(it.nickname) }
                        .onFailure { error = it.message ?: "合并失败" }
                }
            },
            onDismiss = { duplicate = null },
        )
    }
}

@Composable
private fun PrimaryAction(
    text: String,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Button(
        onClick = onClick,
        modifier = modifier.fillMaxWidth().height(46.dp),
        enabled = enabled,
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
private fun fieldColors(accent: androidx.compose.ui.graphics.Color) = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = accent,
    unfocusedBorderColor = CARD_BORDER,
    focusedContainerColor = androidx.compose.ui.graphics.Color.Transparent,
    unfocusedContainerColor = androidx.compose.ui.graphics.Color.Transparent,
    cursorColor = accent,
    focusedTextColor = TEXT,
    unfocusedTextColor = TEXT,
    focusedPlaceholderColor = TEXT_MUTED,
    unfocusedPlaceholderColor = TEXT_MUTED,
)

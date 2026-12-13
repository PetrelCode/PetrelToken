package com.petrel.token.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.petrel.token.R
import com.petrel.token.data.AccountStore
import com.petrel.token.data.Providers
import com.petrel.token.net.normalizeCookieHeader
import com.petrel.token.net.parsePastedHeaders
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Trae 登录页。
 *
 * Trae 的鉴权是 Cookie + GetUserToken 换 JWT，没有可复用的短信登录接口，
 * 所以这里只有 Cookie 一种方式：把 PC 浏览器里的登录态整段（请求标头 / cURL）粘进来。
 */
@Composable
internal fun TraeLoginScreen(
    onExit: () -> Unit,
    onSaved: () -> Unit,
) {
    // 系统返回键/手势和左上角箭头同一个出口
    BackHandler { onExit() }

    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val palette = paletteOf(Providers.TRAE)

    var text by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    /** 平台返回同一个账号时的待定结果：合并还是取消，由用户决定 */
    var duplicate by remember { mutableStateOf<AccountStore.SaveResult.Duplicate?>(null) }

    Column(Modifier.fillMaxSize().background(PAGE_BG).statusBarsPadding()) {
        BackButton(onExit, Modifier.padding(start = 14.dp, top = 6.dp))

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 22.dp)
        ) {
            Spacer(Modifier.height(14.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
            ) {
                Image(
                    painter = painterResource(R.drawable.ic_trae_login),
                    contentDescription = "Trae",
                    modifier = Modifier.size(208.dp),
                )
            }

            Spacer(Modifier.height(22.dp))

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

                    Button(
                        onClick = {
                            if (saving) return@Button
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
                        enabled = text.isNotBlank() && !saving,
                        modifier = Modifier.fillMaxWidth().padding(top = 18.dp).height(46.dp),
                        shape = RoundedCornerShape(23.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = TEXT,
                            contentColor = ON_INK,
                            disabledContainerColor = DIVIDER,
                            disabledContentColor = TEXT_MUTED,
                        ),
                        contentPadding = PaddingValues(0.dp),
                    ) {
                        Text(
                            if (saving) "正在保存…" else "登录并保存",
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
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

            Spacer(Modifier.height(24.dp))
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
                        .onFailure { error = it.message ?: "合并失败" }
                }
            },
            onDismiss = { duplicate = null },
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

package com.petrel.token.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.petrel.token.BuildConfig
import com.petrel.token.R
import kotlinx.coroutines.delay

/**
 * 关于页。只放能核对的硬信息：logo、名称、开发者、版本，
 * 不写"我们的使命"这类文案 —— 这是个工具，不是宣传页。
 *
 * 版本号连续点 7 次进入探针页（隐藏入口，避免普通用户误触）。
 */
@Composable
fun AboutScreen(onBack: () -> Unit, onOpenProbe: () -> Unit = {}) {
    var versionTaps by remember { mutableIntStateOf(0) }
    var hint by remember { mutableStateOf<String?>(null) }
    // 每次点击都换 key，让计时重新开始：新提示立即顶掉旧提示
    var hintTick by remember { mutableIntStateOf(0) }
    var showPrivacy by remember { mutableStateOf(false) }

    if (showPrivacy) {
        PrivacyScreen(onBack = { showPrivacy = false })
        return
    }

    // 系统返回键/手势回到「我的」
    BackHandler { onBack() }

    LaunchedEffect(hintTick) {
        if (hint != null) {
            delay(2000)
            hint = null
        }
    }

    Box(Modifier.fillMaxSize().background(PAGE_BG)) {
    Column(Modifier.fillMaxSize()) {
        SubPageHeader("关于", onBack, modifier = Modifier.padding(start = 14.dp))

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 14.dp)
        ) {
            Spacer(Modifier.height(18.dp))

            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Image(
                    painter = painterResource(R.drawable.ic_logo_mark),
                    contentDescription = "PetrelToken 图标",
                    modifier = Modifier
                        .size(88.dp)
                        .clip(RoundedCornerShape(22.dp))
                )
                Spacer(Modifier.height(12.dp))
                Text("PetrelToken", fontSize = 19.sp, fontWeight = FontWeight.Bold, color = TEXT)
                Text(
                    "多平台积分台账",
                    fontSize = 11.sp,
                    color = TEXT_MUTED,
                    modifier = Modifier.padding(top = 3.dp)
                )
                Spacer(Modifier.height(20.dp))
            }

            SectionCard {
                Column(Modifier.padding(horizontal = 16.dp)) {
                    InfoRow("软件名称", "PetrelToken")
                    HorizontalDivider(color = DIVIDER, thickness = 1.dp)
                    InfoRow("开发者", "PetrelCode")
                    HorizontalDivider(color = DIVIDER, thickness = 1.dp)
                    InfoRow(
                        label = "版本",
                        value = BuildConfig.VERSION_NAME,
                        onClick = {
                            versionTaps += 1
                            when {
                                versionTaps >= 7 -> {
                                    versionTaps = 0
                                    hint = null
                                    onOpenProbe()
                                }
                                // 前两次静默，从第三次开始提示，避免随手点击就弹窗
                                versionTaps >= 3 -> {
                                    hint = "再点击 ${7 - versionTaps} 次进入调试工具"
                                    hintTick += 1
                                }
                            }
                        }
                    )
                    HorizontalDivider(color = DIVIDER, thickness = 1.dp)
                    InfoRow(label = "隐私政策", arrow = true, onClick = { showPrivacy = true })
                }
            }

            Spacer(Modifier.height(24.dp))
        }
    }

        hint?.let {
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(start = 14.dp, end = 14.dp, bottom = FLOATING_BAR_CLEARANCE)
            ) {
                PetrelSnackbar(it)
            }
        }
    }
}

/** 一行信息。带 [arrow] 的行是入口，右侧用「我的」页那种 › 而不是值 */
@Composable
private fun InfoRow(
    label: String,
    value: String = "",
    arrow: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .then(if (onClick != null) Modifier.clickableQuiet { onClick() } else Modifier)
            .padding(vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, fontSize = 12.5.sp, color = TEXT_BODY)
        if (arrow) {
            Text("›", fontSize = 16.sp, color = TEXT_MUTED)
        } else {
            Text(value, fontSize = 12.5.sp, color = TEXT, fontWeight = FontWeight.Medium)
        }
    }
}

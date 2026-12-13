package com.petrel.token.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 显示模式页：自动 / 浅色 / 深色。
 *
 * 和「关于」一样是二级页而不是弹窗 —— 三个选项要讲清各自含义，
 * 页面里点一下就直接生效，返回即离开，不需要额外确认。
 */
@Composable
internal fun ThemeModeScreen(
    current: ThemeMode,
    onBack: () -> Unit,
    onPick: (ThemeMode) -> Unit,
) {
    // 系统返回键/手势回到「我的」
    BackHandler { onBack() }

    Column(Modifier.fillMaxSize().background(PAGE_BG)) {
        SubPageHeader("显示模式", onBack, modifier = Modifier.padding(start = 14.dp))

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 14.dp)
        ) {
            Spacer(Modifier.height(18.dp))

            SectionCard {
                Column(Modifier.padding(horizontal = 16.dp)) {
                    ThemeMode.entries.forEachIndexed { index, mode ->
                        if (index > 0) HorizontalDivider(color = DIVIDER, thickness = 1.dp)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onPick(mode) }
                                .padding(vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    mode.label,
                                    fontSize = 13.5.sp,
                                    fontWeight = if (mode == current) FontWeight.Medium else FontWeight.Normal,
                                    color = TEXT,
                                )
                                Text(
                                    mode.summary,
                                    fontSize = 10.5.sp,
                                    color = TEXT_MUTED,
                                    modifier = Modifier.padding(top = 3.dp),
                                )
                            }
                            if (mode == current) {
                                Text("✓", fontSize = 14.sp, color = KEEP_INK)
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(10.dp))
            Text(
                "自动切换会跟随系统的深色设置；选择和系统变化都会立即应用到整个 App。",
                fontSize = 10.5.sp,
                lineHeight = 15.sp,
                color = TEXT_MUTED,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 8.dp),
            )
            Spacer(Modifier.height(24.dp))
        }
    }
}

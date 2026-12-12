package com.petrel.token.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.petrel.token.data.LoginAccountEntity

/**
 * 账号切换胶囊。
 *
 * 概览页和数据页看到的必须是同一个控件 —— 两个页面各自写一份的话，
 * 颜色或间距一旦改了一边，切页签时就会看到两套胶囊。
 */
@Composable
internal fun AccountChipsRow(
    logins: List<LoginAccountEntity>,
    current: String,
    onSelect: (String) -> Unit,
) {
    if (logins.isEmpty()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("还没有账号", fontSize = 13.sp, color = TEXT_MUTED)
            Spacer(Modifier.weight(1f))
            Text("去「我的」里添加", fontSize = 11.sp, color = TEXT_MUTED)
        }
        return
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        logins.forEach { item ->
            AccountChip(
                account = item,
                label = item.nickname,
                provider = item.provider,
                selected = item.id == current,
                onClick = { onSelect(item.id) }
            )
        }
    }
}

@Composable
private fun AccountChip(
    account: LoginAccountEntity,
    label: String,
    provider: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val palette = paletteOf(provider)
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(20.dp))
            .background(if (selected) palette.accentSoft else TRACK)
            .border(
                1.dp,
                if (selected) palette.accentLine else Color.Transparent,
                RoundedCornerShape(20.dp)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AccountAvatar(account, size = 16.dp)
        Spacer(Modifier.width(5.dp))
        Text(
            label,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
            color = if (selected) palette.accentInk else TEXT_MUTED,
            maxLines = 1
        )
    }
}

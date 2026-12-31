package com.petrel.token.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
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
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.petrel.token.data.AccountEntity
import com.petrel.token.data.LoginAccountEntity
import com.petrel.token.data.Providers

/**
 * 账号管理二级页。
 *
 * 从「我的」里点进来，列表本身没变，只是从卡片里搬到独立页面 ——
 * 账号一多，塞在「我的」首屏里会把提醒设置挤到折叠线以下。
 */
@Composable
fun AccountsScreen(
    onBack: () -> Unit,
    onAddAccount: (provider: String) -> Unit,
    vm: ProfileViewModel = viewModel()
) {
    // 系统返回键/手势回到「我的」
    BackHandler { onBack() }

    val accounts by vm.accounts.collectAsStateWithLifecycle()
    val stats by vm.stats.collectAsStateWithLifecycle()

    var choosingGroup by remember { mutableStateOf<String?>(null) }
    var pendingDelete by remember { mutableStateOf<LoginAccountEntity?>(null) }

    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(vm.message) {
        vm.message?.let {
            snackbar.showSnackbar(it, duration = SnackbarDuration.Short)
            vm.clearMessage()
        }
    }

    Box(Modifier.fillMaxSize().background(PAGE_BG)) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, bottom = FLOATING_BAR_CLEARANCE),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item { SubPageHeader("账号管理", onBack) }
            item {
                AccountsCard(
                    accounts = accounts,
                    stats = stats,
                    onAddGroup = { group ->
                        val options = Providers.providersIn(group)
                        if (options.size == 1) onAddAccount(options.first()) else choosingGroup = group
                    },
                    onDelete = { pendingDelete = it }
                )
            }
        }

        SnackbarHost(
            hostState = snackbar,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(start = 14.dp, end = 14.dp, top = 14.dp, bottom = 82.dp),
            snackbar = { PetrelSnackbar(it.visuals.message) },
        )
    }

    choosingGroup?.let { group ->
        AddAccountDialog(
            group = group,
            onPick = { provider ->
                choosingGroup = null
                onAddAccount(provider)
            },
            onDismiss = { choosingGroup = null },
        )
    }

    pendingDelete?.let { account ->
        DeleteAccountDialog(
            nickname = account.nickname,
            onDismiss = { pendingDelete = null },
            onConfirm = {
                vm.delete(account.id)
                pendingDelete = null
            },
        )
    }
}

/**
 * 删除账号确认。
 *
 * 和「清除缓存」弹窗同一套骨架：卡片、18dp 圆角、发丝描边、纯文字操作；
 * 先把会删掉的东西列清楚，删除是不可恢复动作，措辞要具体。
 */
@Composable
private fun DeleteAccountDialog(
    nickname: String,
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
                Text("删除账号", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = TEXT)
                Text(
                    "「$nickname」会从本机移除，操作无法恢复。",
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    color = TEXT_BODY,
                    modifier = Modifier.padding(top = 6.dp),
                )

                Column(
                    modifier = Modifier.padding(top = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    Text(
                        "将删除",
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = TEXT_MUTED,
                    )
                    listOf("登录态与账号信息", "余额、积分包与积分桶", "全部用量明细").forEach { item ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                Modifier
                                    .padding(end = 8.dp)
                                    .size(5.dp)
                                    .clip(CircleShape)
                                    .background(DANGER_DOT)
                            )
                            Text(item, fontSize = 11.5.sp, color = TEXT_BODY)
                        }
                    }
                }

                HorizontalDivider(
                    modifier = Modifier.padding(top = 16.dp),
                    color = DIVIDER,
                    thickness = 1.dp,
                )
                Text(
                    "其他账号与本机设置不受影响。",
                    fontSize = 11.sp,
                    color = TEXT_MUTED,
                    modifier = Modifier.padding(top = 12.dp),
                )

                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = onDismiss) {
                        Text("取消", fontSize = 13.sp, color = TEXT_BODY)
                    }
                    TextButton(onClick = onConfirm) {
                        Text("删除", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = DANGER_INK)
                    }
                }
            }
        }
    }
}

/**
 * 添加账号的分组选择弹窗。
 *
 * 对齐设计稿 `design-demos/add-account-dialog.html`：白卡 + 1px 描边 + 18dp 圆角，
 * 真实品牌图标列表，行间发丝线；只做选择，不需要确认按钮。
 */
@Composable
private fun AddAccountDialog(
    group: String,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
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
                Text("添加哪个账号", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = TEXT)
                Text(
                    "登录态只存在本机，不会上传。",
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    color = TEXT_BODY,
                    modifier = Modifier.padding(top = 6.dp),
                )
                Column(Modifier.padding(top = 16.dp)) {
                    Providers.providersIn(group).forEachIndexed { index, provider ->
                        if (index > 0) {
                            HorizontalDivider(color = DIVIDER, thickness = 1.dp)
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickableQuiet { onPick(provider) }
                                .padding(vertical = 12.dp, horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            BrandIcon(provider)
                            Spacer(Modifier.width(12.dp))
                            Text(
                                if (provider == Providers.CODEBUDDY) "Workbuddy Code"
                                else Providers.label(provider),
                                fontSize = 14.sp,
                                color = TEXT,
                                modifier = Modifier.weight(1f),
                            )
                            Text("›", fontSize = 16.sp, color = TEXT_MUTED)
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 18.dp),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(onClick = onDismiss) {
                        Text("取消", fontSize = 13.sp, color = TEXT_BODY)
                    }
                }
            }
        }
    }
}

/* ---------- 账号列表 ---------- */

/** 所有产品的账号都收在这一张卡里，按产品线分小节 */
@Composable
private fun AccountsCard(
    accounts: List<LoginAccountEntity>,
    stats: List<AccountEntity>,
    onAddGroup: (String) -> Unit,
    onDelete: (LoginAccountEntity) -> Unit
) {
    SectionCard {
        CardHeader("账号") {
            Text("${accounts.size} 个", fontSize = 11.sp, color = TEXT_MUTED)
        }

        Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp)) {
            Providers.groups.forEachIndexed { index, group ->
                if (index > 0) {
                    HorizontalDivider(
                        color = DIVIDER,
                        thickness = 1.dp,
                        modifier = Modifier.padding(vertical = 12.dp)
                    )
                }
                GroupSection(
                    title = group,
                    accent = paletteOf(Providers.providersIn(group).first()),
                    accounts = accounts.filter { Providers.groupOf(it.provider) == group },
                    stats = stats,
                    onAdd = { onAddGroup(group) },
                    onDelete = onDelete
                )
            }
        }
    }
}

@Composable
private fun GroupSection(
    title: String,
    accent: BrandPalette,
    accounts: List<LoginAccountEntity>,
    stats: List<AccountEntity>,
    onAdd: () -> Unit,
    onDelete: (LoginAccountEntity) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = TEXT_BODY)
        Spacer(Modifier.weight(1f))
        Text("${accounts.size} 个", fontSize = 11.sp, color = TEXT_MUTED)
        Spacer(Modifier.width(6.dp))
        Text(
            "+ 添加",
            fontSize = 11.sp,
            color = accent.accentInk,
            modifier = Modifier
                .clip(RoundedCornerShape(20.dp))
                .clickableQuiet { onAdd() }
                .padding(horizontal = 8.dp, vertical = 3.dp)
        )
    }

    if (accounts.isEmpty()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .clickableQuiet { onAdd() }
                .padding(vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("还没有账号，点这里添加", fontSize = 12.sp, color = TEXT_MUTED)
        }
    } else {
        accounts.forEachIndexed { index, account ->
            if (index > 0) HorizontalDivider(color = DIVIDER, thickness = 1.dp)
            AccountRow(
                account = account,
                stat = stats.firstOrNull { it.id == account.id },
                onDelete = { onDelete(account) }
            )
        }
    }
}

@Composable
private fun AccountRow(
    account: LoginAccountEntity,
    stat: AccountEntity?,
    onDelete: () -> Unit
) {
    // 这里只放"是哪个账号"，余额属于概览页的职责，不在这张卡里重复
    val subtitle = buildString {
        if (account.phone.isNotBlank()) append(account.phone)
        if (stat != null && stat.lastSyncAt > 0L) {
            if (isNotEmpty()) append(" · ")
            append(stat.planName.ifBlank { "已同步" })
        } else {
            if (isNotEmpty()) append(" · ")
            append("未同步")
        }
    }

    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AccountAvatar(account, size = 30.dp)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            // 两行都关掉系统字体的上下内边距，否则图标按 Row 居中后看起来比文字低
            Text(
                account.nickname,
                style = TextStyle(
                    fontSize = 13.sp,
                    lineHeight = 17.sp,
                    fontWeight = FontWeight.Medium,
                    color = TEXT,
                    platformStyle = PlatformTextStyle(includeFontPadding = false)
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                subtitle,
                style = TextStyle(
                    fontSize = 10.5.sp,
                    lineHeight = 14.sp,
                    color = TEXT_MUTED,
                    platformStyle = PlatformTextStyle(includeFontPadding = false)
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 1.dp)
            )
        }
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(RoundedCornerShape(8.dp))
                .clickableQuiet { onDelete() },
            contentAlignment = Alignment.Center
        ) {
            Icon(
                Icons.Filled.Delete,
                contentDescription = "删除账号",
                tint = TEXT_MUTED,
                modifier = Modifier.size(17.dp)
            )
        }
    }
}

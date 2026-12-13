package com.petrel.token.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.annotation.DrawableRes
import com.petrel.token.R
import com.petrel.token.data.Providers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 全 App 共用的视觉常量与卡片外壳。
 *
 * 放在一个文件里而不是每个页面自己写一份：颜色和圆角一旦两边不同步，
 * 页面之间的"手感"立刻就会露馅。
 */

/* ---------- 品牌色：取自已发布的官方图标，见 design-demos/brand-spec.md ---------- */

internal data class BrandPalette(
    val accent: Color,
    val accentInk: Color,
    val accentSoft: Color,
    val accentLine: Color,
    val heat1: Color,
    val heat2: Color,
    val heat3: Color,
    val heat4: Color,
    val onAccent: Color,
)

/** CodeBuddy logo 的渐变 #6C4DFF → #583ED3，主色取渐变起点 */
internal val CodeBuddyPalette = BrandPalette(
    accent = Color(0xFF6C4DFF),
    accentInk = Color(0xFF4B32C9),
    accentSoft = Color(0xFFF1EDFF),
    accentLine = Color(0xFFE2DAFF),
    heat1 = Color(0xFFEDE8FF),
    heat2 = Color(0xFFC6B8FF),
    heat3 = Color(0xFF8E75FF),
    heat4 = Color(0xFF5B3FE0),
    onAccent = Color.White,
)

/**
 * WorkBuddy 的色板，取自其官方图标：底是青绿渐变 #02CBB2 → #00C081，
 * 因此主色取渐变起点。
 */
internal val WorkBuddyPalette = BrandPalette(
    accent = Color(0xFF02CBB2),
    accentInk = Color(0xFF05705E),
    accentSoft = Color(0xFFE4FAF5),
    accentLine = Color(0xFFC4F2E8),
    heat1 = Color(0xFFE4FAF5),
    heat2 = Color(0xFFA6EFE1),
    heat3 = Color(0xFF3FD6BA),
    heat4 = Color(0xFF0E9C83),
    onAccent = Color.White,
)

/** Trae favicon 主色 #32F08C；亮绿上必须用深字，白字只有 1.9:1 */
internal val TraePalette = BrandPalette(
    accent = Color(0xFF32F08C),
    accentInk = Color(0xFF0E8F52),
    accentSoft = Color(0xFFDFFBEC),
    accentLine = Color(0xFFC9F2DD),
    heat1 = Color(0xFFDFFBEC),
    heat2 = Color(0xFFA8F3C9),
    heat3 = Color(0xFF4FDD92),
    heat4 = Color(0xFF12A05C),
    onAccent = Color(0xFF06301B),
)

/** 按账号类型取品牌色，所有页面都走这一个入口，别各自 when */
internal fun paletteOf(provider: String): BrandPalette =
    if (AppTheme.dark) darkPaletteOf(provider) else lightPaletteOf(provider)

private fun lightPaletteOf(provider: String): BrandPalette = when (provider) {
    Providers.WORKBUDDY -> WorkBuddyPalette
    Providers.TRAE -> TraePalette
    else -> CodeBuddyPalette
}

/**
 * 深色模式下的品牌色。
 *
 * 主色保持不变（图表和进度条仍要用醒目的品牌色），浅色底改成主色的半透明叠层，
 * 文字色换成亮一档的同色相，暗底上才读得清；热量图随档位逐级加浓。
 */
private fun darkPaletteOf(provider: String): BrandPalette = when (provider) {
    Providers.WORKBUDDY -> BrandPalette(
        accent = WorkBuddyPalette.accent,
        accentInk = Color(0xFF5BEBD8),
        accentSoft = WorkBuddyPalette.accent.copy(alpha = 0.15f),
        accentLine = WorkBuddyPalette.accent.copy(alpha = 0.32f),
        heat1 = WorkBuddyPalette.accent.copy(alpha = 0.20f),
        heat2 = WorkBuddyPalette.accent.copy(alpha = 0.42f),
        heat3 = WorkBuddyPalette.accent.copy(alpha = 0.68f),
        heat4 = WorkBuddyPalette.accent,
        onAccent = Color.White,
    )
    Providers.TRAE -> BrandPalette(
        accent = TraePalette.accent,
        accentInk = Color(0xFF79F5B3),
        accentSoft = TraePalette.accent.copy(alpha = 0.15f),
        accentLine = TraePalette.accent.copy(alpha = 0.32f),
        heat1 = TraePalette.accent.copy(alpha = 0.18f),
        heat2 = TraePalette.accent.copy(alpha = 0.40f),
        heat3 = TraePalette.accent.copy(alpha = 0.65f),
        heat4 = TraePalette.accent,
        onAccent = TraePalette.onAccent,
    )
    else -> BrandPalette(
        accent = CodeBuddyPalette.accent,
        accentInk = Color(0xFFB7A6FF),
        accentSoft = CodeBuddyPalette.accent.copy(alpha = 0.16f),
        accentLine = CodeBuddyPalette.accent.copy(alpha = 0.34f),
        heat1 = CodeBuddyPalette.accent.copy(alpha = 0.22f),
        heat2 = CodeBuddyPalette.accent.copy(alpha = 0.45f),
        heat3 = CodeBuddyPalette.accent.copy(alpha = 0.72f),
        heat4 = CodeBuddyPalette.accent,
        onAccent = Color.White,
    )
}

/** 官方图标：取自各产品站点自己的 favicon，见 res/drawable/ic_brand_* */
@DrawableRes
internal fun brandIconOf(provider: String): Int = when (provider) {
    Providers.WORKBUDDY -> R.drawable.ic_brand_workbuddy
    Providers.TRAE -> R.drawable.ic_brand_trae
    else -> R.drawable.ic_brand_codebuddy
}

/**
 * 三个产品的图标统一入口。
 *
 * CodeBuddy / WorkBuddy 的矢量图自身就是圆角方形，Trae 只有位图（方角黑底），
 * 所以这里统一按 25% 圆角裁一刀 —— 对矢量图等于没动，对 Trae 才补上圆角。
 */
@Composable
internal fun BrandIcon(provider: String, size: Dp = 30.dp) {
    Image(
        painter = painterResource(brandIconOf(provider)),
        contentDescription = Providers.label(provider),
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(size * 0.25f))
    )
}

/* ---------- 中性色 ----------
 * 深色模式下这些 getter 会读到 AppTheme.dark（快照状态），页面随之重组。
 */

internal val PAGE_BG: Color
    get() = if (AppTheme.dark) Color(0xFF131312) else Color(0xFFF5F5F2)
internal val CARD_BG: Color
    get() = if (AppTheme.dark) Color(0xFF1D1D1B) else Color.White
internal val CARD_BORDER: Color
    get() = if (AppTheme.dark) Color(0xFF2F2F2B) else Color(0xFFE8E8E3)
internal val DIVIDER: Color
    get() = if (AppTheme.dark) Color(0xFF2A2A27) else Color(0xFFEFEFEA)
internal val TEXT: Color
    get() = if (AppTheme.dark) Color(0xFFF2F2ED) else Color(0xFF1A1A19)
internal val TEXT_BODY: Color
    get() = if (AppTheme.dark) Color(0xFFC7C7C1) else Color(0xFF4A4A46)
internal val TEXT_MUTED: Color
    get() = if (AppTheme.dark) Color(0xFF8E8E88) else Color(0xFF8A8A85)
internal val TRACK: Color
    get() = if (AppTheme.dark) Color(0xFF272724) else Color(0xFFF0F0EB)

/** 墨色药丸按钮上的文字：浅色模式用白字，深色模式里墨色变浅，得压深 */
internal val ON_INK: Color
    get() = if (AppTheme.dark) Color(0xFF171716) else Color.White

/** 弹层把手 */
internal val SHEET_HANDLE: Color
    get() = if (AppTheme.dark) Color(0xFF4A4A45) else Color(0xFFDEDCD4)

/** 比卡片再浅一档的面：区间摘要、时间滚轮高亮 */
internal val SOFT_BG: Color
    get() = if (AppTheme.dark) Color(0xFF232321) else Color(0xFFFCFBF6)
internal val SOFT_LINE: Color
    get() = if (AppTheme.dark) Color(0xFF343431) else Color(0xFFEDECE5)

/** 设置页开关的关态与禁用态：比卡片边线略深一点，白底上才看得出轨道 */
internal val SWITCH_OFF_TRACK: Color
    get() = if (AppTheme.dark) Color(0xFF3B3B36) else Color(0xFFE4E4DE)
internal val SWITCH_OFF_BORDER: Color
    get() = if (AppTheme.dark) Color(0xFF4D4D47) else Color(0xFFD6D6D0)
internal val SWITCH_DISABLED_TRACK: Color
    get() = if (AppTheme.dark) Color(0xFF2C2C29) else Color(0xFFE7E7E2)
internal val SWITCH_DISABLED_BORDER: Color
    get() = if (AppTheme.dark) Color(0xFF3A3A36) else Color(0xFFD9D9D3)
internal val SWITCH_DISABLED_THUMB: Color
    get() = if (AppTheme.dark) Color(0xFF6E6E68) else Color(0xFFFFFFFF)

/**
 * 清除缓存弹窗的语义色：砖红标「会被清掉的东西」，鼠尾草绿标「会保留的东西」。
 * 两色都从暖灰底里压过饱和度，小圆点在白卡上既看得清，又不像红绿灯。
 * 深色模式换成更亮的同色相，暗底上才够对比。
 */
internal val DANGER_DOT: Color
    get() = if (AppTheme.dark) Color(0xFFE07A69) else Color(0xFFC25545)
internal val DANGER_BUTTON_BG: Color
    get() = if (AppTheme.dark) Color(0xFF3A2420) else Color(0xFFF6E4E0)
internal val DANGER_INK: Color
    get() = if (AppTheme.dark) Color(0xFFF0A296) else Color(0xFF9E2C24)
internal val KEEP_DOT: Color
    get() = if (AppTheme.dark) Color(0xFF6FC098) else Color(0xFF5FA981)

/** 「已签」印章的墨绿：比 KEEP_DOT 压深一档，小字上够 4.5:1 */
internal val KEEP_INK: Color
    get() = if (AppTheme.dark) Color(0xFF7FD1A9) else Color(0xFF2F7A58)

/**
 * 底部悬浮导航条占掉的高度：58dp 的条 + 16dp 下边距 + 22dp 呼吸。
 * 页面列表统一用它做底部留白，否则最后一张卡会永远压在导航条下面。
 */
internal val FLOATING_BAR_CLEARANCE = 96.dp

/**
 * 无涟漪点击。
 *
 * 墨字 + 暖灰底的列表里，默认水波纹会叠出一层灰影，按下时整个条目像被点脏了；
 * 这些入口（我的页与各设置页）不需要按压反馈，去掉 indication 即可，
 * 点击、禁用态与无障碍语义都和默认 clickable 一致。
 */
@Composable
internal fun Modifier.clickableQuiet(
    enabled: Boolean = true,
    onClick: () -> Unit,
): Modifier {
    val interaction = remember { MutableInteractionSource() }
    return clickable(
        interactionSource = interaction,
        indication = null,
        enabled = enabled,
        onClick = onClick,
    )
}

/* ---------- 通用卡片 ---------- */
@Composable
internal fun SectionCard(
    container: Color = CARD_BG,
    borderColor: Color = CARD_BORDER,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = container),
        border = BorderStroke(1.dp, borderColor),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        content = content
    )
}

/* ---------- 轻提示 ---------- */
/**
 * 全 App 共用的轻提示文案通道。
 *
 * 系统 Toast 在深色模式下始终是浅色气泡，和这里的深色卡片是两套语言；
 * Activity 里发消息也走这里，由界面上的 [PetrelSnackbar] 统一呈现。
 */
internal object AppToast {
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message

    fun show(text: String) {
        _message.value = text
    }

    fun consume() {
        _message.value = null
    }
}

/** 轻提示外观：和账号卡片同一套圆角/底色/描边 */
@Composable
internal fun PetrelSnackbar(
    message: String,
    accent: Color = CodeBuddyPalette.accent,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(CARD_BG)
            .border(1.dp, CARD_BORDER, RoundedCornerShape(14.dp))
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(accent))
        Spacer(Modifier.width(10.dp))
        Text(
            message,
            fontSize = 12.sp,
            lineHeight = 17.sp,
            color = TEXT_BODY,
        )
    }
}

/**
 * 设置页开关：开态用 TEXT 墨色，关态用暖灰，和白卡、深色药丸按钮同一套语言。 * M3 默认的蓝色来自另一套主题，放进这张暖灰卡片里会跳出来，所以这里自绘。
 *
 * 44×26 的轨道、20 的白色滑块、3dp 内边距，点击区仍是整条轨道；
 * 禁用态只降对比度，不隐藏状态，方便看出「打开应用即签到」为什么点不动。
 */
@Composable
internal fun InkSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val track by animateColorAsState(
        targetValue = when {
            !enabled && checked -> SWITCH_DISABLED_BORDER
            !enabled -> SWITCH_DISABLED_TRACK
            checked -> TEXT
            else -> SWITCH_OFF_TRACK
        },
        label = "switchTrack",
    )
    val border by animateColorAsState(
        targetValue = when {
            !enabled -> SWITCH_DISABLED_BORDER
            checked -> TEXT
            else -> SWITCH_OFF_BORDER
        },
        label = "switchBorder",
    )
    val thumb by animateColorAsState(
        targetValue = when {
            !enabled -> SWITCH_DISABLED_THUMB
            // 开态轨道在深色模式里是浅色，滑块必须反过来压深
            checked -> ON_INK
            else -> Color.White
        },
        label = "switchThumb",
    )
    val thumbX by animateDpAsState(
        targetValue = if (checked) 18.dp else 0.dp,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMedium,
        ),
        label = "switchThumbX",
    )

    Box(
        modifier = modifier
            .size(width = 44.dp, height = 26.dp)
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Switch,
                onValueChange = onCheckedChange,
            )
            .clip(CircleShape)
            .background(track)
            .border(1.dp, border, CircleShape)
            .padding(3.dp)
            .semantics { stateDescription = if (checked) "已开启" else "已关闭" },
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            Modifier
                .offset(x = thumbX)
                .size(20.dp)
                .shadow(1.dp, CircleShape)
                .clip(CircleShape)
                .background(thumb)
        )
    }
}

/**
 * 账本回执浮窗：底部导航上方的白卡，左侧标识 + 两行内容。
 * 默认是品牌色竖条；调用方可以传入 [leading] 换成品牌图标。
 * 状态行固定「刚刚」，数据行由调用方给；概览和「我的」共用，避免两份实现走样。
 */
private val toastStatusStyle = TextStyle(
    fontSize = 11.sp,
    lineHeight = 14.sp,
    platformStyle = PlatformTextStyle(includeFontPadding = false),
)

@Composable
internal fun ReceiptToast(
    status: String,
    detail: AnnotatedString,
    barColor: Color,
    modifier: Modifier = Modifier,
    leading: (@Composable () -> Unit)? = null,
) {
    Card(
        modifier = modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, bottom = 82.dp),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = CARD_BG),
        border = BorderStroke(1.dp, CARD_BORDER),
        elevation = CardDefaults.cardElevation(defaultElevation = 8.dp),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (leading != null) {
                leading()
            } else {
                Box(
                    Modifier
                        .size(width = 3.dp, height = 44.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(barColor)
                )
            }
            Column(Modifier.weight(1f)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(status, style = toastStatusStyle, color = TEXT_MUTED)
                    Text("刚刚", style = toastStatusStyle, color = TEXT_MUTED)
                }
                Text(
                    detail,
                    style = TextStyle(
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        color = TEXT_BODY,
                        platformStyle = PlatformTextStyle(includeFontPadding = false),
                    ),
                    modifier = Modifier.padding(top = 3.dp),
                )
            }
        }
    }
}

@Composable
internal fun CardHeader(
    title: String,
    leading: @Composable () -> Unit = {},
    trailing: @Composable () -> Unit = {}
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, fontSize = 12.sp, color = TEXT_MUTED, fontWeight = FontWeight.Medium)
        leading()
        Spacer(Modifier.weight(1f))
        trailing()
    }
}

/* ---------- 工具 ---------- */

internal fun fmt(value: Double): String = String.format(Locale.US, "%.2f", value)

internal fun fullTime(millis: Long): String =
    if (millis <= 0L) "--"
    else SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(millis))

/* ---------- 二级页标题栏 ---------- */

/** 「我的」里的账号管理、关于共用：左侧返回 + 标题 */
/** 子页左上角返回：40dp 触区 + 视觉居中的 ‹，所有子页共用 */
@Composable
internal fun BackButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .width(34.dp)
            .height(40.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.CenterStart,
    ) {
        Canvas(Modifier.size(20.dp)) {
            val stroke = 1.8.dp.toPx()
            val path = Path().apply {
                moveTo(size.width * 0.64f, size.height * 0.16f)
                lineTo(size.width * 0.30f, size.height * 0.50f)
                lineTo(size.width * 0.64f, size.height * 0.84f)
            }
            drawPath(
                path = path,
                color = TEXT,
                style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
        }
    }
}

@Composable
internal fun SubPageHeader(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth().padding(start = 0.dp, end = 14.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BackButton(onClick = onBack)
        Spacer(Modifier.width(4.dp))
        Text(
            title,
            style = TextStyle(
                fontSize = 15.sp,
                lineHeight = 17.sp,
                fontWeight = FontWeight.Medium,
                color = TEXT,
                platformStyle = PlatformTextStyle(includeFontPadding = false),
            ),
        )
    }
}

/**
 * 「这个账号已经添加过」的确认框。
 *
 * 三个登录入口（短信登录、Trae Cookie、网页调试保存）共用：
 * 合并 = 沿用已有账号的 id 与历史数据，只把登录态换成这次的新凭据；
 * 取消 = 这次登录作废，不写账号也不写凭据。
 */
@Composable
internal fun AccountDuplicateDialog(
    existingName: String,
    onMerge: () -> Unit,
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
            Column(Modifier.padding(start = 18.dp, end = 18.dp, top = 20.dp, bottom = 12.dp)) {
                Text("账号已存在", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = TEXT)
                Text(
                    "「$existingName」已经在列表里，平台返回的是同一个账号。",
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    color = TEXT_BODY,
                    modifier = Modifier.padding(top = 6.dp),
                )
                Text(
                    "合并数据：沿用这个账号（用量与签到记录保留），登录态换成这次的新登录；" +
                        "如果它是在另一个产品下添加的同一账号，产品会一起切换，余额在下次同步后更新。\n" +
                        "取消添加：这次登录不保存。",
                    fontSize = 11.sp,
                    lineHeight = 17.sp,
                    color = TEXT_MUTED,
                    modifier = Modifier.padding(top = 10.dp),
                )
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = onDismiss) {
                        Text("取消添加", fontSize = 13.sp, color = TEXT_BODY)
                    }
                    TextButton(onClick = onMerge) {
                        Text("合并数据", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = TEXT)
                    }
                }
            }
        }
    }
}

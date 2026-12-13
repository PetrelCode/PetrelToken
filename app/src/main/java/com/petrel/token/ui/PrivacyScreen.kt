package com.petrel.token.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 隐私政策。
 *
 * 政策是长文，不做卡片：卡片会把正文切成一条条"条目"，读起来像菜单；
 * 直接在页面底色上排版、用细分隔线断节，才是一份能连着读的文件。
 * 内容必须和应用真实行为一致 —— 凭据怎么存、有没有服务器、申请了哪些权限，
 * 改代码时这一页要跟着改。
 */
@Composable
fun PrivacyScreen(onBack: () -> Unit) {
    // 系统返回键/手势也回到「关于」
    BackHandler { onBack() }

    Column(Modifier.fillMaxSize().background(PAGE_BG)) {
        SubPageHeader("隐私政策", onBack, modifier = Modifier.padding(start = 14.dp))

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp)
        ) {
            Spacer(Modifier.height(8.dp))

            Text(
                "PetrelToken 隐私政策",
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
                color = TEXT
            )
            Text(
                "生效日期：2026-12-12 · 更新日期：2026-12-12",
                fontSize = 10.5.sp,
                color = TEXT_MUTED,
                modifier = Modifier.padding(top = 5.dp)
            )

            SECTIONS.forEachIndexed { index, section ->
                if (index > 0) {
                    HorizontalDivider(
                        color = DIVIDER,
                        thickness = 1.dp,
                        modifier = Modifier.padding(top = 16.dp)
                    )
                }
                Text(
                    section.title,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = TEXT,
                    modifier = Modifier.padding(top = 16.dp)
                )
                // 条目：标签加粗、说明常规；长说明换行后与文字左缘对齐，不回到圆点下面
                section.items.forEach { item ->
                    Row(Modifier.padding(top = 7.dp)) {
                        Text(
                            "·",
                            fontSize = 11.5.sp,
                            lineHeight = 19.sp,
                            color = TEXT_MUTED
                        )
                        Spacer(Modifier.width(7.dp))
                        Text(
                            buildAnnotatedString {
                                withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = TEXT)) {
                                    append(item.label)
                                }
                                append(item.desc)
                            },
                            fontSize = 11.5.sp,
                            lineHeight = 19.sp,
                            color = TEXT_BODY
                        )
                    }
                }
                section.body.forEach { line ->
                    Text(
                        line,
                        fontSize = 11.5.sp,
                        lineHeight = 19.sp,
                        color = TEXT_BODY,
                        modifier = Modifier.padding(top = 6.dp)
                    )
                }
            }

            Text(
                "本政策自生效日期起施行。如对本政策有疑问，请通过开发者联系方式反馈。",
                fontSize = 10.5.sp,
                lineHeight = 15.sp,
                color = TEXT_MUTED,
                modifier = Modifier.padding(top = 18.dp)
            )
            // 底部悬浮导航会盖住最后一段，留够它的高度
            Spacer(Modifier.height(FLOATING_BAR_CLEARANCE))
        }
    }
}

/** 一节：小标题 + 若干段；[items] 是带加粗标签的条目（如「账号标识：…」） */
private data class PolicySection(
    val title: String,
    val body: List<String> = emptyList(),
    val items: List<PolicyItem> = emptyList(),
)

/** 一条信息：标签加粗，说明用常规字重 */
private data class PolicyItem(val label: String, val desc: String)

private val PART_ONE = listOf(
    PolicySection(
        "一、引言",
        listOf(
            "PetrelToken（以下简称「本应用」）是一款在本机汇总 CodeBuddy、WorkBuddy、Trae 等平台积分与用量的工具应用。",
            "本政策说明本应用如何处理你的个人信息。核心原则：登录凭据与统计数据只保存在你的设备上，本应用没有自建服务器，不上传、不出售、不共享给任何第三方。",
            "使用本应用即表示你已阅读并同意本政策；若不同意，请停止使用并卸载本应用。"
        )
    ),
    PolicySection(
        "二、我们处理的信息",
        body = listOf(
            "不收集：通讯录、短信、相册、位置、麦克风、剪贴板，以及 IMEI、Android ID 等设备标识；不集成广告或统计分析 SDK；同步用量时刻意丢弃 prompt 字段，不保存你在各平台的对话内容与提示词。"
        ),
        items = listOf(
            PolicyItem("账号标识：", "平台返回的昵称、脱敏手机号、头像地址，用于在列表中区分不同账号。"),
            PolicyItem(
                "登录凭据：",
                "你在内置浏览器登录后产生的 Cookie，以及与该会话绑定的浏览器 User-Agent。凭据只用于以你的身份向平台官方接口读取数据。"
            ),
            PolicyItem(
                "积分与用量数据：",
                "套餐名称、余额、积分包、每次请求的积分消耗、模型名、客户端类型与请求时间。"
            ),
            PolicyItem("本机偏好：", "提醒时间、开关状态、显示模式等设置项。"),
            PolicyItem("运行日志：", "仅在你于调试工具中主动开启「记录日志」后生成。")
        )
    ),
    PolicySection(
        "三、处理目的",
        listOf(
            "· 展示：汇总余额、用量与积分构成，在概览、数据、签到页呈现。",
            "· 同步：使用你保存的登录态直接请求平台官方接口，刷新余额与用量。",
            "· 提醒：按你设置的时间在本地发送签到与到期通知。",
            "· 排查：调试工具抓取的接口响应与日志，供你自行核对问题。",
            "以上信息不用于广告投放、用户画像、信用评估或任何自动化决策。"
        )
    ),
    PolicySection(
        "四、系统权限",
        listOf(
            "· 网络访问：与平台官方域名通信、加载头像。",
            "· 通知：发送签到与到期提醒，可随时关闭。",
            "· 开机广播：系统重启后重新安排提醒，不常驻后台。",
            "· 精确闹钟：让提醒准点触发；未授予时提醒可能延迟。",
            "· 忽略电池优化：可选项，避免系统深度睡眠冻结同步与提醒。",
            "以上权限均可在系统设置中随时关闭。关闭后对应功能不可用，不影响已保存的本地数据。"
        )
    )
)

private val PART_TWO = listOf(
    PolicySection(
        "五、存储与安全",
        listOf(
            "· 凭据：AES-GCM 加密后写入应用私有存储，密钥由 Android Keystore 生成且不落盘；卸载或清除应用数据后原密文无法解密。",
            "· 数据：余额、用量、积分包与账号资料存放于应用私有数据库，其他应用无法读取。",
            "· 备份：已关闭系统云备份（allowBackup=false），数据不进入云端。",
            "· 日志与导出：日志位于应用私有目录，只有你点击导出时才会通过系统分享面板由你选择去向。",
            "限制说明：任何本地存储都无法抵御已获得设备 root 或解锁权限的第三方，建议为设备设置锁屏密码。"
        )
    ),
    PolicySection(
        "六、第三方共享",
        listOf(
            "· 本应用不向开发者以外的任何一方提供你的数据，也不存在上传到自有服务器的行为。",
            "· 同步与浏览时，请求直接发往平台官方域名（如 www.codebuddy.cn、www.workbuddy.cn、www.trae.cn）及头像 CDN，这些平台按其自身隐私政策处理你的信息。",
            "· 使用系统分享导出日志时，接收方由你选择，其后的处理不受本应用控制。"
        )
    ),
    PolicySection(
        "七、数据保留与删除",
        listOf(
            "· 数据保留至你主动删除。移除账号会一并清除该账号的凭据、余额、用量与积分包记录。",
            "· 清除缓存会删除除账号与凭据之外的本地统计，下次同步重新拉取。",
            "· 卸载应用或清除应用数据会删除全部本地数据，且无法恢复。",
            "· 日志可在调试工具中随时清空；单文件超过 2MB 自动滚动，旧文件会被覆盖。"
        )
    ),
    PolicySection(
        "八、你的权利",
        listOf(
            "· 查阅与更正：在账号管理查看账号资料、在数据页查看用量明细；资料由平台返回，如需更正请到对应平台修改后重新同步。",
            "· 删除：移除账号即删除本机保存的该账号全部数据与凭据。",
            "· 撤回同意：关闭通知或后台权限、在系统设置中撤销授权；移除账号即撤销本机保存的登录态。",
            "· 导出：日志与抓包记录可由你导出留存。"
        )
    )
)

private val PART_THREE = listOf(
    PolicySection(
        "九、未成年人保护",
        listOf(
            "本应用为效率工具，面向成年用户。若你未满 14 周岁，请在监护人同意与指导下使用，并由监护人阅读本政策。"
        )
    ),
    PolicySection(
        "十、政策更新",
        listOf(
            "本政策更新时会在本页修改「更新日期」；涉及处理方式的重要变化会在应用内提示。继续使用即视为接受更新后的版本。"
        )
    ),
    PolicySection(
        "十一、联系我们",
        listOf(
            "开发者：PetrelCode。可通过应用分发渠道的开发者页面反馈问题。",
            "本应用没有服务器端账号体系，不存在服务器端的数据留存，因此不涉及服务器端注销申请。"
        )
    )
)

/** 三张分组的正文按顺序拼成一份完整政策；声明必须放在三段之后 */
private val SECTIONS = PART_ONE + PART_TWO + PART_THREE

package com.petrel.token.data

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * 一个"添加过的账号"。
 *
 * 这张表只放展示用的元信息，真正的凭据（Cookie）加密存在 CredentialStore。
 * id 同时也是 account / usage_event / credit_package 里的 accountId，
 * 所以删账号时按它级联清理即可，不会留下孤儿数据。
 */
@Entity(tableName = "login_account")
data class LoginAccountEntity(
    @PrimaryKey val id: String,
    /** Providers.CODEBUDDY / WORKBUDDY / TRAE */
    val provider: String,
    /** 服务端返回的昵称；拿不到时退回"CodeBuddy 1"这种本地默认名 */
    val nickname: String,
    /** 服务端脱敏后的手机号，如 138****0000 */
    val phone: String = "",
    /** 服务端返回的头像地址（Trae 是 passport CDN，公开可直接加载），没有就退回品牌图标 */
    val avatarUrl: String = "",
    /**
     * 平台侧的用户唯一标识：CodeBuddy / WorkBuddy 是 UID，Trae 是 UserID。
     *
     * 只在本机用来判重（同一个 UID 不再添加第二行）；老数据没有这个字段，
     * 下次同步刷新资料时补上。
     */
    val uid: String = "",
    val createdAt: Long,
)

/**
 * 账号同步结果（余额快照）。provider 决定用哪套接口。
 */
@Entity(tableName = "account")
data class AccountEntity(
    @PrimaryKey val id: String,
    val provider: String,
    val displayName: String,
    val planName: String,
    val isPaidUser: Boolean,
    /** 接口给的是字符串精度，这里统一 Double 存储，展示时再格式化 */
    val totalCredits: Double,
    val lastSyncAt: Long,
    val lastSyncOk: Boolean,
    val lastSyncMessage: String,
)

/**
 * 余额桶。对应接口的 `CreditGroups`，固定四种 Kind：
 * plan_base / plan_bonus / addon / benefit。
 * 积分不是一个数字，是多个各自有生命周期的桶，UI 必须分组展示。
 */
@Entity(tableName = "balance_bucket", primaryKeys = ["accountId", "kind"])
data class BalanceBucketEntity(
    val accountId: String,
    val kind: String,
    val name: String,
    val total: Double,
    val used: Double,
    val remain: Double,
    val updatedAt: Long,
)

/**
 * 单次请求的消费记录，用 (accountId, requestId) 复合主键保证幂等。
 *
 * 主键必须带 accountId：同一个人在不同产品下，服务端返回的 requestId 是同一套，
 * 只用 requestId 做主键会让后同步的产品整批被 IGNORE 掉（WorkBuddy 曾因此只剩 4 条）。
 *
 * 刻意不存 `input` 字段 —— 那是用户 prompt 全文，既涉及隐私也让库体积爆炸。
 */
@Entity(tableName = "usage_event", primaryKeys = ["accountId", "requestId"])
data class UsageEventEntity(
    val requestId: String,
    val accountId: String,
    val requestAt: Long,
    /** yyyy-MM-dd，预先落库让日聚合走索引，不用每次解析时间 */
    val dayKey: String,
    /** yyyy-MM */
    val monthKey: String,
    val credit: Double,
    val model: String,
    val client: String,
    val subscribeType: String,
)

/**
 * 单个积分包（账本级）。
 *
 * 一个账号有几十个包，每个包独立计算 30 天滚动周期，扣减按「先到期先扣」。
 * 余额桶（balance_bucket）是这堆包的聚合视图，两者不能互相替代：
 * 只有这张表能回答"哪些分会过期、什么时候过期"。
 *
 * 数值一律取 `*Precise` 字段 —— 整数版会截断，包一多误差就上到几十分。
 *
 * 主键同样必须带 accountId：两个产品查到的是同一批包（同一计费账号），
 * 只用 resourceId 做主键时，后同步的那个会把行抢走，另一个产品的列表直接变空。
 */
@Entity(tableName = "credit_package", primaryKeys = ["accountId", "resourceId"])
data class CreditPackageEntity(
    val resourceId: String,
    val accountId: String,
    val packageCode: String,
    val packageName: String,
    val grantSource: String,
    val grantReason: String,
    val cycleStartAt: Long,
    val cycleEndAt: Long,
    val total: Double,
    val used: Double,
    val remain: Double,
    /** 0 = 有效，3 = 已过期/已用完 */
    val status: Int,
)

@Entity(tableName = "sync_log")
data class SyncLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val ts: Long,
    val ok: Boolean,
    val message: String,
)

data class DailyAgg(
    val dayKey: String,
    val credits: Double,
    val requests: Int,
)

data class MonthlyAgg(
    val monthKey: String,
    val credits: Double,
    val requests: Int,
)

/* ---------- 数据页聚合 ---------- */

/** 按模型聚合：积分与请求数 */
data class ModelAgg(
    val model: String,
    val credits: Double,
    val requests: Int,
)

/**
 * 客户端 × 日。
 *
 * 数据页要同时回答"哪个端占大头"和"它的峰值日是哪天"，
 * 单条 GROUP BY client 的 SQL 拿不到峰值日，所以按 (client, day) 取回来在内存里归并。
 */
data class ClientDayAgg(
    val client: String,
    val dayKey: String,
    val credits: Double,
    val requests: Int,
)

/** 0–23 时聚合，hour 用设备本地时区算 */
data class HourAgg(
    val hour: Int,
    val credits: Double,
    val requests: Int,
)

/** 区间合计 */
data class RangeTotals(
    val credits: Double,
    val requests: Int,
)

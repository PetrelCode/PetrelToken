package com.petrel.token.net

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId

/**
 * Trae 权益响应解析。
 *
 * 结构要点：
 * - 顶层没有 code/msg 包装，直接看 total_balance 是否存在
 * - `user_entitlement_pack_list` 是积分包账本，每个包独立过期
 * - `entitlement_base_info.currency == 1` 才是积分包；currency 0 是订阅权益（免费版），
 *   它的 quota 里没有 credits_limit，要跳过
 * - **每个包的 usage 是空对象**：服务端不给按包消耗，只给总 consumed_amount，
 *   所以按包剩余只能按比例折算（消耗为 0 时是精确值）
 * - expire_time / start_time 是秒级时间戳，CodeBuddy 是毫秒，入库时统一乘 1000
 */
object TraeParser {

    data class Pack(
        val resourceId: String,
        val name: String,
        val group: String,
        val limit: Double,
        /** 该包已消耗。服务端在 usage.credits_amount 里给出，未消耗时 usage 是空对象 */
        val used: Double,
        val startAt: Long,
        val expireAt: Long,
        val status: Int,
    )

    data class Entitlements(
        val totalBalance: Double,
        val consumed: Double,
        val totalAmount: Double,
        val packs: List<Pack>,
        /** 关联豆包订阅时的换算比：1 Trae 积分 = N 豆包积分 */
        val doubaoRatio: String,
    )

    fun parseEntitlements(json: String): Entitlements? {
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return null
        if (!root.has("total_balance")) return null

        val usage = root.optJSONObject("usage_summary")
        val arr = root.optJSONArray("user_entitlement_pack_list") ?: JSONArray()

        val packs = ArrayList<Pack>()
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val base = item.optJSONObject("entitlement_base_info") ?: continue
            val quota = base.optJSONObject("quota") ?: continue
            if (base.optInt("currency", 0) != 1) continue
            val limit = quota.optDouble("credits_limit", 0.0)
            if (limit <= 0.0) continue
            // 每包消耗在 usage.credits_amount；未消耗过的包 usage 是空对象，按 0 处理
            val used = item.optJSONObject("usage")?.optDouble("credits_amount", 0.0) ?: 0.0
            // entitlement_id 在 base_info 里；包顶层的同值字段叫 source_id，且部分包为空
            val id = base.optString("entitlement_id").ifBlank { item.optString("source_id") }
            if (id.isBlank()) continue

            packs += Pack(
                resourceId = id,
                name = item.optString("display_desc"),
                group = item.optString("group_name"),
                limit = limit,
                used = used.coerceAtLeast(0.0),
                startAt = base.optLong("start_time", 0L) * 1000,
                expireAt = item.optLong("expire_time", 0L) * 1000,
                status = item.optInt("status", 0),
            )
        }

        return Entitlements(
            totalBalance = root.optDouble("total_balance", 0.0),
            consumed = usage?.optDouble("consumed_amount", 0.0) ?: 0.0,
            totalAmount = usage?.optDouble("total_amount", 0.0) ?: 0.0,
            packs = packs,
            doubaoRatio = root.optString("doubao_credits_per_trae_credit", ""),
        )
    }

    data class ExpiredEnt(
        val name: String,
        val creditsLimit: Double,
        val expireAtMs: Long,
    )

    fun parseExpired(json: String): List<ExpiredEnt> {
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return emptyList()
        val arr = root.optJSONArray("expired_ent_list") ?: JSONArray()
        val out = ArrayList<ExpiredEnt>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            out += ExpiredEnt(
                name = o.optString("name"),
                creditsLimit = o.optDouble("credits_limit", 0.0),
                expireAtMs = o.optString("expire_time_ms").toLongOrNull() ?: 0L,
            )
        }
        return out
    }

    data class UsageRow(
        val requestId: String,
        val credit: Double,
        val model: String,
        val requestAt: Long,
        val dayKey: String,
        val monthKey: String,
    )

    /**
     * 会话级用量明细。
     *
     * 注意粒度和 CodeBuddy 不同：CodeBuddy 是单次请求一条，Trae 是一个会话一条。
     * requestId 入库时加 "trae-" 前缀避免和 CodeBuddy 的 UUID 撞主键。
     * `user_input_preview` 是用户 prompt，刻意不入库。
     */
    fun parseUsage(json: String): Pair<Int, List<UsageRow>> {
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return 0 to emptyList()
        val total = root.optInt("total", 0)
        val arr = root.optJSONArray("user_usage_group_by_sessions") ?: JSONArray()

        val zone = ZoneId.systemDefault()
        val rows = ArrayList<UsageRow>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val sessionId = o.optString("session_id")
            if (sessionId.isBlank()) continue
            val seconds = o.optLong("usage_time", 0L)
            val at = if (seconds > 0) seconds * 1000 else 0L
            val local = if (at > 0) Instant.ofEpochMilli(at).atZone(zone) else null

            rows += UsageRow(
                requestId = sessionId,
                credit = o.optDouble("credits_float", 0.0),
                model = o.optString("model_name"),
                requestAt = at,
                dayKey = local?.toLocalDate()?.toString() ?: "",
                monthKey = local?.let { "%04d-%02d".format(it.year, it.monthValue) } ?: "",
            )
        }
        return total to rows
    }
}

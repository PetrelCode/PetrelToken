package com.petrel.token.net

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 响应解析。
 *
 * 两个坑记在这里：
 * 1. 余额相关数值在接口里是**字符串**（"1234.56000024"），明细里的 credit 是 double。
 *    统一转 Double 是为了聚合方便，展示时保留两位小数。
 * 2. requestTime 是 "2026-12-06 15:01:00" 这种本地时间字符串，没有时区信息，
 *    按设备时区解析。dayKey / monthKey 直接切字符串，不用再格式化，避免时区漂移。
 */
object CodeBuddyParser {

    data class Bucket(
        val kind: String,
        val name: String,
        val total: Double,
        val used: Double,
        val remain: Double,
    )

    data class Summary(
        val planName: String,
        val isPaidUser: Boolean,
        val totalCredits: Double,
        val buckets: List<Bucket>,
    )

    data class UsageRow(
        val requestId: String,
        val credit: Double,
        val model: String,
        val client: String,
        val subscribeType: String,
        val requestAt: Long,
        val dayKey: String,
        val monthKey: String,
    )

    data class PackageRow(
        val resourceId: String,
        val packageCode: String,
        val packageName: String,
        val grantSource: String,
        val grantReason: String,
        val cycleStartAt: Long,
        val cycleEndAt: Long,
        val total: Double,
        val used: Double,
        val remain: Double,
        val status: Int,
    )

    private val TS: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

    /**
     * 积分包账本。
     *
     * 一定要用 `*Precise` 字段：整数版是截断的（32 vs 32.16），包一多误差就上到几十分。
     * `AccountAttributes` 里的 grantSource/grantReason 说明了这个包怎么来的
     * （每日签到 / 成长计划 / 活动抽奖 / 故障补偿），是"这分值不值得省"的关键依据。
     */
    fun parsePackages(json: String): List<PackageRow> {
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return emptyList()
        if (root.optInt("code", -1) != 0) return emptyList()
        val data = root.optJSONObject("data") ?: return emptyList()
        val arr = data.optJSONArray("Accounts") ?: JSONArray()

        val out = ArrayList<PackageRow>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("ResourceId")
            if (id.isBlank()) continue

            var source = ""
            var reason = ""
            val attrs = o.optJSONArray("AccountAttributes")
            if (attrs != null) {
                for (k in 0 until attrs.length()) {
                    val a = attrs.optJSONObject(k) ?: continue
                    when (a.optString("Key")) {
                        "grantSource" -> source = a.optString("Value")
                        "grantReason" -> reason = a.optString("Value")
                    }
                }
            }

            out += PackageRow(
                resourceId = id,
                packageCode = o.optString("PackageCode"),
                packageName = o.optString("PackageName"),
                grantSource = source,
                grantReason = reason,
                cycleStartAt = epochMillis(o.optString("CycleStartTime")),
                cycleEndAt = epochMillis(o.optString("CycleEndTime")),
                total = o.precise("CycleCapacitySizePrecise", "CycleCapacitySize"),
                used = o.precise("CycleCapacityUsedPrecise", "CycleCapacityUsed"),
                remain = o.precise("CycleCapacityRemainPrecise", "CycleCapacityRemain"),
                status = o.optInt("Status", 0),
            )
        }
        return out
    }

    /** 优先取 Precise 字段，取不到再退回整数版 */
    private fun JSONObject.precise(preciseKey: String, intKey: String): Double {
        val p = optString(preciseKey)
        if (p.isNotBlank()) {
            p.toDoubleOrNull()?.let { return it }
        }
        return num(intKey)
    }

    fun parseSummary(json: String): Summary? {
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return null
        if (root.optInt("code", -1) != 0) return null
        val data = root.optJSONObject("data") ?: return null

        val groups = data.optJSONArray("CreditGroups") ?: JSONArray()
        val buckets = ArrayList<Bucket>(groups.length())
        for (i in 0 until groups.length()) {
            val o = groups.optJSONObject(i) ?: continue
            val kind = o.optString("Kind")
            if (kind.isBlank()) continue
            buckets += Bucket(
                kind = kind,
                name = o.optString("Name", kind),
                total = o.num("CycleTotalCapacity"),
                used = o.num("CycleUsedCapacity"),
                remain = o.num("CycleRemainCapacity"),
            )
        }

        return Summary(
            planName = data.optString("SubscriptionPackageName"),
            isPaidUser = data.optBoolean("IsPaidUser", false),
            totalCredits = data.num("TotalCredits"),
            buckets = buckets,
        )
    }

    /** 返回 (服务端总数, 本页数据) */
    fun parseUsage(json: String): Pair<Int, List<UsageRow>> {
        val root = runCatching { JSONObject(json) }.getOrNull()
            ?: return 0 to emptyList()
        if (root.optInt("code", -1) != 0) return 0 to emptyList()
        val data = root.optJSONObject("data") ?: return 0 to emptyList()

        val total = data.optInt("total", 0)
        val arr = data.optJSONArray("data") ?: JSONArray()
        val rows = ArrayList<UsageRow>(arr.length())

        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("requestId")
            if (id.isBlank()) continue
            val raw = o.optString("requestTime")
            rows += UsageRow(
                requestId = id,
                credit = o.optDouble("credit", 0.0),
                model = o.optString("model"),
                client = o.optString("client"),
                subscribeType = o.optString("subscribeType"),
                requestAt = epochMillis(raw),
                dayKey = raw.take(10),
                monthKey = raw.take(7),
            )
        }
        return total to rows
    }

    private fun epochMillis(text: String): Long = runCatching {
        LocalDateTime.parse(text, TS)
            .atZone(ZoneId.systemDefault())
            .toInstant()
            .toEpochMilli()
    }.getOrDefault(0L)

    /** 接口里数字时而是字符串时而是 number，统一兜住 */
    private fun JSONObject.num(key: String): Double {
        if (!has(key) || isNull(key)) return 0.0
        return when (val v = get(key)) {
            is Number -> v.toDouble()
            else -> v.toString().toDoubleOrNull() ?: 0.0
        }
    }
}

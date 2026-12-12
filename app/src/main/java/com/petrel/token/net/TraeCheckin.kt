package com.petrel.token.net

import android.util.Log
import org.json.JSONObject

/**
 * Trae CN 每日签到。
 *
 * 与 CodeBuddy 的差别（照抄会踩坑的地方）：
 * - 响应是**扁平结构**，没有 `{code, data, requestId}` 信封
 * - 是否已签看 `checked_in`，不是 `did_checked_in`——后者与实际状态不符
 * - 奖励数值只认 `credits`（实测每日 100）；`extra_credits` 和实发对不上，不参与展示
 * - 鉴权沿用 TraeClient 的两段式：Cookie 换 JWT，之后带 `Authorization: Cloud-IDE-JWT`
 *
 * 社区实现里还提到需要稳定的 device_id 与一整套客户端头；本客户端只带
 * Cookie / UA / JWT。若返回 9004 / 9074，就是被设备指纹或用户头拦了，
 * 需要改用 WebView 页面内请求（页面自带这些头）。
 */
object TraeCheckin {

    const val REQ_BODY = "{\"req_source\":1}"

    enum class State { CLAIMED, ALREADY, FAILED }

    data class Outcome(
        val state: State,
        val message: String,
        val summary: String,
        val statusHttp: Int = 0,
        val statusBody: String = "",
        val claimHttp: Int = 0,
        val claimBody: String = "",
        val credits: Int? = null,
    )

    fun run(client: TraeClient): Outcome {
        // 缺 x-user-id 时 claim 必回 9004（"order parameters are incorrect"）。
        // 这个值在 JWT 载荷里，不是 body 参数——换 payload 是没用的。
        // 必须先换到 JWT，否则本地还没有载荷可解析。
        client.ensureToken()
        val uid = client.userId()
        val deviceId = uid?.let { deriveDeviceId(it) }
        val headers = buildMap {
            if (!uid.isNullOrBlank()) {
                put("x-user-id", uid)
                put("X-User-Region", "CN")
            }
            // claim 缺这个头必回 9004（status 不需要）
            if (!deviceId.isNullOrBlank()) put("X-Device-Id", deviceId)
        }
        Log.d(
            "Petrel",
            "trae checkin uid=" + (uid ?: "NONE") + " device=" + (deviceId ?: "NONE")
        )
        if (uid == null || deviceId == null) {
            // 只有取不到标识时才展开载荷结构，平时不留噪音
            Log.d("Petrel", "trae checkin 缺少标识 jwt_keys=" + client.jwtClaimKeys())
        }

        val status = client.post(TraeEndpoints.CHECKIN_STATUS, REQ_BODY, headers)
        val statusJson = runCatching { JSONObject(status.body) }.getOrNull()

        if (status.code !in 200..299 || statusJson == null) {
            return Outcome(
                state = State.FAILED,
                message = "签到状态查询失败（HTTP ${status.code}）",
                summary = buildSummary("FAILED：status 请求异常", status, null, null),
                statusHttp = status.code,
                statusBody = status.body,
            )
        }

        // 状态接口也会用 code 报错（9004 = 用户头/鉴权，9074 = 设备指纹）。
        // HTTP 200 不代表成功，这里先卡住，避免白跑一次 claim。
        val statusErr = errorCode(statusJson)
        if (statusErr != null && statusErr != 0) {
            return Outcome(
                state = State.FAILED,
                message = ("签到状态查询失败：error_code=" + statusErr + " " + msgOf(statusJson)).trim(),
                summary = buildSummary("FAILED：status error_code=" + statusErr, status, null, null),
                statusHttp = status.code,
                statusBody = status.body,
            )
        }

        if (statusJson.optBoolean("checked_in", false)) {
            return Outcome(
                state = State.ALREADY,
                message = "今天已签到，余额无变化",
                summary = buildSummary("ALREADY：今天已签到（checked_in=true）", status, null, null),
                statusHttp = status.code,
                statusBody = status.body,
            )
        }

        // 领取 payload 各客户端实现不同：社区里有 `{"req_source":1}`，也有 `{}`。
        // 实测 `req_source` 会返回 9004（"order parameters are incorrect"），
        // 所以失败时必须换 body 重试——9004 是 HTTP 200 里的业务码，不能只看 HTTP。
        var claimResp: TraeClient.Resp? = null
        var claimJson: JSONObject? = null
        var claimErr: Int? = null
        var claimPayload = REQ_BODY

        for (body in listOf(REQ_BODY, "{}")) {
            val resp = client.post(TraeEndpoints.CHECKIN_CLAIM, body, headers)
            val json = runCatching { JSONObject(resp.body) }.getOrNull()
            val code = errorCode(json)
            claimResp = resp
            claimJson = json
            claimErr = code
            claimPayload = body
            if (resp.code in 200..299 && (code == null || code == 0)) break
        }

        val claim = claimResp ?: throw IllegalStateException("claim 未发出")

        if (claimErr != null && claimErr != 0) {
            return Outcome(
                state = State.FAILED,
                message = ("签到失败：error_code=" + claimErr + " " + msgOf(claimJson)).trim(),
                summary = buildSummary("FAILED：error_code=" + claimErr, status, claim, claimJson, claimPayload),
                statusHttp = status.code,
                statusBody = status.body,
                claimHttp = claim.code,
                claimBody = claim.body,
            )
        }

        if (claim.code !in 200..299 || claimJson == null) {
            return Outcome(
                state = State.FAILED,
                message = "签到领取失败（HTTP ${claim.code}）",
                summary = buildSummary("FAILED：claim 请求异常", status, claim, null, claimPayload),
                statusHttp = status.code,
                statusBody = status.body,
                claimHttp = claim.code,
                claimBody = claim.body,
            )
        }

        // claim 响应没有积分字段，退回状态接口的 credits，供签到记录显示本次领取额
        val credits = creditsOf(claimJson) ?: statusJson?.optInt("credits", -1)?.takeIf { it >= 0 }
        return Outcome(
            state = State.CLAIMED,
            message = claimMessage(credits, statusJson),
            summary = buildSummary("SUCCESS：签到成功", status, claim, claimJson, claimPayload),
            statusHttp = status.code,
            statusBody = status.body,
            claimHttp = claim.code,
            claimBody = claim.body,
            credits = credits,
        )
    }

    /** 只查状态、不领取，供「当前签到状态」列表使用；失败时 checkedIn 为 null */
    data class Status(
        val checkedIn: Boolean?,
        /** 今日奖励额度，展示只认这一个值 */
        val credits: Int?,
        val message: String,
    )

    fun status(client: TraeClient): Status {
        client.ensureToken()
        val uid = client.userId()
        val deviceId = uid?.let { deriveDeviceId(it) }
        val headers = buildMap {
            if (!uid.isNullOrBlank()) {
                put("x-user-id", uid)
                put("X-User-Region", "CN")
            }
            if (!deviceId.isNullOrBlank()) put("X-Device-Id", deviceId)
        }

        val response = client.post(TraeEndpoints.CHECKIN_STATUS, REQ_BODY, headers)
        val json = runCatching { JSONObject(response.body) }.getOrNull()
        if (response.code !in 200..299 || json == null) {
            return Status(null, null, "查询失败（HTTP ${response.code}）")
        }
        val err = errorCode(json)
        if (err != null && err != 0) {
            return Status(null, null, ("查询失败：error_code=$err " + msgOf(json)).trim())
        }
        return Status(
            checkedIn = json.optBoolean("checked_in", false),
            credits = json.optInt("credits", -1).takeIf { it >= 0 },
            message = "",
        )
    }

    private fun buildSummary(
        verdict: String,
        status: TraeClient.Resp,
        claim: TraeClient.Resp?,
        claimJson: JSONObject?,
        claimPayload: String? = null,
    ): String {
        val statusJson = runCatching { JSONObject(status.body) }.getOrNull()
        val sb = StringBuilder()
        sb.append("VERDICT: ").append(verdict).append('\n')
        sb.append('\n')
        sb.append("status: HTTP ").append(status.code).append("  ").append(status.body.take(400)).append('\n')
        sb.append("activity: ").append(activityOf(statusJson)).append('\n')
        if (claim != null) {
            sb.append("claim : HTTP ").append(claim.code).append("  ").append(claim.body.take(400)).append('\n')
            if (!claimPayload.isNullOrBlank()) {
                sb.append("payload: ").append(claimPayload).append('\n')
            }
            creditsOf(claimJson)?.let { sb.append("after: +").append(it).append(" 积分").append('\n') }
        }
        sb.append('\n')
        sb.append("奖励数值以响应里的 credits 为准；extra_credits 与实发不一致，不展示。\n")
        sb.append("若出现 9004 / 9074：鉴权头或设备指纹被拦，改用 WebView 页面内请求。")
        return sb.toString()
    }

    /**
     * 状态接口的展示字段。注意 `did_checked_in` 与实际状态不符
     * （实测 checked_in=true 时它仍是 false），只展示、不参与判定。
     */
    private fun activityOf(json: JSONObject?): String {
        if (json == null) return "无法解析"
        val keys = listOf("checked_in", "did_checked_in", "credits", "extra_credits", "enable")
        val parts = keys.filter { json.has(it) }.map { it + "=" + json.opt(it) }
        return if (parts.isEmpty()) "字段缺失" else parts.joinToString(" · ")
    }

    /**
     * claim 成功时响应只有 `{"code":0,"message":"success"}`，没有积分字段，
     * 所以拿状态接口的 credits 当"今日额度"展示。
     *
     * 不把 extra_credits 加起来：接口会同时返回两份 100，但实际只到账 100，
     * 拼成"100+100"会让人以为领了 200。
     */
    private fun claimMessage(credits: Int?, statusJson: JSONObject?): String {
        if (credits != null) return "签到成功，+$credits 积分"
        val base = statusJson?.optInt("credits", 0) ?: 0
        if (base <= 0) return "签到成功"
        return "签到成功，+$base 积分"
    }

    /**
     * claim 必需的 `X-Device-Id`，社区实测是 15 位数字 / UUID / 64 hex。
     * 这里用账号 ID 的数字部分取后 15 位：同一账号每天稳定，不会因为换设备
     * 导致服务端按设备维度重复记账。
     */
    private fun deriveDeviceId(uid: String): String? {
        val digits = uid.filter { it.isDigit() }
        if (digits.isBlank()) return null
        return if (digits.length >= 15) digits.takeLast(15) else digits.padStart(15, '0')
    }

    private fun errorCode(json: JSONObject?): Int? {
        if (json == null) return null
        for (key in listOf("error_code", "errorCode", "code", "status_code")) {
            if (!json.has(key)) continue
            when (val v = json.opt(key)) {
                is Number -> return v.toInt()
                is String -> v.toIntOrNull()?.let { return it }
            }
        }
        return null
    }

    private fun msgOf(json: JSONObject?): String {
        if (json == null) return ""
        for (key in listOf("msg", "message", "error_msg", "error_message")) {
            val v = json.optString(key)
            if (v.isNotBlank()) return v
        }
        return ""
    }

    private fun creditsOf(json: JSONObject?): Int? {
        if (json == null) return null
        for (key in listOf("credit", "credits", "credit_amount", "reward_credit", "amount", "today_credit")) {
            val v = json.opt(key)
            if (v is Number) return v.toInt()
            if (v is String) v.toIntOrNull()?.let { return it }
        }
        return null
    }
}

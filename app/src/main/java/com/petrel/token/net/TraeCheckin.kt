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

    /** 签到接口必须带 req_source=2；空对象或旧版 req_source=1 会被判参数错误 */
    const val REQ_BODY = "{\"req_source\":2}"
    private const val REQ_BODY_EMPTY = "{}"
    private const val REQ_BODY_LEGACY = "{\"req_source\":1}"

    private val BODY_CANDIDATES = listOf(REQ_BODY, REQ_BODY_EMPTY, REQ_BODY_LEGACY)

    private data class Posted(
        val resp: TraeClient.Resp,
        val json: JSONObject?,
        val err: Int?,
        val payload: String,
    )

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
        val token = client.ensureToken()
        val uid = client.userId()
        if (token.isNullOrBlank() || uid.isNullOrBlank()) {
            val msg = "登录态已过期，请重新登录 Trae"
            return Outcome(
                state = State.FAILED,
                message = msg,
                summary = "VERDICT: FAILED：未取得 JWT / 用户标识（Cookie 可能已过期）\n本次未发送 claim，重新登录后再试。",
            )
        }
        val deviceId = deriveDeviceId(uid)
        val headers = buildMap {
            put("x-user-id", uid)
            put("X-User-Region", "CN")
            // claim 缺这个头必回 9004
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

        val posted = queryStatus(client, headers)
        val status = posted.resp
        val statusJson = posted.json
        val statusErr = posted.err

        if (status.code !in 200..299 || statusJson == null) {
            return Outcome(
                state = State.FAILED,
                message = "签到状态查询失败（HTTP ${status.code}）",
                summary = buildSummary("FAILED：status 请求异常", status, null, null),
                statusHttp = status.code,
                statusBody = status.body,
            )
        }

        // 状态接口也会用 code 报错（9004 = 用户头/鉴权，9074 = 设备指纹/限流）。
        // HTTP 200 不代表成功，这里先卡住，避免白跑一次 claim。
        if (statusErr != null && statusErr != 0) {
            return Outcome(
                state = State.FAILED,
                message = statusFailure(statusErr, msgOf(statusJson)),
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

        // enable=false 表示活动未对该账号开放，此时 claim 必然失败
        if (statusJson.has("enable") && !statusJson.optBoolean("enable", true)) {
            return Outcome(
                state = State.FAILED,
                message = "今日签到活动未开放",
                summary = buildSummary("FAILED：enable=false", status, null, null),
                statusHttp = status.code,
                statusBody = status.body,
            )
        }

        // 领取 payload 各客户端实现不同：当前接口用 `{}`，旧实现用 `{"req_source":1}`。
        // 失败时换 body 重试，避免把业务码（HTTP 200 里的 9004）误当成功。
        var claimResp: TraeClient.Resp? = null
        var claimJson: JSONObject? = null
        var claimErr: Int? = null
        var claimPayload = REQ_BODY

        for (body in BODY_CANDIDATES) {
            val resp = client.postUg(TraeEndpoints.CHECKIN_CLAIM, body, headers)
            val json = runCatching { JSONObject(resp.body) }.getOrNull()
            val code = errorCode(json)
            claimResp = resp
            claimJson = json
            claimErr = code
            claimPayload = body
            if (resp.code in 200..299 && (code == null || code == 0)) break
            // 只有 HTTP 2xx 的业务错误才值得换 body；HTTP 层失败换 body 没意义
            if (resp.code !in 200..299 || json == null) break
        }

        val claim = claimResp ?: throw IllegalStateException("claim 未发出")

        if (claimErr != null && claimErr != 0) {
            // 新版 claim 里 9004 / 9095 可能表示今日已签或设备今日已签，
            // 不能直接判失败：复查一次 status，checked_in=true 就按已签到处理。
            if (claimErr == 9004 || claimErr == 9095) {
                val recheck = runCatching { queryStatus(client, headers) }.getOrNull()
                val reJson = recheck?.json
                if (recheck != null &&
                    recheck.resp.code in 200..299 &&
                    reJson != null &&
                    reJson.optBoolean("checked_in", false)
                ) {
                    return Outcome(
                        state = State.ALREADY,
                        message = "今天已签到，余额无变化",
                        summary = buildSummary(
                            "ALREADY：claim error_code=$claimErr，复查 checked_in=true",
                            status,
                            claim,
                            claimJson,
                            claimPayload,
                        ),
                        statusHttp = status.code,
                        statusBody = status.body,
                        claimHttp = claim.code,
                        claimBody = claim.body,
                    )
                }
            }
            return Outcome(
                state = State.FAILED,
                message = claimFailure(claimErr, msgOf(claimJson)),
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

        // claim 响应没有积分字段时，退回状态接口的 credits，供签到记录显示本次领取额
        val credits = creditsOf(claimJson) ?: creditsOf(statusJson)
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
        val token = client.ensureToken()
        val uid = client.userId()
        if (token.isNullOrBlank() || uid.isNullOrBlank()) {
            return Status(null, null, "登录态已过期，请重新登录 Trae")
        }
        val deviceId = deriveDeviceId(uid)
        val headers = buildMap {
            put("x-user-id", uid)
            put("X-User-Region", "CN")
            if (!deviceId.isNullOrBlank()) put("X-Device-Id", deviceId)
        }

        val posted = queryStatus(client, headers)
        val response = posted.resp
        val json = posted.json
        if (response.code !in 200..299 || json == null) {
            return Status(null, null, "查询失败（HTTP ${response.code}）")
        }
        val err = posted.err
        if (err != null && err != 0) {
            return Status(null, null, statusFailure(err, msgOf(json)))
        }
        if (json.has("enable") && !json.optBoolean("enable", true)) {
            return Status(null, null, "今日签到活动未开放")
        }
        return Status(
            checkedIn = json.optBoolean("checked_in", false),
            credits = creditsOf(json),
            message = "",
        )
    }

    /**
     * 查签到状态，body 先用 `{}`，业务报错时回退旧版 `{"req_source":1}`。
     * HTTP 层失败或响应不是 JSON 时重试 body 没意义，直接返回。
     */
    private fun queryStatus(client: TraeClient, headers: Map<String, String>): Posted {
        var last: Posted? = null
        for (body in BODY_CANDIDATES) {
            val resp = client.postUg(TraeEndpoints.CHECKIN_STATUS, body, headers)
            val json = runCatching { JSONObject(resp.body) }.getOrNull()
            val err = errorCode(json)
            val posted = Posted(resp, json, err, body)
            last = posted
            if (resp.code in 200..299 && json != null && (err == null || err == 0)) return posted
            if (resp.code !in 200..299 || json == null) break
        }
        return last ?: throw IllegalStateException("status 未发出")
    }

    private fun statusFailure(code: Int, msg: String): String = when (code) {
        9004 -> "签到状态查询失败：登录态无效（9004），请重新登录"
        9074 -> "签到状态查询失败：设备校验未通过（9074），请稍后重试"
        else -> ("签到状态查询失败：error_code=" + code + " " + msg).trim()
    }

    private fun claimFailure(code: Int, msg: String): String = when (code) {
        9004 -> "签到失败：设备未通过校验（9004），请重新登录后再试"
        9074 -> "签到失败：设备校验未通过或参与用户太多（9074），请稍后重试"
        9095 -> "签到失败：当前设备今日已签到（9095）"
        else -> ("签到失败：error_code=" + code + " " + msg).trim()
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
        // claim 的积分可能包在 data.points 里，状态接口是顶层 credits
        val sources = listOfNotNull(json, json.optJSONObject("data"))
        for (src in sources) {
            for (key in listOf(
                "credit", "credits", "credit_amount", "reward_credit",
                "amount", "today_credit", "points",
            )) {
                when (val v = src.opt(key)) {
                    is Number -> return v.toInt()
                    is String -> v.toIntOrNull()?.let { return it }
                }
            }
        }
        return null
    }
}

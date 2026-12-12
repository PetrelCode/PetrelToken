package com.petrel.token.net

import org.json.JSONObject

/**
 * CodeBuddy / WorkBuddy 每日签到（Buddy 加油站）。
 *
 * 两次实测都确认 `/v2` 接口是**纯 Cookie 鉴权**：
 * - 2026-12-06 CodeBuddy 页面内请求（probe://checkin-summary），token=NONE，claim 仍是 code=0；
 * - 2026-12-08 WorkBuddy 原生请求（workbuddy-checkin://claim），同一份 Cookie 直接 code=0、+100。
 * 两个域的活动是同一个账号级状态（连签天数连续累加，一边签过另一边就是 10001），
 * 所以这里不走 WebView、也不带 Bearer，和同步共用同一份 CredentialStore Cookie。
 *
 * 判定只看响应体 `code`：0 = 领取成功，10001 = 今天已签到。
 * 网关会用 HTTP 400 包装业务码，状态接口的 `today_checked_in` 也不可靠，
 * 因此状态接口只做记录、是否已签只认 claim 的 code。
 */
object CodeBuddyCheckin {

    const val STATUS_PATH = "/v2/billing/meter/checkin-activity-status"
    const val CLAIM_PATH = "/v2/billing/meter/daily-checkin"

    /** 两个接口都只要空对象，页面里也是这么发的 */
    const val REQ_BODY = "{}"

    enum class State { CLAIMED, ALREADY, FAILED }

    data class Outcome(
        val state: State,
        val message: String,
        val statusHttp: Int,
        val statusBody: String,
        val claimHttp: Int,
        val claimBody: String,
        val credits: Int? = null,
        val streak: Int? = null,
    )

    fun run(client: CodeBuddyClient): Outcome {
        val (statusHttp, statusBody) = client.postRaw(STATUS_PATH, REQ_BODY)
        return claim(client, statusHttp, statusBody)
    }

    /**
     * 只领取、不查状态。
     *
     * 自动签到走这条路：claim 本身就是幂等的（已签返回 10001），
     * 状态接口只对人工排查有用，多打一次只是白白增加后台耗时。
     */
    fun claim(
        client: CodeBuddyClient,
        statusHttp: Int = 0,
        statusBody: String = "",
    ): Outcome {
        val (claimHttp, claimBody) = client.postRaw(CLAIM_PATH, REQ_BODY)

        val claimJson = runCatching { JSONObject(claimBody) }.getOrNull()
        val data = claimJson?.optJSONObject("data")
        val code = codeOf(claimJson)
        val credits = data?.optInt("credit", -1)?.takeIf { it >= 0 }
        val streak = data?.optInt("streak_days", 0)?.takeIf { it > 0 }
        val msg = msgOf(claimJson)

        val base = Outcome(
            state = State.FAILED,
            message = "",
            statusHttp = statusHttp,
            statusBody = statusBody,
            claimHttp = claimHttp,
            claimBody = claimBody,
            credits = credits,
            streak = streak,
        )

        return when {
            code == 0 -> base.copy(
                state = State.CLAIMED,
                message = buildString {
                    append("签到成功")
                    if (credits != null && credits > 0) append("，+$credits 积分")
                    if (streak != null) append("，连签 $streak 天")
                },
            )

            code == 10001 -> base.copy(
                state = State.ALREADY,
                message = "今天已签到，余额无变化",
            )

            else -> base.copy(
                message = if (msg.isNotBlank()) {
                    "签到失败：$msg"
                } else {
                    "签到失败（HTTP $claimHttp，code=${code?.toString() ?: "?"}）"
                },
            )
        }
    }

    /** 状态接口的展示数据；`error` 非空表示没查到 */
    data class Snapshot(
        val active: Boolean,
        val checkedIn: Boolean,
        val streak: Int?,
        val todayCredit: Int?,
        val dailyCredit: Int?,
        val error: String? = null,
    )

    /**
     * 只查状态，不领取，供「当前签到状态」列表使用。
     *
     * `today_checked_in` 在同一次页面会话里可能给旧快照，这里只做展示；
     * 刚签过的账号由 UI 侧用 claim 的结果覆盖。
     */
    fun snapshot(client: CodeBuddyClient): Snapshot {
        val (http, body) = client.postRaw(STATUS_PATH, REQ_BODY)
        val json = runCatching { JSONObject(body) }.getOrNull()
        val code = codeOf(json)
        val data = json?.optJSONObject("data")

        if (http !in 200..299 || code != 0 || data == null) {
            return Snapshot(
                active = false,
                checkedIn = false,
                streak = null,
                todayCredit = null,
                dailyCredit = null,
                error = if (http !in 200..299) {
                    "查询失败（HTTP $http）"
                } else {
                    "查询失败（code=${code?.toString() ?: "?"}）"
                },
            )
        }

        return Snapshot(
            active = data.optBoolean("active", true),
            checkedIn = data.optBoolean("today_checked_in", false),
            streak = data.optInt("streak_days", 0).takeIf { it > 0 },
            todayCredit = data.optInt("today_credit", -1).takeIf { it >= 0 },
            dailyCredit = data.optInt("daily_credit", -1).takeIf { it >= 0 },
        )
    }

    /** 业务码可能在 code / error_code 里，404 的 error_msg 没有 code */
    private fun codeOf(json: JSONObject?): Int? {
        if (json == null) return null
        for (key in listOf("code", "error_code", "status_code")) {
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
        val data = json.optJSONObject("data")
        for (text in listOf(json.optString("msg"), data?.optString("msg").orEmpty(), json.optString("error_description"))) {
            if (text.isNotBlank()) return text
        }
        return ""
    }
}

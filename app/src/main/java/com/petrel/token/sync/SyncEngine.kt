package com.petrel.token.sync

import android.content.Context
import android.util.Log
import androidx.room.withTransaction
import com.petrel.token.data.AccountEntity
import com.petrel.token.data.AccountStore
import com.petrel.token.data.AppDatabase
import com.petrel.token.data.BalanceBucketEntity
import com.petrel.token.data.CreditPackageEntity
import com.petrel.token.data.LoginAccountEntity
import com.petrel.token.data.Providers
import com.petrel.token.data.SyncLogEntity
import com.petrel.token.data.UsageEventEntity
import com.petrel.token.net.BillingEndpoints
import com.petrel.token.net.CodeBuddyClient
import com.petrel.token.net.CodeBuddyParser
import com.petrel.token.net.CredentialStore
import com.petrel.token.net.TraeClient
import com.petrel.token.net.TraeEndpoints
import com.petrel.token.net.TraeParser
import com.petrel.token.net.codeBuddyUserAgent
import com.petrel.token.net.endpointsOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 同步引擎：余额 + 积分包 + 用量明细，全量落本地库。
 *
 * 按账号工作：每个账号有自己的凭据（CredentialStore）和 id，
 * 库里所有表都以 accountId 为键，因此多账号天然隔离。
 *
 * 设计取舍：
 * - 不做"余额差分"算日用量。积分包有 30 天滚动过期，余额下降不等于消费，
 *   差分会把过期算成消费。日/月用量一律从明细聚合。
 * - 明细按 (accountId, requestId) 幂等写入（IGNORE），重复同步不会重复计数。
 * - 分页用 pageSize=1000，实测服务端不钳制，一次可拿全量；仍保留翻页循环兜底。
 */
class SyncEngine(context: Context) {

    private val appContext = context.applicationContext
    private val db = AppDatabase.get(appContext)

    data class Stats(
        val buckets: Int,
        val packages: Int,
        val expiring7d: Double,
        val totalCredits: Double,
        val fetched: Int,
        val newEvents: Int,
        val totalEvents: Int,
        val earliest: String?,
        /** 本次清理掉的超期明细行数 */
        val purged: Int = 0,
    )

    suspend fun syncAccount(accountId: String): Stats = withContext(Dispatchers.IO) {
        val login = db.logins().get(accountId)
            ?: throw IllegalStateException("账号不存在，可能已被删除")
        val cookie = CredentialStore.credential(appContext, accountId)
        if (cookie.isNullOrBlank()) throw IllegalStateException("登录态已失效，请重新登录")

        // 会话和 UA 绑定：粘贴登录的账号必须用保存时那串浏览器 UA
        val ua = codeBuddyUserAgent(appContext, accountId)

        // 昵称/手机号是可选增强，失败不影响同步
        runCatching { AccountStore.refreshProfile(appContext, login, cookie, ua) }

        val now = System.currentTimeMillis()
        try {
            val stats = if (Providers.isCodeBuddyFamily(login.provider)) {
                syncCodeBuddyFamily(login, cookie, now, ua)
            } else {
                syncTrae(login, cookie, now)
            }
            db.syncLogs().insert(
                SyncLogEntity(
                    ts = now,
                    ok = true,
                    message = "${login.nickname}：余额 ${stats.buckets} 桶 / 明细 拉取 ${stats.fetched} " +
                        "新增 ${stats.newEvents} 共 ${stats.totalEvents}"
                )
            )
            Log.d(
                TAG,
                "SYNC ${login.nickname} ok buckets=${stats.buckets} pkgs=${stats.packages} " +
                    "exp7d=${stats.expiring7d} credits=${stats.totalCredits} " +
                    "fetched=${stats.fetched} new=${stats.newEvents} total=${stats.totalEvents}"
            )
            stats
        } catch (e: Exception) {
            val msg = e.message ?: e.javaClass.simpleName
            db.syncLogs().insert(SyncLogEntity(ts = now, ok = false, message = "${login.nickname}：$msg"))
            Log.w(TAG, "SYNC ${login.nickname} fail: $msg")
            throw e
        }
    }

    /**
     * 签到之后补一次余额：签到发生在 WebView 里，界面上未必选着那个账号，
     * 所以按产品把所有账号都刷一遍（数量很少，串行即可）。
     */
    suspend fun syncProvider(provider: String): Int = withContext(Dispatchers.IO) {
        db.logins().all()
            .filter { it.provider == provider }
            .count { login -> runCatching { syncAccount(login.id) }.isSuccess }
    }

    /* ---------- CodeBuddy / WorkBuddy ---------- */

    /**
     * 两个产品接口形状一致，只是域和白名单不同，共用一条流水线。
     */
    private suspend fun syncCodeBuddyFamily(
        login: LoginAccountEntity,
        cookie: String,
        now: Long,
        ua: String,
    ): Stats {
        val endpoints: BillingEndpoints = endpointsOf(login.provider)
        val packageCodes =
            if (login.provider == Providers.WORKBUDDY) WORKBUDDY_PACKAGE_CODES else PACKAGE_CODES
        val client = CodeBuddyClient(ua, endpoints.origin, cookie)
        val accountId = login.id

        // ---- 1. 余额 ----
        val summaryJson = client.post(endpoints.summary, "{}")
        val summary = CodeBuddyParser.parseSummary(summaryJson)
            ?: throw IllegalStateException("余额接口返回异常：${summaryJson.take(120)}")

        db.accounts().upsert(
            AccountEntity(
                id = accountId,
                provider = login.provider,
                displayName = login.nickname,
                planName = summary.planName,
                isPaidUser = summary.isPaidUser,
                totalCredits = summary.totalCredits,
                lastSyncAt = now,
                lastSyncOk = true,
                lastSyncMessage = "",
            )
        )

        val buckets = summary.buckets.map {
            BalanceBucketEntity(
                accountId = accountId,
                kind = it.kind,
                name = it.name,
                total = it.total,
                used = it.used,
                remain = it.remain,
                updatedAt = now,
            )
        }
        db.buckets().upsertAll(buckets)
        db.buckets().pruneOthers(accountId, buckets.map { it.kind })

        // ---- 2. 积分包账本 ----
        val packageBody = JSONObject().apply {
            put("PageNumber", 1)
            put("PageSize", 200)
            put("Status", JSONArray(listOf(0, 3)))
            put("IsDisplayTotalInfo", true)
            put("OnlyValidPeriod", true)
            put("PackageCodes", JSONArray(packageCodes))
        }.toString()

        val packageRows = CodeBuddyParser.parsePackages(client.post(endpoints.packages, packageBody))
        if (packageRows.isNotEmpty()) {
            db.packages().upsertAll(
                packageRows.map {
                    CreditPackageEntity(
                        resourceId = it.resourceId,
                        accountId = accountId,
                        packageCode = it.packageCode,
                        packageName = it.packageName,
                        grantSource = it.grantSource,
                        grantReason = it.grantReason,
                        cycleStartAt = it.cycleStartAt,
                        cycleEndAt = it.cycleEndAt,
                        total = it.total,
                        used = it.used,
                        remain = it.remain,
                        status = it.status,
                    )
                }
            )
        }

        // ---- 3. 用量明细 ----
        // 服务端对超长查询区间会直接返回空（实测跨 400 天返回 total=0），
        // 所以按自然月分段查，每个窗口都很小，顺带天然对齐"月度用量"的口径。
        val months = monthsNeeded()
        val collected = fetchUsageByMonth(accountId, client, endpoints, months)

        val insertedIds = db.usage().insertAll(collected.values.toList())
        val newEvents = insertedIds.count { it != -1L }

        // 清理线跟拉取窗口对齐：只删"这次没拉到"的数据。
        val purged = db.usage().deleteBefore(accountId, oldestFetchedMonthStart(months))

        val deadline = System.currentTimeMillis() + 7L * 24 * 3600 * 1000
        val expiring7d = packageRows
            .filter { it.status == 0 && it.remain > 0 && it.cycleEndAt in 1..deadline }
            .sumOf { it.remain }

        return Stats(
            buckets = buckets.size,
            packages = packageRows.size,
            expiring7d = expiring7d,
            totalCredits = summary.totalCredits,
            fetched = collected.size,
            newEvents = newEvents,
            totalEvents = db.usage().count(accountId),
            earliest = db.usage().earliestDay(accountId),
            purged = purged,
        )
    }

    /** 逐月拉取并合并，requestId 去重 */
    private suspend fun fetchUsageByMonth(
        accountId: String,
        client: CodeBuddyClient,
        endpoints: BillingEndpoints,
        monthsBack: Int,
    ): LinkedHashMap<String, UsageEventEntity> {
        val now = LocalDateTime.now()
        val collected = LinkedHashMap<String, UsageEventEntity>()

        for (back in 0 until monthsBack) {
            val monthStart = now.toLocalDate().withDayOfMonth(1).minusMonths(back.toLong())
            val start = monthStart.atStartOfDay()
            val monthEnd = monthStart.plusMonths(1).atStartOfDay().minusSeconds(1)
            val end = if (monthEnd.isAfter(now)) now else monthEnd

            var pageNum = 1
            var got = 0
            var total = Int.MAX_VALUE

            while (pageNum <= MAX_PAGES_PER_MONTH && got < total) {
                val body = JSONObject().apply {
                    put("startTime", start.format(TS))
                    put("endTime", end.format(TS))
                    put("pageNum", pageNum)
                    put("pageSize", PAGE_SIZE)
                }.toString()

                val (serverTotal, rows) = CodeBuddyParser.parseUsage(
                    client.post(endpoints.usage, body)
                )
                total = serverTotal
                if (rows.isEmpty()) break

                rows.forEach { r ->
                    collected[r.requestId] = UsageEventEntity(
                        requestId = r.requestId,
                        accountId = accountId,
                        requestAt = r.requestAt,
                        dayKey = r.dayKey,
                        monthKey = r.monthKey,
                        credit = r.credit,
                        model = r.model,
                        client = r.client,
                        subscribeType = r.subscribeType,
                    )
                }
                got += rows.size
                pageNum++
            }
        }
        return collected
    }

    /* ---------- Trae ---------- */

    /**
     * Trae 同步：权益接口就是余额接口，一次请求拿全（余额 + 积分包 + 过期时间）。
     */
    private suspend fun syncTrae(
        login: LoginAccountEntity,
        cookie: String,
        now: Long,
    ): Stats {
        val accountId = login.id
        val client = TraeClient(cookie)
        val body = "{\"require_usage\":true,\"full_data\":true}"
        val ent = TraeParser.parseEntitlements(client.post(TraeEndpoints.ENTITLEMENTS, body).body)
            ?: throw IllegalStateException("权益接口返回异常")

        // 每个包的消耗在 usage.credits_amount 里，直接读真实值。
        db.accounts().upsert(
            AccountEntity(
                id = accountId,
                provider = Providers.TRAE,
                displayName = login.nickname,
                planName = "免费版",
                isPaidUser = false,
                totalCredits = ent.totalBalance,
                lastSyncAt = now,
                lastSyncOk = true,
                lastSyncMessage = "",
            )
        )

        val packages = ent.packs.map { pack ->
            val used = pack.used.coerceIn(0.0, pack.limit)
            CreditPackageEntity(
                resourceId = pack.resourceId,
                accountId = accountId,
                packageCode = pack.name,
                packageName = pack.name,
                grantSource = "",
                grantReason = pack.group,
                cycleStartAt = pack.startAt,
                cycleEndAt = pack.expireAt,
                total = pack.limit,
                used = used,
                remain = (pack.limit - used).coerceAtLeast(0.0),
                status = if (pack.expireAt > now) 0 else 3,
            )
        }
        db.packages().upsertAll(packages)
        // 接口返回的是全量账本，本地多出来的（换过号/串过数据留下的）要清掉；
        // 返回为空时不动，避免接口异常把已有数据清空
        if (packages.isNotEmpty()) db.packages().pruneOthers(accountId, packages.map { it.resourceId })

        // 按来源分组当余额桶，复用现有的「积分构成」展示
        val buckets = packages
            .groupBy { it.grantReason }
            .map { (group, list) ->
                BalanceBucketEntity(
                    accountId = accountId,
                    kind = group,
                    name = group,
                    total = list.sumOf { it.total },
                    used = list.sumOf { it.used },
                    remain = list.sumOf { it.remain },
                    updatedAt = now,
                )
            }
        db.buckets().upsertAll(buckets)
        db.buckets().pruneOthers(accountId, buckets.map { it.kind })

        // ---- 会话级用量明细（新接口，逐日拉取）----
        val usageEnd = LocalDate.now()
        val usageStart = traeUsageStartDate(usageEnd)
        val usageFetched = fetchTraeUsage(accountId, client, usageStart, usageEnd)
        val existingIds = db.usage().ids(accountId).toSet()
        // 整批替换，避免旧接口留下的同会话记录挡住新数据、或跨天会话金额变化后不更新
        db.withTransaction {
            db.usage().deleteByAccount(accountId)
            db.usage().insertAll(usageFetched.values.toList())
        }
        val newEvents = usageFetched.keys.count { it !in existingIds }
        val purged = existingIds.count { it !in usageFetched }

        val expiring7d = packages
            .filter { it.status == 0 && it.remain > 0 && it.cycleEndAt in 1..(now + 7 * DAY_MS) }
            .sumOf { it.remain }

        return Stats(
            buckets = buckets.size,
            packages = packages.size,
            expiring7d = expiring7d,
            totalCredits = ent.totalBalance,
            fetched = usageFetched.size,
            newEvents = newEvents,
            totalEvents = db.usage().count(accountId),
            earliest = db.usage().earliestDay(accountId),
            purged = purged,
        )
    }

    /**
     * Trae 用量明细（新接口 query_user_usage_primary）。
     *
     * 2026-12 起官网改用这套接口：按日期范围返回会话级用量，同一会话跨天时，
     * 查询区间不同返回的 usage_amount 也不同（各区间求和与 query_user_usage_window 完全一致），
     * 所以按天逐个查询，才能拿到每天的准确拆分；旧接口 query_user_usage_group_by_session 已滞后。
     *
     * 单页上限 20 条，翻页用响应里的 next_cursor 回传请求体 cursor。
     * 任意一天失败就整体失败（抛异常），让上层保留旧数据，避免半截数据把日历清空。
     */
    private suspend fun fetchTraeUsage(
        accountId: String,
        client: TraeClient,
        startDate: LocalDate,
        endDate: LocalDate,
    ): LinkedHashMap<String, UsageEventEntity> {
        val days = generateSequence(startDate) { it.plusDays(1) }
            .takeWhile { !it.isAfter(endDate) }
            .toList()
        val semaphore = Semaphore(TRAE_USAGE_CONCURRENCY)
        val perDay = coroutineScope {
            days.map { date ->
                async(Dispatchers.IO) {
                    semaphore.withPermit { fetchTraeUsageDay(accountId, client, date) }
                }
            }.awaitAll()
        }
        val collected = LinkedHashMap<String, UsageEventEntity>()
        perDay.forEach { rows -> rows.forEach { collected[it.requestId] = it } }
        return collected
    }

    private suspend fun fetchTraeUsageDay(
        accountId: String,
        client: TraeClient,
        date: LocalDate,
    ): List<UsageEventEntity> {
        val dayText = date.toString()
        val zone = ZoneId.systemDefault()
        val out = ArrayList<UsageEventEntity>()
        var cursor = ""
        var page = 0
        while (page < TRAE_MAX_PAGES_PER_DAY) {
            val body = JSONObject().apply {
                put("start_date", dayText)
                put("end_date", dayText)
                put("sort_order", "desc")
                put("page_size", TRAE_PAGE_SIZE)
                if (cursor.isNotBlank()) put("cursor", cursor)
            }.toString()

            val data = TraeParser.parseUsagePrimary(postTraeUsage(client, body))
            data.rows.forEach { r ->
                val requestAt = if (r.requestAt > 0) r.requestAt
                else date.atStartOfDay(zone).toInstant().toEpochMilli()
                out += UsageEventEntity(
                    // 同一会话跨天会出现在多天结果里，拼上日期作主键避免互相覆盖
                    requestId = "$dayText:${r.requestId}",
                    accountId = accountId,
                    requestAt = requestAt,
                    dayKey = dayText,
                    monthKey = dayText.take(7),
                    credit = r.credit,
                    model = r.model,
                    client = "Trae",
                    subscribeType = "",
                )
            }
            page++
            if (!data.hasMore || data.nextCursor.isBlank() || data.nextCursor == cursor) break
            cursor = data.nextCursor
        }
        return out
    }

    /** 单日用量请求，带简单重试；最终失败抛异常让整次同步回滚 */
    private suspend fun postTraeUsage(client: TraeClient, body: String): String {
        var lastCode = -1
        repeat(3) { attempt ->
            val resp = client.post(TraeEndpoints.USAGE_PRIMARY, body)
            if (resp.code == 200) return resp.body
            lastCode = resp.code
            Log.w(TAG, "trae usage primary 被拒 HTTP ${resp.code}（第 ${attempt + 1} 次）")
            if (attempt < 2) delay(300L * (attempt + 1))
        }
        throw IllegalStateException("Trae 用量接口返回异常（HTTP $lastCode）")
    }

    companion object {
        private const val TAG = "Petrel"
        private const val DAY_MS = 24L * 3600 * 1000

        private const val TRAE_WINDOW_DAYS = 30L

        /** 新接口 page_size 上限 20，再大直接 400 */
        private const val TRAE_PAGE_SIZE = 20

        /** 同一天最多翻几页（200 个会话） */
        private const val TRAE_MAX_PAGES_PER_DAY = 10

        /** 逐日拉取的并发度，利用 OkHttp 同域连接但不过度压接口 */
        private const val TRAE_USAGE_CONCURRENCY = 4

        /**
         * 应用只需要最近一个月的数据：
         * 平时只拉当月；但月初 7 天内"近 7 日均"会跨到上个月，多补一个月。
         */
        private fun monthsNeeded(): Int = if (LocalDate.now().dayOfMonth <= 7) 2 else 1

        /** 这次会拉取的最早一个月的 1 号 0 点，早于它的明细可以删掉 */
        private fun oldestFetchedMonthStart(months: Int): Long =
            LocalDate.now()
                .withDayOfMonth(1)
                .minusMonths((months - 1).toLong())
                .atStartOfDay(java.time.ZoneId.systemDefault())
                .toInstant()
                .toEpochMilli()

        /** 覆盖最近 30 天 + 当月 1 号（用量日历按整月展示） */
        private fun traeUsageStartDate(today: LocalDate): LocalDate =
            minOf(today.minusDays(TRAE_WINDOW_DAYS - 1), today.withDayOfMonth(1))

        private const val PAGE_SIZE = 1000
        private const val MAX_PAGES_PER_MONTH = 5

        private val TS: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

        /**
         * WorkBuddy 的免费/赠送包白名单。
         * 取自 workbuddy.cn 页面自己的真实请求（2026-12-07 抓包），
         * 与下面 CodeBuddy 那份不共用 —— 两个产品各维护一份，别合并。
         */
        private val WORKBUDDY_PACKAGE_CODES = listOf(
            "TCACA_code_007_nzdH5h4Nl0",
            "TCACA_code_008_cfWoLwvjU4",
            "TCACA_code_028_NtpWi0jzXs",
            "TCACA_code_029_6wCGEWquYy",
            "TCACA_code_030_BjSt89qTvr",
        )

        /**
         * 积分包类型白名单。接口是"只查你给的类型"，漏掉就静默少数据，
         * 这份列表取自页面自己的真实请求（2026-12-06 抓包），新增套餐时需同步更新。
         */
        private val PACKAGE_CODES = listOf(
            "TCACA_code_002_AkiJS3ZHF5",
            "TCACA_code_007_nzdH5h4Nl0",
            "TCACA_code_008_cfWoLwvjU4",
            "TCACA_code_009_0XmEQc2xOf",
            "TCACA_code_023_4xbGhMrE6q",
            "TCACA_code_026_BaESVICNoi",
            "TCACA_code_027_0FCGVA6vSa",
            "TCACA_code_028_NtpWi0jzXs",
            "TCACA_code_029_6wCGEWquYy",
            "TCACA_code_030_BjSt89qTvr",
            "TCACA_code_038_OhvqZtiPKr",
            "TCACA_code_043_6oIkxT7Z0S",
            "TCACA_code_044_JRZ9sYCgua",
            "TCACA_code_045_JuyAXGlovx",
            "TCACA_code_046_LfNpbzEa5X",
        )
    }
}

package com.petrel.token.ui

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.petrel.token.data.AppDatabase
import com.petrel.token.data.ClientDayAgg
import com.petrel.token.data.HourAgg
import com.petrel.token.data.LoginAccountEntity
import com.petrel.token.data.ModelAgg
import com.petrel.token.data.RangeTotals
import com.petrel.token.sync.SyncEngine
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** 数据页的时间范围。快捷项按"含今天"计算，自定义项两端都含。 */
sealed interface DataRange {
    data object Today : DataRange
    data object Last7 : DataRange
    data object Last30 : DataRange
    data class Custom(val start: LocalDate, val end: LocalDate) : DataRange
}

/** 模型一行 */
data class ModelRow(
    val name: String,
    val credits: Double,
    val requests: Int,
    /** 积分占比 */
    val creditShare: Float,
    /** 请求占比 */
    val requestShare: Float,
)

/** 使用端方块 */
data class ClientRow(
    val client: String,
    val share: Float,
    val requests: Int,
    val credits: Double,
    val peakDay: String,
    val peakCredits: Double,
)

data class DataUiState(
    val credits: Double = 0.0,
    val requests: Int = 0,
    val days: Int = 30,
    /** 与上一个等长区间相比的变化率，上一区间没有数据时为 null */
    val delta: Double? = null,
    val label: String = "",
    val models: List<ModelRow> = emptyList(),
    val clients: List<ClientRow> = emptyList(),
    val hours: List<Double> = List(24) { 0.0 },
    val peakHour: Int = -1,
    /** 有请求但没扣积分的模型数量（免费/预览模型），列表按积分排所以不展开 */
    val zeroModels: Int = 0,
    val zeroRequests: Int = 0,
    /** 20–22 时占全天的比例 */
    val eveningShare: Double = 0.0,
)

/** 自定义区间的上限：一次最多看 90 天 */
const val MAX_RANGE_DAYS = 90

private const val DAY_MS = 86_400_000L

@OptIn(ExperimentalCoroutinesApi::class)
class DataViewModel(app: Application) : AndroidViewModel(app) {

    private val db = AppDatabase.get(app)
    private val engine = SyncEngine(app)

    val logins: StateFlow<List<LoginAccountEntity>> = db.logins().observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val current: StateFlow<String> = AccountSelection.current

    private val activeId = combine(logins, current) { all, id ->
        if (all.any { it.id == id }) id else all.firstOrNull()?.id.orEmpty()
    }

    private val rangeFlow = MutableStateFlow<DataRange>(DataRange.Last30)
    val range: StateFlow<DataRange> = rangeFlow

    private data class Query(val id: String, val from: Long, val to: Long, val days: Int)

    private val query: Flow<Query> = combine(activeId, rangeFlow) { id, spec ->
        val (from, to) = spec.window()
        Query(id, from, to, ((to - from) / DAY_MS).toInt().coerceAtLeast(1))
    }

    private val totals = query.flatMapLatest { q ->
        if (q.id.isBlank()) flowOf(RangeTotals(0.0, 0))
        else db.usage().observeRangeTotals(q.id, q.from, q.to)
    }

    private val prevTotals = query.flatMapLatest { q ->
        if (q.id.isBlank()) flowOf(RangeTotals(0.0, 0))
        else db.usage().observeRangeTotals(q.id, q.from - (q.to - q.from), q.from)
    }

    private val modelAgg = query.flatMapLatest { q ->
        if (q.id.isBlank()) flowOf(emptyList())
        else db.usage().observeModelAgg(q.id, q.from, q.to)
    }

    private val clientAgg = query.flatMapLatest { q ->
        if (q.id.isBlank()) flowOf(emptyList())
        else db.usage().observeClientDayAgg(q.id, q.from, q.to)
    }

    private val hourAgg = query.flatMapLatest { q ->
        if (q.id.isBlank()) flowOf(emptyList())
        else db.usage().observeHourAgg(q.id, q.from, q.to)
    }

    private data class Base(val query: Query, val totals: RangeTotals, val prev: RangeTotals)

    val state: StateFlow<DataUiState> = combine(
        combine(query, totals, prevTotals) { q, t, p -> Base(q, t, p) },
        modelAgg,
        clientAgg,
        hourAgg
    ) { base, models, clients, hours ->
        build(base, models, clients, hours)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DataUiState())

    /* ---------- 自定义区间弹层 ---------- */

    var sheetOpen by mutableStateOf(false)
        private set

    /** 模型用量按哪种口径排：false = 按积分，true = 按请求。放在 VM 里，切页签回来不会重置 */
    var modelByRequests by mutableStateOf(false)
        private set
    var draftStart by mutableStateOf<LocalDate?>(null)
        private set
    var draftEnd by mutableStateOf<LocalDate?>(null)
        private set

    /** 弹层里显示的那个月 */
    var windowMonth by mutableStateOf(YearMonth.now().minusMonths(1))
        private set

    fun select(accountId: String) {
        AccountSelection.current.value = accountId
    }

    /** 下拉刷新进行中：驱动顶部的转圈，不做页面骨架 */
    var syncing by mutableStateOf(false)
        private set

    /**
     * 下拉刷新。
     *
     * 页面上的数字全部来自 Room 的 Flow，重新拉一遍平台数据后聚合会自动重算，
     * 所以这里只需要触发同步，不需要手动重查。失败只发一条全局轻提示，
     * 已显示的数据保持不动。
     */
    fun refresh() {
        if (syncing) return
        val id = logins.value.firstOrNull { it.id == current.value }?.id
            ?: logins.value.firstOrNull()?.id.orEmpty()
        if (id.isBlank()) return
        viewModelScope.launch {
            syncing = true
            runCatching { engine.syncAccount(id) }.onFailure { e ->
                AppToast.show(
                    "同步失败：" + (e.message?.takeIf { it.isNotBlank() } ?: "可稍后再试")
                )
            }
            syncing = false
        }
    }

    fun toggleModelMetric() {
        modelByRequests = !modelByRequests
    }

    fun selectRange(spec: DataRange) {
        if (spec is DataRange.Custom) return
        rangeFlow.value = spec
    }

    fun openSheet() {
        val today = LocalDate.now()
        when (val r = rangeFlow.value) {
            is DataRange.Custom -> {
                draftStart = r.start
                draftEnd = r.end
                // 只显示一个月，落在结束日期所在月，打开就能看到终点
                windowMonth = YearMonth.from(r.end)
            }

            else -> {
                val start = today.minusDays(29)
                draftStart = start
                draftEnd = today
                windowMonth = YearMonth.from(today)
            }
        }
        sheetOpen = true
    }

    fun closeSheet() {
        sheetOpen = false
    }

    /**
     * 选日期的规则：
     * - 没开始，或两端都已存在 → 重新开始选
     * - 只选了开始，且新日期更早 → 以新日期作为开始
     * - 只选了开始，且新日期不早于它 → 作为结束，超过 90 天就截断
     */
    fun pickDay(day: LocalDate) {
        if (day > LocalDate.now()) return
        val start = draftStart
        val end = draftEnd
        when {
            start == null || end != null -> {
                draftStart = day
                draftEnd = null
            }

            day < start -> {
                draftStart = day
                draftEnd = null
            }

            else -> {
                draftEnd = minOf(day, start.plusDays((MAX_RANGE_DAYS - 1).toLong()))
            }
        }
    }

    fun applyDraft() {
        val start = draftStart ?: return
        val end = draftEnd ?: return
        rangeFlow.value = DataRange.Custom(start, end)
        sheetOpen = false
    }

    /** 左右翻月：最多停在当前月，往左留两年 */
    fun shiftWindow(months: Int) {
        val min = YearMonth.now().minusMonths(23)
        val max = YearMonth.now()
        windowMonth = windowMonth.plusMonths(months.toLong()).coerceIn(min, max)
    }

    /* ---------- 聚合 ---------- */

    private fun build(
        base: Base,
        modelAgg: List<ModelAgg>,
        clientAgg: List<ClientDayAgg>,
        hourAgg: List<HourAgg>,
    ): DataUiState {
        val credits = base.totals.credits
        val requests = base.totals.requests

        val zeroModels = modelAgg.filter { it.credits <= 0 }
        // 两种排序都在这里给齐，切换时不用重新查库
        val models = modelAgg.take(12).map { m ->
            ModelRow(
                name = m.model.ifBlank { "未知模型" },
                credits = m.credits,
                requests = m.requests,
                creditShare = if (credits > 0) (m.credits / credits).toFloat() else 0f,
                requestShare = if (requests > 0) m.requests.toFloat() / requests else 0f,
            )
        }

        val clients = clientAgg
            .groupBy { it.client.ifBlank { "未知端" } }
            .map { (name, rows) ->
                val requestsOfClient = rows.sumOf { it.requests }
                val peak = rows.maxByOrNull { it.credits }
                ClientRow(
                    client = name,
                    share = if (requests > 0) requestsOfClient.toFloat() / requests else 0f,
                    requests = requestsOfClient,
                    credits = rows.sumOf { it.credits },
                    peakDay = peak?.dayKey.orEmpty(),
                    peakCredits = peak?.credits ?: 0.0,
                )
            }
            .sortedByDescending { it.requests }

        val hours = DoubleArray(24)
        hourAgg.forEach { if (it.hour in 0..23) hours[it.hour] = it.credits }
        val totalHours = hours.sum()
        val peak = if (totalHours > 0) hours.indices.maxByOrNull { hours[it] } ?: -1 else -1
        val evening = if (totalHours > 0) (hours[20] + hours[21] + hours[22]) / totalHours else 0.0

        // from/to 是本地零点换算出来的毫秒，用系统时区还原成日期
        val fromDate = java.time.Instant.ofEpochMilli(base.query.from)
            .atZone(ZoneId.systemDefault()).toLocalDate()
        val toDate = java.time.Instant.ofEpochMilli(base.query.to - 1)
            .atZone(ZoneId.systemDefault()).toLocalDate()

        return DataUiState(
            credits = credits,
            requests = requests,
            days = base.query.days,
            delta = if (base.prev.credits > 0) credits / base.prev.credits - 1 else null,
            label = "%s – %s".format(fromDate.mmdd(), toDate.mmdd()),
            models = models,
            clients = clients,
            hours = hours.toList(),
            peakHour = peak,
            eveningShare = evening,
            zeroModels = zeroModels.size,
            zeroRequests = zeroModels.sumOf { it.requests },
        )
    }
}

private fun DataRange.window(): Pair<Long, Long> {
    val zone = ZoneId.systemDefault()
    val today = LocalDate.now()
    val (start, endInclusive) = when (this) {
        DataRange.Today -> today to today
        DataRange.Last7 -> today.minusDays(6) to today
        DataRange.Last30 -> today.minusDays(29) to today
        is DataRange.Custom -> start to end
    }
    return start.atStartOfDay(zone).toInstant().toEpochMilli() to
        endInclusive.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
}

internal fun LocalDate.mmdd(): String = "%02d.%02d".format(monthValue, dayOfMonth)

internal fun LocalDate.ymd(): String = "%04d.%02d.%02d".format(year, monthValue, dayOfMonth)

internal fun LocalDate.weekdayZh(): String =
    arrayOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")[dayOfWeek.value - 1]

internal fun daysBetweenInclusive(start: LocalDate, end: LocalDate): Long =
    ChronoUnit.DAYS.between(start, end) + 1

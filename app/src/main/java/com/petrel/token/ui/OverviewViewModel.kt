package com.petrel.token.ui

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.petrel.token.data.AccountEntity
import com.petrel.token.data.AppDatabase
import com.petrel.token.data.BalanceBucketEntity
import com.petrel.token.data.CreditPackageEntity
import com.petrel.token.data.DailyAgg
import com.petrel.token.data.LoginAccountEntity
import com.petrel.token.data.MonthlyAgg
import com.petrel.token.sync.SyncEngine
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate

/** 同步结果：概览页浮窗据此决定状态文案、数字和左侧图标 */
sealed class SyncFeedback {
    data class Success(
        val credits: Double,
        val newEvents: Int,
        val totalEvents: Int,
        val provider: String = "",
        val account: String = "",
    ) : SyncFeedback()

    data class Failure(
        val reason: String,
        val provider: String = "",
        val account: String = "",
    ) : SyncFeedback()

    object NoAccount : SyncFeedback()
}

@OptIn(ExperimentalCoroutinesApi::class)
class OverviewViewModel(app: Application) : AndroidViewModel(app) {

    private val db = AppDatabase.get(app)
    private val engine = SyncEngine(app)

    /** 所有已添加的账号，用于顶部切换 */
    val logins: StateFlow<List<LoginAccountEntity>> = db.logins().observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val provider: StateFlow<String> = AccountSelection.current

    val login: StateFlow<LoginAccountEntity?> = combine(logins, provider) { all, id ->
        all.firstOrNull { it.id == id } ?: all.firstOrNull()
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val activeId = combine(logins, provider) { all, id ->
        if (all.any { it.id == id }) id else all.firstOrNull()?.id.orEmpty()
    }

    val account: StateFlow<AccountEntity?> = activeId
        .flatMapLatest { id -> if (id.isBlank()) flowOf(null) else db.accounts().observe(id) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val buckets: StateFlow<List<BalanceBucketEntity>> = activeId
        .flatMapLatest { id -> if (id.isBlank()) flowOf(emptyList()) else db.buckets().observe(id) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val daily: StateFlow<List<DailyAgg>> = activeId
        .flatMapLatest { id -> if (id.isBlank()) flowOf(emptyList()) else db.usage().observeDaily(id, 30) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val monthly: StateFlow<List<MonthlyAgg>> = activeId
        .flatMapLatest { id -> if (id.isBlank()) flowOf(emptyList()) else db.usage().observeMonthly(id) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** 上限放宽到 200，让"显示全部"能真的显示全部 */
    val packages: StateFlow<List<CreditPackageEntity>> = activeId
        .flatMapLatest { id ->
            if (id.isBlank()) flowOf(emptyList())
            else db.packages().observeActive(id, System.currentTimeMillis(), 200)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** 当月逐日用量（热力日历） */
    private val currentMonth: String = LocalDate.now().toString().take(7)

    val monthDays: StateFlow<List<DailyAgg>> = activeId
        .flatMapLatest { id ->
            if (id.isBlank()) flowOf(emptyList())
            else db.usage().observeMonthDays(id, currentMonth)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    var syncing by mutableStateOf(false)
        private set

    var feedback by mutableStateOf<SyncFeedback?>(null)
        private set

    init {
        // 账号列表到位后补一个默认选中，避免首屏空着
        viewModelScope.launch {
            logins.collect { all ->
                val id = provider.value
                if (all.isNotEmpty() && all.none { it.id == id }) {
                    AccountSelection.current.value = all.first().id
                }
            }
        }
    }

    fun select(accountId: String) {
        AccountSelection.current.value = accountId
    }

    /** 浮窗展示过就把结果清掉，避免切页签时重放旧反馈 */
    fun clearFeedback() {
        feedback = null
    }

    fun sync() {
        if (syncing) return
        val id = provider.value.ifBlank { logins.value.firstOrNull()?.id.orEmpty() }
        if (id.isBlank()) {
            feedback = SyncFeedback.NoAccount
            return
        }
        val login = logins.value.firstOrNull { it.id == id }
        val providerId = login?.provider.orEmpty()
        val accountName = login?.nickname.orEmpty()
        viewModelScope.launch {
            syncing = true
            feedback = null
            feedback = runCatching { engine.syncAccount(id) }
                .fold(
                    onSuccess = {
                        SyncFeedback.Success(
                            credits = it.totalCredits,
                            newEvents = it.newEvents,
                            totalEvents = it.totalEvents,
                            provider = providerId,
                            account = accountName,
                        )
                    },
                    onFailure = {
                        SyncFeedback.Failure(
                            reason = it.message?.takeIf { s -> s.isNotBlank() }
                                ?: "本机数据未更新，可再点一次同步。",
                            provider = providerId,
                            account = accountName,
                        )
                    },
                )
            syncing = false
        }
    }
}

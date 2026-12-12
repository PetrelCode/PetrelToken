package com.petrel.token.ui

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.petrel.token.data.AccountEntity
import com.petrel.token.data.AccountStore
import com.petrel.token.data.AppDatabase
import com.petrel.token.data.LoginAccountEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ProfileViewModel(app: Application) : AndroidViewModel(app) {

    private val db = AppDatabase.get(app)

    /** 账号清单（账号信息本身，不随清缓存消失） */
    val accounts: StateFlow<List<LoginAccountEntity>> = db.logins().observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** 每个账号的余额快照，用来在行里显示"体验版 · 1234.56" */
    val stats: StateFlow<List<AccountEntity>> = db.accounts().observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** 本地库占用字节数，「清除缓存」入口展示 */
    private val _cacheBytes = MutableStateFlow(0L)
    val cacheBytes: StateFlow<Long> = _cacheBytes

    /** 全库用量条数，弹窗里写清楚会清掉多少 */
    private val _usageCount = MutableStateFlow(0)
    val usageCount: StateFlow<Int> = _usageCount

    init {
        refreshCacheStats()
    }

    /** 进入「我的」或清理完之后重新量一次 */
    fun refreshCacheStats() {
        viewModelScope.launch {
            val app = getApplication<Application>()
            _cacheBytes.value = runCatching { AccountStore.localDataBytes(app) }.getOrDefault(0L)
            _usageCount.value = withContext(Dispatchers.IO) {
                runCatching { AppDatabase.get(app).usage().countAll() }.getOrDefault(0)
            }
        }
    }

    var busy by mutableStateOf(false)
        private set

    var message by mutableStateOf<String?>(null)
        private set

    fun clearMessage() {
        message = null
    }

    fun delete(accountId: String) {
        if (busy) return
        viewModelScope.launch {
            busy = true
            val name = accounts.value.firstOrNull { it.id == accountId }?.nickname ?: "账号"
            runCatching { AccountStore.delete(getApplication(), accountId) }
                .onSuccess {
                    if (AccountSelection.current.value == accountId) {
                        AccountSelection.current.value = ""
                    }
                    message = "已删除 $name，本地数据一并清空"
                }
                .onFailure { message = "删除失败：${it.message}" }
            busy = false
        }
    }

    fun clearCache() {
        if (busy) return
        viewModelScope.launch {
            busy = true
            val cleared = withContext(Dispatchers.IO) {
                runCatching { AccountStore.clearCache(getApplication()) }
            }
            refreshCacheStats()
            message = cleared.fold(
                onSuccess = { "已清除 ${it.usage} 条用量明细，账号保留" },
                onFailure = { "清除失败：${it.message}" }
            )
            busy = false
        }
    }
}

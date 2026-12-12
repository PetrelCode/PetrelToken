package com.petrel.token.ui

import kotlinx.coroutines.flow.MutableStateFlow

/**
 * 当前在看的账号 id。
 *
 * 概览页（切换、同步）和「我的」页（删除、清缓存）都要改它，
 * 所以放在一个进程级的单例里，而不是各自持有 ViewModel。
 * 空串表示还没选过 —— 概览页会在账号列表加载后自动选第一个。
 */
object AccountSelection {
    val current = MutableStateFlow("")
}

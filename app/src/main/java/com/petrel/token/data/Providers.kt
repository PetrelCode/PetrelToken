package com.petrel.token.data

/**
 * 账号分类。
 *
 * CodeBuddy 与 WorkBuddy 归一类（同一个产品家族、同一个计费体系、同一套 /billing 接口），
 * Trae 单独一类（不同接口、不同凭据形态）。「我的」页就按这两类分组。
 */
object Providers {
    const val CODEBUDDY = "CODEBUDDY"
    const val WORKBUDDY = "WORKBUDDY"
    const val TRAE = "TRAE"

    /** 页面上的分组标题 */
    const val GROUP_CODEBUDDY = "CodeBuddy / WorkBuddy"
    const val GROUP_TRAE = "Trae"

    fun label(provider: String): String = when (provider) {
        WORKBUDDY -> "WorkBuddy"
        TRAE -> "Trae"
        else -> "CodeBuddy"
    }

    /** 是否属于 CodeBuddy/WorkBuddy 家族：决定用哪套接口与包白名单 */
    fun isCodeBuddyFamily(provider: String): Boolean =
        provider == CODEBUDDY || provider == WORKBUDDY

    /** 可以添加账号的分类顺序 */
    val groups = listOf(GROUP_CODEBUDDY, GROUP_TRAE)

    fun groupOf(provider: String): String =
        if (isCodeBuddyFamily(provider)) GROUP_CODEBUDDY else GROUP_TRAE

    /**
     * 两个产品是否共用同一套账号标识，决定加账号时要不要互相判重。
     *
     * CodeBuddy 与 WorkBuddy 是同一个 ID 体系（同一个 UID 就是同一个人），
     * 所以两边要互相校验；Trae 用自己的 UserID，只在 Trae 内部比较。
     */
    fun sameAccountSpace(a: String, b: String): Boolean =
        if (isCodeBuddyFamily(a) && isCodeBuddyFamily(b)) true else a == b

    /** 某个分类下允许添加哪些产品 */
    fun providersIn(group: String): List<String> =
        if (group == GROUP_TRAE) listOf(TRAE) else listOf(CODEBUDDY, WORKBUDDY)

    /**
     * 账号 id：域内唯一即可，不依赖 uin（服务端只在积分包明细里给 uin，
     * 首次同步前拿不到，所以用产品 + 时间戳，任何阶段都稳定）。
     */
    fun newAccountId(provider: String): String =
        provider.lowercase() + ":" + System.currentTimeMillis().toString(36)
}

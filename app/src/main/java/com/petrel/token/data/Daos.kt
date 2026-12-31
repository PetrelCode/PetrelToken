package com.petrel.token.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface LoginAccountDao {

    /** 「我的」页与概览页都靠它列出账号 */
    @Query("SELECT * FROM login_account ORDER BY createdAt ASC")
    fun observeAll(): Flow<List<LoginAccountEntity>>

    @Query("SELECT * FROM login_account ORDER BY createdAt ASC")
    suspend fun all(): List<LoginAccountEntity>

    @Query("SELECT * FROM login_account WHERE id = :id")
    suspend fun get(id: String): LoginAccountEntity?

    @Query("SELECT COUNT(*) FROM login_account WHERE provider = :provider")
    suspend fun countByProvider(provider: String): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: LoginAccountEntity)

    @Query("DELETE FROM login_account WHERE id = :id")
    suspend fun delete(id: String)

    @Query("DELETE FROM login_account")
    suspend fun clearAll()
}

@Dao
interface AccountDao {

    /** 「我的」页需要一次性拿到所有账号的余额快照 */
    @Query("SELECT * FROM account")
    fun observeAll(): Flow<List<AccountEntity>>

    @Query("SELECT * FROM account WHERE id = :id")
    fun observe(id: String): Flow<AccountEntity?>

    @Query("SELECT * FROM account WHERE id = :id")
    suspend fun get(id: String): AccountEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(account: AccountEntity)

    @Query("DELETE FROM account WHERE id = :id")
    suspend fun delete(id: String)

    @Query("DELETE FROM account")
    suspend fun clearAll()
}

@Dao
interface BucketDao {

    @Query("SELECT * FROM balance_bucket WHERE accountId = :accountId ORDER BY kind")
    fun observe(accountId: String): Flow<List<BalanceBucketEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<BalanceBucketEntity>)

    /** 接口可能不再返回某个 Kind，把残留的清掉，避免展示过期桶 */
    @Query("DELETE FROM balance_bucket WHERE accountId = :accountId AND kind NOT IN (:kinds)")
    suspend fun pruneOthers(accountId: String, kinds: List<String>)

    @Query("DELETE FROM balance_bucket WHERE accountId = :accountId")
    suspend fun deleteByAccount(accountId: String)

    @Query("DELETE FROM balance_bucket")
    suspend fun clearAll()
}

@Dao
interface UsageDao {

    /** IGNORE：重复拉取同一批数据不会重复计数，也不会覆盖已有行 */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(items: List<UsageEventEntity>): List<Long>

    @Query("SELECT COUNT(*) FROM usage_event WHERE accountId = :accountId")
    suspend fun count(accountId: String): Int

    /** 已有明细 id，替换后用于统计新增/清理条数 */
    @Query("SELECT requestId FROM usage_event WHERE accountId = :accountId")
    suspend fun ids(accountId: String): List<String>

    /** 「清除缓存」弹窗里要写清楚会清掉多少条 */
    @Query("SELECT COUNT(*) FROM usage_event")
    suspend fun countAll(): Int

    @Query("SELECT MIN(dayKey) FROM usage_event WHERE accountId = :accountId")
    suspend fun earliestDay(accountId: String): String?

    @Query(
        """
        SELECT dayKey AS dayKey, SUM(credit) AS credits, COUNT(*) AS requests
        FROM usage_event WHERE accountId = :accountId
        GROUP BY dayKey ORDER BY dayKey DESC LIMIT :limit
        """
    )
    fun observeDaily(accountId: String, limit: Int): Flow<List<DailyAgg>>

    @Query(
        """
        SELECT monthKey AS monthKey, SUM(credit) AS credits, COUNT(*) AS requests
        FROM usage_event WHERE accountId = :accountId
        GROUP BY monthKey ORDER BY monthKey DESC
        """
    )
    fun observeMonthly(accountId: String): Flow<List<MonthlyAgg>>

    /** 当月逐日用量，供热力日历用 */
    @Query(
        """
        SELECT dayKey AS dayKey, SUM(credit) AS credits, COUNT(*) AS requests
        FROM usage_event WHERE accountId = :accountId AND monthKey = :monthKey
        GROUP BY dayKey
        """
    )
    fun observeMonthDays(accountId: String, monthKey: String): Flow<List<DailyAgg>>

    /** 清理超出保留期的明细，返回删除行数 */
    @Query("DELETE FROM usage_event WHERE accountId = :accountId AND requestAt < :before")
    suspend fun deleteBefore(accountId: String, before: Long): Int

    /* ---------- 数据页 ---------- */

    @Query(
        """
        SELECT COALESCE(SUM(credit), 0) AS credits, COUNT(*) AS requests
        FROM usage_event WHERE accountId = :accountId AND requestAt >= :from AND requestAt < :to
        """
    )
    fun observeRangeTotals(accountId: String, from: Long, to: Long): Flow<RangeTotals>

    @Query(
        """
        SELECT model AS model, SUM(credit) AS credits, COUNT(*) AS requests
        FROM usage_event WHERE accountId = :accountId AND requestAt >= :from AND requestAt < :to
        GROUP BY model ORDER BY credits DESC
        """
    )
    fun observeModelAgg(accountId: String, from: Long, to: Long): Flow<List<ModelAgg>>

    @Query(
        """
        SELECT client AS client, dayKey AS dayKey, SUM(credit) AS credits, COUNT(*) AS requests
        FROM usage_event WHERE accountId = :accountId AND requestAt >= :from AND requestAt < :to
        GROUP BY client, dayKey
        """
    )
    fun observeClientDayAgg(accountId: String, from: Long, to: Long): Flow<List<ClientDayAgg>>

    /** requestAt 是毫秒，先除 1000 再按设备时区取小时 */
    @Query(
        """
        SELECT CAST(strftime('%H', requestAt / 1000, 'unixepoch', 'localtime') AS INTEGER) AS hour,
               SUM(credit) AS credits, COUNT(*) AS requests
        FROM usage_event WHERE accountId = :accountId AND requestAt >= :from AND requestAt < :to
        GROUP BY hour ORDER BY hour
        """
    )
    fun observeHourAgg(accountId: String, from: Long, to: Long): Flow<List<HourAgg>>

    @Query("DELETE FROM usage_event WHERE accountId = :accountId")
    suspend fun deleteByAccount(accountId: String): Int

    @Query("DELETE FROM usage_event")
    suspend fun clearAll(): Int
}

@Dao
interface PackageDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<CreditPackageEntity>)

    /**
     * 有效且还有余量的包，按到期时间升序 —— 这就是真实的花钱顺序。
     *
     * 必须带 cycleEndAt > now：status 是同步那一刻写的，包在两次同步之间到期后
     * 状态不会自己变，只靠 status 过滤会把已过期的包一直显示出来。
     */
    @Query(
        """
        SELECT * FROM credit_package
        WHERE accountId = :accountId AND status = 0 AND remain > 0 AND cycleEndAt > :now
        ORDER BY cycleEndAt ASC LIMIT :limit
        """
    )
    fun observeActive(accountId: String, now: Long, limit: Int): Flow<List<CreditPackageEntity>>

    @Query(
        """
        SELECT COALESCE(SUM(remain), 0) FROM credit_package
        WHERE accountId = :accountId AND status = 0 AND remain > 0
        """
    )
    fun observeActiveTotal(accountId: String): Flow<Double>

    /** 数据页/提醒用：所有账号里即将到期且还有余量的包，不按账号过滤 */
    @Query(
        """
        SELECT * FROM credit_package
        WHERE status = 0 AND remain > 0 AND cycleEndAt BETWEEN :now AND :until
        ORDER BY cycleEndAt ASC
        """
    )
    suspend fun expiringSoon(now: Long, until: Long): List<CreditPackageEntity>

    @Query("DELETE FROM credit_package WHERE accountId = :accountId")
    suspend fun deleteByAccount(accountId: String)

    /**
     * 权益接口每次返回的都是该账号的全量账本，本地多出来的包要清掉：
     * 否则历史遗留（例如换过登录态、串过号）的包会一直挂在这个账号下面。
     */
    @Query("DELETE FROM credit_package WHERE accountId = :accountId AND resourceId NOT IN (:resourceIds)")
    suspend fun pruneOthers(accountId: String, resourceIds: List<String>)

    @Query("DELETE FROM credit_package")
    suspend fun clearAll()
}

@Dao
interface SyncLogDao {

    @Insert
    suspend fun insert(log: SyncLogEntity)

    @Query("SELECT * FROM sync_log ORDER BY ts DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<SyncLogEntity>>

    @Query("DELETE FROM sync_log")
    suspend fun clearAll()
}

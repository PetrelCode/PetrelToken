package com.petrel.token.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        LoginAccountEntity::class,
        AccountEntity::class,
        BalanceBucketEntity::class,
        UsageEventEntity::class,
        CreditPackageEntity::class,
        SyncLogEntity::class,
    ],
    // v3：usage_event 主键改成 (accountId, requestId)，v2 及以前会把两个产品的明细算成重复
    // v4：credit_package 主键改成 (accountId, resourceId)，否则后同步的产品会抢走另一个的积分包行
    // v5：新增 login_account（多账号），凭据仍不进库
    // v6：login_account 增加 phone（服务端昵称/手机号），有迁移，老数据不丢
    // v7：login_account 增加 avatarUrl（服务端头像），有迁移
    // v8：login_account 增加 uid（平台账号唯一标识，用于判重），有迁移
    version = 8,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {

    abstract fun logins(): LoginAccountDao
    abstract fun accounts(): AccountDao
    abstract fun buckets(): BucketDao
    abstract fun usage(): UsageDao
    abstract fun packages(): PackageDao
    abstract fun syncLogs(): SyncLogDao

    companion object {
        @Volatile
        private var instance: AppDatabase? = null

        /**
         * 只加了一列，写迁移比清库划算 —— 账号是用户手动加的，丢了要重新登录。
         */
        private val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE login_account ADD COLUMN phone TEXT NOT NULL DEFAULT ''")
            }
        }

        private val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE login_account ADD COLUMN avatarUrl TEXT NOT NULL DEFAULT ''")
            }
        }

        private val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE login_account ADD COLUMN uid TEXT NOT NULL DEFAULT ''")
            }
        }

        fun get(context: Context): AppDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "petrel-token.db"
                )
                    .addMigrations(MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8)
                    // 其余版本间没有迁移：本地库只是云端数据的缓存，丢了大不了重同步一次
                    .fallbackToDestructiveMigration()
                    .build().also { instance = it }
            }
    }
}

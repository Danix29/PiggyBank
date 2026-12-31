package io.github.danix29.piggybank.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Delete
import androidx.room.ExperimentalRoomApi
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Update
import androidx.room.Upsert
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import io.github.danix29.piggybank.core.Category
import io.github.danix29.piggybank.core.Source
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.time.YearMonth
import java.time.ZoneId
import java.util.concurrent.TimeUnit

data class PartSource(val movementId: Long, val source: Source)

data class RefundedTotal(val id: Long, val total: Long)

/** When the notices of each app last arrived, and how many there have been. */
data class SourceActivity(val source: Source, val lastAt: Long, val total: Int)

data class AccountTotal(val accountId: String, val total: Long)

data class CategoryTotal(val category: Category, val total: Long)

@Dao
interface PiggyDao {
    @Insert suspend fun addNotice(notice: NoticeEntity): Long
    @Update suspend fun updateNotice(notice: NoticeEntity)
    @Query("SELECT * FROM notice WHERE id = :id") suspend fun notice(id: Long): NoticeEntity?
    @Query("SELECT * FROM notice WHERE notifKey = :key") suspend fun noticesByKey(key: String): List<NoticeEntity>
    @Query("SELECT id FROM notice WHERE status = 'PENDING' ORDER BY originAt, id") suspend fun pendingNotices(): List<Long>
    @Query("SELECT EXISTS(SELECT 1 FROM notice WHERE status = 'PENDING')") suspend fun hasPendingNotices(): Boolean
    @Query("SELECT * FROM notice WHERE status IN ('UNRECOGNIZED', 'IGNORED') ORDER BY originAt DESC LIMIT 200")
    fun observeUnread(): Flow<List<NoticeEntity>>
    @Query("UPDATE notice SET status = 'IGNORED' WHERE id = :id") suspend fun dismissNotice(id: Long)
    @Query("SELECT id FROM notice WHERE movementId = :movementId") suspend fun noticeIdsOf(movementId: Long): List<Long>
    @Query("UPDATE notice SET movementId = :movementId WHERE id IN (:ids)") suspend fun relinkNotices(ids: List<Long>, movementId: Long)
    @Query("UPDATE notice SET status = :status WHERE id = :id") suspend fun setNoticeStatus(id: Long, status: NoticeStatus)
    @Query("UPDATE notice SET movementId = :to WHERE movementId = :from") suspend fun moveNotices(from: Long, to: Long?)
    @Query("DELETE FROM notice WHERE status IN ('DONE', 'IGNORED') AND originAt < :before") suspend fun purgeNotices(before: Long): Int
    @Query("UPDATE notice SET movementId = NULL") suspend fun unlinkNotices()
    @Query("SELECT COUNT(*) FROM notice") suspend fun countNotices(): Int
    @Query("SELECT COUNT(*) FROM movement") suspend fun countMovements(): Int

    @Insert suspend fun addMovement(movement: MovementEntity): Long
    @Insert suspend fun addMovements(movements: List<MovementEntity>)
    @Update suspend fun updateMovement(movement: MovementEntity)
    @Update suspend fun updateMovements(movements: List<MovementEntity>)
    @Delete suspend fun deleteMovement(movement: MovementEntity)
    @Query("SELECT * FROM movement WHERE id = :id") suspend fun movement(id: Long): MovementEntity?
    @Query("SELECT * FROM movement WHERE uid IN (:uids)") suspend fun movementsByUid(uids: List<String>): List<MovementEntity>
    @Query("SELECT * FROM movement WHERE at BETWEEN :from AND :to AND reviewOf IS NULL AND imported = 0 AND provisional = 0")
    suspend fun matchable(from: Long, to: Long): List<MovementEntity>
    @Query("SELECT * FROM movement WHERE reviewOf = :id") suspend fun reviewsOf(id: Long): List<MovementEntity>
    @Query("SELECT * FROM movement") suspend fun movements(): List<MovementEntity>
    @Query("SELECT * FROM movement WHERE concept LIKE '% cuenta %*%'") suspend fun movementsNamingAnAccount(): List<MovementEntity>
    @Query("SELECT * FROM movement WHERE amountMinor < 0 AND at BETWEEN :from AND :to AND reviewOf IS NULL AND provisional = 0 AND currency = 'EUR'")
    suspend fun purchasesBetween(from: Long, to: Long): List<MovementEntity>
    @Query("SELECT * FROM movement WHERE amountMinor > 0 AND kind = 'CARD' AND refundOf IS NULL AND categoryByUser = 0 AND reviewOf IS NULL AND needsCheck = 0 AND provisional = 0 AND transferId IS NULL")
    suspend fun looseCardRefunds(): List<MovementEntity>
    @Query("SELECT refundOf AS id, SUM(amountMinor) AS total FROM movement WHERE refundOf IS NOT NULL GROUP BY refundOf")
    suspend fun refundedTotals(): List<RefundedTotal>
    @Query("SELECT * FROM movement WHERE provisional = 1 AND accountId = :accountId AND at BETWEEN :from AND :to")
    suspend fun holds(accountId: String, from: Long, to: Long): List<MovementEntity>
    @Query("SELECT * FROM movement WHERE receipt IS NOT NULL") suspend fun withReceipts(): List<MovementEntity>
    @Query("SELECT * FROM movement ORDER BY at DESC, id DESC") fun observeMovements(): Flow<List<MovementEntity>>

    @Query("SELECT * FROM split") fun observeSplits(): Flow<List<SplitEntity>>
    @Query("SELECT * FROM split") suspend fun allSplits(): List<SplitEntity>
    @Query("SELECT * FROM split WHERE movementId = :id") suspend fun splitsOf(id: Long): List<SplitEntity>
    @Insert suspend fun addSplits(all: List<SplitEntity>)
    @Query("DELETE FROM split WHERE movementId = :id") suspend fun deleteSplitsOf(id: Long)
    @Query("DELETE FROM split") suspend fun clearSplits()
    @Query("SELECT * FROM movement_tag") fun observeTags(): Flow<List<MovementTagEntity>>
    @Query("SELECT * FROM movement_tag") suspend fun allTags(): List<MovementTagEntity>
    @Query("SELECT * FROM movement_tag WHERE movementId = :id") suspend fun tagsOf(id: Long): List<MovementTagEntity>
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun addTags(all: List<MovementTagEntity>)
    @Query("DELETE FROM movement_tag WHERE movementId = :id") suspend fun deleteTagsOf(id: Long)
    @Query("DELETE FROM movement_tag") suspend fun clearTags()
    @Query("SELECT * FROM reading_template ORDER BY id") suspend fun templates(): List<ReadingTemplateEntity>
    @Insert suspend fun addTemplate(template: ReadingTemplateEntity): Long
    @Query("DELETE FROM reading_template") suspend fun clearTemplates()
    @Query("DELETE FROM reading_template WHERE id = :id") suspend fun deleteTemplate(id: Long)
    @Insert suspend fun restoreTemplates(all: List<ReadingTemplateEntity>)
    @Query("UPDATE notice SET status = 'PENDING' WHERE status = 'UNRECOGNIZED' AND source = :source") suspend fun requeueUnrecognized(source: Source)
    @Query("SELECT source, MAX(at) AS lastAt, COUNT(*) AS total FROM part GROUP BY source") suspend fun partsBySource(): List<SourceActivity>

    @Insert suspend fun addPart(part: PartEntity)
    @Update suspend fun updatePart(part: PartEntity)
    @Query("SELECT * FROM part WHERE movementId = :id ORDER BY at, id") suspend fun parts(id: Long): List<PartEntity>
    @Query("SELECT * FROM part WHERE movementId IN (:ids)") suspend fun partsOf(ids: List<Long>): List<PartEntity>
    @Query("SELECT movementId, source FROM part") fun observePartSources(): Flow<List<PartSource>>
    @Query("DELETE FROM part WHERE movementId = :id") suspend fun deleteParts(id: Long)

    @Query("SELECT * FROM account") suspend fun accounts(): List<AccountEntity>
    @Query("SELECT * FROM account") fun observeAccounts(): Flow<List<AccountEntity>>
    @Upsert suspend fun putAccount(account: AccountEntity)
    @Query("DELETE FROM account WHERE id = :id") suspend fun deleteAccount(id: String)
    @Query("SELECT * FROM movement WHERE accountId = :id") suspend fun movementsOfAccount(id: String): List<MovementEntity>
    @Query("SELECT * FROM movement WHERE importBatch = :batch") suspend fun movementsOfBatch(batch: String): List<MovementEntity>
    @Query("DELETE FROM recurring WHERE accountId = :id") suspend fun deleteRecurringOfAccount(id: String)

    /** Same rule as [balances], without loading the history. */
    @Query(
        """SELECT a.id AS accountId, a.openingMinor + COALESCE((
               SELECT SUM(m.amountMinor) FROM movement m WHERE m.accountId = a.id AND m.at > a.openingAt
               AND m.reviewOf IS NULL AND m.needsCheck = 0 AND m.provisional = 0 AND m.currency = 'EUR' AND m.imported = 0), 0) AS total
           FROM account a WHERE a.openingMinor IS NOT NULL""",
    )
    suspend fun accountTotals(): List<AccountTotal>

    /** Same rule as the monthly summary: a card refund reduces what was spent. */
    @Query(
        """SELECT category, -SUM(total) AS total FROM (
             SELECT m.category AS category, m.amountMinor AS total FROM movement m
             WHERE m.at >= :from AND m.at < :until AND m.reviewOf IS NULL AND m.needsCheck = 0 AND m.provisional = 0 AND m.excluded = 0
               AND m.currency = 'EUR' AND m.transferId IS NULL AND m.category NOT IN (:internal)
               AND (m.amountMinor < 0 OR (m.kind = 'CARD' AND m.amountMinor > 0))
               AND NOT EXISTS (SELECT 1 FROM split s WHERE s.movementId = m.id)
             UNION ALL
             SELECT s.category AS category, s.amountMinor AS total FROM split s JOIN movement m ON m.id = s.movementId
             WHERE m.at >= :from AND m.at < :until AND m.reviewOf IS NULL AND m.needsCheck = 0 AND m.provisional = 0 AND m.excluded = 0
               AND m.currency = 'EUR' AND m.transferId IS NULL AND m.category NOT IN (:internal) AND s.category NOT IN (:internal)
               AND (m.amountMinor < 0 OR (m.kind = 'CARD' AND m.amountMinor > 0))
           ) GROUP BY category""",
    )
    suspend fun categoryTotals(from: Long, until: Long, internal: List<Category>): List<CategoryTotal>

    @Query("SELECT * FROM rule") suspend fun rules(): List<RuleEntity>
    @Query("SELECT * FROM custom_category ORDER BY name COLLATE NOCASE") suspend fun customCategories(): List<CustomCategoryEntity>
    @Query("SELECT * FROM custom_category ORDER BY name COLLATE NOCASE") fun observeCustomCategories(): Flow<List<CustomCategoryEntity>>
    @Insert suspend fun addCustomCategory(category: CustomCategoryEntity): Long
    @Update suspend fun updateCustomCategory(category: CustomCategoryEntity)
    @Query("DELETE FROM custom_category WHERE id = :id") suspend fun deleteCustomCategory(id: Long)
    @Query("DELETE FROM custom_category") suspend fun clearCustomCategories()
    @Insert suspend fun restoreCustomCategories(all: List<CustomCategoryEntity>)
    @Query("SELECT * FROM advanced_rule ORDER BY id") suspend fun advancedRules(): List<AdvancedRuleEntity>
    @Query("SELECT * FROM advanced_rule ORDER BY id") fun observeAdvancedRules(): Flow<List<AdvancedRuleEntity>>
    @Insert suspend fun addAdvancedRule(rule: AdvancedRuleEntity): Long
    @Query("DELETE FROM advanced_rule WHERE id = :id") suspend fun deleteAdvancedRule(id: Long)
    @Query("DELETE FROM advanced_rule") suspend fun clearAdvancedRules()
    @Insert suspend fun restoreAdvancedRules(all: List<AdvancedRuleEntity>)
    @Query("SELECT * FROM shop_name") suspend fun shopNames(): List<ShopNameEntity>
    @Query("SELECT * FROM shop_name") fun observeShopNames(): Flow<List<ShopNameEntity>>
    @Upsert suspend fun putShopName(name: ShopNameEntity)
    @Query("DELETE FROM shop_name WHERE merchantKey = :key") suspend fun deleteShopName(key: String)
    @Query("DELETE FROM shop_name") suspend fun clearShopNames()
    @Insert suspend fun restoreShopNames(all: List<ShopNameEntity>)
    @Query("SELECT * FROM app_setting") suspend fun settings(): List<SettingEntity>
    @Query("SELECT * FROM app_setting") fun observeSettings(): Flow<List<SettingEntity>>
    @Upsert suspend fun putSetting(setting: SettingEntity)
    @Query("DELETE FROM app_setting WHERE `key` = :key") suspend fun deleteSetting(key: String)
    @Query("DELETE FROM app_setting") suspend fun clearSettings()
    @Insert suspend fun restoreSettings(all: List<SettingEntity>)
    @Query("SELECT * FROM goal ORDER BY id") suspend fun goals(): List<GoalEntity>
    @Query("SELECT * FROM goal ORDER BY id") fun observeGoals(): Flow<List<GoalEntity>>
    @Query("SELECT * FROM goal WHERE id = :id") suspend fun goal(id: Long): GoalEntity?
    @Upsert suspend fun putGoal(item: GoalEntity): Long
    @Query("DELETE FROM goal WHERE id = :id") suspend fun deleteGoal(id: Long)
    @Query("DELETE FROM goal") suspend fun clearGoals()
    @Insert suspend fun restoreGoals(all: List<GoalEntity>)
    @Query("SELECT * FROM wish ORDER BY id") suspend fun wishes(): List<WishEntity>
    @Query("SELECT * FROM wish ORDER BY id") fun observeWishes(): Flow<List<WishEntity>>
    @Query("SELECT * FROM wish WHERE id = :id") suspend fun wish(id: Long): WishEntity?
    @Upsert suspend fun putWish(item: WishEntity): Long
    @Query("DELETE FROM wish WHERE id = :id") suspend fun deleteWish(id: Long)
    @Query("DELETE FROM wish") suspend fun clearWishes()
    @Insert suspend fun restoreWishes(all: List<WishEntity>)
    @Query("SELECT * FROM debt ORDER BY id") suspend fun debts(): List<DebtEntity>
    @Query("SELECT * FROM debt ORDER BY id") fun observeDebts(): Flow<List<DebtEntity>>
    @Query("SELECT * FROM debt WHERE id = :id") suspend fun debt(id: Long): DebtEntity?
    @Upsert suspend fun putDebt(item: DebtEntity): Long
    @Query("DELETE FROM debt WHERE id = :id") suspend fun deleteDebt(id: Long)
    @Query("DELETE FROM debt") suspend fun clearDebts()
    @Insert suspend fun restoreDebts(all: List<DebtEntity>)
    @Query("SELECT * FROM owed ORDER BY createdAt") suspend fun owedList(): List<OwedEntity>
    @Query("SELECT * FROM owed ORDER BY createdAt") fun observeOwed(): Flow<List<OwedEntity>>
    @Query("SELECT * FROM owed WHERE id = :id") suspend fun owed(id: Long): OwedEntity?
    @Upsert suspend fun putOwed(item: OwedEntity): Long
    @Query("DELETE FROM owed WHERE id = :id") suspend fun deleteOwed(id: Long)
    @Query("DELETE FROM owed") suspend fun clearOwed()
    @Insert suspend fun restoreOwed(all: List<OwedEntity>)
    @Query("SELECT * FROM trip ORDER BY startDay") suspend fun trips(): List<TripEntity>
    @Query("SELECT * FROM trip ORDER BY startDay") fun observeTrips(): Flow<List<TripEntity>>
    @Query("SELECT * FROM trip WHERE id = :id") suspend fun trip(id: Long): TripEntity?
    @Upsert suspend fun putTrip(item: TripEntity): Long
    @Query("DELETE FROM trip WHERE id = :id") suspend fun deleteTrip(id: Long)
    @Query("DELETE FROM trip") suspend fun clearTrips()
    @Insert suspend fun restoreTrips(all: List<TripEntity>)
    @Query("SELECT * FROM net_worth_point ORDER BY day") suspend fun netWorthPoints(): List<NetWorthPointEntity>
    @Query("SELECT * FROM net_worth_point ORDER BY day") fun observeNetWorth(): Flow<List<NetWorthPointEntity>>
    @Query("SELECT * FROM net_worth_point ORDER BY day DESC LIMIT 1") suspend fun lastNetWorthPoint(): NetWorthPointEntity?
    @Upsert suspend fun putNetWorthPoint(point: NetWorthPointEntity)
    @Query("DELETE FROM net_worth_point") suspend fun clearNetWorth()
    @Insert suspend fun restoreNetWorth(all: List<NetWorthPointEntity>)
    @Query("SELECT * FROM asset_event ORDER BY at") suspend fun assetEvents(): List<AssetEventEntity>
    @Query("SELECT * FROM asset_event ORDER BY at") fun observeAssetEvents(): Flow<List<AssetEventEntity>>
    @Query("SELECT * FROM asset_event WHERE id = :id") suspend fun assetEvent(id: Long): AssetEventEntity?
    @Insert suspend fun addAssetEvent(event: AssetEventEntity): Long
    @Query("DELETE FROM asset_event WHERE id = :id") suspend fun deleteAssetEvent(id: Long)
    @Query("DELETE FROM asset_event WHERE assetId = :id OR toAssetId = :id") suspend fun deleteEventsOfAsset(id: Long)
    @Query("DELETE FROM asset_event") suspend fun clearAssetEvents()
    @Insert suspend fun restoreAssetEvents(all: List<AssetEventEntity>)
    @Query("UPDATE recurring SET assetId = NULL WHERE assetId = :id") suspend fun forgetAssetInRecurring(id: Long)
    @Query("UPDATE movement SET debtId = NULL WHERE debtId = :id") suspend fun unlinkDebt(id: Long)
    @Query("SELECT COALESCE(SUM(-amountMinor), 0) FROM movement WHERE debtId = :id") suspend fun paidOnDebt(id: Long): Long
    @Query("DELETE FROM movement_tag WHERE tag = :tag") suspend fun deleteTagNamed(tag: String)
    @Query("UPDATE rule SET customId = NULL WHERE customId = :id") suspend fun forgetCustomInRules(id: Long)
    @Query("UPDATE advanced_rule SET customId = NULL WHERE customId = :id") suspend fun forgetCustomInAdvanced(id: Long)
    @Query("UPDATE split SET category = :to WHERE category = :from") suspend fun moveSplits(from: Category, to: Category)
    @Query("SELECT * FROM movement WHERE subcategory = :id") suspend fun movementsOfCustom(id: Long): List<MovementEntity>
    @Query("SELECT * FROM movement WHERE category = :category") suspend fun movementsOfCategory(category: Category): List<MovementEntity>
    @Query("SELECT * FROM rule ORDER BY merchantKey") fun observeRules(): Flow<List<RuleEntity>>
    @Upsert suspend fun putRule(rule: RuleEntity)
    @Query("DELETE FROM rule WHERE merchantKey = :key") suspend fun deleteRule(key: String)
    @Query("SELECT * FROM alias") suspend fun aliases(): List<AliasEntity>
    @Query("SELECT * FROM alias ORDER BY first, second") fun observeAliases(): Flow<List<AliasEntity>>
    @Upsert suspend fun putAlias(alias: AliasEntity)
    @Query("DELETE FROM alias WHERE first = :first AND second = :second") suspend fun deleteAlias(first: String, second: String)

    @Insert suspend fun addAsset(asset: AssetEntity): Long
    @Update suspend fun updateAsset(asset: AssetEntity)
    @Query("SELECT * FROM asset WHERE id = :id") suspend fun asset(id: Long): AssetEntity?
    @Query("SELECT * FROM asset ORDER BY name") suspend fun assets(): List<AssetEntity>
    @Query("SELECT * FROM asset ORDER BY name") fun observeAssets(): Flow<List<AssetEntity>>
    @Query("DELETE FROM asset WHERE id = :id") suspend fun deleteAsset(id: Long)
    @Query("SELECT * FROM movement WHERE assetId = :id") suspend fun movementsOfAsset(id: Long): List<MovementEntity>
    @Query("UPDATE movement SET assetId = NULL WHERE assetId = :id") suspend fun forgetAsset(id: Long)
    @Query("UPDATE asset SET accountId = NULL WHERE accountId = :id") suspend fun forgetAccountOfAssets(id: String)
    @Query("SELECT * FROM asset_rule") suspend fun assetRules(): List<AssetRuleEntity>
    @Upsert suspend fun putAssetRule(rule: AssetRuleEntity)
    @Query("DELETE FROM asset_rule WHERE assetId = :id") suspend fun deleteAssetRules(id: Long)
    @Query("DELETE FROM asset_rule WHERE accountId = :id") suspend fun deleteAssetRulesOfAccount(id: String)

    @Query("SELECT * FROM part") suspend fun allParts(): List<PartEntity>
    @Query("SELECT * FROM dismissed_suggestion") suspend fun dismissed(): List<DismissedSuggestionEntity>
    @Query("DELETE FROM movement") suspend fun clearMovements()
    @Query("DELETE FROM part") suspend fun clearParts()
    @Query("DELETE FROM account") suspend fun clearAccounts()
    @Query("DELETE FROM rule") suspend fun clearRules()
    @Query("DELETE FROM alias") suspend fun clearAliases()
    @Query("DELETE FROM budget") suspend fun clearBudgets()
    @Query("DELETE FROM recurring") suspend fun clearRecurring()
    @Query("DELETE FROM dismissed_suggestion") suspend fun clearDismissed()
    @Query("DELETE FROM asset") suspend fun clearAssets()
    @Query("DELETE FROM asset_rule") suspend fun clearAssetRules()
    @Query("DELETE FROM notice") suspend fun clearNotices()
    @Query("DELETE FROM outbox") suspend fun clearOutbox()
    @Query("DELETE FROM sent_alert") suspend fun clearSentAlerts()
    @Insert suspend fun restoreAccounts(all: List<AccountEntity>)
    @Insert suspend fun restoreParts(all: List<PartEntity>)
    @Insert suspend fun restoreRules(all: List<RuleEntity>)
    @Insert suspend fun restoreAliases(all: List<AliasEntity>)
    @Insert suspend fun restoreBudgets(all: List<BudgetEntity>)
    @Insert suspend fun restoreRecurring(all: List<RecurringEntity>)
    @Insert suspend fun restoreDismissed(all: List<DismissedSuggestionEntity>)
    @Insert suspend fun restoreAssets(all: List<AssetEntity>)
    @Insert suspend fun restoreAssetRules(all: List<AssetRuleEntity>)

    @Query("SELECT * FROM budget") suspend fun budgets(): List<BudgetEntity>
    @Query("SELECT * FROM budget") fun observeBudgets(): Flow<List<BudgetEntity>>
    @Upsert suspend fun putBudget(budget: BudgetEntity)
    @Query("DELETE FROM budget WHERE category = :category") suspend fun deleteBudget(category: Category)

    @Query("SELECT * FROM recurring ORDER BY nextDueDay") suspend fun recurring(): List<RecurringEntity>
    @Query("SELECT * FROM recurring WHERE id = :id") suspend fun recurring(id: Long): RecurringEntity?
    @Query("SELECT * FROM recurring ORDER BY nextDueDay") fun observeRecurring(): Flow<List<RecurringEntity>>
    @Upsert suspend fun putRecurring(recurring: RecurringEntity): Long
    @Query("DELETE FROM recurring WHERE id = :id") suspend fun deleteRecurring(id: Long)
    @Query("SELECT * FROM dismissed_suggestion") fun observeDismissed(): Flow<List<DismissedSuggestionEntity>>
    @Upsert suspend fun dismissSuggestion(suggestion: DismissedSuggestionEntity)
    @Query("DELETE FROM dismissed_suggestion WHERE accountId = :accountId AND merchantKey = :merchantKey")
    suspend fun undismissSuggestion(accountId: String, merchantKey: String)

    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun addSentAlert(alert: SentAlertEntity): Long

    @Query("DELETE FROM sent_alert WHERE at < :before") suspend fun purgeAlerts(before: Long)

    @Query("SELECT EXISTS(SELECT 1 FROM outbox)") suspend fun hasOutbox(): Boolean
    @Upsert suspend fun putOutbox(changes: List<OutboxEntity>)
    @Query("SELECT * FROM outbox ORDER BY changedAt LIMIT :limit") suspend fun outbox(limit: Int): List<OutboxEntity>
    @Query("SELECT * FROM outbox WHERE uid = :uid") suspend fun outboxOf(uid: String): OutboxEntity?
    @Query("DELETE FROM outbox WHERE deleted = 0") suspend fun forgetOutboxUpdates()
    @Query("SELECT COUNT(*) FROM outbox") fun observeOutboxSize(): Flow<Int>
    @Query("DELETE FROM outbox WHERE uid = :uid") suspend fun forgetOutbox(uid: String)
    /** Only clears what was sent: a newer change of the same movement stays queued. */
    @Query("DELETE FROM outbox WHERE uid = :uid AND changedAt = :changedAt") suspend fun clearOutbox(uid: String, changedAt: Long)
}

suspend fun PiggyDao.currentBalances(): Map<String, Long> = accountTotals().associate { it.accountId to it.total }

suspend fun PiggyDao.monthSpending(month: YearMonth, zone: ZoneId): Map<Category, Long> {
    fun start(m: YearMonth) = m.atDay(1).atStartOfDay(zone).toInstant().toEpochMilli()
    return categoryTotals(start(month), start(month.plusMonths(1)), Category.entries.filter { it.internal }).associate { it.category to it.total }
}

@Database(
    entities = [
        NoticeEntity::class, MovementEntity::class, PartEntity::class, AccountEntity::class, RuleEntity::class,
        AliasEntity::class, BudgetEntity::class, RecurringEntity::class, DismissedSuggestionEntity::class,
        SentAlertEntity::class, OutboxEntity::class, AssetEntity::class, AssetRuleEntity::class,
        SplitEntity::class, MovementTagEntity::class, ReadingTemplateEntity::class,
        CustomCategoryEntity::class, AdvancedRuleEntity::class, ShopNameEntity::class, SettingEntity::class,
        GoalEntity::class, WishEntity::class, DebtEntity::class, OwedEntity::class, TripEntity::class,
        NetWorthPointEntity::class, AssetEventEntity::class,
    ],
    version = 7,
)
abstract class PiggyDatabase : RoomDatabase() {
    abstract fun dao(): PiggyDao

    /** One account per bank, plus cash. Balances stay unknown until the user sets them. */
    object DefaultAccounts : Callback() {
        val all = Source.entries.filter { it.accountId != null }.map { AccountEntity(it.accountId!!, it.label) } + AccountEntity("cash", "Efectivo")

        override fun onCreate(db: SupportSQLiteDatabase) = all.forEach {
            db.execSQL("INSERT INTO account (id, label, openingAt) VALUES (?, ?, 0)", arrayOf(it.id, it.label))
        }
    }

    /** Gives back to the phone the space of what was deleted. */
    suspend fun compact() = withContext(Dispatchers.IO) {
        openHelper.writableDatabase.run {
            execSQL("VACUUM")
            query("PRAGMA wal_checkpoint(TRUNCATE)").use { it.moveToFirst() }
        }
    }

    companion object {
        /** Notes and investments. Nothing that already exists changes. */
        val FROM_1_TO_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) = listOf(
                "ALTER TABLE `movement` ADD COLUMN `note` TEXT NOT NULL DEFAULT ''",
                "ALTER TABLE `movement` ADD COLUMN `assetId` INTEGER",
                "CREATE INDEX IF NOT EXISTS `index_movement_assetId` ON `movement` (`assetId`)",
                "CREATE TABLE IF NOT EXISTS `asset` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, " +
                    "`type` TEXT NOT NULL, `accountId` TEXT, `isin` TEXT, `symbol` TEXT, `quoteCurrency` TEXT NOT NULL, " +
                    "`units` REAL NOT NULL, `unitsEstimated` INTEGER NOT NULL, `unitsAt` INTEGER NOT NULL, " +
                    "`investedMinor` INTEGER NOT NULL, `investedAt` INTEGER NOT NULL, `lastPrice` REAL, `dayChangePct` REAL, " +
                    "`priceAt` INTEGER NOT NULL, `manualValueMinor` INTEGER)",
                "CREATE TABLE IF NOT EXISTS `asset_rule` (`accountId` TEXT NOT NULL, `merchantKey` TEXT NOT NULL, " +
                    "`assetId` INTEGER NOT NULL, PRIMARY KEY(`accountId`, `merchantKey`))",
            ).forEach(db::execSQL)
        }

        /** Splits, tags, taught readings, holds, refunds, receipts, and the accounts of the banks added since. */
        val FROM_2_TO_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                listOf(
                    "ALTER TABLE `movement` ADD COLUMN `excluded` INTEGER NOT NULL DEFAULT 0",
                    "ALTER TABLE `movement` ADD COLUMN `provisional` INTEGER NOT NULL DEFAULT 0",
                    "ALTER TABLE `movement` ADD COLUMN `refundOf` INTEGER",
                    "ALTER TABLE `movement` ADD COLUMN `receipt` TEXT",
                    "CREATE TABLE IF NOT EXISTS `split` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `movementId` INTEGER NOT NULL, `category` TEXT NOT NULL, `amountMinor` INTEGER NOT NULL)",
                    "CREATE INDEX IF NOT EXISTS `index_split_movementId` ON `split` (`movementId`)",
                    "CREATE TABLE IF NOT EXISTS `movement_tag` (`movementId` INTEGER NOT NULL, `tag` TEXT NOT NULL, PRIMARY KEY(`movementId`, `tag`))",
                    "CREATE INDEX IF NOT EXISTS `index_movement_tag_tag` ON `movement_tag` (`tag`)",
                    "CREATE TABLE IF NOT EXISTS `reading_template` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `source` TEXT NOT NULL, `pattern` TEXT NOT NULL, `income` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL)",
                ).forEach(db::execSQL)
                DefaultAccounts.all.forEach { db.execSQL("INSERT OR IGNORE INTO account (id, label, openingAt) VALUES (?, ?, 0)", arrayOf(it.id, it.label)) }
            }
        }

        /** Own categories, hand-written rules, shop names, settings, and what recurring payments and accounts gained. */
        val FROM_3_TO_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) = listOf(
                "ALTER TABLE `movement` ADD COLUMN `subcategory` INTEGER",
                "ALTER TABLE `rule` ADD COLUMN `customId` INTEGER",
                "ALTER TABLE `account` ADD COLUMN `defaultCategory` TEXT",
                "ALTER TABLE `account` ADD COLUMN `minBalanceMinor` INTEGER",
                "ALTER TABLE `recurring` ADD COLUMN `income` INTEGER NOT NULL DEFAULT 0",
                "ALTER TABLE `recurring` ADD COLUMN `endDay` INTEGER",
                "ALTER TABLE `recurring` ADD COLUMN `paused` INTEGER NOT NULL DEFAULT 0",
                "ALTER TABLE `recurring` ADD COLUMN `lastChargeMinor` INTEGER",
                "CREATE TABLE IF NOT EXISTS `custom_category` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `icon` TEXT NOT NULL, `parent` TEXT NOT NULL, `color` INTEGER)",
                "CREATE TABLE IF NOT EXISTS `advanced_rule` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `merchantKey` TEXT, `accountId` TEXT, `minMinor` INTEGER, `maxMinor` INTEGER, `category` TEXT NOT NULL, `customId` INTEGER)",
                "CREATE TABLE IF NOT EXISTS `shop_name` (`merchantKey` TEXT NOT NULL, `display` TEXT NOT NULL, PRIMARY KEY(`merchantKey`))",
                "CREATE TABLE IF NOT EXISTS `app_setting` (`key` TEXT NOT NULL, `value` TEXT NOT NULL, PRIMARY KEY(`key`))",
            ).forEach(db::execSQL)
        }

        /** Goals, wishes, debts, shared expenses and trips. */
        val FROM_4_TO_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) = listOf(
                "ALTER TABLE `movement` ADD COLUMN `debtId` INTEGER",
                "CREATE TABLE IF NOT EXISTS `goal` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `targetMinor` INTEGER NOT NULL, `savedMinor` INTEGER NOT NULL, `deadlineDay` INTEGER, `accountId` TEXT)",
                "CREATE TABLE IF NOT EXISTS `wish` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `priceMinor` INTEGER NOT NULL, `priority` INTEGER NOT NULL, `bought` INTEGER NOT NULL)",
                "CREATE TABLE IF NOT EXISTS `debt` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `startMinor` INTEGER NOT NULL, `installmentMinor` INTEGER NOT NULL, `accountId` TEXT)",
                "CREATE TABLE IF NOT EXISTS `owed` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `who` TEXT NOT NULL, `amountMinor` INTEGER NOT NULL, `settledMinor` INTEGER NOT NULL, `concept` TEXT NOT NULL, `movementId` INTEGER, `createdAt` INTEGER NOT NULL)",
                "CREATE TABLE IF NOT EXISTS `trip` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `startDay` INTEGER NOT NULL, `endDay` INTEGER NOT NULL, `budgetMinor` INTEGER)",
            ).forEach(db::execSQL)
        }

        /** The history of the net worth, income and sales of investments, and recurring payments that feed one. */
        val FROM_5_TO_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) = listOf(
                "ALTER TABLE `recurring` ADD COLUMN `assetId` INTEGER",
                "CREATE TABLE IF NOT EXISTS `net_worth_point` (`day` INTEGER NOT NULL, `liquidMinor` INTEGER NOT NULL, `investedMinor` INTEGER NOT NULL, PRIMARY KEY(`day`))",
                "CREATE TABLE IF NOT EXISTS `asset_event` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `assetId` INTEGER NOT NULL, `kind` TEXT NOT NULL, `at` INTEGER NOT NULL, `amountMinor` INTEGER NOT NULL, `costMinor` INTEGER NOT NULL, `realizedMinor` INTEGER NOT NULL, `toAssetId` INTEGER)",
                "CREATE INDEX IF NOT EXISTS `index_asset_event_assetId` ON `asset_event` (`assetId`)",
            ).forEach(db::execSQL)
        }

        val FROM_6_TO_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) = listOf(
                "ALTER TABLE `movement` ADD COLUMN `importBatch` TEXT",
                "ALTER TABLE `movement` ADD COLUMN `excelNote` TEXT NOT NULL DEFAULT ''",
                "ALTER TABLE `account` ADD COLUMN `ibanTail` TEXT",
            ).forEach(db::execSQL)
        }

        fun open(context: Context): PiggyDatabase = build(context, "piggybank.db", 2, TimeUnit.MINUTES)

        /** SQLite frees its caches when nobody uses it and reopens by itself with the next notice. */
        @OptIn(ExperimentalRoomApi::class)
        fun build(context: Context, name: String, idle: Long, unit: TimeUnit): PiggyDatabase =
            Room.databaseBuilder(context, PiggyDatabase::class.java, name).addCallback(DefaultAccounts)
                .addMigrations(FROM_1_TO_2, FROM_2_TO_3, FROM_3_TO_4, FROM_4_TO_5, FROM_5_TO_6, FROM_6_TO_7).setAutoCloseTimeout(idle, unit).build()
    }
}

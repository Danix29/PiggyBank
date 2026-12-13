package io.github.danix29.piggybank.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Update
import androidx.room.Upsert
import androidx.sqlite.db.SupportSQLiteDatabase
import io.github.danix29.piggybank.core.Category
import io.github.danix29.piggybank.core.Source
import kotlinx.coroutines.flow.Flow

@Dao
interface PiggyDao {
    @Insert suspend fun addNotice(notice: NoticeEntity): Long
    @Update suspend fun updateNotice(notice: NoticeEntity)
    @Query("SELECT * FROM notice WHERE id = :id") suspend fun notice(id: Long): NoticeEntity?
    @Query("SELECT * FROM notice WHERE notifKey = :key") suspend fun noticesByKey(key: String): List<NoticeEntity>
    @Query("SELECT id FROM notice WHERE status = 'PENDING' ORDER BY originAt, id") suspend fun pendingNotices(): List<Long>
    @Query("SELECT * FROM notice WHERE status IN ('UNRECOGNIZED', 'IGNORED') ORDER BY originAt DESC LIMIT 200")
    fun observeUnread(): Flow<List<NoticeEntity>>
    @Query("UPDATE notice SET status = 'IGNORED' WHERE id = :id") suspend fun dismissNotice(id: Long)
    @Query("UPDATE notice SET movementId = :to WHERE movementId = :from") suspend fun moveNotices(from: Long, to: Long?)
    @Query("DELETE FROM notice WHERE status IN ('DONE', 'IGNORED') AND originAt < :before") suspend fun purgeNotices(before: Long)

    @Insert suspend fun addMovement(movement: MovementEntity): Long
    @Update suspend fun updateMovement(movement: MovementEntity)
    @Delete suspend fun deleteMovement(movement: MovementEntity)
    @Query("SELECT * FROM movement WHERE id = :id") suspend fun movement(id: Long): MovementEntity?
    @Query("SELECT * FROM movement WHERE uid = :uid") suspend fun movementByUid(uid: String): MovementEntity?
    @Query("SELECT * FROM movement WHERE at BETWEEN :from AND :to AND reviewOf IS NULL AND imported = 0")
    suspend fun matchable(from: Long, to: Long): List<MovementEntity>
    @Query("SELECT * FROM movement WHERE reviewOf = :id") suspend fun reviewsOf(id: Long): List<MovementEntity>
    @Query("SELECT * FROM movement") suspend fun movements(): List<MovementEntity>
    @Query("SELECT * FROM movement ORDER BY at DESC, id DESC") fun observeMovements(): Flow<List<MovementEntity>>

    @Insert suspend fun addPart(part: PartEntity)
    @Update suspend fun updatePart(part: PartEntity)
    @Query("SELECT * FROM part WHERE movementId = :id ORDER BY at, id") suspend fun parts(id: Long): List<PartEntity>
    @Query("SELECT * FROM part WHERE movementId IN (:ids)") suspend fun partsOf(ids: List<Long>): List<PartEntity>
    @Query("SELECT * FROM part") fun observeParts(): Flow<List<PartEntity>>
    @Query("DELETE FROM part WHERE movementId = :id") suspend fun deleteParts(id: Long)

    @Query("SELECT * FROM account") suspend fun accounts(): List<AccountEntity>
    @Query("SELECT * FROM account") fun observeAccounts(): Flow<List<AccountEntity>>
    @Upsert suspend fun putAccount(account: AccountEntity)

    @Query("SELECT * FROM rule") suspend fun rules(): List<RuleEntity>
    @Upsert suspend fun putRule(rule: RuleEntity)
    @Query("SELECT * FROM alias") suspend fun aliases(): List<AliasEntity>
    @Upsert suspend fun putAlias(alias: AliasEntity)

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

    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun addSentAlert(alert: SentAlertEntity): Long

    @Upsert suspend fun putOutbox(change: OutboxEntity)
    @Query("SELECT * FROM outbox ORDER BY changedAt LIMIT :limit") suspend fun outbox(limit: Int): List<OutboxEntity>
    @Query("SELECT COUNT(*) FROM outbox") fun observeOutboxSize(): Flow<Int>
    @Query("DELETE FROM outbox WHERE uid = :uid") suspend fun forgetOutbox(uid: String)
    /** Only clears what was sent: a newer change of the same movement stays queued. */
    @Query("DELETE FROM outbox WHERE uid = :uid AND changedAt = :changedAt") suspend fun clearOutbox(uid: String, changedAt: Long)
}

@Database(
    entities = [
        NoticeEntity::class, MovementEntity::class, PartEntity::class, AccountEntity::class, RuleEntity::class,
        AliasEntity::class, BudgetEntity::class, RecurringEntity::class, DismissedSuggestionEntity::class,
        SentAlertEntity::class, OutboxEntity::class,
    ],
    version = 1,
)
abstract class PiggyDatabase : RoomDatabase() {
    abstract fun dao(): PiggyDao

    /** One account per bank, plus cash. Balances stay unknown until the user sets them. */
    object DefaultAccounts : Callback() {
        override fun onCreate(db: SupportSQLiteDatabase) {
            val accounts = Source.entries.filter { it.accountId != null }.map { it.accountId!! to it.label } + ("cash" to "Efectivo")
            accounts.forEach { (id, label) ->
                db.execSQL("INSERT INTO account (id, label, openingAt) VALUES (?, ?, 0)", arrayOf(id, label))
            }
        }
    }

    companion object {
        fun open(context: Context): PiggyDatabase =
            Room.databaseBuilder(context, PiggyDatabase::class.java, "piggybank.db").addCallback(DefaultAccounts).build()
    }
}

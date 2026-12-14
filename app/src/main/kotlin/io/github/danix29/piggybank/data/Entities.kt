package io.github.danix29.piggybank.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import io.github.danix29.piggybank.core.Category
import io.github.danix29.piggybank.core.Frequency
import io.github.danix29.piggybank.core.Kind
import io.github.danix29.piggybank.core.LedgerLine
import io.github.danix29.piggybank.core.Money
import io.github.danix29.piggybank.core.Parsed
import io.github.danix29.piggybank.core.Reason
import io.github.danix29.piggybank.core.Recurring
import io.github.danix29.piggybank.core.Source
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

const val EUR = "EUR"

enum class NoticeStatus { PENDING, DONE, IGNORED, UNRECOGNIZED }

/** Raw notice, stored before any parsing so a failure never loses it. */
@Entity(tableName = "notice", indices = [Index("notifKey"), Index("status")])
data class NoticeEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val source: Source,
    val notifKey: String,
    val title: String,
    val text: String,
    val originAt: Long,
    val status: NoticeStatus = NoticeStatus.PENDING,
    val movementId: Long? = null,
)

@Entity(tableName = "movement", indices = [Index("at"), Index("uid", unique = true), Index("reviewOf")])
data class MovementEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** Stable identity used by the synchronization. */
    val uid: String,
    val amountMinor: Long,
    val currency: String = EUR,
    val concept: String,
    val kind: Kind,
    val at: Long,
    val accountId: String?,
    val cardLast4: String? = null,
    val category: Category,
    val categoryByUser: Boolean = false,
    /** Amount and concept were typed by the user, so notices never overwrite them. */
    val fixed: Boolean = false,
    /** Possible duplicate of this other movement, waiting for an answer. */
    val reviewOf: Long? = null,
    val reviewReason: Reason? = null,
    /** Unknown wording: the user has to say whether it is an expense. */
    val needsCheck: Boolean = false,
    val transferId: Long? = null,
    val recurringId: Long? = null,
    val imported: Boolean = false,
) {
    val pending: Boolean get() = reviewOf != null || needsCheck || currency != EUR
    val internal: Boolean get() = transferId != null || category.internal
    val refund: Boolean get() = kind == Kind.CARD && amountMinor > 0

    /** Came from the workbook, which already has it. The app itself only creates UUIDs, also for the rows of a statement. */
    val fromPc: Boolean get() = imported && !uuid.matches(uid)

    fun line(zone: ZoneId) = LedgerLine(amountMinor, category, accountId, date(zone), internal, pending, refund)
    fun date(zone: ZoneId): LocalDate = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
}

private val uuid = Regex("[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}")

/** What one notice said about a movement. Keeping the parts makes every merge reversible. */
@Entity(tableName = "part", indices = [Index("movementId")])
data class PartEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val movementId: Long,
    val noticeId: Long,
    val source: Source,
    val amountMinor: Long,
    val currency: String,
    val concept: String,
    val kind: Kind,
    val at: Long,
    val accountId: String?,
    val cardLast4: String?,
    val confident: Boolean,
) {
    fun parsed() = Parsed(source, Money(amountMinor, currency), concept, kind, at, accountId, cardLast4, confident)
}

/** Balance = [openingMinor] plus every movement after [openingAt]. Null means unknown. */
@Entity(tableName = "account")
data class AccountEntity(
    @PrimaryKey val id: String,
    val label: String,
    val openingMinor: Long? = null,
    val openingAt: Long = 0,
)

@Entity(tableName = "rule")
data class RuleEntity(@PrimaryKey val merchantKey: String, val category: Category)

@Entity(tableName = "alias", primaryKeys = ["first", "second"])
data class AliasEntity(val first: String, val second: String)

@Entity(tableName = "budget")
data class BudgetEntity(@PrimaryKey val category: Category, val limitMinor: Long)

@Entity(tableName = "recurring")
data class RecurringEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val amountMinor: Long,
    val accountId: String,
    val category: Category,
    val frequency: Frequency,
    val anchorDay: Int,
    val nextDueDay: Long,
) {
    fun toCore() = Recurring(id, name, amountMinor, accountId, frequency, anchorDay, LocalDate.ofEpochDay(nextDueDay))
}

@Entity(tableName = "dismissed_suggestion", primaryKeys = ["accountId", "merchantKey"])
data class DismissedSuggestionEntity(val accountId: String, val merchantKey: String)

@Entity(tableName = "sent_alert")
data class SentAlertEntity(@PrimaryKey val alertKey: String, val at: Long)

/** Pending change for the synchronization; one row per movement, always the latest. */
@Entity(tableName = "outbox")
data class OutboxEntity(@PrimaryKey val uid: String, val deleted: Boolean, val changedAt: Long)

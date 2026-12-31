package io.github.danix29.piggybank.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import io.github.danix29.piggybank.core.AdvancedRule
import io.github.danix29.piggybank.core.AssetType
import io.github.danix29.piggybank.core.Category
import io.github.danix29.piggybank.core.Frequency
import io.github.danix29.piggybank.core.Holding
import io.github.danix29.piggybank.core.Kind
import io.github.danix29.piggybank.core.LedgerLine
import io.github.danix29.piggybank.core.Money
import io.github.danix29.piggybank.core.Parsed
import io.github.danix29.piggybank.core.Quote
import io.github.danix29.piggybank.core.Reason
import io.github.danix29.piggybank.core.Recurring
import io.github.danix29.piggybank.core.Source
import io.github.danix29.piggybank.core.estimateUnits
import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

const val EUR = "EUR"

const val MAX_NOTE = 200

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

@Serializable
@Entity(tableName = "movement", indices = [Index("at"), Index("uid", unique = true), Index("reviewOf"), Index("assetId")])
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
    /** Typed by the user. */
    @ColumnInfo(defaultValue = "") val note: String = "",
    /** Investment this contribution or withdrawal belongs to. */
    val assetId: Long? = null,
    /** Left out of the statistics by the user. The money still moved, so the balance counts it. */
    @ColumnInfo(defaultValue = "0") val excluded: Boolean = false,
    /** A hold: it counts nowhere until the real charge arrives and takes its place. */
    @ColumnInfo(defaultValue = "0") val provisional: Boolean = false,
    /** The purchase this refund gives money back for. */
    val refundOf: Long? = null,
    /** Name of the encrypted photo of the receipt. */
    val receipt: String? = null,
    /** The own category of the user inside [category], when there is one. */
    val subcategory: Long? = null,
    /** The debt this payment reduces. */
    val debtId: Long? = null,
    /** Statement this row came from, so that import can be undone as a whole. */
    val importBatch: String? = null,
    /** Note typed in the workbook, kept apart from the one of the app so neither overwrites the other. */
    @ColumnInfo(defaultValue = "") val excelNote: String = "",
) {
    val pending: Boolean get() = reviewOf != null || needsCheck || currency != EUR || provisional
    val internal: Boolean get() = transferId != null || category.internal || excluded
    /** Money given back for a purchase: by the shop to the card, or by whoever was linked to it. */
    val refund: Boolean get() = amountMinor > 0 && (kind == Kind.CARD || refundOf != null)

    /** Money that went into the investment; negative when it came back. */
    val contributedMinor: Long get() = if (pending) 0 else -amountMinor

    /** Came from the workbook, which already has it. The app itself only creates UUIDs, also for the rows of a statement. */
    val fromPc: Boolean get() = imported && !uuid.matches(uid)

    fun line(zone: ZoneId) = LedgerLine(amountMinor, category, accountId, date(zone), internal, pending, refund)
    fun date(zone: ZoneId): LocalDate = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
}

private val uuid = Regex("[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}")

/** One line of a payment split between categories. The lines add up to the amount of the movement. */
@Serializable
@Entity(tableName = "split", indices = [Index("movementId")])
data class SplitEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val movementId: Long,
    val category: Category,
    val amountMinor: Long,
)

@Serializable
@Entity(tableName = "movement_tag", primaryKeys = ["movementId", "tag"], indices = [Index("tag")])
data class MovementTagEntity(val movementId: Long, val tag: String)

/** What the user taught about one kind of notice. */
@Serializable
@Entity(tableName = "reading_template")
data class ReadingTemplateEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val source: Source,
    val pattern: String,
    val income: Boolean,
    val createdAt: Long,
)

/** What one notice said about a movement. Keeping the parts makes every merge reversible. */
@Serializable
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
@Serializable
@Entity(tableName = "account")
data class AccountEntity(
    @PrimaryKey val id: String,
    val label: String,
    val openingMinor: Long? = null,
    val openingAt: Long = 0,
    /** What a payment of this account is when nothing else says what it is. */
    val defaultCategory: Category? = null,
    /** An alert when the balance goes under it. */
    val minBalanceMinor: Long? = null,
    /** Last characters of its account number, learned from a statement, to recognise the next one. */
    val ibanTail: String? = null,
)

/**
 * An investment. [investedMinor] and [units] work like the balance of an account: what the user typed at [investedAt] and
 * [unitsAt], plus the contributions after that moment. Zero means that nothing was typed and every contribution counts.
 */
@Serializable
@Entity(tableName = "asset")
data class AssetEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val type: AssetType,
    val accountId: String? = null,
    val isin: String? = null,
    /** Where its price comes from. Without it the value is [manualValueMinor]. */
    val symbol: String? = null,
    val quoteCurrency: String = EUR,
    val units: Double = 0.0,
    val unitsEstimated: Boolean = true,
    val unitsAt: Long = 0,
    val investedMinor: Long = 0,
    val investedAt: Long = 0,
    /** In euros, whatever the currency it trades in. */
    val lastPrice: Double? = null,
    val dayChangePct: Double? = null,
    /** When the price was read or the manual value was typed. */
    val priceAt: Long = 0,
    val manualValueMinor: Long? = null,
) {
    val holding: Holding get() = Holding(type, symbol, units, investedMinor, lastPrice, dayChangePct, manualValueMinor)

    /** The same asset after a contribution made at [at], or after a withdrawal when [minor] is negative. */
    fun contributed(minor: Long, at: Long): AssetEntity {
        if (minor == 0L) return this
        val invested = if (at > investedAt) investedMinor + minor else investedMinor
        val bought = if (symbol != null && at > unitsAt) estimateUnits(minor, lastPrice) else null
        return copy(
            investedMinor = invested,
            units = if (invested == 0L && investedAt == 0L && unitsAt == 0L) 0.0 else (units + (bought ?: 0.0)).coerceAtLeast(0.0),
            unitsEstimated = unitsEstimated || bought != null,
            manualValueMinor = manualValueMinor?.let { if (symbol == null && at > priceAt) (it + minor).coerceAtLeast(0) else it },
        )
    }

    /** The first price turns the money already contributed into units. */
    fun quoted(quote: Quote, at: Long): AssetEntity = copy(
        lastPrice = quote.price, dayChangePct = quote.dayChangePct, quoteCurrency = quote.currency, priceAt = at,
        units = if (unitsEstimated && units == 0.0 && investedMinor > 0) estimateUnits(investedMinor, quote.price) ?: 0.0 else units,
    )
}

/** Contributions of that shop in that account go to [assetId]. An unknown account is an empty text. */
@Serializable
@Entity(tableName = "asset_rule", primaryKeys = ["accountId", "merchantKey"])
data class AssetRuleEntity(val accountId: String, val merchantKey: String, val assetId: Long)

@Serializable
@Entity(tableName = "rule")
data class RuleEntity(@PrimaryKey val merchantKey: String, val category: Category, val customId: Long? = null)

/**
 * A category of the user. It counts in its [parent], which is what budgets, charts and the workbook know: a subcategory like
 * Gasolina inside Transporte, or a new one like Mascotas that counts as Otros.
 */
@Serializable
@Entity(tableName = "custom_category")
data class CustomCategoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val icon: String,
    val parent: Category,
    /** ARGB, or null for the color of its parent. */
    val color: Long? = null,
)

@Serializable
@Entity(tableName = "advanced_rule")
data class AdvancedRuleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val merchantKey: String? = null,
    val accountId: String? = null,
    val minMinor: Long? = null,
    val maxMinor: Long? = null,
    val category: Category,
    val customId: Long? = null,
) {
    fun toCore() = AdvancedRule(id, merchantKey, accountId, minMinor, maxMinor, category, customId)
}

/** How a shop is shown. The notices keep their own text. */
@Serializable
@Entity(tableName = "shop_name")
data class ShopNameEntity(@PrimaryKey val merchantKey: String, val display: String)

@Serializable
@Entity(tableName = "app_setting")
data class SettingEntity(@PrimaryKey val key: String, val value: String)

@Serializable
@Entity(tableName = "alias", primaryKeys = ["first", "second"])
data class AliasEntity(val first: String, val second: String)

@Serializable
@Entity(tableName = "budget")
data class BudgetEntity(@PrimaryKey val category: Category, val limitMinor: Long)

@Serializable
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
    @ColumnInfo(defaultValue = "0") val income: Boolean = false,
    val endDay: Long? = null,
    @ColumnInfo(defaultValue = "0") val paused: Boolean = false,
    /** What the last matching charge was, to notice a price that rose. */
    val lastChargeMinor: Long? = null,
    /** The investment its charges are contributions to. */
    val assetId: Long? = null,
) {
    fun toCore() = Recurring(
        id, name, amountMinor, accountId, frequency, anchorDay, LocalDate.ofEpochDay(nextDueDay), income, endDay?.let(LocalDate::ofEpochDay), paused,
    )
}

@Serializable
@Entity(tableName = "dismissed_suggestion", primaryKeys = ["accountId", "merchantKey"])
data class DismissedSuggestionEntity(val accountId: String, val merchantKey: String)

@Entity(tableName = "sent_alert")
data class SentAlertEntity(@PrimaryKey val alertKey: String, val at: Long)

/** Pending change for the synchronization; one row per movement, always the latest. */
@Entity(tableName = "outbox")
data class OutboxEntity(@PrimaryKey val uid: String, val deleted: Boolean, val changedAt: Long)

/** A saving goal. When it follows an account, the balance of the account is what is saved. */
@Serializable
@Entity(tableName = "goal")
data class GoalEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val targetMinor: Long,
    val savedMinor: Long = 0,
    val deadlineDay: Long? = null,
    val accountId: String? = null,
)

/** Something to buy some day. Priority 1 is the most wanted. */
@Serializable
@Entity(tableName = "wish")
data class WishEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val priceMinor: Long,
    val priority: Int = 2,
    val bought: Boolean = false,
)

/** A loan or any debt. What is left is [startMinor] minus the payments linked to it. */
@Serializable
@Entity(tableName = "debt")
data class DebtEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val startMinor: Long,
    val installmentMinor: Long = 0,
    val accountId: String? = null,
)

/** Money somebody owes the user for a shared expense. */
@Serializable
@Entity(tableName = "owed")
data class OwedEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val who: String,
    val amountMinor: Long,
    val settledMinor: Long = 0,
    val concept: String = "",
    /** The payment of the user this comes from. */
    val movementId: Long? = null,
    val createdAt: Long = 0,
) {
    fun toCore() = io.github.danix29.piggybank.core.Owed(id, who, amountMinor, settledMinor, createdAt)
}

/** A trip with its own dates and budget. Its movements carry the tag of the trip. */
@Serializable
@Entity(tableName = "trip")
data class TripEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val startDay: Long,
    val endDay: Long,
    val budgetMinor: Long? = null,
) {
    fun toCore() = io.github.danix29.piggybank.core.Trip(id, name, startDay, endDay, budgetMinor)
}

/** One point of the history of the net worth, written when the app is opened. */
@Serializable
@Entity(tableName = "net_worth_point")
data class NetWorthPointEntity(@PrimaryKey val day: Long, val liquidMinor: Long, val investedMinor: Long) {
    val totalMinor: Long get() = liquidMinor + investedMinor
}

enum class AssetEventKind(val label: String) {
    DIVIDEND("Dividendo"), INTEREST("Interés"), SALE("Venta"), SWITCH("Traspaso entre fondos"),
}

/** What happened to an investment besides contributions: income, sales and switches between funds. */
@Serializable
@Entity(tableName = "asset_event", indices = [Index("assetId")])
data class AssetEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val assetId: Long,
    val kind: AssetEventKind,
    val at: Long,
    /** Income received, or what a sale paid. */
    val amountMinor: Long,
    /** The cost that went with what was sold or moved. */
    val costMinor: Long = 0,
    /** Estimated gain of a sale. Zero for a switch, which does not pay tax until the money comes out. */
    val realizedMinor: Long = 0,
    /** The fund a switch went to. */
    val toAssetId: Long? = null,
)

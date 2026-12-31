package io.github.danix29.piggybank.data

import androidx.room.withTransaction
import io.github.danix29.piggybank.WorkHints
import io.github.danix29.piggybank.core.Alias
import io.github.danix29.piggybank.core.AssetName
import io.github.danix29.piggybank.core.AssetRule
import io.github.danix29.piggybank.core.AssetType
import io.github.danix29.piggybank.core.Categorizer
import io.github.danix29.piggybank.core.Category
import io.github.danix29.piggybank.core.Chosen
import io.github.danix29.piggybank.core.DayPrice
import io.github.danix29.piggybank.core.Deduplicator
import io.github.danix29.piggybank.core.Entry
import io.github.danix29.piggybank.core.Flow
import io.github.danix29.piggybank.core.Kind
import io.github.danix29.piggybank.core.Match
import io.github.danix29.piggybank.core.Money
import io.github.danix29.piggybank.core.Notice
import io.github.danix29.piggybank.core.NoticeParser
import io.github.danix29.piggybank.core.ParseResult
import io.github.danix29.piggybank.core.Parsed
import io.github.danix29.piggybank.core.Purchase
import io.github.danix29.piggybank.core.Quote
import io.github.danix29.piggybank.core.ReadingTemplate
import io.github.danix29.piggybank.core.Reason
import io.github.danix29.piggybank.core.Repost
import io.github.danix29.piggybank.core.Source
import io.github.danix29.piggybank.core.Statement
import io.github.danix29.piggybank.core.StatementRow
import io.github.danix29.piggybank.core.Templates
import io.github.danix29.piggybank.core.covers
import io.github.danix29.piggybank.core.estimateUnits
import io.github.danix29.piggybank.core.following
import io.github.danix29.piggybank.core.isPrice
import io.github.danix29.piggybank.core.isSameShop
import io.github.danix29.piggybank.core.matchAsset
import io.github.danix29.piggybank.core.matchRefund
import io.github.danix29.piggybank.core.matchesCharge
import io.github.danix29.piggybank.core.merchantKey
import io.github.danix29.piggybank.core.normalizeTag
import io.github.danix29.piggybank.core.realizedGain
import io.github.danix29.piggybank.core.ruleInCharge
import io.github.danix29.piggybank.core.ruleKey
import io.github.danix29.piggybank.core.tripTag
import io.github.danix29.piggybank.core.unitsFromHistory
import io.github.danix29.piggybank.receipts.ReceiptStore
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs
import kotlin.math.roundToLong

private val lineBreaks = Regex("""\s*[\r\n]+\s*""")

data class RawNotice(val source: Source, val key: String, val title: String, val text: String, val originAt: Long)

/**
 * What the user typed about an investment. A null figure is unknown and is worked out from the contributions.
 * [unitsExact] means that the units were copied from the broker; otherwise they are kept, but shown as an estimate.
 */
data class AssetDraft(
    val name: String,
    val type: AssetType,
    val accountId: String? = null,
    val isin: String? = null,
    val symbol: String? = null,
    val quote: Quote? = null,
    val investedMinor: Long? = null,
    val units: Double? = null,
    val unitsExact: Boolean = false,
    val manualValueMinor: Long? = null,
)

/** A category as the user picks it: one of the built-in ones, or one of their own. */
sealed interface CategoryRef {
    data class Builtin(val category: Category) : CategoryRef
    data class Custom(val id: Long) : CategoryRef
}

const val MAX_CATEGORY_NAME = 24
const val MAX_PLAN_NAME = 40

/** [batch] names what was added, [before] is the account as it was if its balance changed, and [unitsUpdated] counts the funds whose units were set. */
data class StatementResult(
    val added: Int, val known: Int, val batch: String? = null, val before: AccountEntity? = null, val unitsUpdated: Int = 0,
    /** Possible copies left for the user to confirm. */
    val doubts: Int = 0,
)

/** Single writer of the ledger. Every public operation is one transaction. */
class Ledger(
    private val db: PiggyDatabase,
    private val zone: ZoneId = ZoneId.systemDefault(),
    private val now: () -> Long = System::currentTimeMillis,
    private val hints: WorkHints? = null,
    private val receipts: ReceiptStore? = null,
    private val onChange: suspend () -> Unit = {},
) {
    private val dao = db.dao()
    private val lastStamp = AtomicLong()

    /** Strictly increasing, so two changes in the same millisecond are never confused. */
    private fun stamp(): Long = lastStamp.updateAndGet { maxOf(it + 1, now()) }

    suspend fun changed() = onChange()

    /** Stores the notice first, then processes it. Rereading a known notice is a no-op. */
    suspend fun ingest(raw: RawNotice) {
        val stored = db.withTransaction {
            // An app may update a notice in place ("processing" -> amount); only a finished one blocks the update.
            val isNew = dao.noticesByKey(raw.key).none {
                it.source == raw.source && it.originAt == raw.originAt &&
                    (it.status == NoticeStatus.DONE || (it.title == raw.title && it.text == raw.text))
            }
            if (isNew) {
                hints?.hasPendingNotices = true
                dao.addNotice(
                    NoticeEntity(source = raw.source, notifKey = raw.key, title = raw.title, text = raw.text, originAt = raw.originAt),
                )
            }
            isNew
        }
        if (stored) processPending()
    }

    suspend fun processPending() {
        val ids = dao.pendingNotices()
        // A notice that cannot be processed must not block the ones behind it, nor be tried again on every new notice.
        ids.forEach { id ->
            try {
                db.withTransaction { process(id) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.e(io.github.danix29.piggybank.TAG, "notice could not be processed: ${e.javaClass.simpleName}")
                dao.setNoticeStatus(id, NoticeStatus.UNRECOGNIZED)
            }
        }
        hints?.hasPendingNotices = dao.hasPendingNotices()
        if (ids.isNotEmpty()) onChange()
    }

    /** Every change of a movement goes through here, so its investment always adds up. */
    suspend fun put(movement: MovementEntity) {
        val before = dao.movement(movement.id)
        dao.updateMovement(movement)
        recount(before, movement)
    }

    private suspend fun recount(before: MovementEntity?, after: MovementEntity?) {
        fun share(m: MovementEntity?) = m?.assetId?.let { Triple(it, m.contributedMinor, m.at) }
        if (share(before) == share(after)) return
        before?.let { contribute(it, -it.contributedMinor) }
        after?.let { contribute(it, it.contributedMinor) }
    }

    private suspend fun contribute(movement: MovementEntity, minor: Long) {
        val asset = movement.assetId?.let { dao.asset(it) } ?: return
        dao.updateAsset(asset.contributed(minor, movement.at))
    }

    private suspend fun process(id: Long) {
        val notice = dao.notice(id)?.takeIf { it.status == NoticeStatus.PENDING } ?: return
        val asNotice = Notice(notice.source, notice.title, notice.text, notice.originAt)
        val result = runCatching { NoticeParser.parse(asNotice) }.getOrDefault(ParseResult.Unrecognized).let { read ->
            // What the user taught is only tried where the built-in reading gave up.
            if (read != ParseResult.Unrecognized) read
            else dao.templates().firstNotNullOfOrNull { Templates.read(ReadingTemplate(it.source, it.pattern, it.income), asNotice) }
                ?.let { ParseResult.Movement(it) } ?: read
        }
        val updated = when (result) {
            is ParseResult.Ignored -> notice.copy(status = NoticeStatus.IGNORED)
            ParseResult.Unrecognized -> notice.copy(status = NoticeStatus.UNRECOGNIZED)
            is ParseResult.Movement ->
                notice.copy(status = NoticeStatus.DONE, movementId = record(result.parsed, notice))
        }
        dao.updateNotice(updated)
    }

    private suspend fun record(parsed: Parsed, notice: NoticeEntity): Long {
        val repeated = dao.noticesByKey(notice.notifKey).firstOrNull {
            it.id != notice.id && it.movementId != null && it.title == notice.title && it.text == notice.text &&
                Deduplicator.repost(notice.originAt - it.originAt) == Repost.ASK
        }
        // A hold never merges with anything: the real charge arrives later, for another amount, and replaces it.
        val match = if (parsed.provisional) Match.New else repeated?.let { Match.Review(it.movementId!!, Reason.REPEATED) }
            ?: Deduplicator.match(parsed, recentEntries(parsed.at), aliases())
        val id = when (match) {
            Match.New -> {
                val purchase = if (parsed.provisional) null else refundedPurchase(parsed)
                create(parsed) { it.copy(provisional = parsed.provisional, refundOf = purchase?.id, category = purchase?.category ?: it.category) }
            }
            is Match.Merge -> match.id
            is Match.Review -> create(parsed) { it.copy(reviewOf = match.id, reviewReason = match.reason) }
            is Match.Transfer -> create(parsed) { it.copy(transferId = match.id, category = Category.SAVINGS) }.also { link(match.id, it) }
        }
        dao.addPart(parsed.toPart(id, notice.id))
        if (match is Match.Merge) derive(id)
        if (!parsed.provisional && parsed.amount.minor < 0) dropHolds(parsed)
        settle(id)
        return id
    }

    /** The purchase that a refund gives money back for, if there is one. */
    /** Pairs shop refunds still on their own, like the ones read from a statement, with the purchase they give back. */
    suspend fun pairRefunds() {
        val loose = dao.looseCardRefunds()
        if (loose.isEmpty()) return
        change {
            loose.sortedBy { it.at }.forEach { refund ->
                val parsed = Parsed(Source.B100, Money(refund.amountMinor, refund.currency), refund.concept, refund.kind, refund.at, refund.accountId)
                val purchase = refundedPurchase(parsed) ?: return@forEach
                put(refund.copy(refundOf = purchase.id, category = purchase.category))
            }
        }
    }

    private suspend fun refundedPurchase(parsed: Parsed): MovementEntity? {
        if (parsed.amount.minor <= 0) return null
        val given = dao.refundedTotals().associate { it.id to it.total }
        val past = dao.purchasesBetween(parsed.at - 90L * 86_400_000, parsed.at).map {
            Purchase(it.id, it.concept, it.amountMinor, it.accountId, it.at, given[it.id] ?: 0)
        }
        return matchRefund(parsed, past, aliases())?.let { dao.movement(it) }
    }

    /** The real charge arrived: the holds that were waiting for it are gone. */
    private suspend fun dropHolds(parsed: Parsed) {
        val account = parsed.accountId ?: return
        dao.holds(account, parsed.at - 10L * 86_400_000, parsed.at + 86_400_000)
            .filter { isSameShop(it.concept, parsed.concept) }.forEach { dropMovement(it.id) }
    }

    private suspend fun link(id: Long, other: Long) {
        val movement = dao.movement(id) ?: return
        put(movement.copy(transferId = other, category = Category.SAVINGS))
        settle(id)
    }

    private suspend fun recentEntries(at: Long): List<Entry> {
        val movements = dao.matchable(at - Deduplicator.REVIEW_WINDOW, at + Deduplicator.REVIEW_WINDOW)
        val sources = movements.map { it.id }.chunked(500).flatMap { dao.partsOf(it) }.groupBy({ it.movementId }, { it.source })
        return movements.map {
            Entry(
                it.id, Money(it.amountMinor, it.currency), it.concept, it.kind, it.at, it.accountId, it.cardLast4,
                sources[it.id].orEmpty().toSet(), linked = it.transferId != null,
            )
        }
    }

    private suspend fun aliases() = dao.aliases().map { Alias.of(it.first, it.second) }.toSet()

    private suspend fun categorizer(): Categorizer {
        val rules = dao.rules()
        return Categorizer(
            rules.associate { it.merchantKey to it.category }, dao.advancedRules().map { it.toCore() },
            dao.accounts().mapNotNull { a -> a.defaultCategory?.let { a.id to it } }.toMap(), rules.mapNotNull { r -> r.customId?.let { r.merchantKey to it } }.toMap(),
        )
    }

    private suspend fun create(parsed: Parsed, adjust: (MovementEntity) -> MovementEntity = { it }): Long {
        val chosen = categorizer().choose(parsed.concept, parsed.kind, parsed.amount.minor, parsed.accountId)
        return dao.addMovement(
            adjust(
                MovementEntity(
                    uid = UUID.randomUUID().toString(), amountMinor = parsed.amount.minor, currency = parsed.amount.currency,
                    concept = parsed.concept, kind = parsed.kind, at = parsed.at, accountId = parsed.accountId,
                    cardLast4 = parsed.cardLast4, category = chosen.category, subcategory = chosen.customId, needsCheck = !parsed.confident,
                ),
            ),
        )
    }

    private fun Parsed.toPart(movementId: Long, noticeId: Long) = PartEntity(
        movementId = movementId, noticeId = noticeId, source = source, amountMinor = amount.minor, currency = amount.currency,
        concept = concept, kind = kind, at = at, accountId = accountId, cardLast4 = cardLast4, confident = confident,
    )

    /** Rebuilds a movement from its parts. The bank wins over the wallet, and the user over both. */
    private suspend fun derive(id: Long) {
        val movement = dao.movement(id) ?: return
        val parts = dao.parts(id).sortedBy { it.source.isWallet }
        val main = parts.firstOrNull() ?: return
        val accountId = parts.firstNotNullOfOrNull { it.accountId } ?: movement.accountId
        val last4 = parts.firstNotNullOfOrNull { it.cardLast4 }
        if (movement.fixed) {
            put(movement.copy(accountId = movement.accountId ?: accountId, cardLast4 = last4))
            return
        }
        val concept = parts.firstOrNull { it.concept.isNotEmpty() }?.concept.orEmpty()
        val keepCategory = movement.categoryByUser || movement.transferId != null
        val chosen = if (keepCategory) null else categorizer().choose(concept, main.kind, main.amountMinor, accountId)
        put(
            movement.copy(
                amountMinor = main.amountMinor, currency = main.currency, concept = concept, kind = main.kind,
                at = parts.minOf { it.at }, accountId = accountId, cardLast4 = last4,
                category = chosen?.category ?: movement.category, subcategory = if (chosen == null) movement.subcategory else chosen.customId,
                needsCheck = parts.none { it.confident },
            ),
        )
    }

    /** Finds the investment of a movement, knowing what the user decided before. */
    private suspend fun assetFinder(): (MovementEntity) -> Long? {
        val assets = dao.assets().map { AssetName(it.id, it.name, it.isin, it.accountId) }
        if (assets.isEmpty()) return { null }
        val rules = dao.assetRules().map { AssetRule(it.accountId, it.merchantKey, it.assetId) }
        return { if (it.category == Category.INVESTMENT) matchAsset(it.concept, it.accountId, assets, rules) else null }
    }

    /** Last step of every change: match its investment and its recurring payment, and queue it for synchronization. */
    private suspend fun settle(id: Long) {
        var movement = dao.movement(id) ?: return
        val assetId = if (movement.category == Category.INVESTMENT) movement.assetId ?: assetFinder()(movement) else null
        if (assetId != movement.assetId) {
            movement = movement.copy(assetId = assetId)
            put(movement)
        }
        if (!movement.pending && !movement.imported && movement.recurringId == null && movement.transferId == null) {
            val payment = dao.recurring().firstOrNull {
                matchesCharge(it.toCore(), movement.concept, movement.amountMinor, movement.accountId, movement.date(zone))
            }
            if (payment != null) {
                val next = payment.toCore().following().toEpochDay()
                // After its last day a recurring payment is over. It stays in the list, paused, with its history.
                val over = payment.endDay != null && next > payment.endDay
                dao.putRecurring(payment.copy(nextDueDay = next, lastChargeMinor = abs(movement.amountMinor), paused = payment.paused || over))
                movement = movement.copy(recurringId = payment.id)
                val asset = payment.assetId?.takeIf { movement.amountMinor < 0 && movement.assetId == null }?.let { dao.asset(it) }
                if (asset != null) movement = movement.copy(assetId = asset.id, category = Category.INVESTMENT, categoryByUser = true)
                put(movement)
            }
        }
        tagTrips(movement)
        enqueue(listOf(movement))
    }

    /** A movement inside the dates of a trip gets the tag of the trip, unless it is not spending. */
    private suspend fun tagTrips(movement: MovementEntity) {
        if (movement.internal || movement.amountMinor >= 0) return
        val day = movement.date(zone).toEpochDay()
        val tags = dao.trips().map { it.toCore() }.filter { it.covers(day) }.map(::tripTag)
        if (tags.isNotEmpty()) dao.addTags(tags.map { MovementTagEntity(movement.id, it) })
    }

    /** What is still pending does not count anywhere, so the sheet must not have it. */
    private suspend fun enqueue(movements: List<MovementEntity>, deleted: Boolean = false) {
        if (movements.isEmpty()) return
        hints?.hasPendingOutbox = true
        dao.putOutbox(movements.map { OutboxEntity(it.uid, deleted = deleted || it.pending, changedAt = stamp()) })
    }

    private suspend fun change(block: suspend () -> Unit) {
        db.withTransaction { block() }
        onChange()
    }

    private suspend fun edit(id: Long, transform: (MovementEntity) -> MovementEntity) = change {
        dao.movement(id)?.let { put(transform(it)); settle(id) }
    }

    /** Renames movements an earlier version named after the account that received them. Cheap, and finds nothing once done. */
    suspend fun repairConcepts() {
        val wrong = dao.movementsNamingAnAccount().mapNotNull { movement -> NoticeParser.repairedConcept(movement.concept)?.let { movement to it } }
        if (wrong.isEmpty()) return
        change {
            wrong.forEach { (movement, concept) ->
                put(movement.copy(concept = concept))
                // Merged movements take their name from their parts again, so those change too.
                dao.parts(movement.id).forEach { part -> NoticeParser.repairedConcept(part.concept)?.let { dao.updatePart(part.copy(concept = it)) } }
            }
        }
    }

    suspend fun resolveReview(id: Long, same: Boolean) = change {
        val doubt = dao.movement(id) ?: return@change
        val target = doubt.reviewOf?.let { dao.movement(it) }
        if (!same || target == null) {
            put(doubt.copy(reviewOf = null, reviewReason = null))
            settle(id)
            return@change
        }
        if (doubt.reviewReason == Reason.DIFFERENT_MERCHANT) {
            val alias = Alias.of(doubt.concept, target.concept)
            dao.putAlias(AliasEntity(alias.first, alias.second))
        }
        if (doubt.reviewReason != Reason.REPEATED) {
            dao.parts(id).forEach { dao.updatePart(it.copy(movementId = target.id)) }
        }
        dao.moveNotices(id, target.id)
        dao.reviewsOf(id).forEach { put(it.copy(reviewOf = target.id)) }
        remove(doubt)
        var kept: MovementEntity = target
        if (target.note.isEmpty() && doubt.note.isNotEmpty()) kept = kept.copy(note = doubt.note)
        // A captured payment counted for the balance and the row of a statement does not: the one kept goes on counting, on the day it was made.
        if (target.imported && !doubt.imported) kept = kept.copy(imported = false, at = doubt.at)
        if (kept != target) put(kept)
        derive(target.id)
        settle(target.id)
    }

    /** Splits a merged movement. Notices already stored never match again, so the decision sticks. */
    suspend fun unmerge(id: Long) = change {
        val parts = dao.parts(id).sortedBy { it.source.isWallet }
        parts.drop(1).forEach { part ->
            val newId = create(part.parsed())
            dao.updatePart(part.copy(movementId = newId))
            dao.notice(part.noticeId)?.let { dao.updateNotice(it.copy(movementId = newId)) }
            settle(newId)
        }
        derive(id)
        settle(id)
    }

    suspend fun unlinkTransfer(id: Long) = change {
        val first = dao.movement(id) ?: return@change
        listOfNotNull(first, first.transferId?.let { dao.movement(it) }).forEach {
            val chosen = categorizer().choose(it.concept, it.kind, it.amountMinor, it.accountId)
            put(it.copy(transferId = null, category = chosen.category, subcategory = chosen.customId))
            settle(it.id)
        }
    }

    suspend fun confirmDirection(id: Long, income: Boolean) = edit(id) {
        it.copy(amountMinor = if (income) abs(it.amountMinor) else -abs(it.amountMinor), needsCheck = false, fixed = true)
    }

    /** The correction is remembered for the next purchases in the same shop. */
    suspend fun setCategory(id: Long, category: Category) = change {
        val movement = dao.movement(id) ?: return@change
        dao.deleteSplitsOf(id)
        put(movement.copy(category = category, subcategory = null, categoryByUser = true))
        settle(id)
        val key = ruleKey(movement.concept, movement.kind)
        if (key.isNotEmpty()) dao.putRule(RuleEntity(key, category))
    }

    /** One of the own categories of the user. The movement counts in its parent, and the shop is remembered. */
    suspend fun setCustomCategory(id: Long, customId: Long) = change {
        val movement = dao.movement(id) ?: return@change
        val own = dao.customCategories().find { it.id == customId } ?: return@change
        dao.deleteSplitsOf(id)
        put(movement.copy(category = own.parent, subcategory = own.id, categoryByUser = true))
        settle(id)
        val key = ruleKey(movement.concept, movement.kind)
        if (key.isNotEmpty()) dao.putRule(RuleEntity(key, own.parent, own.id))
    }

    /** Creates it without [id]. Returns the identity. The name has to be new, and the parent a category that counts. */
    suspend fun saveCustomCategory(id: Long?, name: String, icon: String, parent: Category, color: Long?): Long = db.withTransaction {
        val clean = name.trim()
        require(clean.isNotEmpty() && clean.length <= MAX_CATEGORY_NAME) { "bad name" }
        require(!parent.internal) { "bad parent" }
        require(dao.customCategories().none { it.id != id && it.name.equals(clean, ignoreCase = true) } && Category.entries.none { it.label.equals(clean, ignoreCase = true) }) { "name taken" }
        val own = CustomCategoryEntity(id ?: 0, clean, icon.trim().take(4).ifEmpty { "🏷️" }, parent, color)
        if (id == null) return@withTransaction dao.addCustomCategory(own)
        val old = dao.customCategories().find { it.id == id } ?: error("unknown category")
        dao.updateCustomCategory(own)
        // The movements follow the parent, which is what the statistics and the workbook know.
        if (old.parent != parent) dao.movementsOfCustom(id).forEach { put(it.copy(category = parent)); settle(it.id) }
        id
    }.also { onChange() }

    /** What was in it stays in its parent. */
    suspend fun deleteCustomCategory(id: Long) = change {
        dao.movementsOfCustom(id).forEach { put(it.copy(subcategory = null)); settle(it.id) }
        dao.forgetCustomInRules(id)
        dao.forgetCustomInAdvanced(id)
        dao.deleteCustomCategory(id)
    }

    /**
     * Moves everything of [from] into [into], and [from] is gone: its movements, rules, budgets, recurring payments and the
     * own categories inside it. The categories that only move money between accounts cannot be merged. Returns how many movements moved.
     */
    suspend fun mergeCategories(from: CategoryRef, into: CategoryRef): Int {
        require(from != into) { "same category" }
        val moved = db.withTransaction {
            val customs = dao.customCategories().associateBy { it.id }
            fun parentOf(ref: CategoryRef) = when (ref) { is CategoryRef.Builtin -> ref.category; is CategoryRef.Custom -> (customs[ref.id] ?: error("unknown category")).parent }
            val target = parentOf(into)
            val targetCustom = (into as? CategoryRef.Custom)?.id
            require(!parentOf(from).internal && !target.internal) { "internal category" }
            val builtinToBuiltin = from is CategoryRef.Builtin && into is CategoryRef.Builtin
            val victims = when (from) { is CategoryRef.Builtin -> dao.movementsOfCategory(from.category); is CategoryRef.Custom -> dao.movementsOfCustom(from.id) }
            victims.forEach { put(it.copy(category = target, subcategory = if (builtinToBuiltin) it.subcategory else targetCustom, categoryByUser = true)); settle(it.id) }
            dao.rules().filter { r -> if (from is CategoryRef.Builtin) r.category == from.category else r.customId == (from as CategoryRef.Custom).id }
                .forEach { dao.putRule(RuleEntity(it.merchantKey, target, if (builtinToBuiltin) it.customId else targetCustom)) }
            dao.advancedRules().filter { r -> if (from is CategoryRef.Builtin) r.category == from.category else r.customId == (from as CategoryRef.Custom).id }
                .forEach { dao.deleteAdvancedRule(it.id); dao.addAdvancedRule(it.copy(id = 0, category = target, customId = if (builtinToBuiltin) it.customId else targetCustom)) }
            if (from is CategoryRef.Builtin) {
                dao.moveSplits(from.category, target)
                dao.recurring().filter { it.category == from.category }.forEach { dao.putRecurring(it.copy(category = target)) }
                dao.accounts().filter { it.defaultCategory == from.category }.forEach { dao.putAccount(it.copy(defaultCategory = target)) }
                customs.values.filter { it.parent == from.category }.forEach { dao.updateCustomCategory(it.copy(parent = target)) }
                // Both budgets are now one: their limits add up.
                val budgets = dao.budgets().associate { it.category to it.limitMinor }
                budgets[from.category]?.let { limit -> dao.deleteBudget(from.category); dao.putBudget(BudgetEntity(target, limit + (budgets[target] ?: 0))) }
            } else {
                dao.deleteCustomCategory((from as CategoryRef.Custom).id)
            }
            victims.size
        }
        onChange()
        return moved
    }

    /** A rule that looks at more than the shop. With [older] the movements already there that it covers follow it. Returns how many. */
    suspend fun addAdvancedRule(rule: AdvancedRuleEntity, older: Boolean): Int {
        val core = rule.copy(id = 0).toCore()
        require(core.specificity > 0 && (rule.minMinor ?: 0) <= (rule.maxMinor ?: Long.MAX_VALUE)) { "bad rule" }
        val changed = db.withTransaction {
            val id = dao.addAdvancedRule(rule.copy(id = 0))
            val saved = rule.copy(id = id).toCore()
            if (!older) return@withTransaction 0
            dao.movements().filter { !it.categoryByUser && it.transferId == null && !it.category.internal && saved.matches(it.concept, it.kind, it.amountMinor, it.accountId) && (it.category != rule.category || it.subcategory != rule.customId) }
                .onEach { put(it.copy(category = rule.category, subcategory = rule.customId)); settle(it.id) }.size
        }
        onChange()
        return changed
    }

    suspend fun deleteAdvancedRule(id: Long) = dao.deleteAdvancedRule(id)

    /** How a shop is shown everywhere. Without a name it goes back to what the bank says. */
    suspend fun renameShop(concept: String, display: String?) {
        val key = merchantKey(concept)
        if (key.isEmpty()) return
        val clean = display?.trim().orEmpty().take(MAX_CATEGORY_NAME * 2)
        if (clean.isEmpty()) dao.deleteShopName(key) else dao.putShopName(ShopNameEntity(key, clean))
        onChange()
    }

    suspend fun setSetting(key: String, value: String?) {
        if (value == null) dao.deleteSetting(key) else dao.putSetting(SettingEntity(key, value))
        hints?.hasPlans = true
        onChange()
    }

    /** What an account is by default, and the balance under which it warns. Both are optional. */
    suspend fun setAccountRules(accountId: String, defaultCategory: Category?, minBalanceMinor: Long?) {
        require(defaultCategory?.internal != true && (minBalanceMinor ?: 0) >= 0)
        dao.accounts().find { it.id == accountId }?.let { dao.putAccount(it.copy(defaultCategory = defaultCategory, minBalanceMinor = minBalanceMinor)) }
        hints?.hasPlans = true
        onChange()
    }

    suspend fun setRecurringPaused(id: Long, paused: Boolean) = change { dao.recurring(id)?.let { dao.putRecurring(it.copy(paused = paused)) } }

    /** The new price becomes the expected one. */
    suspend fun acceptPrice(id: Long) = change { dao.recurring(id)?.let { r -> r.lastChargeMinor?.let { dao.putRecurring(r.copy(amountMinor = it, lastChargeMinor = null)) } } }

    /** The rise is no news any more. */
    suspend fun dismissPrice(id: Long) = change { dao.recurring(id)?.let { dao.putRecurring(it.copy(lastChargeMinor = null)) } }

    /** Splits one payment between categories. Fewer than two lines remove the split. Nothing changes if the lines do not add up. */
    suspend fun setSplits(id: Long, lines: List<Pair<Category, Long>>) = change {
        val movement = dao.movement(id) ?: return@change
        if (lines.size >= 2) {
            require(lines.sumOf { it.second } == movement.amountMinor) { "lines do not add up" }
            require(lines.all { it.second != 0L && (it.second > 0) == (movement.amountMinor > 0) && !it.first.internal }) { "bad line" }
        }
        dao.deleteSplitsOf(id)
        if (lines.size >= 2) {
            dao.addSplits(lines.map { SplitEntity(movementId = id, category = it.first, amountMinor = it.second) })
            // The sheet and the workbook know one category per movement: the biggest line.
            put(movement.copy(category = lines.maxBy { abs(it.second) }.first, categoryByUser = true))
        }
        settle(id)
    }

    suspend fun setTags(id: Long, tags: Set<String>) = change {
        dao.movement(id) ?: return@change
        dao.deleteTagsOf(id)
        dao.addTags(tags.mapNotNull(::normalizeTag).distinct().map { MovementTagEntity(id, it) })
    }

    suspend fun addTag(ids: List<Long>, tag: String) = change {
        val clean = normalizeTag(tag) ?: return@change
        dao.addTags(ids.filter { dao.movement(it) != null }.map { MovementTagEntity(it, clean) })
    }

    suspend fun setExcluded(id: Long, excluded: Boolean) = edit(id) { it.copy(excluded = excluded) }

    /** A hold stays out of everything until the real charge replaces it. */
    suspend fun setProvisional(id: Long, provisional: Boolean) = edit(id) { it.copy(provisional = provisional) }

    suspend fun setRefundOf(id: Long, purchase: Long?) = change {
        val movement = dao.movement(id) ?: return@change
        val target = purchase?.let { dao.movement(it) }
        val unlinked = if (movement.kind == Kind.BIZUM) Category.BIZUM else movement.category
        // Pinned either way: what the user says about a refund is never paired again on its own.
        put(movement.copy(refundOf = target?.id, category = target?.category ?: unlinked, categoryByUser = true))
        settle(id)
    }

    suspend fun setReceipt(id: Long, name: String?) = change {
        val movement = dao.movement(id) ?: return@change
        movement.receipt?.takeIf { it != name }?.let { receipts?.delete(it) }
        dao.updateMovement(movement.copy(receipt = name))
    }

    suspend fun duplicate(id: Long) = change {
        val m = dao.movement(id) ?: return@change
        val copy = dao.addMovement(
            m.copy(
                id = 0, uid = UUID.randomUUID().toString(), at = now(), kind = Kind.OTHER, fixed = true, reviewOf = null, reviewReason = null, needsCheck = false,
                transferId = null, recurringId = null, imported = false, provisional = false, refundOf = null, receipt = null, cardLast4 = null,
            ),
        )
        settle(copy)
    }

    /** Both legs of a move between two accounts of the user, linked, so it is neither an income nor an expense. */
    suspend fun addTransfer(fromAccount: String, toAccount: String, amountMinor: Long, concept: String, at: Long) = change {
        require(amountMinor > 0 && fromAccount != toAccount)
        fun leg(minor: Long, account: String) = MovementEntity(
            uid = UUID.randomUUID().toString(), amountMinor = minor, concept = concept.trim(), kind = Kind.TRANSFER, at = at, accountId = account,
            category = Category.SAVINGS, categoryByUser = true, fixed = true,
        )
        val out = dao.addMovement(leg(-amountMinor, fromAccount))
        val into = dao.addMovement(leg(amountMinor, toAccount))
        link(out, into)
        link(into, out)
    }

    /** Two movements the user says are the same move of money. */
    suspend fun linkTransfers(first: Long, second: Long) = change {
        if (first == second || dao.movement(first) == null || dao.movement(second) == null) return@change
        link(first, second)
        link(second, first)
    }

    suspend fun saveTemplate(template: ReadingTemplate) = change {
        dao.addTemplate(ReadingTemplateEntity(source = template.source, pattern = template.pattern, income = template.income, createdAt = now()))
        // What could not be read before may be readable now.
        dao.requeueUnrecognized(template.source)
        hints?.hasPendingNotices = true
    }.also { processPending() }

    suspend fun deleteTemplate(id: Long) = dao.deleteTemplate(id)

    suspend fun setCustomCategories(ids: List<Long>, customId: Long) = ids.forEach { setCustomCategory(it, customId) }

    suspend fun setCategories(ids: List<Long>, category: Category) = ids.forEach { setCategory(it, category) }

    suspend fun setAccounts(ids: List<Long>, accountId: String?) = change {
        ids.forEach { id -> dao.movement(id)?.let { put(it.copy(accountId = accountId)); settle(id) } }
    }

    suspend fun deleteManyUndoable(ids: List<Long>): (suspend Ledger.() -> Unit)? {
        val undos = ids.mapNotNull { deleteUndoable(it) }
        if (undos.isEmpty()) return null
        return { undos.reversed().forEach { undo -> undo() } }
    }

    suspend fun sourceActivity(): List<SourceActivity> = dao.partsBySource()

    /** With [older] the movements that followed the rule change too. */
    suspend fun changeRule(key: String, category: Category, older: Boolean) = change {
        val rules = dao.rules()
        val old = rules.find { it.merchantKey == key } ?: return@change
        dao.putRule(RuleEntity(key, category))
        if (!older) return@change
        followersOf(old, rules, dao.movements()).filter { it.category != category }.forEach {
            put(it.copy(category = category))
            settle(it.id)
        }
    }

    /** What is already classified stays as it is. */
    suspend fun deleteRule(key: String) = dao.deleteRule(key)

    /** The two names are asked about again the next time. */
    suspend fun deleteAlias(alias: AliasEntity) = dao.deleteAlias(alias.first, alias.second)

    suspend fun addManual(amountMinor: Long, concept: String, category: Category, accountId: String?, at: Long, note: String = "", subcategory: Long? = null) = change {
        val id = dao.addMovement(
            MovementEntity(
                uid = UUID.randomUUID().toString(), amountMinor = amountMinor, concept = concept.trim(), kind = Kind.OTHER,
                at = at, accountId = accountId, category = category, categoryByUser = true, fixed = true, note = note.cleanNote(), subcategory = subcategory,
            ),
        )
        settle(id)
    }

    suspend fun update(id: Long, amountMinor: Long, concept: String, accountId: String?, at: Long) = change {
        val old = dao.movement(id) ?: return@change
        // The lines of a split no longer add up to another amount.
        if (old.amountMinor != amountMinor) dao.deleteSplitsOf(id)
        put(old.copy(amountMinor = amountMinor, currency = EUR, concept = concept.trim(), accountId = accountId, at = at, needsCheck = false, fixed = true))
        settle(id)
    }

    /** Only the note: the amount and the shop still follow the notices. */
    suspend fun setNote(id: Long, note: String) = edit(id) { it.copy(note = note.cleanNote()) }

    private fun String.cleanNote() = replace(lineBreaks, " ").trim().take(MAX_NOTE)

    /** The notice stays stored without a movement, so rereading it does not bring the movement back. */
    suspend fun delete(id: Long) = change { dropMovement(id) }

    private suspend fun dropMovement(id: Long, keepReceipt: Boolean = false) {
        val movement = dao.movement(id) ?: return
        dao.moveNotices(id, null)
        dao.reviewsOf(id).forEach { put(it.copy(reviewOf = null, reviewReason = null)); settle(it.id) }
        movement.transferId?.let { dao.movement(it) }?.let { put(it.copy(transferId = null)); settle(it.id) }
        dao.deleteParts(id)
        dao.deleteSplitsOf(id)
        dao.deleteTagsOf(id)
        if (!keepReceipt) movement.receipt?.let { receipts?.delete(it) }
        remove(movement)
    }

    /** What undoes a change. Kept in memory only for a few seconds, then it is forgotten. */
    suspend fun deleteUndoable(id: Long): (suspend Ledger.() -> Unit)? {
        val movement = dao.movement(id) ?: return null
        val parts = dao.parts(id)
        val notices = dao.noticeIdsOf(id)
        val reviews = dao.reviewsOf(id)
        val partner = movement.transferId?.let { dao.movement(it) }
        val splits = dao.splitsOf(id)
        val tags = dao.tagsOf(id)
        change { dropMovement(id, keepReceipt = true) }
        return { restoreDeleted(movement, parts, notices, reviews, partner, splits, tags) }
    }

    private suspend fun restoreDeleted(movement: MovementEntity, parts: List<PartEntity>, notices: List<Long>, reviews: List<MovementEntity>, partner: MovementEntity?, splits: List<SplitEntity>, tags: List<MovementTagEntity>) = change {
        if (dao.movement(movement.id) != null) return@change
        dao.addMovement(movement)
        parts.forEach { dao.addPart(it) }
        if (splits.isNotEmpty()) dao.addSplits(splits)
        if (tags.isNotEmpty()) dao.addTags(tags)
        if (notices.isNotEmpty()) dao.relinkNotices(notices, movement.id)
        reviews.forEach { doubt -> dao.movement(doubt.id)?.let { put(it.copy(reviewOf = movement.id, reviewReason = doubt.reviewReason)); settle(it.id) } }
        partner?.let { dao.movement(it.id) }?.let { put(it.copy(transferId = movement.id)); settle(it.id) }
        recount(null, movement)
        settle(movement.id)
    }

    suspend fun dismissSuggestionUndoable(suggestion: DismissedSuggestionEntity): suspend Ledger.() -> Unit {
        dao.dismissSuggestion(suggestion)
        return { dao.undismissSuggestion(suggestion.accountId, suggestion.merchantKey) }
    }

    suspend fun dismissNoticeUndoable(id: Long): (suspend Ledger.() -> Unit)? {
        val before = dao.notice(id)?.status ?: return null
        dao.dismissNotice(id)
        return { dao.setNoticeStatus(id, before) }
    }

    private suspend fun remove(movement: MovementEntity) {
        dao.deleteMovement(movement)
        recount(movement, null)
        enqueue(listOf(movement), deleted = true)
    }

    /** Gives a captured movement the identity it already has in the imported data. */
    suspend fun adopt(id: Long, uid: String) {
        val movement = dao.movement(id) ?: return
        dao.forgetOutbox(movement.uid)
        put(movement.copy(uid = uid))
        settle(id)
    }

    /**
     * Adds the rows that are not in the account yet. Each known movement answers for one row only, so importing the same
     * statement twice adds nothing and two equal purchases stay as two.
     * With [updateBalance] the account takes the last balance, plus what was captured after the statement.
     */
    suspend fun importStatement(accountId: String, statement: Statement, updateBalance: Boolean, applyUnits: Boolean = false): StatementResult = db.withTransaction {
        val batch = UUID.randomUUID().toString()
        val present = dao.movementsOfAccount(accountId).filter { it.currency == EUR && it.reviewOf == null }
            .groupByTo(HashMap(), { it.amountMinor }) { it to it.date(zone) }
        val matched = HashMap<Int, MovementEntity>()
        fun pair(test: (MovementEntity, LocalDate, StatementRow) -> Long?) {
            statement.rows.forEachIndexed { i, row ->
                if (i in matched) return@forEachIndexed
                val equal = present[row.amountMinor] ?: return@forEachIndexed
                val best = equal.mapNotNull { pair -> test(pair.first, pair.second, row)?.let { it to pair } }.minByOrNull { it.first }?.second
                    ?: return@forEachIndexed
                equal.remove(best)
                matched[i] = best.first
            }
        }
        fun apart(day: LocalDate, other: LocalDate) = abs(ChronoUnit.DAYS.between(day, other))
        // A date read from a statement does not change. After it, exact dates first, so a payment of the day before does not take the place of another.
        pair { movement, day, row -> 0L.takeIf { movement.imported && day == row.date } }
        pair { movement, day, row -> 0L.takeIf { !movement.imported && day == (row.valueDate ?: row.date) } }
        pair { movement, day, row -> 0L.takeIf { !movement.imported && day == row.date } }
        // The bank may charge a captured payment days later.
        pair { movement, day, row ->
            minOf(apart(day, row.date), apart(day, row.valueDate ?: row.date)).takeIf { !movement.imported && it <= 3 }
        }
        val unmatched = statement.rows.filterIndexed { i, _ -> i !in matched }
        val doubts = offerCopies(statement, matched, present)
        matched.forEach { (i, movement) ->
            if (movement.concept.isBlank() && statement.rows[i].concept.isNotBlank()) {
                dao.movement(movement.id)?.let { put(it.copy(concept = statement.rows[i].concept)) }
            }
        }
        val categorizer = categorizer()
        val findAsset = assetFinder()
        val new = unmatched.map { row ->
            MovementEntity(
                uid = UUID.randomUUID().toString(), amountMinor = row.amountMinor, concept = row.concept, kind = row.kind,
                at = row.date.atTime(12, 0).atZone(zone).toInstant().toEpochMilli(), accountId = accountId,
                category = categorizer.categorize(row.concept, row.kind, row.amountMinor, accountId), fixed = true, imported = true, importBatch = batch,
            ).let { it.copy(assetId = findAsset(it)) }
        }
        dao.addMovements(new)
        new.forEach { recount(null, it) }
        enqueue(new)
        val last = statement.lastBalance
        var before: AccountEntity? = null
        val account = dao.accounts().find { it.id == accountId }
        if (updateBalance && last != null && account != null) {
            val later = present.values.flatten().filter { (movement, day) -> !movement.imported && !movement.pending && day >= statement.rows.last().date }
            before = account
            dao.putAccount(account.copy(openingMinor = last + later.sumOf { (movement, _) -> movement.amountMinor }, openingAt = now()))
        } else if (account?.openingMinor != null) {
            // Statement rows never count by themselves, so those charged after the starting balance are added to it.
            val since = Instant.ofEpochMilli(account.openingAt).atZone(zone).toLocalDate()
            val newer = unmatched.filter { it.date > since }.sumOf { it.amountMinor }
            if (newer != 0L) {
                before = account
                dao.putAccount(account.copy(openingMinor = account.openingMinor + newer))
            }
        }
        // The next statement of this account is then recognised by its number.
        dao.accounts().find { it.id == accountId }?.let { current ->
            if (statement.accountTail != null && current.ibanTail != statement.accountTail) dao.putAccount(current.copy(ibanTail = statement.accountTail))
        }
        val updated = if (applyUnits && unmatched.isNotEmpty()) applyPositions(statement.copy(rows = unmatched).positions) else 0
        StatementResult(added = unmatched.size, known = statement.rows.size - unmatched.size, batch = batch.takeIf { unmatched.isNotEmpty() }, before = before, unitsUpdated = updated, doubts = doubts)
    }.also { pairRefunds(); onChange() }

    /**
     * A payment left twice: the row already came in from an earlier statement under the day it was charged, and the copy
     * captured when it was made is still there. Nothing is removed; the user says whether they are the same.
     */
    private suspend fun offerCopies(statement: Statement, matched: Map<Int, MovementEntity>, present: Map<Long, List<Pair<MovementEntity, LocalDate>>>): Int {
        val left = present.values.flatten().filter { (movement, _) -> !movement.imported && !movement.pending && movement.transferId == null }.toMutableList()
        var doubts = 0
        matched.forEach { (i, known) ->
            val row = statement.rows[i]
            val paid = row.valueDate ?: return@forEach
            if (!known.imported || paid >= row.date) return@forEach
            val copy = left.firstOrNull { (movement, day) -> movement.amountMinor == row.amountMinor && day >= paid.minusDays(2) && day < row.date } ?: return@forEach
            left.remove(copy)
            val doubt = dao.movement(copy.first.id) ?: return@forEach
            put(doubt.copy(reviewOf = known.id, reviewReason = Reason.LATE))
            settle(doubt.id)
            doubts++
        }
        return doubts
    }

    /** Units bought or sold, exact, for the funds the statement names by ISIN. Only rows that were not there yet get here. */
    private suspend fun applyPositions(positions: Map<String, Double>): Int {
        var updated = 0
        dao.assets().filter { it.isin != null && positions.containsKey(it.isin) }.forEach { asset ->
            val units = (asset.units + positions.getValue(asset.isin!!)).coerceAtLeast(0.0)
            dao.updateAsset(asset.copy(units = units, unitsEstimated = false, unitsAt = now()))
            updated++
        }
        return updated
    }

    /**
     * Takes what was changed in the workbook, unless the phone changed that movement later (its change is still waiting to leave).
     * The note of the workbook goes to its own field and the note of the app is never touched.
     */
    suspend fun applyExcelEdits(edits: List<io.github.danix29.piggybank.sync.ExcelEdit>): Int = db.withTransaction {
        var applied = 0
        edits.forEach { edit ->
            val movement = dao.movementsByUid(listOf(edit.uid)).firstOrNull() ?: return@forEach
            if ((dao.outboxOf(edit.uid)?.changedAt ?: 0) >= edit.editedAt) return@forEach
            val category = Category.entries.find { it.label == edit.category && it != movement.category }
                ?.takeIf { dao.splitsOf(movement.id).isEmpty() && !movement.pending }
            val note = edit.note.trim().take(MAX_NOTE)
            var changed = false
            if (note != movement.excelNote) { dao.updateMovements(listOf(movement.copy(excelNote = note))); changed = true }
            if (category != null) {
                dao.movement(movement.id)?.let { put(it.copy(category = category, subcategory = null, categoryByUser = true)) }
                settle(movement.id)
                changed = true
            }
            if (changed) applied++
        }
        applied
    }.also { if (it > 0) onChange() }

    /** Removes what a statement added. With [before] the balance goes back to what it was. */
    suspend fun undoImport(batch: String, before: AccountEntity? = null): Int = db.withTransaction {
        val all = dao.movementsOfBatch(batch)
        all.forEach { dropMovement(it.id) }
        before?.let { old -> dao.accounts().find { it.id == old.id }?.let { dao.putAccount(it.copy(openingMinor = old.openingMinor, openingAt = old.openingAt)) } }
        all.size
    }.also { onChange() }

    /** Adds the movements and accounts of a copy that this phone does not have yet. What is already here is left as it is. */
    suspend fun mergeBackup(snapshot: Snapshot): Int = db.withTransaction {
        val have = dao.movements().mapTo(HashSet()) { it.uid }
        val accounts = dao.accounts().mapTo(HashSet()) { it.id }
        snapshot.accounts.filter { it.id !in accounts }.forEach { dao.putAccount(it) }
        val splits = snapshot.splits.groupBy { it.movementId }
        val tags = snapshot.tags.groupBy { it.movementId }
        val added = mutableListOf<MovementEntity>()
        snapshot.movements.filter { it.uid !in have }.forEach { m ->
            // References to other rows of the copy would point at something else here.
            val clean = m.copy(
                id = 0, transferId = null, reviewOf = null, refundOf = null, assetId = null, debtId = null, receipt = null, subcategory = null,
                recurringId = null,
            )
            val id = dao.addMovement(clean)
            splits[m.id]?.let { dao.addSplits(it.map { s -> s.copy(id = 0, movementId = id) }) }
            tags[m.id]?.let { dao.addTags(it.map { t -> t.copy(movementId = id) }) }
            added += clean.copy(id = id)
        }
        enqueue(added.filter { !it.fromPc })
        added.size
    }.also { onChange() }

    suspend fun setBalance(accountId: String, minor: Long?) = change {
        dao.accounts().find { it.id == accountId }?.let { startBalance(it, minor) }
    }

    suspend fun startBalance(account: AccountEntity, minor: Long?) = dao.putAccount(account.copy(openingMinor = minor, openingAt = now()))

    /** [prefix] is the app it belongs to; without one the account stands on its own. */
    suspend fun addAccount(prefix: String, label: String, minor: Long?, asOf: LocalDate? = null) = change {
        val id = prefix.ifEmpty { "own" } + "_" + UUID.randomUUID().toString().take(8)
        dao.putAccount(AccountEntity(id, label.trim(), minor, openingAt(asOf)))
    }

    /** "On this day I had X": what happened that day is already inside the figure, so the count starts after it. Never in the future. */
    private fun openingAt(asOf: LocalDate?): Long =
        asOf?.plusDays(1)?.atStartOfDay(zone)?.toInstant()?.toEpochMilli()?.minus(1)?.coerceAtMost(now()) ?: now()

    /** Without [minor] only the name changes, so the balance keeps counting from where it did. */
    suspend fun editAccount(id: String, label: String, minor: Long?, asOf: LocalDate? = null) = change {
        val account = dao.accounts().find { it.id == id } ?: return@change
        val renamed = account.copy(label = label.trim())
        dao.putAccount(if (minor == null) renamed else renamed.copy(openingMinor = minor, openingAt = openingAt(asOf)))
        if (renamed.label != account.label) enqueue(dao.movementsOfAccount(id).filter { !it.fromPc })
    }

    /** Its movements stay, without account. The ones that receive notices cannot be removed. */
    suspend fun removeAccount(id: String) = change {
        if (Source.entries.any { it.accountId == id }) return@change
        dao.movementsOfAccount(id).forEach {
            put(it.copy(accountId = null))
            settle(it.id)
        }
        dao.deleteRecurringOfAccount(id)
        dao.forgetAccountOfAssets(id)
        dao.deleteAssetRulesOfAccount(id)
        dao.deleteAccount(id)
    }

    /** Creates it without [id]. The [contributions] already stored are assigned to it. Returns its identity. */
    suspend fun saveAsset(id: Long?, draft: AssetDraft, contributions: List<Long> = emptyList()): Long = db.withTransaction {
        val old = id?.let { dao.asset(it) }
        val asset = draft.applyTo(old, if (old == null) 0 else dao.movementsOfAsset(old.id).sumOf { it.contributedMinor })
        val saved = if (old == null) dao.addAsset(asset) else old.id.also { dao.updateAsset(asset) }
        assign(contributions, saved)
        saved
    }

    /** A figure that changes is a new starting point, like the balance of an account: earlier contributions are already inside. */
    private fun AssetDraft.applyTo(old: AssetEntity?, contributed: Long): AssetEntity {
        val samePrice = old != null && old.symbol == symbol
        val price = quote?.price?.takeIf(::isPrice) ?: old?.lastPrice.takeIf { samePrice }
        val invested = investedMinor ?: contributed
        val investedAt = when {
            investedMinor == null -> 0
            old != null && investedMinor == old.investedMinor -> old.investedAt
            else -> now()
        }
        val sameUnits = old != null && units != null && units == old.units && unitsExact != old.unitsEstimated && samePrice
        val manual = manualValueMinor.takeIf { symbol == null }
        val sameManual = old != null && old.symbol == null && manual == old.manualValueMinor
        return AssetEntity(
            id = old?.id ?: 0, name = name.trim(), type = type, accountId = accountId, isin = isin, symbol = symbol,
            quoteCurrency = quote?.currency ?: old?.quoteCurrency.takeIf { samePrice } ?: EUR,
            units = when {
                symbol == null -> 0.0
                // Estimated units follow the money, so correcting what was paid does not invent a gain or a loss.
                sameUnits && !unitsExact && old!!.investedMinor > 0 -> units!! * invested.coerceAtLeast(0) / old.investedMinor
                units != null -> units
                else -> estimateUnits(invested, price)?.coerceAtLeast(0.0) ?: 0.0
            },
            unitsEstimated = units == null || !unitsExact,
            unitsAt = if (sameUnits) old!!.unitsAt else if (units != null) now() else investedAt,
            investedMinor = invested, investedAt = investedAt, lastPrice = price,
            dayChangePct = if (quote != null) quote.dayChangePct else old?.dayChangePct.takeIf { samePrice },
            priceAt = if (quote != null || (symbol == null && !sameManual)) now() else old?.priceAt.takeIf { samePrice } ?: 0,
            manualValueMinor = manual,
        )
    }

    /** With [remember] the next contributions of the same shop and account go to the same place. */
    suspend fun assignContributions(ids: List<Long>, assetId: Long, remember: Boolean = true) = db.withTransaction { assign(ids, assetId, remember) }

    private suspend fun assign(ids: List<Long>, assetId: Long, remember: Boolean = true) {
        if (dao.asset(assetId) == null) return
        ids.mapNotNull { dao.movement(it) }.filter { it.category == Category.INVESTMENT }.forEach {
            put(it.copy(assetId = assetId))
            val key = merchantKey(it.concept)
            if (remember && key.isNotEmpty()) dao.putAssetRule(AssetRuleEntity(it.accountId.orEmpty(), key, assetId))
        }
    }

    /** Its movements stay, without investment. */
    suspend fun deleteAsset(id: Long) = db.withTransaction {
        dao.forgetAsset(id)
        dao.forgetAssetInRecurring(id)
        dao.deleteEventsOfAsset(id)
        dao.deleteAssetRules(id)
        dao.deleteAsset(id)
    }

    /** [quotes] are by symbol. An asset edited meanwhile only takes the price of its own symbol. */
    suspend fun applyQuotes(quotes: Map<String, Quote>) = db.withTransaction {
        dao.assets().forEach { asset ->
            val quote = asset.symbol?.let { quotes[it] } ?: return@forEach
            if (isPrice(quote.price)) dao.updateAsset(asset.quoted(quote.copy(dayChangePct = quote.dayChangePct?.takeIf { it.isFinite() }), now()))
        }
    }

    suspend fun setBudget(category: Category, limitMinor: Long?) = change {
        hints?.hasPlans = true
        if (limitMinor == null || limitMinor <= 0) dao.deleteBudget(category) else dao.putBudget(BudgetEntity(category, limitMinor))
    }

    suspend fun saveRecurring(recurring: RecurringEntity) = change { hints?.hasPlans = true; dao.putRecurring(recurring) }

    suspend fun deleteRecurring(id: Long) = change { dao.deleteRecurring(id) }

    /** Used both for "already paid" and for "skip this one". */
    suspend fun advanceRecurring(id: Long) = change {
        dao.recurring(id)?.let { dao.putRecurring(it.copy(nextDueDay = it.toCore().following().toEpochDay())) }
    }

    suspend fun dismissSuggestion(suggestion: DismissedSuggestionEntity) = dao.dismissSuggestion(suggestion)

    suspend fun dismissNotice(id: Long) = dao.dismissNotice(id)

    /** Returns how many notices were deleted. The unrecognized ones stay until the user looks at them. */
    suspend fun purge(days: Long = 90): Int {
        val before = now() - days * 86_400_000L
        dao.purgeAlerts(before)
        return dao.purgeNotices(before)
    }

    /** Everything the user has typed or the app has read goes, and the accounts of the banks are back as on the first day. */
    suspend fun wipe() = db.withTransaction {
        dao.clearMovements(); dao.clearParts(); dao.clearAccounts(); dao.clearRules(); dao.clearAliases(); dao.clearBudgets(); dao.clearRecurring()
        dao.clearDismissed(); dao.clearAssets(); dao.clearAssetRules(); dao.clearNotices(); dao.clearOutbox(); dao.clearSentAlerts(); dao.clearSplits(); dao.clearTags(); dao.clearTemplates()
        dao.clearCustomCategories(); dao.clearAdvancedRules(); dao.clearShopNames(); dao.clearSettings()
        dao.clearGoals(); dao.clearWishes(); dao.clearDebts(); dao.clearOwed(); dao.clearTrips(); dao.clearNetWorth(); dao.clearAssetEvents()
        receipts?.deleteAll()
        dao.restoreAccounts(PiggyDatabase.DefaultAccounts.all)
        hints?.hasPendingNotices = false
        hints?.hasPendingOutbox = false
        hints?.hasPlans = false
    }

    suspend fun snapshot(): Snapshot = db.withTransaction {
        Snapshot(
            accounts = dao.accounts(), movements = dao.movements(), parts = dao.allParts().map { it.copy(noticeId = 0) }, rules = dao.rules(), aliases = dao.aliases(),
            budgets = dao.budgets(), recurring = dao.recurring(), dismissed = dao.dismissed(), assets = dao.assets(), assetRules = dao.assetRules(),
            splits = dao.allSplits(), tags = dao.allTags(), templates = dao.templates(),
            customCategories = dao.customCategories(), advancedRules = dao.advancedRules(), shopNames = dao.shopNames(), settings = dao.settings(),
            goals = dao.goals(), wishes = dao.wishes(), debts = dao.debts(), owed = dao.owedList(), trips = dao.trips(),
            netWorth = dao.netWorthPoints(), assetEvents = dao.assetEvents(),
        )
    }

    // ---- goals, wishes, debts, shared expenses and trips

    private fun cleanName(raw: String, max: Int = MAX_PLAN_NAME): String {
        val name = raw.replace(lineBreaks, " ").trim()
        require(name.isNotEmpty() && name.length <= max) { "bad name" }
        return name
    }

    suspend fun saveGoal(goal: GoalEntity) = change {
        require(goal.targetMinor > 0 && goal.savedMinor >= 0)
        dao.putGoal(goal.copy(name = cleanName(goal.name)))
    }

    /** Adds to (or takes from) what was saved. It never goes below zero. */
    suspend fun addToGoal(id: Long, deltaMinor: Long) = change {
        dao.goal(id)?.let { dao.putGoal(it.copy(savedMinor = (it.savedMinor + deltaMinor).coerceAtLeast(0))) }
    }

    suspend fun deleteGoal(id: Long) = change { dao.deleteGoal(id) }

    suspend fun saveWish(wish: WishEntity) = change {
        require(wish.priceMinor > 0 && wish.priority in 1..3)
        dao.putWish(wish.copy(name = cleanName(wish.name)))
    }

    suspend fun setWishBought(id: Long, bought: Boolean) = change { dao.wish(id)?.let { dao.putWish(it.copy(bought = bought)) } }

    suspend fun deleteWish(id: Long) = change { dao.deleteWish(id) }

    suspend fun saveDebt(debt: DebtEntity) = change {
        require(debt.startMinor > 0 && debt.installmentMinor >= 0)
        dao.putDebt(debt.copy(name = cleanName(debt.name)))
    }

    suspend fun deleteDebt(id: Long) = change { dao.unlinkDebt(id); dao.deleteDebt(id) }

    /** A payment that reduces a debt, or null to unlink it. Only money that left an account can be one. */
    suspend fun setDebtOf(movementId: Long, debtId: Long?) = change {
        val movement = dao.movement(movementId) ?: return@change
        require(debtId == null || (movement.amountMinor < 0 && dao.debt(debtId) != null)) { "not a payment" }
        put(movement.copy(debtId = debtId))
        enqueue(listOf(movement))
    }

    suspend fun addOwed(who: String, amountMinor: Long, concept: String, movementId: Long?) = change {
        require(amountMinor > 0)
        require(movementId == null || dao.movement(movementId)?.let { it.amountMinor < 0 } == true) { "not a payment" }
        dao.putOwed(OwedEntity(who = cleanName(who, MAX_PLAN_NAME), amountMinor = amountMinor, concept = concept.cleanNote(), movementId = movementId, createdAt = now()))
    }

    /**
     * An incoming payment settles what somebody owes. It never counts as income: it goes against the payment it
     * gives back (or, without one, out of the statistics).
     */
    suspend fun settleOwed(owedId: Long, incomingId: Long) = change {
        val owed = dao.owed(owedId) ?: return@change
        val incoming = dao.movement(incomingId) ?: return@change
        require(incoming.amountMinor in 1..owed.amountMinor - owed.settledMinor) { "does not fit" }
        dao.putOwed(owed.copy(settledMinor = owed.settledMinor + incoming.amountMinor))
        if (owed.movementId != null && dao.movement(owed.movementId) != null) {
            put(incoming.copy(refundOf = owed.movementId, category = dao.movement(owed.movementId)!!.category, categoryByUser = true))
            settle(incomingId)
        } else {
            put(incoming.copy(excluded = true))
            settle(incomingId)
        }
    }

    /** Paid in cash or by another way: nothing to link. */
    suspend fun settleOwedAmount(owedId: Long, amountMinor: Long) = change {
        val owed = dao.owed(owedId) ?: return@change
        require(amountMinor in 1..owed.amountMinor - owed.settledMinor)
        dao.putOwed(owed.copy(settledMinor = owed.settledMinor + amountMinor))
    }

    suspend fun deleteOwed(id: Long) = change { dao.deleteOwed(id) }

    /** Saves a trip and tags what was already spent inside its dates. */
    suspend fun saveTrip(trip: TripEntity) = change {
        require(trip.endDay >= trip.startDay && (trip.budgetMinor ?: 1) > 0)
        val clean = trip.copy(name = cleanName(trip.name))
        val old = if (clean.id != 0L) dao.trip(clean.id) else null
        old?.let { dao.deleteTagNamed(tripTag(it.toCore())) }
        val id = dao.putTrip(clean).takeIf { it > 0 } ?: clean.id
        val tag = tripTag(clean.copy(id = id).toCore())
        val covered = dao.movements().filter { !it.internal && it.amountMinor < 0 && clean.copy(id = id).toCore().covers(it.date(zone).toEpochDay()) }
        dao.addTags(covered.map { MovementTagEntity(it.id, tag) })
    }

    suspend fun deleteTrip(id: Long) = change {
        dao.trip(id)?.let { dao.deleteTagNamed(tripTag(it.toCore())) }
        dao.deleteTrip(id)
    }

    // ---- net worth, income and sales of investments

    /** One point a day, written when the app is opened. The same figures twice in a row add nothing. */
    suspend fun recordNetWorth(day: Long, liquidMinor: Long, investedMinor: Long) {
        require(investedMinor >= 0)
        val last = dao.lastNetWorthPoint()
        if (last != null && last.day == day && last.liquidMinor == liquidMinor && last.investedMinor == investedMinor) return
        if (last != null && last.day > day) return
        dao.putNetWorthPoint(NetWorthPointEntity(day, liquidMinor, investedMinor))
    }

    /** A dividend or interest. It adds to the total return and changes neither the cost nor the balances. */
    suspend fun addAssetIncome(assetId: Long, kind: AssetEventKind, amountMinor: Long, at: Long) = change {
        require(kind == AssetEventKind.DIVIDEND || kind == AssetEventKind.INTEREST)
        require(amountMinor > 0 && dao.asset(assetId) != null)
        dao.addAssetEvent(AssetEventEntity(assetId = assetId, kind = kind, at = at, amountMinor = amountMinor))
    }

    suspend fun deleteAssetEvent(id: Long) = change { dao.deleteAssetEvent(id) }

    /**
     * A sale of [fraction] of an asset that paid [proceedsMinor]. The cost and the units of that part leave the asset,
     * so do not also link the withdrawal. The gain is an estimate, not a tax figure.
     */
    suspend fun sellAsset(assetId: Long, fraction: Double, proceedsMinor: Long, at: Long) = change {
        val asset = dao.asset(assetId) ?: return@change
        val gain = requireNotNull(realizedGain(asset.investedMinor, fraction, proceedsMinor)) { "bad sale" }
        val cost = (asset.investedMinor * fraction).roundToLong()
        dao.updateAsset(asset.shrunk(fraction))
        dao.addAssetEvent(AssetEventEntity(assetId = assetId, kind = AssetEventKind.SALE, at = at, amountMinor = proceedsMinor, costMinor = cost, realizedMinor = gain))
    }

    /** Moves [fraction] of a fund into another one. The cost goes with it, and no gain is counted: it is not taxed yet. */
    suspend fun switchFunds(fromId: Long, toId: Long, fraction: Double, at: Long) = change {
        require(fromId != toId && fraction > 0 && fraction <= 1)
        val from = dao.asset(fromId) ?: return@change
        val to = dao.asset(toId) ?: return@change
        val cost = (from.investedMinor * fraction).roundToLong()
        val value = (from.holding.currentValueMinor * fraction).roundToLong()
        dao.updateAsset(from.shrunk(fraction))
        dao.updateAsset(to.copy(investedMinor = to.investedMinor + cost, manualValueMinor = if (to.symbol == null) (to.manualValueMinor ?: to.investedMinor) + value else to.manualValueMinor))
        dao.addAssetEvent(AssetEventEntity(assetId = fromId, kind = AssetEventKind.SWITCH, at = at, amountMinor = value, costMinor = cost, toAssetId = toId))
    }

    private fun AssetEntity.shrunk(fraction: Double) = copy(
        investedMinor = investedMinor - (investedMinor * fraction).roundToLong(), units = (units * (1 - fraction)).coerceAtLeast(0.0),
        manualValueMinor = manualValueMinor?.let { it - (it * fraction).roundToLong() },
    )

    /** Units worked out from the price of the day of each contribution. Only for assets with a price source. */
    suspend fun estimateUnitsFromHistory(assetId: Long, history: List<DayPrice>) = change {
        val asset = dao.asset(assetId)?.takeIf { it.symbol != null && it.unitsEstimated } ?: return@change
        val flows = dao.movementsOfAsset(assetId).filter { it.contributedMinor != 0L }.map { Flow(it.date(zone).toEpochDay(), -it.contributedMinor) }
        val units = unitsFromHistory(flows, history) ?: return@change
        dao.updateAsset(asset.copy(units = units, unitsAt = now()))
    }

    /** A recurring payment that is a contribution to an investment, or none. */
    suspend fun setRecurringAsset(recurringId: Long, assetId: Long?) = change {
        val payment = dao.recurring(recurringId) ?: return@change
        require(assetId == null || dao.asset(assetId) != null)
        dao.putRecurring(payment.copy(assetId = assetId))
    }

    /** Replaces everything, or nothing if any row does not fit. The stored notices stay, so they are not read twice. */
    suspend fun restore(snapshot: Snapshot) = change {
        dao.clearMovements()
        dao.clearParts()
        dao.clearAccounts()
        dao.clearRules()
        dao.clearAliases()
        dao.clearBudgets()
        dao.clearRecurring()
        dao.clearDismissed()
        dao.clearAssets()
        dao.clearAssetRules()
        dao.clearSplits()
        dao.clearTags()
        dao.clearTemplates()
        dao.clearCustomCategories()
        dao.clearAdvancedRules()
        dao.clearShopNames()
        dao.clearSettings()
        dao.clearGoals(); dao.clearWishes(); dao.clearDebts(); dao.clearOwed(); dao.clearTrips(); dao.clearNetWorth(); dao.clearAssetEvents()
        dao.unlinkNotices()
        val known = snapshot.accounts.map { it.id }.toSet()
        dao.restoreAccounts(snapshot.accounts + PiggyDatabase.DefaultAccounts.all.filter { it.id !in known })
        dao.addMovements(snapshot.movements)
        dao.restoreParts(snapshot.parts)
        dao.restoreRules(snapshot.rules)
        dao.restoreAliases(snapshot.aliases)
        dao.restoreBudgets(snapshot.budgets)
        dao.restoreRecurring(snapshot.recurring)
        dao.restoreDismissed(snapshot.dismissed)
        dao.restoreAssets(snapshot.assets)
        dao.restoreAssetRules(snapshot.assetRules)
        dao.addSplits(snapshot.splits)
        dao.addTags(snapshot.tags)
        dao.restoreTemplates(snapshot.templates)
        dao.restoreCustomCategories(snapshot.customCategories)
        dao.restoreAdvancedRules(snapshot.advancedRules)
        dao.restoreShopNames(snapshot.shopNames)
        dao.restoreSettings(snapshot.settings)
        dao.restoreGoals(snapshot.goals); dao.restoreWishes(snapshot.wishes); dao.restoreDebts(snapshot.debts)
        dao.restoreOwed(snapshot.owed); dao.restoreTrips(snapshot.trips)
        dao.restoreNetWorth(snapshot.netWorth); dao.restoreAssetEvents(snapshot.assetEvents)
        // A queued change of a movement that is gone would be read as a deletion, and the sheet should not lose it.
        dao.forgetOutboxUpdates()
        // The sheet may have a later state of the rest.
        enqueue(snapshot.movements.filter { !it.fromPc })
    }
}

/** The ones [rule] is in charge of, except those to which the user gave another category by hand. */
fun followersOf(rule: RuleEntity, rules: List<RuleEntity>, movements: List<MovementEntity>): List<MovementEntity> {
    val keys = rules.map { it.merchantKey }
    return movements.filter {
        it.transferId == null && (!it.categoryByUser || it.category == rule.category) &&
            ruleKey(it.concept, it.kind).let { key -> key.isNotEmpty() && ruleInCharge(keys, key) == rule.merchantKey }
    }
}

/** Current balance of every account whose starting point is known. */
fun balances(accounts: List<AccountEntity>, movements: List<MovementEntity>): Map<String, Long> {
    val known = accounts.filter { it.openingMinor != null }
    if (known.isEmpty()) return emptyMap()
    // One pass over the movements instead of one per account.
    val byId = known.associateBy { it.id }
    val sums = HashMap<String, Long>()
    for (m in movements) {
        val account = m.accountId?.let(byId::get) ?: continue
        if (m.at > account.openingAt && !m.pending && !m.imported) sums.merge(account.id, m.amountMinor, Long::plus)
    }
    return known.associate { it.id to it.openingMinor!! + (sums[it.id] ?: 0L) }
}

package io.github.danix29.piggybank.ui

import io.github.danix29.piggybank.core.Category
import io.github.danix29.piggybank.core.HistoryCharge
import io.github.danix29.piggybank.core.Kind
import io.github.danix29.piggybank.core.MonthSummary
import io.github.danix29.piggybank.core.Shortfall
import io.github.danix29.piggybank.core.Source
import io.github.danix29.piggybank.core.Suggestion
import io.github.danix29.piggybank.core.merchantKey
import io.github.danix29.piggybank.core.shortfalls
import io.github.danix29.piggybank.core.suggest
import io.github.danix29.piggybank.core.summarize
import io.github.danix29.piggybank.data.AccountEntity
import io.github.danix29.piggybank.data.DismissedSuggestionEntity
import io.github.danix29.piggybank.data.MovementEntity
import io.github.danix29.piggybank.data.NoticeEntity
import io.github.danix29.piggybank.data.PiggyDao
import io.github.danix29.piggybank.data.RecurringEntity
import io.github.danix29.piggybank.data.balances
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

data class UiState(
    val movements: List<MovementEntity> = emptyList(),
    val sources: Map<Long, Set<Source>> = emptyMap(),
    val accounts: List<AccountEntity> = emptyList(),
    val balances: Map<String, Long> = emptyMap(),
    val budgets: Map<Category, Long> = emptyMap(),
    val recurring: List<RecurringEntity> = emptyList(),
    val shortfalls: List<Shortfall> = emptyList(),
    val suggestions: List<Suggestion> = emptyList(),
    val unread: List<NoticeEntity> = emptyList(),
    val zone: ZoneId = ZoneId.systemDefault(),
) {
    val reviews: List<MovementEntity> = movements.filter { it.pending }
    private val byId = movements.associateBy { it.id }
    fun movement(id: Long?): MovementEntity? = byId[id]
    fun accountLabel(id: String?): String? = accounts.find { it.id == id }?.label
    fun summary(month: YearMonth): MonthSummary = summarize(movements.map { it.line(zone) }, month)

    /** Same movements that [summary] counts on each side: a refund belongs to the expenses. */
    fun flow(month: YearMonth, income: Boolean): List<MovementEntity> = movements.filter {
        !it.pending && !it.internal && YearMonth.from(it.date(zone)) == month && income == (it.amountMinor > 0 && !it.refund)
    }

    /** Where the money went or came from, largest first. */
    fun origins(month: YearMonth, income: Boolean): List<Origin> =
        flow(month, income).groupBy { merchantKey(it.concept) }.map { (key, all) ->
            Origin(if (key.isEmpty()) "Sin nombre" else all.first().concept, all.sumOf { if (income) it.amountMinor else -it.amountMinor }, all)
        }.sortedByDescending { it.total }
}

data class Origin(val name: String, val total: Long, val movements: List<MovementEntity>)

private class Ledgered(val movements: List<MovementEntity>, val sources: Map<Long, Set<Source>>, val accounts: List<AccountEntity>)
private class Planned(val budgets: Map<Category, Long>, val recurring: List<RecurringEntity>, val dismissed: List<DismissedSuggestionEntity>)

fun observeUi(dao: PiggyDao, zone: ZoneId = ZoneId.systemDefault(), daysAhead: Int = 7): Flow<UiState> {
    val ledger = combine(dao.observeMovements(), dao.observeParts(), dao.observeAccounts()) { movements, parts, accounts ->
        Ledgered(movements, parts.groupBy({ it.movementId }, { it.source }).mapValues { it.value.toSet() }, accounts)
    }
    val plan = combine(dao.observeBudgets(), dao.observeRecurring(), dao.observeDismissed()) { budgets, recurring, dismissed ->
        Planned(budgets.associate { it.category to it.limitMinor }, recurring, dismissed)
    }
    return combine(ledger, plan, dao.observeUnread()) { l, p, unread ->
        val today = LocalDate.now(zone)
        val balances = balances(l.accounts, l.movements)
        val payments = p.recurring.map { it.toCore() }
        val history = l.movements.filter { !it.pending && it.accountId != null && it.kind != Kind.BIZUM && it.transferId == null }
            .map { HistoryCharge(it.concept, it.amountMinor, it.accountId!!, it.date(zone)) }
        UiState(
            movements = l.movements, sources = l.sources, accounts = l.accounts, balances = balances,
            budgets = p.budgets, recurring = p.recurring, unread = unread, zone = zone,
            shortfalls = shortfalls(balances, payments, today, daysAhead),
            suggestions = suggest(history, payments, today)
                .filter { s -> p.dismissed.none { it.accountId == s.accountId && it.merchantKey == merchantKey(s.name) } },
        )
    }.flowOn(Dispatchers.Default)
}

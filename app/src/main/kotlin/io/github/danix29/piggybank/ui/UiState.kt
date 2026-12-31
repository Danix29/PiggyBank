package io.github.danix29.piggybank.ui

import io.github.danix29.piggybank.core.BudgetSettings
import io.github.danix29.piggybank.core.Category
import io.github.danix29.piggybank.core.HistoryCharge
import io.github.danix29.piggybank.core.Kind
import io.github.danix29.piggybank.core.LedgerLine
import io.github.danix29.piggybank.core.MonthSummary
import io.github.danix29.piggybank.core.Portfolio
import io.github.danix29.piggybank.core.Shortfall
import io.github.danix29.piggybank.core.Source
import io.github.danix29.piggybank.core.Suggestion
import io.github.danix29.piggybank.core.amountSearchText
import io.github.danix29.piggybank.core.merchantKey
import io.github.danix29.piggybank.core.searchKey
import io.github.danix29.piggybank.core.netWorth
import io.github.danix29.piggybank.core.portfolioOf
import io.github.danix29.piggybank.core.projectMonthExpense
import io.github.danix29.piggybank.core.shortfalls
import io.github.danix29.piggybank.core.suggest
import io.github.danix29.piggybank.core.summarize
import io.github.danix29.piggybank.core.upcomingInMonth
import io.github.danix29.piggybank.data.AccountEntity
import io.github.danix29.piggybank.data.AdvancedRuleEntity
import io.github.danix29.piggybank.data.AssetEntity
import io.github.danix29.piggybank.data.AssetEventEntity
import io.github.danix29.piggybank.data.BudgetEntity
import io.github.danix29.piggybank.data.CustomCategoryEntity
import io.github.danix29.piggybank.data.DebtEntity
import io.github.danix29.piggybank.data.DismissedSuggestionEntity
import io.github.danix29.piggybank.data.GoalEntity
import io.github.danix29.piggybank.data.MovementEntity
import io.github.danix29.piggybank.data.NetWorthPointEntity
import io.github.danix29.piggybank.data.NoticeEntity
import io.github.danix29.piggybank.data.OwedEntity
import io.github.danix29.piggybank.data.PiggyDao
import io.github.danix29.piggybank.data.RecurringEntity
import io.github.danix29.piggybank.data.SettingEntity
import io.github.danix29.piggybank.data.ShopNameEntity
import io.github.danix29.piggybank.data.SplitEntity
import io.github.danix29.piggybank.data.TripEntity
import io.github.danix29.piggybank.data.WishEntity
import io.github.danix29.piggybank.data.balances
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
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
    val listening: Set<Source> = Source.entries.toSet(),
    val assets: List<AssetEntity> = emptyList(),
    val splits: Map<Long, List<SplitEntity>> = emptyMap(),
    val tags: Map<Long, Set<String>> = emptyMap(),
    val customCategories: List<CustomCategoryEntity> = emptyList(),
    val advancedRules: List<AdvancedRuleEntity> = emptyList(),
    val shopNames: Map<String, String> = emptyMap(),
    val appSettings: Map<String, String> = emptyMap(),
    val netWorthPoints: List<NetWorthPointEntity> = emptyList(),
    val assetEvents: List<AssetEventEntity> = emptyList(),
    val goals: List<GoalEntity> = emptyList(),
    val wishes: List<WishEntity> = emptyList(),
    val debts: List<DebtEntity> = emptyList(),
    val owed: List<OwedEntity> = emptyList(),
    val trips: List<TripEntity> = emptyList(),
) {
    // What a screen does not show is not worked out: the state is rebuilt after every change of any table.
    val budgetSettings: BudgetSettings by lazy(LazyThreadSafetyMode.NONE) { BudgetSettings.of(appSettings) }
    private val customById by lazy(LazyThreadSafetyMode.NONE) { customCategories.associateBy { it.id } }
    fun customName(id: Long?): String? = id?.let { customById[it]?.name }

    /** What a movement is called: its own category, or the built-in one. */
    fun categoryName(m: MovementEntity): String = m.subcategory?.let { customById[it]?.name } ?: m.category.label
    fun categoryIcon(m: MovementEntity): String = m.subcategory?.let { customById[it]?.icon } ?: m.category.icon

    /** The name the user gave to the shop, or what the bank says. */
    fun displayName(concept: String): String = shopNames[merchantKey(concept)] ?: concept

    /** The tags in use, the most used first. */
    val allTags: List<String> by lazy(LazyThreadSafetyMode.NONE) {
        tags.values.flatten().groupingBy { it }.eachCount().entries.sortedWith(compareBy({ -it.value }, { it.key })).map { it.key }
    }

    /** The ones worth showing. [accounts] keeps them all, because a hidden account still owns its name. */
    val shownAccounts: List<AccountEntity> by lazy(LazyThreadSafetyMode.NONE) {
        visibleAccounts(accounts, movements.mapNotNullTo(mutableSetOf()) { it.accountId }, listening)
    }
    val reviews: List<MovementEntity> by lazy(LazyThreadSafetyMode.NONE) { movements.filter { it.pending && !it.provisional } }
    /** What the app could not classify and nobody has: the screen that offers to review them and the review itself agree on it. */
    val uncategorized: List<MovementEntity> by lazy(LazyThreadSafetyMode.NONE) {
        movements.filter { it.category == Category.OTHER && it.subcategory == null && !it.categoryByUser && !it.pending && !it.internal && it.amountMinor != 0L }
    }
    private val byId by lazy(LazyThreadSafetyMode.NONE) { movements.associateBy { it.id } }
    fun movement(id: Long?): MovementEntity? = byId[id]
    private val accountLabels = accounts.associate { it.id to it.label }
    fun accountLabel(id: String?): String? = accountLabels[id]
    /** Worked out once per change of the data, not once per screen and per month. */
    val lines: List<LedgerLine> by lazy(LazyThreadSafetyMode.NONE) {
        movements.flatMap { m ->
            val parts = splits[m.id]
            val paid = settledPurchase(m)
            val line = LedgerLine(
                m.amountMinor, m.category, paid?.accountId ?: m.accountId, dayOf(paid ?: m), m.internal, m.pending,
                // Without its expense, a payment from a friend is money in like any other.
                paid != null || m.refund && m.kind == Kind.CARD,
            )
            // A split payment counts in each of its categories.
            if (parts == null) listOf(line) else parts.map { line.copy(amountMinor = it.amountMinor, category = it.category) }
        }
    }
    /** The expense [m] gives money back for, from a friend or from the shop: it counts there, on that day and account. */
    fun settledPurchase(m: MovementEntity): MovementEntity? = if (m.amountMinor <= 0) null else movement(m.refundOf)

    /** What was given back for each expense. */
    val refunded: Map<Long, Long> by lazy(LazyThreadSafetyMode.NONE) {
        movements.filter { it.refundOf != null && it.amountMinor > 0 }.groupBy { it.refundOf!! }.mapValues { (_, all) -> all.sumOf { it.amountMinor } }
    }
    private val summaries = HashMap<YearMonth, MonthSummary>()
    /** The same month is asked by several blocks of a screen: it is summed once per state. */
    fun summary(month: YearMonth): MonthSummary = summaries.getOrPut(month) { summarize(lines, month) }

    /** Day of each movement, worked out once: converting the instant is the costliest part of filtering. */
    private val days by lazy(LazyThreadSafetyMode.NONE) { HashMap<Long, LocalDate>(movements.size * 2).also { map -> movements.forEach { map[it.id] = it.date(zone) } } }
    fun dayOf(m: MovementEntity): LocalDate = days[m.id] ?: m.date(zone)

    /** Everything a search can match in a movement, already folded, so each keystroke only looks for words. */
    private val haystacks by lazy(LazyThreadSafetyMode.NONE) {
        HashMap<Long, String>(movements.size * 2).also { map ->
            movements.forEach {
                map[it.id] = searchKey(
                    listOf(
                        it.concept, displayName(it.concept), it.note, it.category.label, categoryName(it), accountLabel(it.accountId).orEmpty(),
                        tags[it.id].orEmpty().joinToString(" "), amountSearchText(it.amountMinor),
                    ).joinToString(" "),
                )
            }
        }
    }
    fun searchText(m: MovementEntity): String = haystacks[m.id] ?: ""

    /** The key of a shop is made with regular expressions: it is worked out once per movement and state, not once per screen that groups. */
    private val merchantKeys by lazy(LazyThreadSafetyMode.NONE) { HashMap<Long, String>(movements.size * 2).also { map -> movements.forEach { map[it.id] = merchantKey(it.concept) } } }
    fun merchantKeyOf(m: MovementEntity): String = merchantKeys[m.id] ?: merchantKey(m.concept)

    /** Movements by day and by month, in the order of [movements]. */
    private val byDay by lazy(LazyThreadSafetyMode.NONE) { movements.groupBy { dayOf(it) } }
    private val byMonth by lazy(LazyThreadSafetyMode.NONE) { movements.groupBy { YearMonth.from(dayOf(it)) } }
    fun movementsOn(day: LocalDate): List<MovementEntity> = byDay[day].orEmpty()
    fun movementsIn(month: YearMonth): List<MovementEntity> = byMonth[month].orEmpty()

    /** The charges of each recurring payment, how many movements each own category has and what each tag has spent. */
    val chargesOf: Map<Long, List<MovementEntity>> by lazy(LazyThreadSafetyMode.NONE) { movements.filter { it.recurringId != null }.groupBy { it.recurringId!! } }
    val usesOfCustom: Map<Long, Int> by lazy(LazyThreadSafetyMode.NONE) { movements.mapNotNull { it.subcategory }.groupingBy { it }.eachCount() }
    val spentByTag: Map<String, Long> by lazy(LazyThreadSafetyMode.NONE) {
        HashMap<String, Long>().also { totals ->
            movements.forEach { m -> if (m.amountMinor < 0 && !m.internal && !m.pending) tags[m.id]?.forEach { totals.merge(it, -m.amountMinor, Long::plus) } }
        }
    }

    val portfolio: Portfolio by lazy(LazyThreadSafetyMode.NONE) { portfolioOf(assets.map { it.holding }) }
    val netWorth: Long by lazy(LazyThreadSafetyMode.NONE) { netWorth(balances, portfolio) }

    /** The funds of one account are a single portfolio for the user. Largest first. */
    val portfolios: List<AssetGroup> by lazy(LazyThreadSafetyMode.NONE) { assets.groupBy { it.accountId ?: "asset ${it.id}" }.map { (key, all) ->
        val sorted = all.sortedByDescending { it.holding.currentValueMinor }
        AssetGroup(key, if (all.size == 1) all.single().name else accountLabel(key) ?: bankOf(key).label, sorted, portfolioOf(all.map { it.holding }))
    }.sortedByDescending { it.total.valueMinor } }

    /** Contributions that still belong to no investment, together by shop and account. */
    val unassigned: List<Contributions> by lazy(LazyThreadSafetyMode.NONE) {
        movements
            .filter { it.category == Category.INVESTMENT && it.assetId == null && !it.pending && it.transferId == null }
            .groupBy { it.accountId to merchantKeyOf(it) }.values.map { all -> Contributions(all.first().concept, all.first().accountId, all) }
    }

    /** The recurring payments already made are not part of the pace: they will not happen again this month. */
    fun forecast(today: LocalDate): Forecast {
        val month = YearMonth.from(today)
        val spent = summary(month).expense
        val paid = flow(month, income = false).filter { it.recurringId != null }.sumOf { -it.amountMinor }
        val upcoming = upcomingInMonth(recurring.filter { !it.category.internal }.map { it.toCore() }, today)
        return Forecast(paid + projectMonthExpense(spent - paid, today.dayOfMonth, month.lengthOfMonth(), upcoming), upcoming)
    }

    /** Same movements that [summary] counts on each side: a refund belongs to the expenses. */
    fun flow(month: YearMonth, income: Boolean): List<MovementEntity> = movements.filter {
        YearMonth.from(dayOf(settledPurchase(it) ?: it)) == month && !it.pending && !it.internal && income == (it.amountMinor > 0 && !it.refund)
    }

    /** Where the money went or came from, largest first. */
    fun origins(month: YearMonth, income: Boolean, accounts: Set<String> = emptySet()): List<Origin> =
        flow(month, income).filter { accounts.isEmpty() || it.accountId in accounts }.groupBy { merchantKeyOf(settledPurchase(it) ?: it) }.map { (key, all) ->
            Origin(if (key.isEmpty()) "Sin nombre" else all.first().let { settledPurchase(it) ?: it }.concept, all.sumOf { if (income) it.amountMinor else -it.amountMinor }, all)
        }.sortedByDescending { it.total }
}

data class Forecast(val total: Long, val upcoming: Long)

data class AssetGroup(val key: String, val label: String, val assets: List<AssetEntity>, val total: Portfolio)

data class Contributions(val name: String, val accountId: String?, val movements: List<MovementEntity>) {
    val total: Long get() = movements.sumOf { it.contributedMinor }
}

data class Origin(val name: String, val total: Long, val movements: List<MovementEntity>)

private class Ledgered(
    val movements: List<MovementEntity>, val sources: Map<Long, Set<Source>>, val accounts: List<AccountEntity>,
    val splits: Map<Long, List<SplitEntity>>, val tags: Map<Long, Set<String>>,
)
private class Planned(
    val budgets: Map<Category, Long>, val recurring: List<RecurringEntity>, val dismissed: List<DismissedSuggestionEntity>,
    val customs: List<CustomCategoryEntity>, val advanced: List<AdvancedRuleEntity>, val shopNames: Map<String, String>, val settings: Map<String, String>,
    val goals: List<GoalEntity>, val wishes: List<WishEntity>, val debts: List<DebtEntity>, val owed: List<OwedEntity>, val trips: List<TripEntity>,
    val netWorth: List<NetWorthPointEntity>, val events: List<AssetEventEntity>,
)

/** Repeats the last result while it receives the very same objects. */
private class Memo<T> {
    private var inputs: List<Any>? = null
    private var result: T? = null

    fun of(vararg current: Any, compute: () -> T): T {
        val same = inputs?.let { old -> old.size == current.size && old.indices.all { old[it] === current[it] } } ?: false
        if (!same) {
            result = compute()
            inputs = current.toList()
        }
        @Suppress("UNCHECKED_CAST")
        return result as T
    }
}

/** Each table is read once and, thanks to distinctUntilChanged, keeps the same list until its content changes. */
fun observeUi(
    dao: PiggyDao, listening: Flow<Set<Source>> = flowOf(Source.entries.toSet()), zone: ZoneId = ZoneId.systemDefault(), daysAhead: Int = 7,
): Flow<UiState> = flow {
    val ledger = combine(
        dao.observeMovements().distinctUntilChanged(), dao.observePartSources().distinctUntilChanged(), dao.observeAccounts().distinctUntilChanged(),
        dao.observeSplits().distinctUntilChanged(), dao.observeTags().distinctUntilChanged(),
    ) { movements, parts, accounts, splits, tags ->
        Ledgered(
            movements, parts.groupBy({ it.movementId }, { it.source }).mapValues { it.value.toSet() }, accounts,
            splits.groupBy { it.movementId }, tags.groupBy({ it.movementId }, { it.tag }).mapValues { it.value.toSet() },
        )
    }
    val plan = combine(
        listOf(
            dao.observeBudgets().distinctUntilChanged(), dao.observeRecurring().distinctUntilChanged(), dao.observeDismissed().distinctUntilChanged(),
            dao.observeCustomCategories().distinctUntilChanged(), dao.observeAdvancedRules().distinctUntilChanged(),
            dao.observeShopNames().distinctUntilChanged(), dao.observeSettings().distinctUntilChanged(),
            dao.observeGoals().distinctUntilChanged(), dao.observeWishes().distinctUntilChanged(), dao.observeDebts().distinctUntilChanged(),
            dao.observeOwed().distinctUntilChanged(), dao.observeTrips().distinctUntilChanged(),
            dao.observeNetWorth().distinctUntilChanged(), dao.observeAssetEvents().distinctUntilChanged(),
        ),
    ) { all ->
        @Suppress("UNCHECKED_CAST")
        Planned(
            (all[0] as List<BudgetEntity>).associate { it.category to it.limitMinor }, all[1] as List<RecurringEntity>, all[2] as List<DismissedSuggestionEntity>,
            all[3] as List<CustomCategoryEntity>, all[4] as List<AdvancedRuleEntity>, (all[5] as List<ShopNameEntity>).associate { it.merchantKey to it.display },
            (all[6] as List<SettingEntity>).associate { it.key to it.value },
            all[7] as List<GoalEntity>, all[8] as List<WishEntity>, all[9] as List<DebtEntity>, all[10] as List<OwedEntity>, all[11] as List<TripEntity>,
            all[12] as List<NetWorthPointEntity>, all[13] as List<AssetEventEntity>,
        )
    }

    val balanceMemo = Memo<Map<String, Long>>()
    val suggestionMemo = Memo<List<Suggestion>>()
    emitAll(
        combine(
            ledger, plan, dao.observeUnread().distinctUntilChanged(), listening.distinctUntilChanged(), dao.observeAssets().distinctUntilChanged(),
        ) { l, p, unread, sources, assets ->
            val today = LocalDate.now(zone)
            val balances = balanceMemo.of(l.accounts, l.movements) { balances(l.accounts, l.movements) }
            UiState(
                movements = l.movements, sources = l.sources, accounts = l.accounts, balances = balances,
                budgets = p.budgets, recurring = p.recurring, unread = unread, zone = zone, listening = sources, assets = assets, splits = l.splits, tags = l.tags,
                customCategories = p.customs, advancedRules = p.advanced, shopNames = p.shopNames, appSettings = p.settings,
                netWorthPoints = p.netWorth, assetEvents = p.events, goals = p.goals, wishes = p.wishes, debts = p.debts, owed = p.owed, trips = p.trips,
                shortfalls = shortfalls(balances, p.recurring.map { it.toCore() }, today, daysAhead),
                suggestions = suggestionMemo.of(l.movements, p.recurring, p.dismissed) { suggestions(l.movements, p, today, zone) },
            )
        },
    )
}.flowOn(Dispatchers.Default)

private fun suggestions(movements: List<MovementEntity>, plan: Planned, today: LocalDate, zone: ZoneId): List<Suggestion> {
    val history = movements.filter { it.amountMinor < 0 && !it.pending && it.accountId != null && it.kind != Kind.BIZUM && it.transferId == null }
        .map { HistoryCharge(it.concept, it.amountMinor, it.accountId!!, it.date(zone)) }
    val dismissed = plan.dismissed.map { it.accountId to it.merchantKey }.toSet()
    return suggest(history, plan.recurring.map { it.toCore() }, today).filter { (it.accountId to merchantKey(it.name)) !in dismissed }
}

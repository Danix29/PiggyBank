package io.github.danix29.piggybank.data

import kotlinx.serialization.Serializable

/**
 * Everything the user would miss on another phone. The text of the notices and the address of the sheet are left out on purpose.
 * Fields added later need a default value, so the copies made before can still be read.
 */
@Serializable
data class Snapshot(
    val version: Int = VERSION,
    val accounts: List<AccountEntity>,
    val movements: List<MovementEntity>,
    val parts: List<PartEntity>,
    val rules: List<RuleEntity>,
    val aliases: List<AliasEntity>,
    val budgets: List<BudgetEntity>,
    val recurring: List<RecurringEntity>,
    val dismissed: List<DismissedSuggestionEntity>,
    val assets: List<AssetEntity>,
    val assetRules: List<AssetRuleEntity>,
    val splits: List<SplitEntity> = emptyList(),
    val tags: List<MovementTagEntity> = emptyList(),
    val templates: List<ReadingTemplateEntity> = emptyList(),
    val customCategories: List<CustomCategoryEntity> = emptyList(),
    val advancedRules: List<AdvancedRuleEntity> = emptyList(),
    val shopNames: List<ShopNameEntity> = emptyList(),
    val settings: List<SettingEntity> = emptyList(),
    val goals: List<GoalEntity> = emptyList(),
    val wishes: List<WishEntity> = emptyList(),
    val debts: List<DebtEntity> = emptyList(),
    val owed: List<OwedEntity> = emptyList(),
    val trips: List<TripEntity> = emptyList(),
    val netWorth: List<NetWorthPointEntity> = emptyList(),
    val assetEvents: List<AssetEventEntity> = emptyList(),
) {
    companion object {
        const val VERSION = 1
    }
}

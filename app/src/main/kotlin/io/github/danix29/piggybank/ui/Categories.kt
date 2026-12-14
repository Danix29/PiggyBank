package io.github.danix29.piggybank.ui

import androidx.compose.runtime.Composable
import io.github.danix29.piggybank.core.AdvancedRule
import io.github.danix29.piggybank.core.Chosen
import io.github.danix29.piggybank.core.WhyKind
import io.github.danix29.piggybank.data.CategoryRef
import io.github.danix29.piggybank.data.MovementEntity

/** The category of a movement as the user picks it. */
fun refOf(movement: MovementEntity): CategoryRef = movement.subcategory?.let { CategoryRef.Custom(it) } ?: CategoryRef.Builtin(movement.category)

fun labelOf(ref: CategoryRef, state: UiState): String = when (ref) {
    is CategoryRef.Builtin -> "${ref.category.icon} ${ref.category.label}"
    is CategoryRef.Custom -> state.customCategories.find { it.id == ref.id }?.let { "${it.icon} ${it.name}" } ?: "Categoría borrada"
}

/** The built-in categories, then the ones of the user. [include] narrows them by the built-in one they count in. */
@Composable
fun CategoryChoices(state: UiState, selected: CategoryRef?, include: (io.github.danix29.piggybank.core.Category) -> Boolean = { true }, onSelect: (CategoryRef) -> Unit) {
    val refs = io.github.danix29.piggybank.core.Category.entries.filter(include).map { CategoryRef.Builtin(it) } +
        state.customCategories.filter { include(it.parent) }.map { CategoryRef.Custom(it.id) }
    Choices(refs, selected, { labelOf(it, state) }, onSelect = onSelect)
}

/** In plain words, why a movement has its category. */
fun whyText(chosen: Chosen, byUser: Boolean): String = when {
    byUser -> "La elegiste tú."
    chosen.why == WhyKind.ADVANCED -> "Por una regla tuya."
    chosen.why == WhyKind.LEARNED -> "Por lo que aprendí de «${chosen.detail}»."
    chosen.why == WhyKind.KEYWORD -> "Por la palabra «${chosen.detail}»."
    chosen.why == WhyKind.ACCOUNT -> "Es la categoría por defecto de su cuenta."
    else -> "No he encontrado nada que la defina."
}

/** What a rule of the user says, in one line. */
fun describeRule(rule: AdvancedRule, state: UiState): String {
    val parts = listOfNotNull(
        rule.merchantKey?.let { "comercio «$it»" }, rule.accountId?.let { "cuenta ${state.accountLabel(it) ?: it}" },
        rule.minMinor?.let { "desde ${io.github.danix29.piggybank.formatMoney(it)}" }, rule.maxMinor?.let { "hasta ${io.github.danix29.piggybank.formatMoney(it)}" },
    )
    return parts.joinToString(", ")
}

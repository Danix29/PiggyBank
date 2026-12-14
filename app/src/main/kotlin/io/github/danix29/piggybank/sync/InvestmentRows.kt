package io.github.danix29.piggybank.sync

import io.github.danix29.piggybank.data.AccountEntity
import io.github.danix29.piggybank.data.AssetEntity

/** What goes to the Inversiones tab of the sheet: a plain picture of each investment now. */
fun investmentRows(assets: List<AssetEntity>, accounts: List<AccountEntity>): List<InvestmentRow> {
    val labels = accounts.associate { it.id to it.label }
    return assets.sortedBy { it.name }.map {
        InvestmentRow(
            name = it.name.take(120), type = it.type.label, account = labels[it.accountId].orEmpty().take(120), symbol = it.symbol.orEmpty().take(120),
            investedMinor = it.investedMinor, valueMinor = it.holding.currentValueMinor, units = it.units.takeIf { u -> u.isFinite() } ?: 0.0,
        )
    }
}

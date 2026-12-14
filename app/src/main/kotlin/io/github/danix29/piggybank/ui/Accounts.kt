package io.github.danix29.piggybank.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.danix29.piggybank.core.Source
import io.github.danix29.piggybank.data.AccountEntity
import io.github.danix29.piggybank.formatMoney

/**
 * One color per app, in an order checked so that neighbours stay apart for color-blind readers.
 * Blue and red also mean income and expense in the charts, so a bank color always goes next to its name.
 */
enum class Bank(val prefix: String, val label: String, val dark: Color, val light: Color) {
    B100("b100", "B100", Color(0xFFD28E05), Color(0xFFF2A600)),
    MYINVESTOR("myinvestor", "MyInvestor", Color(0xFF338CED), Color(0xFF257DE0)),
    SANTANDER("santander", "Santander", Color(0xFFEB6263), Color(0xFFEC4647)),
    TRADE_REPUBLIC("trade_republic", "Trade Republic", Color(0xFF00A888), Color(0xFF00B894)),
    REVOLUT("revolut", "Revolut", Color(0xFF9887EF), Color(0xFF6A4CE2)),
    AXA("axa", "AXA", Color(0xFFE24D8B), Color(0xFFEE7FAC)),
    CASH("cash", "Efectivo", Color(0xFF0AAC23), Color(0xFF008A17)),
    BBVA("bbva", "BBVA", Color(0xFF7AA7FF), Color(0xFF2B5BD7)),
    CAIXABANK("caixabank", "CaixaBank", Color(0xFF4FC3F7), Color(0xFF0277BD)),
    ING("ing", "ING", Color(0xFFFF7043), Color(0xFFD84315)),
    OPENBANK("openbank", "Openbank", Color(0xFFD1A5A0), Color(0xFF8D6E63)),
    N26("n26", "N26", Color(0xFF80CBC4), Color(0xFF00695C)),
    WISE("wise", "Wise", Color(0xFFD4E157), Color(0xFF9E9D24)),
    PAYPAL("paypal", "PayPal", Color(0xFF90A4AE), Color(0xFF37474F)),
    OTHER("", "", Color(0xFF8C8C8C), Color(0xFF7A7676)),
}

/** "b100_save" belongs to the app "b100". */
fun bankOf(accountId: String?): Bank = Bank.entries.find {
    it != Bank.OTHER && accountId != null && (accountId == it.prefix || accountId.startsWith(it.prefix + "_"))
} ?: Bank.OTHER

/** [total] is null while no account of the group has a known balance. */
data class AccountGroup(val bank: Bank, val label: String, val accounts: List<AccountEntity>, val total: Long?)

fun groupAccounts(accounts: List<AccountEntity>, balances: Map<String, Long>): List<AccountGroup> =
    accounts.groupBy { account -> bankOf(account.id).let { if (it == Bank.OTHER) account.id else it.prefix } }.map { (_, members) ->
        val bank = bankOf(members.first().id)
        AccountGroup(
            bank = bank, label = if (bank == Bank.OTHER) members.first().label else bank.label,
            accounts = members.sortedWith(compareBy({ it.id != bank.prefix }, { it.label })),
            total = members.mapNotNull { balances[it.id] }.takeIf { it.isNotEmpty() }?.sum(),
        )
    }.sortedBy { it.bank }

private const val MAX_NAME = 40

/** What is wrong with the name of an account, or null. The workbook tells accounts apart by name, so it has to be unique. */
fun accountNameError(name: String, ownId: String?, accounts: List<AccountEntity>): String? {
    val wanted = name.trim()
    return when {
        wanted.isEmpty() -> "Ponle un nombre."
        wanted.length > MAX_NAME -> "Demasiado largo."
        accounts.any { it.id != ownId && it.label.equals(wanted, ignoreCase = true) } -> "Ya tienes una cuenta con ese nombre."
        else -> null
    }
}

/** The ones that receive notices always exist; the rest are up to the user. */
fun canRemove(accountId: String): Boolean = Source.entries.none { it.accountId == accountId }

/** Leaves out the accounts of apps that are turned off and were never used. */
fun visibleAccounts(accounts: List<AccountEntity>, usedIds: Set<String>, sources: Set<Source>): List<AccountEntity> = accounts.filter { account ->
    val source = Source.entries.find { it.accountId == account.id }
    source == null || source in sources || account.openingMinor != null || account.id in usedIds
}

@Composable
fun Bank.color(): Color = if (LocalDark.current) dark else light

@Composable
fun BankDot(bank: Bank) = Box(Modifier.size(10.dp).background(bank.color(), CircleShape))

/** Share of each app in the total. Debts and empty accounts have no share. */
@Composable
fun ShareBar(groups: List<AccountGroup>) {
    val shares = groups.filter { (it.total ?: 0) > 0 }
    if (shares.size < 2) return
    Row(Modifier.fillMaxWidth().padding(bottom = 10.dp).height(8.dp).clip(RoundedCornerShape(4.dp)), Arrangement.spacedBy(2.dp)) {
        // A sliver stays visible for the smallest ones.
        val sum = shares.sumOf { it.total!! }
        shares.forEach { Box(Modifier.weight((it.total!!.toFloat() / sum).coerceAtLeast(0.008f)).fillMaxHeight().background(it.bank.color())) }
    }
}

/** A header per app with its subtotal and, below, its accounts when there are several. */
@Composable
fun AccountGroups(groups: List<AccountGroup>, balances: Map<String, Long>, missing: String?, onClick: ((AccountEntity) -> Unit)?) = groups.forEach { group ->
    val single = group.accounts.singleOrNull()
    AccountLine(group.label, group.total ?: if (single == null) null else balances[single.id], missing.takeIf { single != null }, group.bank, onClick.takeIf { single != null }?.let { { it(single!!) } })
    if (single == null) {
        Column(Modifier.padding(start = 22.dp, bottom = 6.dp)) {
            group.accounts.forEach { account ->
                val name = if (account.id == group.bank.prefix) "Cuenta" else account.label.removePrefix("${group.label} ").removeSuffix(" ${group.label}")
                AccountLine(name, balances[account.id], missing, null, onClick?.let { { it(account) } })
            }
        }
    }
}

@Composable
private fun AccountLine(label: String, balance: Long?, missing: String?, bank: Bank?, onClick: (() -> Unit)?) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .heightIn(min = if (bank != null || onClick != null) 48.dp else 32.dp).padding(vertical = 4.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        if (bank != null) BankDot(bank)
        Text(label, Modifier.weight(1f), color = if (bank != null) Color.Unspecified else muted, fontWeight = if (bank != null) FontWeight.Medium else null)
        val value = balance?.let { formatMoney(it) } ?: missing
        if (value != null) Text(value, color = if (bank != null && balance != null) Color.Unspecified else muted, fontWeight = if (bank != null) FontWeight.Medium else null)
    }
}

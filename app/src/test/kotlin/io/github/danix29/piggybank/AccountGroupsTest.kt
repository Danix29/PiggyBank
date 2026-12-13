package io.github.danix29.piggybank

import io.github.danix29.piggybank.data.AccountEntity
import io.github.danix29.piggybank.ui.Bank
import io.github.danix29.piggybank.ui.bankOf
import io.github.danix29.piggybank.ui.groupAccounts
import org.junit.Assert.assertEquals
import org.junit.Test

class AccountGroupsTest {
    private fun account(id: String, label: String = id) = AccountEntity(id, label)

    @Test fun `accounts of the same app share its bank`() {
        assertEquals(listOf(Bank.B100, Bank.B100, Bank.SANTANDER), listOf("b100", "b100_save", "santander_fund").map(::bankOf))
        assertEquals(Bank.OTHER, bankOf("b1000"))
        assertEquals(Bank.OTHER, bankOf("car_debt"))
        assertEquals(Bank.OTHER, bankOf(null))
    }

    @Test fun `groups keep a fixed order and add up their accounts`() {
        val accounts = listOf(account("santander"), account("b100_save"), account("cash", "Efectivo"), account("b100"), account("myinvestor_red"))
        val balances = mapOf("santander" to 1L, "b100_save" to 20L, "b100" to 300L, "cash" to 5L)
        val groups = groupAccounts(accounts, balances)
        assertEquals(listOf("B100", "MyInvestor", "Santander", "Efectivo"), groups.map { it.label })
        assertEquals(listOf(320L, null, 1L, 5L), groups.map { it.total })
        assertEquals("main account first", listOf("b100", "b100_save"), groups.first().accounts.map { it.id })
    }

    @Test fun `unrelated accounts are never put together`() {
        val groups = groupAccounts(listOf(account("car_debt", "Deuda"), account("loan", "Préstamo")), emptyMap())
        assertEquals(listOf("Deuda", "Préstamo"), groups.map { it.label })
    }
}

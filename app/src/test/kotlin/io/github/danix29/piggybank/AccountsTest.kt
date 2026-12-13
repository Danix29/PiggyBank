package io.github.danix29.piggybank

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.github.danix29.piggybank.core.Category
import io.github.danix29.piggybank.core.Frequency
import io.github.danix29.piggybank.core.Source
import io.github.danix29.piggybank.data.AccountEntity
import io.github.danix29.piggybank.data.Ledger
import io.github.danix29.piggybank.data.PiggyDatabase
import io.github.danix29.piggybank.data.RecurringEntity
import io.github.danix29.piggybank.data.currentBalances
import io.github.danix29.piggybank.ui.Bank
import io.github.danix29.piggybank.ui.accountNameError
import io.github.danix29.piggybank.ui.bankOf
import io.github.danix29.piggybank.ui.canRemove
import io.github.danix29.piggybank.ui.visibleAccounts
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class AccountsTest {
    private lateinit var db: PiggyDatabase
    private lateinit var ledger: Ledger
    private var clock = 1_000L
    private val dao get() = db.dao()

    @Before fun open() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), PiggyDatabase::class.java)
            .addCallback(PiggyDatabase.DefaultAccounts).build()
        ledger = Ledger(db, ZoneId.of("Europe/Madrid"), now = { clock })
    }

    @After fun close() = db.close()

    private suspend fun named(label: String) = dao.accounts().single { it.label == label }

    @Test fun `new account starts with its balance and moves with its movements`() = runBlocking {
        ledger.addAccount(Bank.SANTANDER.prefix, "  Ahorro ", 10_000)
        val account = named("Ahorro")
        assertEquals(Bank.SANTANDER, bankOf(account.id))
        assertEquals(10_000L, dao.currentBalances()[account.id])
        ledger.addManual(-250, "Compra", Category.OTHER, account.id, 2_000)
        assertEquals(9_750L, dao.currentBalances()[account.id])
    }

    @Test fun `accounts of the same bank do not replace each other`() = runBlocking {
        repeat(3) { ledger.addAccount(Bank.SANTANDER.prefix, "Cuenta $it", it.toLong()) }
        repeat(2) { ledger.addAccount("", "Otra $it", null) }
        assertEquals(5, dao.accounts().count { it.label.startsWith("Cuenta ") || it.label.startsWith("Otra ") })
        assertEquals(Bank.OTHER, bankOf(named("Otra 0").id))
        assertNotNull("the bank account of the notices is still there", dao.accounts().find { it.id == "santander" })
    }

    @Test fun `renaming keeps the balance and its starting point`() = runBlocking {
        ledger.addAccount("", "Hucha", 5_000)
        val id = named("Hucha").id
        ledger.addManual(-100, "Compra", Category.OTHER, id, 2_000)
        clock = 9_000
        ledger.editAccount(id, "Hucha grande", null)
        assertEquals(4_900L, dao.currentBalances()[id])
        ledger.editAccount(id, "Hucha grande", 7_000)
        assertEquals(7_000L, dao.currentBalances()[id])
    }

    @Test fun `removing an account keeps its movements and drops its payments`() = runBlocking {
        ledger.addAccount("", "Vieja", 5_000)
        val id = named("Vieja").id
        ledger.addManual(-100, "Compra", Category.OTHER, id, 2_000)
        listOf(id, "b100").forEach { dao.putRecurring(RecurringEntity(name = it, amountMinor = 1, accountId = it, category = Category.OTHER, frequency = Frequency.MONTHLY, anchorDay = 1, nextDueDay = 1)) }
        ledger.removeAccount(id)
        assertNull(dao.accounts().find { it.id == id })
        assertNull(dao.movements().single().accountId)
        assertEquals(listOf("b100"), dao.recurring().map { it.accountId })
        ledger.removeAccount("b100")
        assertNotNull("notices need it", dao.accounts().find { it.id == "b100" })
    }

    @Test fun `names are required and unique`() {
        val accounts = listOf(AccountEntity("a", "Ahorro"), AccountEntity("b", "Nómina"))
        assertNull(accountNameError("Viajes", null, accounts))
        assertNull("its own name", accountNameError("ahorro", "a", accounts))
        listOf("", "   ", "AHORRO ", "x".repeat(41)).forEach { assertNotNull(it, accountNameError(it, null, accounts)) }
    }

    @Test fun `accounts of apps that are not used stay out of the way`() {
        val accounts = listOf("b100", "revolut", "revolut_x", "santander", "cash").map { AccountEntity(it, it, openingMinor = if (it == "santander") 1 else null) }
        val shown = visibleAccounts(accounts, usedIds = setOf("revolut"), sources = setOf(Source.TRADE_REPUBLIC)).map { it.id }
        assertEquals(listOf("revolut", "revolut_x", "santander", "cash"), shown)
        assertFalse(canRemove("santander"))
        assertTrue(canRemove("santander_1"))
        assertTrue(canRemove("car_debt"))
    }
}

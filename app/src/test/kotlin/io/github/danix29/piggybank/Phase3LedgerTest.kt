package io.github.danix29.piggybank

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.github.danix29.piggybank.alerts.planAlerts
import io.github.danix29.piggybank.backup.Backup
import io.github.danix29.piggybank.core.BudgetSettings
import io.github.danix29.piggybank.core.Category
import io.github.danix29.piggybank.core.Frequency
import io.github.danix29.piggybank.core.SettingKeys
import io.github.danix29.piggybank.core.Source
import io.github.danix29.piggybank.data.AdvancedRuleEntity
import io.github.danix29.piggybank.data.BudgetEntity
import io.github.danix29.piggybank.data.CategoryRef
import io.github.danix29.piggybank.data.Ledger
import io.github.danix29.piggybank.data.PiggyDatabase
import io.github.danix29.piggybank.data.RawNotice
import io.github.danix29.piggybank.data.RecurringEntity
import io.github.danix29.piggybank.data.monthSpending
import io.github.danix29.piggybank.ui.UiState
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/** Made-up shops and amounts. */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class Phase3LedgerTest {
    private val zone = ZoneId.of("Europe/Madrid")
    private val now = System.currentTimeMillis()
    private val minute = 60_000L
    private lateinit var db: PiggyDatabase
    private lateinit var ledger: Ledger
    private val dao get() = db.dao()

    @Before fun open() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), PiggyDatabase::class.java).addCallback(PiggyDatabase.DefaultAccounts).build()
        ledger = Ledger(db, zone, now = { now - 86_400_000L })
    }

    @After fun close() = db.close()

    private suspend fun notice(source: Source, text: String, at: Long = now - minute, key: String = "k$at$text") = ledger.ingest(RawNotice(source, key, "", text, at))
    private suspend fun spend(minor: Long, concept: String, category: Category = Category.OTHER, account: String = "b100") = ledger.addManual(minor, concept, category, account, now - minute)

    // ---- own categories
    @Test fun `an own category counts in its parent and is learned for the shop`() = runBlocking {
        val gas = ledger.saveCustomCategory(null, "Gasolina", "⛽", Category.TRANSPORT, null)
        notice(Source.B100, "Compra de 40,00 € en GASOLINERA SOL con tu tarjeta *1234")
        val first = dao.movements().single()
        ledger.setCustomCategory(first.id, gas)
        assertEquals(listOf(Category.TRANSPORT, gas), dao.movement(first.id)!!.let { listOf(it.category, it.subcategory) })
        assertEquals(mapOf(Category.TRANSPORT to 4_000L), dao.monthSpending(YearMonth.now(zone), zone))
        notice(Source.B100, "Compra de 30,00 € en GASOLINERA SOL con tu tarjeta *1234", now - 30 * minute)
        assertEquals("the next one goes there by itself", listOf(Category.TRANSPORT, gas), dao.movements().maxBy { it.id }.let { listOf(it.category, it.subcategory) })
        ledger.setCategory(first.id, Category.FOOD)
        assertNull("choosing a built-in one forgets the own one", dao.movement(first.id)!!.subcategory)
        assertNull(dao.rules().single().customId)
    }

    @Test fun `names and parents are checked`() = runBlocking {
        ledger.saveCustomCategory(null, "Mascotas", "🐶", Category.OTHER, 0xFF336699)
        listOf("mascotas", " MASCOTAS ", "Supermercado", "", "   ", "x".repeat(25)).forEach {
            assertThrows(it, IllegalArgumentException::class.java) { runBlocking { ledger.saveCustomCategory(null, it, "🐶", Category.OTHER, null) } }
        }
        assertThrows(IllegalArgumentException::class.java) { runBlocking { ledger.saveCustomCategory(null, "Hucha", "🐷", Category.SAVINGS, null) } }
        assertEquals(1, dao.customCategories().size)
        val id = dao.customCategories().single().id
        assertEquals("it may keep its own name", id, ledger.saveCustomCategory(id, "Mascotas", "🐱", Category.OTHER, null))
        assertEquals("🐱", dao.customCategories().single().icon)
    }

    @Test fun `changing the parent moves its movements and deleting keeps them in the parent`() = runBlocking {
        val id = ledger.saveCustomCategory(null, "Veterinario", "🩺", Category.OTHER, null)
        spend(-2_000, "VETERINARIO SOL")
        ledger.setCustomCategory(dao.movements().single().id, id)
        ledger.saveCustomCategory(id, "Veterinario", "🩺", Category.HEALTH, null)
        assertEquals(mapOf(Category.HEALTH to 2_000L), dao.monthSpending(YearMonth.now(zone), zone))
        ledger.deleteCustomCategory(id)
        assertEquals(listOf(Category.HEALTH, null), dao.movements().single().let { listOf(it.category, it.subcategory) })
        assertTrue(dao.customCategories().isEmpty() && dao.rules().single().customId == null)
    }

    // ---- merging
    @Test fun `merging built-in categories moves everything and adds the budgets`() = runBlocking {
        spend(-1_000, "Cena", Category.FOOD); spend(-2_000, "Taller", Category.TRANSPORT)
        ledger.setBudget(Category.FOOD, 10_000); ledger.setBudget(Category.TRANSPORT, 5_000)
        ledger.saveRecurring(RecurringEntity(name = "Comida", amountMinor = 100, accountId = "b100", category = Category.FOOD, frequency = Frequency.MONTHLY, anchorDay = 1, nextDueDay = 1))
        ledger.setAccountRules("cash", Category.FOOD, null)
        ledger.setCategory(dao.movements().first { it.concept == "Cena" }.id, Category.FOOD)
        val own = ledger.saveCustomCategory(null, "Salir", "🍻", Category.FOOD, null)
        ledger.setSplits(dao.movements().first { it.concept == "Taller" }.id, listOf(Category.FOOD to -500L, Category.TRANSPORT to -1_500L))

        assertEquals(1, ledger.mergeCategories(CategoryRef.Builtin(Category.FOOD), CategoryRef.Builtin(Category.TRANSPORT)))
        assertTrue(dao.movements().all { it.category == Category.TRANSPORT })
        assertEquals(mapOf(Category.TRANSPORT to 15_000L), dao.budgets().associate { it.category to it.limitMinor })
        assertEquals(Category.TRANSPORT, dao.recurring().single().category)
        assertEquals(Category.TRANSPORT, dao.rules().single().category)
        assertEquals(Category.TRANSPORT, dao.accounts().single { it.id == "cash" }.defaultCategory)
        assertEquals(Category.TRANSPORT, dao.customCategories().single { it.id == own }.parent)
        assertTrue(dao.allSplits().all { it.category == Category.TRANSPORT })
        assertEquals(mapOf(Category.TRANSPORT to 3_000L), dao.monthSpending(YearMonth.now(zone), zone))
    }

    @Test fun `own categories merge into others and into built-in ones`() = runBlocking {
        val a = ledger.saveCustomCategory(null, "Café", "☕", Category.FOOD, null)
        val b = ledger.saveCustomCategory(null, "Bar", "🍺", Category.FOOD, null)
        spend(-300, "CAFE LUNA"); ledger.setCustomCategory(dao.movements().single().id, a)
        assertEquals(1, ledger.mergeCategories(CategoryRef.Custom(a), CategoryRef.Custom(b)))
        assertEquals(listOf(Category.FOOD, b), dao.movements().single().let { listOf(it.category, it.subcategory) })
        assertEquals(listOf(b), dao.customCategories().map { it.id })
        assertEquals(b, dao.rules().single().customId)
        assertEquals(1, ledger.mergeCategories(CategoryRef.Custom(b), CategoryRef.Builtin(Category.GROCERIES)))
        assertEquals(listOf(Category.GROCERIES, null), dao.movements().single().let { listOf(it.category, it.subcategory) })
        assertTrue(dao.customCategories().isEmpty())
        assertEquals(Category.GROCERIES, dao.rules().single().category)
    }

    @Test fun `categories that only move money cannot be merged and a category cannot join itself`() = runBlocking {
        assertThrows(IllegalArgumentException::class.java) { runBlocking { ledger.mergeCategories(CategoryRef.Builtin(Category.SAVINGS), CategoryRef.Builtin(Category.FOOD)) } }
        assertThrows(IllegalArgumentException::class.java) { runBlocking { ledger.mergeCategories(CategoryRef.Builtin(Category.FOOD), CategoryRef.Builtin(Category.INVESTMENT)) } }
        assertThrows(IllegalArgumentException::class.java) { runBlocking { ledger.mergeCategories(CategoryRef.Builtin(Category.FOOD), CategoryRef.Builtin(Category.FOOD)) } }
        Unit
    }

    // ---- rules
    @Test fun `a rule about the amount reclassifies the past only when asked, and spares what the user chose`() = runBlocking {
        // Read from notices, so nobody chose their category.
        notice(Source.B100, "Compra de 120,00 € en TIENDA SOL con tu tarjeta *1234", now - 50 * minute)
        notice(Source.B100, "Compra de 10,00 € en TIENDA SOL con tu tarjeta *1234", now - 40 * minute)
        notice(Source.B100, "Compra de 150,00 € en TIENDA SOL con tu tarjeta *1234", now - 30 * minute)
        ledger.setCategory(dao.movements().first { it.amountMinor == -15_000L }.id, Category.HOBBIES)
        val rule = AdvancedRuleEntity(merchantKey = "tienda sol", minMinor = 10_000, category = Category.GIFTS)
        assertEquals(1, ledger.addAdvancedRule(rule, older = true))
        assertEquals(mapOf(-12_000L to Category.GIFTS, -1_000L to Category.OTHER, -15_000L to Category.HOBBIES), dao.movements().associate { it.amountMinor to it.category })
        notice(Source.B100, "Compra de 200,00 € en TIENDA SOL con tu tarjeta *1234")
        assertEquals(Category.GIFTS, dao.movements().maxBy { it.id }.category)
        assertEquals(0, ledger.addAdvancedRule(AdvancedRuleEntity(accountId = "santander", category = Category.HEALTH), older = false))
        assertThrows(IllegalArgumentException::class.java) { runBlocking { ledger.addAdvancedRule(AdvancedRuleEntity(category = Category.HEALTH), false) } }
        assertThrows(IllegalArgumentException::class.java) { runBlocking { ledger.addAdvancedRule(AdvancedRuleEntity(minMinor = 500, maxMinor = 100, category = Category.HEALTH), false) } }
        ledger.deleteAdvancedRule(dao.advancedRules().first().id)
        assertEquals(1, dao.advancedRules().size)
    }

    @Test fun `an account has a default category and a minimum`() = runBlocking {
        ledger.setAccountRules("santander", Category.HEALTH, 5_000)
        notice(Source.SANTANDER, "Compra de 9,00 € en KIOSCO ESQUINA con tu tarjeta *1234")
        notice(Source.SANTANDER, "Compra de 9,00 € en MERCADONA con tu tarjeta *1234", now - 20 * minute)
        assertEquals(setOf(Category.HEALTH, Category.GROCERIES), dao.movements().map { it.category }.toSet())
        assertThrows(IllegalArgumentException::class.java) { runBlocking { ledger.setAccountRules("santander", Category.SAVINGS, null) } }
        assertThrows(IllegalArgumentException::class.java) { runBlocking { ledger.setAccountRules("santander", null, -1) } }
        ledger.setAccountRules("santander", null, null)
        assertTrue(dao.accounts().single { it.id == "santander" }.let { it.defaultCategory == null && it.minBalanceMinor == null })
    }

    @Test fun `shops can be shown with another name`() = runBlocking {
        ledger.renameShop("MERCADONA 0123", "Mercadona")
        val state = UiState(shopNames = dao.shopNames().associate { it.merchantKey to it.display })
        assertEquals("Mercadona", state.displayName("MERCADONA 77"))
        assertEquals("OTRA TIENDA", state.displayName("OTRA TIENDA"))
        ledger.renameShop("MERCADONA", "  ")
        assertTrue(dao.shopNames().isEmpty())
        ledger.renameShop("123 456", "Nada")
        assertTrue("a name made of numbers names no shop", dao.shopNames().isEmpty())
    }

    // ---- recurring
    private fun recurring(minor: Long = 1_000, income: Boolean = false, end: LocalDate? = null, name: String = "GIMNASIO SOL") = RecurringEntity(
        name = name, amountMinor = minor, accountId = "b100", category = Category.OTHER, frequency = Frequency.MONTHLY, anchorDay = LocalDate.now(zone).dayOfMonth,
        nextDueDay = LocalDate.now(zone).toEpochDay(), income = income, endDay = end?.toEpochDay(),
    )

    @Test fun `a price that rose is noticed, offered and accepted`() = runBlocking {
        ledger.saveRecurring(recurring())
        notice(Source.B100, "Recibo de GIMNASIO SOL por 10,80 € cargado")
        val charged = dao.recurring().single()
        assertEquals(listOf(1_080L, false), listOf(charged.lastChargeMinor, charged.paused))
        assertTrue("the next one is a month away", charged.nextDueDay > LocalDate.now(zone).toEpochDay())
        val today = LocalDate.now(zone)
        val alert = planAlerts(emptyList(), emptyMap(), emptyMap(), emptyList(), dao.recurring(), today, 3).single()
        assertEquals("price:${charged.id}:1080", alert.key)
        assertTrue(alert.text, "10,80" in alert.text && "10,00" in alert.text)
        assertFalse("without amounts it says none", Regex("\\d+,\\d{2}").containsMatchIn(planAlerts(emptyList(), emptyMap(), emptyMap(), emptyList(), dao.recurring(), today, 3, showAmounts = false).single().text))
        ledger.acceptPrice(charged.id)
        assertEquals(listOf(1_080L, null), dao.recurring().single().let { listOf(it.amountMinor, it.lastChargeMinor) })
        assertTrue(planAlerts(emptyList(), emptyMap(), emptyMap(), emptyList(), dao.recurring(), today, 3).isEmpty())
    }

    @Test fun `a small rise or a dismissed one gives no alert`() = runBlocking {
        ledger.saveRecurring(recurring())
        notice(Source.B100, "Recibo de GIMNASIO SOL por 10,40 € cargado")
        assertTrue(planAlerts(emptyList(), emptyMap(), emptyMap(), emptyList(), dao.recurring(), LocalDate.now(zone), 3).isEmpty())
        val id = dao.recurring().single().id
        dao.putRecurring(dao.recurring().single().copy(lastChargeMinor = 1_500))
        ledger.dismissPrice(id)
        assertNull(dao.recurring().single().lastChargeMinor)
        assertEquals(1_000L, dao.recurring().single().amountMinor)
    }

    @Test fun `an income is matched on the positive side and a finished payment stops`() = runBlocking {
        ledger.saveRecurring(recurring(150_000, income = true, name = "NOMINA SOL"))
        notice(Source.B100, "Has recibido una transferencia de 1.480,00 € de NOMINA SOL")
        assertEquals(1, dao.recurring().single().let { if (it.lastChargeMinor == 148_000L) 1 else 0 })
        ledger.saveRecurring(recurring(end = LocalDate.now(zone)))
        notice(Source.B100, "Recibo de GIMNASIO SOL por 10,00 € cargado", now - 5 * minute)
        val gym = dao.recurring().single { it.name == "GIMNASIO SOL" }
        assertTrue("its last day was today, so it is over", gym.paused)
        notice(Source.B100, "Recibo de GIMNASIO SOL por 10,00 € cargado", now - 4 * minute)
        assertEquals("a paused one matches nothing", 1, dao.movements().count { it.recurringId == gym.id })
        ledger.setRecurringPaused(gym.id, false)
        assertFalse(dao.recurring().single { it.id == gym.id }.paused)
    }

    // ---- alerts and options
    @Test fun `the total budget, the threshold, the rollover and the minimum balance`() {
        val today = LocalDate.of(2026, 12, 14)
        val food = listOf(BudgetEntity(Category.FOOD, 10_000))
        fun keys(options: BudgetSettings, spent: Map<Category, Long>, previous: Map<Category, Long> = emptyMap()) =
            planAlerts(emptyList(), emptyMap(), spent, food, emptyList(), today, 3, options = options, previousSpent = previous).map { it.key }
        assertEquals(emptyList<String>(), keys(BudgetSettings(), mapOf(Category.FOOD to 7_000L)))
        assertEquals(listOf("budget:FOOD:2026-12:WARNING:70"), keys(BudgetSettings(warnPercent = 70), mapOf(Category.FOOD to 7_000L)))
        assertEquals("rollover moves the limit", emptyList<String>(), keys(BudgetSettings(rollover = true), mapOf(Category.FOOD to 12_000L), mapOf(Category.FOOD to 2_000L)))
        assertEquals(listOf("budget:FOOD:2026-12:EXCEEDED"), keys(BudgetSettings(), mapOf(Category.FOOD to 12_000L)))
        assertEquals(listOf("budget:ALL:2026-12:EXCEEDED"), planAlerts(emptyList(), emptyMap(), mapOf(Category.GIFTS to 31_000L), emptyList(), emptyList(), today, 3, options = BudgetSettings(totalMinor = 30_000)).map { it.key })

        val account = io.github.danix29.piggybank.data.AccountEntity("b100", "B100", minBalanceMinor = 5_000)
        val low = planAlerts(listOf(account), mapOf("b100" to 4_000L), emptyMap(), emptyList(), emptyList(), today, 3)
        assertEquals(listOf("low:b100:2026-12-14"), low.map { it.key })
        assertTrue(planAlerts(listOf(account), mapOf("b100" to 5_000L), emptyMap(), emptyList(), emptyList(), today, 3).isEmpty())
        assertTrue("unknown balance gives no alert", planAlerts(listOf(account), emptyMap(), emptyMap(), emptyList(), emptyList(), today, 3).isEmpty())
        assertEquals("one alert a week", listOf("low:b100:2026-12-14"), planAlerts(listOf(account), mapOf("b100" to 0L), emptyMap(), emptyList(), emptyList(), today.plusDays(3), 3).map { it.key })
    }

    @Test fun `settings are kept, read back and survive a backup with everything else`() = runBlocking {
        ledger.setSetting(SettingKeys.TOTAL_BUDGET, "150000"); ledger.setSetting(SettingKeys.ROLLOVER, "1"); ledger.setSetting(SettingKeys.WARN_PERCENT, "90")
        assertEquals(BudgetSettings(150_000, true, 90), BudgetSettings.of(dao.settings().associate { it.key to it.value }))
        assertEquals(BudgetSettings(), BudgetSettings.of(mapOf(SettingKeys.TOTAL_BUDGET to "-5", SettingKeys.WARN_PERCENT to "13", SettingKeys.ROLLOVER to "yes")))
        ledger.setSetting(SettingKeys.ROLLOVER, null)
        val gas = ledger.saveCustomCategory(null, "Gasolina", "⛽", Category.TRANSPORT, null)
        spend(-1_000, "GASOLINERA SOL"); ledger.setCustomCategory(dao.movements().single().id, gas)
        ledger.addAdvancedRule(AdvancedRuleEntity(accountId = "cash", category = Category.GIFTS), false)
        ledger.renameShop("GASOLINERA SOL", "Gasolinera")
        ledger.setAccountRules("cash", Category.FOOD, 1_000)
        val before = ledger.snapshot()
        assertTrue(before.run { listOf(customCategories, advancedRules, shopNames, settings).all { it.isNotEmpty() } })
        val file = Backup.seal(before, "correcto caballo".toCharArray())
        ledger.wipe()
        assertTrue(dao.settings().isEmpty() && dao.customCategories().isEmpty())
        ledger.restore(Backup.open(file, "correcto caballo".toCharArray()))
        assertEquals(before, ledger.snapshot())
        val broken = before.copy(movements = before.movements.map { it.copy(subcategory = 999) })
        assertThrows(io.github.danix29.piggybank.backup.UnreadableBackup::class.java) { Backup.open(Backup.seal(broken, "correcto caballo".toCharArray()), "correcto caballo".toCharArray()) }
        Unit
    }
}

package io.github.danix29.piggybank

import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import io.github.danix29.piggybank.core.AssetType
import io.github.danix29.piggybank.core.Category
import io.github.danix29.piggybank.core.Source
import io.github.danix29.piggybank.data.AdvancedRuleEntity
import io.github.danix29.piggybank.data.AssetEntity
import io.github.danix29.piggybank.data.AssetEventEntity
import io.github.danix29.piggybank.data.AssetEventKind
import io.github.danix29.piggybank.data.AssetRuleEntity
import io.github.danix29.piggybank.data.CustomCategoryEntity
import io.github.danix29.piggybank.data.DebtEntity
import io.github.danix29.piggybank.data.GoalEntity
import io.github.danix29.piggybank.data.MovementTagEntity
import io.github.danix29.piggybank.data.NetWorthPointEntity
import io.github.danix29.piggybank.data.OwedEntity
import io.github.danix29.piggybank.data.PiggyDatabase
import io.github.danix29.piggybank.data.ReadingTemplateEntity
import io.github.danix29.piggybank.data.SettingEntity
import io.github.danix29.piggybank.data.ShopNameEntity
import io.github.danix29.piggybank.data.SplitEntity
import io.github.danix29.piggybank.data.TripEntity
import io.github.danix29.piggybank.data.WishEntity
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class MigrationTest {
    private val context = ApplicationProvider.getApplicationContext<android.app.Application>()

    /** The same database an installed version left behind, built from the schema exported back then. */
    private fun create(name: String, version: Int, fill: SQLiteDatabase.() -> Unit) {
        context.deleteDatabase(name)
        val schema = Json.parseToJsonElement(File("schemas/${PiggyDatabase::class.java.name}/$version.json").readText()).jsonObject["database"]!!.jsonObject
        context.openOrCreateDatabase(name, 0, null).use { db ->
            schema["entities"]!!.jsonArray.map { it.jsonObject }.forEach { entity ->
                val table = entity["tableName"]!!.jsonPrimitive.content
                val indices = entity["indices"]?.jsonArray.orEmpty().map { it.jsonObject["createSql"]!! }
                (listOf(entity["createSql"]!!) + indices).forEach { db.execSQL(it.jsonPrimitive.content.replace("\${TABLE_NAME}", table)) }
            }
            schema["setupQueries"]!!.jsonArray.forEach { db.execSQL(it.jsonPrimitive.content) }
            db.version = version
            db.fill()
        }
    }

    @Test fun `every old version opens at the latest one, keeps its movement and accepts new ones`() = runBlocking {
        (1..6).forEach { version ->
            val name = "chain$version.db"
            create(name, version) {
                execSQL("INSERT INTO account (id, label, openingMinor, openingAt) VALUES ('b100', 'B100', 10000, 5)")
                execSQL(
                    "INSERT INTO movement (id, uid, amountMinor, currency, concept, kind, at, accountId, category, categoryByUser, fixed, needsCheck, imported) " +
                        "VALUES (7, 'u7', -150, 'EUR', 'CAFE EJEMPLO', 'CARD', 10, 'b100', 'FOOD', 1, 0, 0, 0)",
                )
            }
            val db = PiggyDatabase.build(context, name, 1, TimeUnit.MINUTES)
            val dao = db.dao()
            val old = dao.movements().single()
            assertEquals("version $version", listOf("u7", -150L, "", null), listOf(old.uid, old.amountMinor, old.excelNote, old.importBatch))
            dao.addMovement(old.copy(id = 0, uid = "nuevo", importBatch = "lote", excelNote = "x"))
            assertEquals("version $version", 2, dao.movements().size)
            assertEquals(10_000L, dao.accounts().single { it.id == "b100" }.openingMinor)
            db.close()
        }
    }

    @Test fun `version 6 keeps its movements and gains the import batch, the note of the workbook and the account number`() = runBlocking {
        create("six.db", 6) {
            execSQL("INSERT INTO account (id, label, openingAt) VALUES ('b100', 'B100', 0)")
            execSQL("INSERT INTO movement (id, uid, amountMinor, currency, concept, kind, at, accountId, category, categoryByUser, fixed, needsCheck, imported, note, excluded, provisional) VALUES (1, 'u1', -500, 'EUR', 'Tienda', 'CARD', 1000, 'b100', 'OTHER', 0, 0, 0, 0, 'hola', 0, 0)")
        }
        val db = PiggyDatabase.build(context, "six.db", 1, TimeUnit.MINUTES)
        val movement = db.dao().movements().single()
        assertEquals(listOf("hola", "", null), listOf(movement.note, movement.excelNote, movement.importBatch))
        assertNull(db.dao().accounts().first().ibanTail)
        db.close()
    }

    @Test fun `version 5 keeps its recurring payments and gains the history of the net worth`() = runBlocking {
        create("five.db", 5) {
            execSQL("INSERT INTO recurring (id, name, amountMinor, accountId, category, frequency, anchorDay, nextDueDay) VALUES (2, 'Aporte', 5000, 'b100', 'OTHER', 'MONTHLY', 5, 20000)")
        }
        val db = PiggyDatabase.build(context, "five.db", 1, TimeUnit.MINUTES)
        val dao = db.dao()
        assertEquals(listOf("Aporte", null), dao.recurring().single().let { listOf(it.name, it.assetId) })
        dao.putNetWorthPoint(NetWorthPointEntity(20_000, 100, 200))
        dao.addAssetEvent(AssetEventEntity(assetId = 1, kind = AssetEventKind.DIVIDEND, at = 1, amountMinor = 5))
        assertEquals(listOf(1, 1), listOf(dao.netWorthPoints().size, dao.assetEvents().size))
        db.close()
    }

    @Test fun `version 4 keeps its movements and gains goals, debts, shared expenses and trips`() = runBlocking {
        create("four.db", 4) {
            execSQL("INSERT INTO movement (id, uid, amountMinor, currency, concept, kind, at, accountId, category, categoryByUser, fixed, needsCheck, imported, note, excluded, provisional) VALUES (1, 'u1', -2500, 'EUR', 'Cuota', 'OTHER', 1000, 'b100', 'OTHER', 0, 0, 0, 0, '', 0, 0)")
        }
        val db = PiggyDatabase.build(context, "four.db", 1, TimeUnit.MINUTES)
        val dao = db.dao()
        assertEquals(listOf(-2_500L, null), dao.movement(1)!!.let { listOf(it.amountMinor, it.debtId) })
        val debt = dao.putDebt(DebtEntity(name = "Préstamo", startMinor = 100_000, installmentMinor = 10_000))
        val goal = dao.putGoal(GoalEntity(name = "Viaje", targetMinor = 50_000))
        dao.putWish(WishEntity(name = "Teclado", priceMinor = 9_000))
        dao.putOwed(OwedEntity(who = "Marta", amountMinor = 2_000))
        dao.putTrip(TripEntity(name = "Escapada", startDay = 1, endDay = 3))
        assertEquals(listOf(1, 1, 1, 1, 1), listOf(dao.debts().size, dao.goals().size, dao.wishes().size, dao.owedList().size, dao.trips().size))
        assertTrue(debt > 0 && goal > 0)
        db.close()
    }

    @Test fun `version 3 keeps its recurring payments and accounts and gains the own categories`() = runBlocking {
        create("three.db", 3) {
            execSQL("INSERT INTO account (id, label, openingMinor, openingAt) VALUES ('cash', 'Efectivo', 700, 5)")
            execSQL("INSERT INTO recurring (id, name, amountMinor, accountId, category, frequency, anchorDay, nextDueDay) VALUES (4, 'Gimnasio', 3000, 'b100', 'OTHER', 'MONTHLY', 15, 20000)")
            execSQL("INSERT INTO rule (merchantKey, category) VALUES ('tienda sol', 'FOOD')")
        }
        val db = PiggyDatabase.build(context, "three.db", 1, TimeUnit.MINUTES)
        val dao = db.dao()
        val payment = dao.recurring().single()
        assertEquals(listOf("Gimnasio", 3_000L, false, null, false, null), listOf(payment.name, payment.amountMinor, payment.income, payment.endDay, payment.paused, payment.lastChargeMinor))
        assertEquals(listOf(700L, null, null), dao.accounts().single { it.id == "cash" }.let { listOf(it.openingMinor, it.defaultCategory, it.minBalanceMinor) })
        assertNull(dao.rules().single().customId)
        val own = dao.addCustomCategory(CustomCategoryEntity(name = "Mascotas", icon = "🐶", parent = Category.OTHER))
        dao.addAdvancedRule(AdvancedRuleEntity(accountId = "cash", category = Category.FOOD, customId = own))
        dao.putShopName(ShopNameEntity("tienda sol", "Tienda"))
        dao.putSetting(SettingEntity("budget.total", "100"))
        assertEquals(listOf(1, 1, 1, 1), listOf(dao.customCategories().size, dao.advancedRules().size, dao.shopNames().size, dao.settings().size))
        db.close()
    }

    @Test fun `version 2 gains the new tables and the accounts of the new banks`() = runBlocking {
        create("two.db", 2) {
            execSQL("INSERT INTO account (id, label, openingMinor, openingAt) VALUES ('b100', 'B100', 10000, 5)")
            execSQL(
                "INSERT INTO movement (id, uid, amountMinor, currency, concept, kind, at, accountId, category, categoryByUser, fixed, needsCheck, imported, note) " +
                    "VALUES (3, 'u3', -900, 'EUR', 'TIENDA', 'CARD', 10, 'b100', 'FOOD', 0, 0, 0, 0, 'hola')",
            )
        }
        val db = PiggyDatabase.build(context, "two.db", 1, TimeUnit.MINUTES)
        val dao = db.dao()
        val movement = dao.movements().single()
        assertEquals(listOf("u3", "hola", false, false, null, null), listOf(movement.uid, movement.note, movement.excluded, movement.provisional, movement.refundOf, movement.receipt))
        assertEquals(10_000L, dao.accounts().single { it.id == "b100" }.openingMinor)
        assertTrue(listOf("bbva", "caixabank", "ing", "openbank", "n26", "wise", "paypal").all { id -> dao.accounts().any { it.id == id } })
        dao.addSplits(listOf(SplitEntity(movementId = 3, category = Category.FOOD, amountMinor = -400), SplitEntity(movementId = 3, category = Category.OTHER, amountMinor = -500)))
        dao.addTags(listOf(MovementTagEntity(3, "japon")))
        dao.addTemplate(ReadingTemplateEntity(source = Source.B100, pattern = "x", income = false, createdAt = 1))
        assertEquals(listOf(2, 1, 1), listOf(dao.splitsOf(3).size, dao.tagsOf(3).size, dao.templates().size))
        db.close()
    }

    @Test fun `version 1 keeps everything and gains notes and investments`() = runBlocking {
        create("old.db", 1) {
            execSQL("INSERT INTO account (id, label, openingMinor, openingAt) VALUES ('b100', 'B100', 10000, 5)")
            execSQL(
                "INSERT INTO movement (id, uid, amountMinor, currency, concept, kind, at, accountId, category, categoryByUser, fixed, needsCheck, imported) " +
                    "VALUES (7, 'u7', -150, 'EUR', 'CAFE EJEMPLO', 'CARD', 10, 'b100', 'FOOD', 1, 0, 0, 0)",
            )
            execSQL("INSERT INTO rule (merchantKey, category) VALUES ('cafe ejemplo', 'FOOD')")
            execSQL("INSERT INTO outbox (uid, deleted, changedAt) VALUES ('u7', 0, 3)")
        }
        // Room compares the result with the entities when it opens, so any difference in the migration fails here.
        val db = PiggyDatabase.build(context, "old.db", 1, TimeUnit.MINUTES)
        val dao = db.dao()
        val movement = dao.movements().single()
        assertEquals(listOf(7L, "u7", -150L, Category.FOOD, ""), listOf(movement.id, movement.uid, movement.amountMinor, movement.category, movement.note))
        assertNull(movement.assetId)
        assertEquals(10_000L, dao.accounts().single { it.id == "b100" }.openingMinor)
        assertEquals(1, dao.rules().size)
        assertEquals("u7", dao.outbox(5).single().uid)
        val id = dao.addAsset(AssetEntity(name = "Fondo Ejemplo", type = AssetType.FUND, units = 0.004512, lastPrice = 62.7604))
        dao.putAssetRule(AssetRuleEntity("b100", "aportacion", id))
        dao.updateMovement(movement.copy(note = "con Ana", assetId = id))
        assertEquals(0.004512, dao.asset(id)!!.units, 0.0)
        assertEquals("con Ana", dao.movementsOfAsset(id).single().note)
        db.close()
    }
}

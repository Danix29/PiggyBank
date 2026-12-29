package io.github.danix29.piggybank

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.github.danix29.piggybank.backup.Backup
import io.github.danix29.piggybank.backup.UnreadableBackup
import io.github.danix29.piggybank.backup.createRecoveryFile
import io.github.danix29.piggybank.backup.publicKeyOf
import io.github.danix29.piggybank.core.HybridSeal
import io.github.danix29.piggybank.core.RecoveryFile
import io.github.danix29.piggybank.core.AssetType
import io.github.danix29.piggybank.core.Category
import io.github.danix29.piggybank.core.Frequency
import io.github.danix29.piggybank.core.Quote
import io.github.danix29.piggybank.core.Source
import io.github.danix29.piggybank.data.AssetDraft
import io.github.danix29.piggybank.data.DismissedSuggestionEntity
import io.github.danix29.piggybank.data.Ledger
import io.github.danix29.piggybank.data.PiggyDatabase
import io.github.danix29.piggybank.data.RawNotice
import io.github.danix29.piggybank.data.RecurringEntity
import io.github.danix29.piggybank.data.Snapshot
import io.github.danix29.piggybank.data.currentBalances
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class BackupTest {
    private lateinit var old: PiggyDatabase
    private lateinit var new: PiggyDatabase
    private fun password() = "correcto caballo".toCharArray()

    private fun memory() = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), PiggyDatabase::class.java).addCallback(PiggyDatabase.DefaultAccounts).build()

    @Before fun open() { old = memory(); new = memory() }

    @After fun close() { old.close(); new.close() }

    /** A little of everything. */
    private suspend fun fill(ledger: Ledger) {
        ledger.setBalance("b100", 50_000)
        ledger.addAccount("santander", "Ahorro", 1_000)
        ledger.ingest(RawNotice(Source.GOOGLE_WALLET, "w", "LA TASCA", "1,50 € con Visa", 100_000_000_000))
        ledger.ingest(RawNotice(Source.B100, "b", "", "Compra de 1,50 € en HOSTELERIA NORTE", 100_000_060_000))
        val doubt = old.dao().movements().single { it.reviewOf != null }
        ledger.setNote(doubt.id, "cena secreta")
        ledger.resolveReview(doubt.id, same = true)
        ledger.setCategory(old.dao().movements().single().id, Category.FOOD)
        ledger.setBudget(Category.FOOD, 9_000)
        ledger.saveRecurring(RecurringEntity(name = "Luz", amountMinor = 4_000, accountId = "b100", category = Category.OTHER, frequency = Frequency.MONTHLY, anchorDay = 31, nextDueDay = 21_000))
        ledger.dismissSuggestion(DismissedSuggestionEntity("b100", "gimnasio"))
        ledger.addManual(-10_000, "Aportacion mensual", Category.INVESTMENT, "myinvestor", 5)
        val contribution = old.dao().movements().single { it.category == Category.INVESTMENT }
        ledger.saveAsset(null, AssetDraft("Fondo", AssetType.FUND, symbol = "F.F", quote = Quote(33.3, 1.0)), listOf(contribution.id))
    }

    @Test fun `a new phone ends up with the same data`() = runBlocking {
        val ledger = Ledger(old)
        fill(ledger)
        val before = ledger.snapshot()
        val file = Backup.seal(before, password())
        val other = Ledger(new)
        other.addManual(-1, "Algo anterior", Category.OTHER, "cash", 1)
        other.restore(Backup.open(file, password()))
        assertEquals(before, other.snapshot())
        assertEquals(old.dao().currentBalances(), new.dao().currentBalances())
        assertTrue(before.run { listOf(accounts, movements, parts, rules, aliases, budgets, recurring, dismissed, assets, assetRules).all { it.isNotEmpty() } })
        assertEquals("the sheet gets the restored state", before.movements.map { it.uid }.toSet(), new.dao().outbox(50).filter { !it.deleted }.map { it.uid }.toSet())

        val merged = new.dao().movements().single { it.category == Category.FOOD }
        other.unmerge(merged.id)
        assertEquals("joined payments can still be separated", 3, new.dao().movements().size)
    }

    @Test fun `nothing readable is left in the file, not even the notices`() = runBlocking {
        val ledger = Ledger(old)
        fill(ledger)
        val file = Backup.seal(ledger.snapshot(), password())
        assertEquals("PGBK", file.copyOf(4).decodeToString())
        listOf("secreta", "HOSTELERIA", "movements", "b100").forEach { assertFalse(it, it in file.decodeToString()) }
        val json = kotlinx.serialization.json.Json.encodeToString(Snapshot.serializer(), ledger.snapshot())
        assertFalse("the original text of the notice", "Compra de" in json)
        assertFalse("two copies never look the same", file.contentEquals(Backup.seal(ledger.snapshot(), password())))
    }

    private val empty = Snapshot(accounts = emptyList(), movements = emptyList(), parts = emptyList(), rules = emptyList(), aliases = emptyList(), budgets = emptyList(), recurring = emptyList(), dismissed = emptyList(), assets = emptyList(), assetRules = emptyList())

    private fun refused(file: ByteArray, password: CharArray = password()) = assertThrows(UnreadableBackup::class.java) { Backup.open(file, password) }.message!!

    @Test fun `wrong passwords and changed files are refused`() {
        val file = Backup.seal(empty, password())
        assertEquals(empty, Backup.open(file, password()))
        val wrong = refused(file, "correcto caballa".toCharArray())
        assertTrue(wrong, "contraseña" in wrong)
        // Salt, IV, data and authentication tag.
        listOf(6, 22, 35, file.size - 1).forEach { i -> assertEquals(wrong, refused(file.copyOf().also { it[i] = (it[i] + 1).toByte() })) }
        assertEquals(wrong, refused(file.copyOf(file.size - 5)))
        assertTrue("nueva" in refused(file.copyOf().also { it[4] = 3 }))
        listOf(ByteArray(0), "PGBK".toByteArray(), ByteArray(200), "%PDF-1.4 lorem ipsum lorem ipsum lorem ipsum".toByteArray()).forEach { assertEquals("No es una copia de PiggyBank.", refused(it)) }
        assertTrue("20 MB" in refused(ByteArray(Backup.MAX_BYTES.toInt() + 1)))
        assertThrows(IllegalArgumentException::class.java) { Backup.seal(empty, "corta".toCharArray()) }
    }

    @Test fun `a copy for a public key opens only with its recovery file`() = runBlocking {
        val ledger = Ledger(old)
        fill(ledger)
        val before = ledger.snapshot()
        var saved = ByteArray(0)
        val publicKey = createRecoveryFile(password(), write = { saved = it }, read = { saved })
        assertTrue(publicKey.contentEquals(publicKeyOf(saved, password())))
        val file = Backup.seal(before, publicKey)
        assertTrue(Backup.needsRecoveryKey(file))
        assertFalse(Backup.needsRecoveryKey(Backup.seal(empty, password())))
        listOf("secreta", "HOSTELERIA", "movements", "b100").forEach { assertFalse(it, it in file.decodeToString()) }
        assertEquals(before, Backup.open(file, RecoveryFile.open(saved, password())))
        assertTrue("recuperación" in refused(file))
        val other = HybridSeal.generate()
        assertTrue("otra clave" in assertThrows(UnreadableBackup::class.java) { Backup.open(file, other) }.message!!)
        val damaged = file.copyOf().also { it[file.size - 1] = (it[file.size - 1] + 1).toByte() }
        assertTrue("dañado" in assertThrows(UnreadableBackup::class.java) { Backup.open(damaged, RecoveryFile.open(saved, password())) }.message!!)
    }

    @Test fun `a recovery file that cannot be read back is not accepted`() {
        assertNotNull(runCatching { createRecoveryFile(password(), write = {}, read = { ByteArray(150) }) }.exceptionOrNull())
    }

    @Test fun `an incomplete or newer copy is refused before touching anything`() = runBlocking {
        val ledger = Ledger(old)
        fill(ledger)
        val full = ledger.snapshot()
        listOf(
            full.copy(movements = full.movements.drop(1)), full.copy(assets = emptyList()), full.copy(movements = full.movements + full.movements.first()),
            full.copy(assets = full.assets.map { it.copy(units = -1.0) }), full.copy(assets = full.assets.map { it.copy(name = " ") }),
            full.copy(recurring = full.recurring.map { it.copy(amountMinor = 0) }), full.copy(movements = full.movements.map { it.copy(note = "x".repeat(201)) }),
        ).forEach { broken -> assertTrue("incompleta" in refused(Backup.seal(broken, password()))) }
        assertTrue("nueva" in refused(Backup.seal(empty.copy(version = 2), password())))
    }

    @Test fun `the screen notices that a table was left empty`() = runBlocking {
        val ledger = Ledger(old)
        fill(ledger)
        val seen = async(Dispatchers.IO) { withTimeout(5_000) { old.dao().observeAssets().dropWhile { it.isNotEmpty() }.first() } }
        old.dao().observeAssets().first { it.isNotEmpty() }
        ledger.restore(empty)
        assertTrue(seen.await().isEmpty())
        assertTrue(ledger.snapshot().run { movements + parts + rules + assets + assetRules + budgets + recurring }.isEmpty())
    }

    @Test fun `a restore that fails halfway changes nothing`() = runBlocking {
        val ledger = Ledger(old)
        fill(ledger)
        val before = ledger.snapshot()
        val twice = before.copy(rules = before.rules + before.rules)
        assertNotNull(runCatching { ledger.restore(twice) }.exceptionOrNull())
        assertEquals(before, ledger.snapshot())
    }

    @Test fun `accounts of the notices always exist after restoring`() = runBlocking {
        val ledger = Ledger(new)
        ledger.restore(empty)
        assertEquals(PiggyDatabase.DefaultAccounts.all.toSet(), new.dao().accounts().toSet())
        ledger.ingest(RawNotice(Source.B100, "b", "", "Compra de 1,50 € en TIENDA", 1))
        assertEquals(1, new.dao().movements().size)
    }
}

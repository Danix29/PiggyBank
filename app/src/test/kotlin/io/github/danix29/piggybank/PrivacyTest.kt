package io.github.danix29.piggybank

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.github.danix29.piggybank.backup.Backup
import io.github.danix29.piggybank.backup.Strength
import io.github.danix29.piggybank.core.AssetType
import io.github.danix29.piggybank.core.Category
import io.github.danix29.piggybank.core.Quote
import io.github.danix29.piggybank.core.Source
import io.github.danix29.piggybank.data.AssetDraft
import io.github.danix29.piggybank.data.Ledger
import io.github.danix29.piggybank.data.PiggyDatabase
import io.github.danix29.piggybank.data.RawNotice
import io.github.danix29.piggybank.sync.ImportFile
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class PrivacyTest {
    @Test fun `wiping leaves the app as on the first day`() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), PiggyDatabase::class.java).addCallback(PiggyDatabase.DefaultAccounts).build()
        val ledger = Ledger(db)
        ledger.ingest(RawNotice(Source.B100, "k", "", "Compra de 1,50 € en TIENDA", 1))
        ledger.addAccount("", "Mía", 500)
        ledger.setBalance("b100", 9_999)
        ledger.setBudget(Category.FOOD, 100)
        ledger.saveAsset(null, AssetDraft("Fondo", AssetType.FUND, symbol = "F", quote = Quote(10.0, null)))
        ledger.wipe()
        val dao = db.dao()
        assertTrue(listOf(dao.movements(), dao.allParts(), dao.rules(), dao.budgets(), dao.assets(), dao.outbox(5), dao.recurring()).all { it.isEmpty() })
        assertEquals(0, dao.countNotices())
        assertEquals(PiggyDatabase.DefaultAccounts.all.toSet(), dao.accounts().toSet())
        ledger.ingest(RawNotice(Source.B100, "k", "", "Compra de 1,50 € en TIENDA", 1))
        assertEquals("works again, and the same notice is a new one", 1, dao.movements().size)
        db.close()
    }

    @Test fun `a forgotten file with personal data does not stay`() {
        val file = File.createTempFile("import", ".json")
        val now = System.currentTimeMillis()
        file.setLastModified(now - 23 * 3_600_000L)
        assertFalse(ImportFile.isStale(file, now))
        file.setLastModified(now - 25 * 3_600_000L)
        assertTrue(ImportFile.isStale(file, now))
        file.setLastModified(now + 3_600_000L)
        assertFalse("a clock moved back does not delete it", ImportFile.isStale(file, now))
        file.delete()
    }

    @Test fun `password strength follows length and variety, not wishes`() {
        fun of(text: String) = Backup.strength(text.toCharArray())
        listOf("corta1", "password123", "aaaaaaaaaaaa", "12121212", "MiPiggyBank99").forEach { assertEquals(it, Strength.WEAK, of(it)) }
        assertEquals(Strength.OK, of("gatonaranja"))
        assertEquals(Strength.STRONG, of("Cl4ve-larga-y-rara"))
        assertEquals(Strength.STRONG, of("una frase bastante larga"))
        assertEquals(Strength.WEAK, of(""))
    }
}

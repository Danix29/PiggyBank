package io.github.danix29.piggybank

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.github.danix29.piggybank.core.Category
import io.github.danix29.piggybank.core.Kind
import io.github.danix29.piggybank.data.Ledger
import io.github.danix29.piggybank.data.MovementEntity
import io.github.danix29.piggybank.data.PiggyDatabase
import io.github.danix29.piggybank.ui.UiState
import io.github.danix29.piggybank.ui.observeUi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class ObserveUiTest {
    @Test fun `suggestions are only worked out again when their data changes`() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), PiggyDatabase::class.java)
            .addCallback(PiggyDatabase.DefaultAccounts).build()
        val zone = ZoneId.systemDefault()
        val ledger = Ledger(db, zone)
        fun monthly(back: Long) = MovementEntity(
            uid = "$back", amountMinor = -999, concept = "MUSICA EJEMPLO", kind = Kind.CARD, accountId = "b100", category = Category.OTHER,
            at = LocalDate.now().minusDays(30 * back).atTime(12, 0).atZone(zone).toInstant().toEpochMilli(),
        )
        db.dao().addMovements((1L..3L).map(::monthly))
        val scope = CoroutineScope(Dispatchers.IO)
        val states = observeUi(db.dao(), zone = zone).stateIn(scope, SharingStarted.Eagerly, UiState())
        suspend fun until(check: (UiState) -> Boolean) = withTimeout(5_000) { states.first(check) }

        val first = until { it.suggestions.isNotEmpty() }
        assertEquals("B100", first.accountLabel("b100"))
        ledger.setBudget(Category.FOOD, 100)
        val second = until { it.budgets.isNotEmpty() }
        assertSame(first.suggestions, second.suggestions)
        assertSame(first.balances, second.balances)
        ledger.addManual(-5, "Otra cosa", Category.OTHER, "b100", System.currentTimeMillis())
        assertNotSame(first.suggestions, until { it.movements.size == 4 }.suggestions)
        scope.cancel()
        db.close()
    }
}

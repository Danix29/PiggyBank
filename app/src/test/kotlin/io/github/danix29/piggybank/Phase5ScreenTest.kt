package io.github.danix29.piggybank

import androidx.compose.material3.Surface
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import io.github.danix29.piggybank.core.AssetType
import io.github.danix29.piggybank.data.AssetDraft
import io.github.danix29.piggybank.ui.PiggyTheme
import io.github.danix29.piggybank.ui.Root
import io.github.danix29.piggybank.ui.UiState
import io.github.danix29.piggybank.ui.observeUi
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The history of the net worth is written by opening the app, and only then. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = NoticeListenerTest.QuietApp::class, qualifiers = "es-rES-w384dp-h824dp-xhdpi")
class Phase5ScreenTest {
    @get:Rule val compose = createComposeRule()
    private val app = ApplicationProvider.getApplicationContext<PiggyApp>()
    private val dao get() = app.database.dao()

    @Test fun `opening the app saves one point with the cash and the investments apart`() {
        runBlocking {
            app.ledger.setBalance("cash", 120_000)
            app.ledger.saveAsset(null, AssetDraft("Plan Ejemplo", AssetType.PENSION, investedMinor = 50_000, manualValueMinor = 60_000))
        }
        assertEquals(0, runBlocking { dao.netWorthPoints().size })
        compose.setContent {
            val state by observeUi(app.database.dao()).collectAsState(UiState())
            PiggyTheme(true) { Surface { Root(state, Preferences(lock = false)) } }
        }
        compose.waitUntil(5_000) { runBlocking { dao.netWorthPoints().isNotEmpty() } }
        compose.waitForIdle()
        val point = runBlocking { dao.netWorthPoints().single() }
        assertEquals(listOf(120_000L, 60_000L), listOf(point.liquidMinor, point.investedMinor))
    }
}

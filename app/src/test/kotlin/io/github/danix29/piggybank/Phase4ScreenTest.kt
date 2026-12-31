package io.github.danix29.piggybank

import androidx.compose.material3.Surface
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import io.github.danix29.piggybank.core.Category
import io.github.danix29.piggybank.ui.PiggyTheme
import io.github.danix29.piggybank.ui.Root
import io.github.danix29.piggybank.ui.UiState
import io.github.danix29.piggybank.ui.observeUi
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Goals and shared expenses, used the way a person would. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = NoticeListenerTest.QuietApp::class, qualifiers = "es-rES-w384dp-h824dp-xhdpi")
class Phase4ScreenTest {
    @get:Rule val compose = createComposeRule()
    private val app = ApplicationProvider.getApplicationContext<PiggyApp>()
    private val dao get() = app.database.dao()

    @Before fun show() {
        compose.setContent {
            val state by observeUi(app.database.dao()).collectAsState(UiState())
            PiggyTheme(true) { Surface { Root(state, Preferences(lock = false)) } }
        }
    }

    @Test fun `a goal is created from the plan with its monthly amount`() {
        compose.onNodeWithText("Plan").performClick()
        compose.onNodeWithText("Nueva meta").performScrollTo().performClick()
        compose.onNode(hasText("Nombre") and hasSetTextAction()).performTextInput("Portátil")
        compose.onNode(hasText("Objetivo") and hasSetTextAction()).performTextInput("1200")
        compose.onNodeWithText("Guardar").performScrollTo().performClick()
        compose.waitUntil(5_000) { runBlocking { dao.goals().size } == 1 }
        assertEquals(listOf("Portátil", 120_000L), runBlocking { dao.goals().single().let { listOf(it.name, it.targetMinor) } })
        compose.waitUntil(5_000) { runCatching { compose.onNodeWithText("Portátil").assertExists() }.isSuccess }
    }

    @Test fun `a Bizum from the person who owes settles the shared expense`() {
        runBlocking {
            app.ledger.addManual(-6_000, "CENA SOL", Category.FOOD, "b100", System.currentTimeMillis() - 120_000)
            app.ledger.addOwed("Marta", 3_000, "Cena", dao.movements().single().id)
            app.ledger.addManual(3_000, "Bizum de Marta", Category.OTHER, "b100", System.currentTimeMillis() - 60_000)
        }
        compose.onNodeWithText("Historial").performClick()
        compose.openFirstDay()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Bizum de Marta").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Bizum de Marta").performClick()
        compose.onNodeWithText("Sí, salda lo de Marta").performScrollTo().performClick()
        compose.waitUntil(5_000) { runBlocking { dao.owedList().single().settledMinor } == 3_000L }
        assertEquals(true, runBlocking { dao.movements().first { it.amountMinor > 0 }.refundOf != null })
    }
}

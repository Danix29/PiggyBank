package io.github.danix29.piggybank

import androidx.compose.material3.Surface
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import io.github.danix29.piggybank.core.Category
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

/** The whole chain on screen: delete, see the offer, take it back. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = NoticeListenerTest.QuietApp::class, qualifiers = "es-rES-w384dp-h824dp-xhdpi")
class UndoScreenTest {
    @get:Rule val compose = createComposeRule()
    private val app = ApplicationProvider.getApplicationContext<PiggyApp>()

    @Test fun `deleting from the sheet can be undone from the screen`() {
        runBlocking { app.ledger.addManual(-700, "Prueba deshacer", Category.OTHER, "cash", System.currentTimeMillis()) }
        compose.setContent {
            val state by observeUi(app.database.dao()).collectAsState(UiState())
            PiggyTheme(true) { Surface { Root(state, Preferences(lock = false)) } }
        }
        compose.onNodeWithText("Historial").performClick()
        compose.openFirstDay()
        compose.waitUntil(5_000) { runCatching { compose.onNodeWithText("Prueba deshacer").assertExists() }.isSuccess }
        compose.onNodeWithText("Prueba deshacer").performClick()
        // The sheet has grown, so the button may be below the visible part.
        compose.onNodeWithText("Borrar").performScrollTo().performClick()
        compose.onNodeWithText("Toca otra vez para borrar").performScrollTo().performClick()
        compose.waitUntil(5_000) { runCatching { compose.onNodeWithText("Deshacer").assertExists() }.isSuccess }
        assertEquals(0, runBlocking { app.database.dao().movements().size })
        compose.onNodeWithText("Deshacer").performClick()
        compose.waitUntil(5_000) { runBlocking { app.database.dao().movements().size } == 1 }
        assertEquals("Prueba deshacer", runBlocking { app.database.dao().movements().single().concept })
    }
}

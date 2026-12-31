package io.github.danix29.piggybank

import androidx.compose.material3.Surface
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import io.github.danix29.piggybank.core.Category
import io.github.danix29.piggybank.core.Source
import io.github.danix29.piggybank.data.RawNotice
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

/** The new things of the movements, used the way a person would. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = NoticeListenerTest.QuietApp::class, qualifiers = "es-rES-w384dp-h824dp-xhdpi")
class Phase2ScreenTest {
    @get:Rule val compose = createComposeRule()
    private val app = ApplicationProvider.getApplicationContext<PiggyApp>()
    private val dao get() = app.database.dao()

    @Before fun show() {
        runBlocking { app.ledger.addManual(-1_000, "Compra grande", Category.GROCERIES, "cash", System.currentTimeMillis() - 60_000) }
        compose.setContent {
            val state by observeUi(app.database.dao()).collectAsState(UiState())
            PiggyTheme(true) { Surface { Root(state, Preferences(lock = false)) } }
        }
        compose.onNodeWithText("Historial").performClick()
        compose.openFirstDay()
        compose.waitUntil(5_000) { runCatching { compose.onNodeWithText("Compra grande").assertExists() }.isSuccess }
    }

    @Test fun `a payment is split from its sheet`() {
        compose.onNodeWithText("Compra grande").performClick()
        compose.onNodeWithText("Dividir en categorías").performScrollTo().performClick()
        compose.onNodeWithText("Importe de la línea 1").performTextReplacement("6,00")
        compose.onNodeWithText("Importe de la línea 2").performTextInput("3,00")
        compose.onNodeWithText("Faltan 1,00", substring = true).assertExists()
        compose.onNodeWithText("Importe de la línea 2").performTextReplacement("4,00")
        compose.onNodeWithText("Cuadra con el total.").assertExists()
        compose.onNodeWithText("Guardar").performScrollTo().performClick()
        compose.waitUntil(5_000) { runBlocking { dao.allSplits().size } == 2 }
        assertEquals(listOf(-600L, -400L), runBlocking { dao.allSplits().map { it.amountMinor }.sorted() })
    }

    @Test fun `an unreadable notice is taught on screen and then read`() {
        runBlocking { app.ledger.ingest(RawNotice(Source.REVOLUT, "k", "", "Aviso: 23,40 en PANADERIA SOL a las 10:32", System.currentTimeMillis() - 5_000)) }
        compose.onNodeWithText("Ajustes").performClick()
        compose.onNodeWithText("1 sin reconocer").performScrollTo().performClick()
        compose.onNodeWithText("Enseñar a leerlo").performClick()
        compose.onNodeWithText("Toca el importe.").assertExists()
        compose.onNodeWithText("23,40").performClick()
        compose.onNodeWithText("PANADERIA").performClick()
        compose.onNodeWithText("SOL").performClick()
        compose.onNodeWithText("¿Es un gasto o un ingreso?").assertExists()
        compose.onNodeWithText("Aprender").performScrollTo().performClick()
        compose.waitUntil(5_000) { runBlocking { dao.movements().size } == 2 }
        val taught = runBlocking { dao.movements().single { it.concept == "PANADERIA SOL" } }
        assertEquals(listOf(-2_340L, "revolut"), listOf(taught.amountMinor, taught.accountId))
        assertEquals(1, runBlocking { dao.templates().size })
    }

    @Test fun `a long press selects and a tag goes to everything selected`() {
        runBlocking { app.ledger.addManual(-500, "Otra compra", Category.FOOD, "cash", System.currentTimeMillis() - 120_000) }
        compose.waitUntil(5_000) { runCatching { compose.onNodeWithText("Otra compra").assertExists() }.isSuccess }
        compose.onNodeWithText("Compra grande").performTouchInput { longClick() }
        compose.onNodeWithText("1 elegido", substring = true).assertExists()
        compose.onNodeWithText("Otra compra").performClick()
        compose.onNodeWithText("2 elegidos", substring = true).assertExists()
        compose.onNodeWithText("Etiqueta").performClick()
        compose.onNode(hasText("Etiqueta") and hasSetTextAction()).performTextInput("Japón 2027")
        compose.onNodeWithText("Añadir").performClick()
        compose.waitUntil(5_000) { runBlocking { dao.allTags().size } == 2 }
        assertEquals(setOf("japón-2027"), runBlocking { dao.allTags().map { it.tag }.toSet() })
        compose.waitUntil(5_000) { runCatching { compose.onNodeWithText("2 elegidos", substring = true).assertDoesNotExist() }.isSuccess }
    }
}

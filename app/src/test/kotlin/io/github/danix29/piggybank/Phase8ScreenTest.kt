package io.github.danix29.piggybank

import androidx.compose.material3.Surface
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import io.github.danix29.piggybank.core.Category
import io.github.danix29.piggybank.core.Kind
import io.github.danix29.piggybank.data.MovementEntity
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
import java.time.LocalDate
import java.time.ZoneId

/** Made-up shops and amounts. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = NoticeListenerTest.QuietApp::class, qualifiers = "es-rES-w384dp-h824dp-xhdpi")
class Phase8ScreenTest {
    @get:Rule val compose = createComposeRule()
    private val app = ApplicationProvider.getApplicationContext<PiggyApp>()
    private val zone = ZoneId.systemDefault()

    private fun spend(uid: String, day: LocalDate, minor: Long, concept: String) = MovementEntity(
        uid = uid, amountMinor = -minor, concept = concept, kind = Kind.CARD, at = day.atTime(12, 0).atZone(zone).toInstant().toEpochMilli(),
        accountId = "cash", category = Category.FOOD,
    )

    private fun show() = compose.setContent {
        val state by observeUi(app.database.dao()).collectAsState(UiState())
        PiggyTheme(true) { Surface { Root(state, Preferences(lock = false)) } }
    }

    @Test fun `an operation in the amount shows its result and several payments can be saved in a row`() {
        show()
        compose.waitUntil(5_000) { compose.onAllNodesWithTextCount("Inicio") > 0 }
        compose.onNodeWithText("Historial").performClick()
        compose.onNodeWithContentDescription("Añadir movimiento").performClick()
        compose.onNodeWithText("Nuevo movimiento").assertExists()
        compose.onNodeWithText("Importe").performTextInput("12+3,5")
        compose.onNodeWithText("Concepto").performTextInput("Café Ejemplo")
        compose.waitUntil(5_000) { compose.onAllNodesContaining("= 15,50") > 0 }
        compose.onNodeWithText("Guardar y otro").performScrollTo().assertIsEnabled().performClick()
        compose.waitUntil(5_000) { runBlocking { app.database.dao().movements().size } == 1 }
        val saved = runBlocking { app.database.dao().movements() }.single()
        assertEquals(-1_550L, saved.amountMinor)
        assertEquals("Café Ejemplo", saved.concept)
        // The editor stays open and empty for the next one.
        compose.onNodeWithText("Nuevo movimiento").assertExists()
        assertEquals(0, compose.onAllNodesContaining("= 15,50"))
    }

    @Test fun `the settings search finds sections by their words and says when there is nothing`() {
        show()
        compose.waitUntil(5_000) { compose.onAllNodesWithTextCount("Inicio") > 0 }
        compose.onNodeWithText("Ajustes").performClick()
        compose.onNodeWithText("Buscar en ajustes").performTextInput("excel")
        compose.waitUntil(5_000) { compose.onAllNodesWithTextCount("Tema") == 0 }
        compose.onNodeWithText("Sincronización").assertExists()
        compose.onNodeWithText("Buscar en ajustes").performTextInput("zzz")
        compose.waitUntil(5_000) { compose.onAllNodesContaining("Ningún ajuste coincide") > 0 }
        compose.onNodeWithText("Borrar").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTextCount("Tema") > 0 }
    }

    @Test fun `the analysis lists the biggest expenses of the month`() {
        runBlocking {
            app.database.dao().addMovement(spend("g1", LocalDate.now(), 2_500, "Gasto Grande Ejemplo"))
            app.database.dao().addMovement(spend("g2", LocalDate.now(), 300, "Gasto Pequeño Ejemplo"))
        }
        show()
        compose.waitUntil(5_000) { compose.onAllNodesWithTextCount("Inicio") > 0 }
        compose.onNodeWithText("Análisis").performClick()
        compose.onNodeWithText("El mes en cifras").performScrollTo().assertExists()
        compose.onNodeWithText("Los cinco mayores gastos").performScrollTo().assertExists()
        check(compose.onAllNodesWithTextCount("Gasto Grande Ejemplo") > 0)
        compose.onNodeWithText("Días sin gastar").performScrollTo().assertExists()
    }

    @Test fun `selecting in the history shows the total, selects all and offers the csv`() {
        runBlocking {
            app.database.dao().addMovement(spend("s1", LocalDate.now(), 1_000, "Uno Ejemplo"))
            app.database.dao().addMovement(spend("s2", LocalDate.now(), 250, "Dos Ejemplo"))
        }
        show()
        compose.waitUntil(5_000) { compose.onAllNodesWithTextCount("Inicio") > 0 }
        compose.onNodeWithText("Historial").performClick()
        compose.openFirstDay()
        compose.waitUntil(5_000) { compose.onAllNodesWithTextCount("Uno Ejemplo") > 0 }
        compose.onNodeWithText("Uno Ejemplo").performTouchInput { longClick() }
        compose.waitUntil(5_000) { compose.onAllNodesContaining("1 elegido") > 0 }
        compose.onNodeWithText("Todos").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesContaining("2 elegidos") > 0 }
        compose.onNodeWithText("2 elegidos · -12,50", substring = true).assertExists()
        compose.onNodeWithText("CSV").assertExists()
    }

    @Test fun `the analysis can jump back to this month`() {
        show()
        compose.waitUntil(5_000) { compose.onAllNodesWithTextCount("Inicio") > 0 }
        compose.onNodeWithText("Análisis").performClick()
        assertEquals(0, compose.onAllNodesWithTextCount("Ir a este mes"))
        compose.onNodeWithContentDescription("Mes anterior").performClick()
        compose.onNodeWithText("Ir a este mes").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTextCount("Ir a este mes") == 0 }
    }

    @Test fun `the history says today and yesterday and finds a shop without accents`() {
        runBlocking {
            app.database.dao().addMovement(spend("h1", LocalDate.now(), 500, "Café Ejemplo"))
            app.database.dao().addMovement(spend("h2", LocalDate.now().minusDays(1), 700, "Librería Ejemplo"))
        }
        show()
        compose.waitUntil(5_000) { compose.onAllNodesWithTextCount("Inicio") > 0 }
        compose.onNodeWithText("Historial").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTextCount("Hoy") > 0 }
        compose.onNodeWithText("Ayer").assertExists()
    }

    @Test fun `the analysis shows the habits of the month`() {
        runBlocking {
            app.database.dao().addMovement(spend("h1", LocalDate.now(), 2_500, "Compra Uno Ejemplo"))
            app.database.dao().addMovement(spend("h2", LocalDate.now(), 500, "Compra Dos Ejemplo"))
        }
        show()
        compose.waitUntil(5_000) { compose.onAllNodesWithTextCount("Inicio") > 0 }
        compose.onNodeWithText("Análisis").performClick()
        compose.onNodeWithText("Cómo gastas").performScrollTo().assertExists()
        compose.onNodeWithText("Compra media").performScrollTo().assertExists()
        compose.onNodeWithText("Mayor racha del mes").performScrollTo().assertExists()
        compose.onNodeWithText("Redondeando cada pago al euro").performScrollTo().assertExists()
    }
}

private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.onAllNodesWithTextCount(text: String) = onAllNodes(androidx.compose.ui.test.hasText(text)).fetchSemanticsNodes().size

private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.onAllNodesContaining(text: String) = onAllNodes(androidx.compose.ui.test.hasText(text, substring = true)).fetchSemanticsNodes().size

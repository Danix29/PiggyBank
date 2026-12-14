package io.github.danix29.piggybank

import androidx.compose.material3.Surface
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import io.github.danix29.piggybank.core.Category
import io.github.danix29.piggybank.core.Kind
import io.github.danix29.piggybank.core.Statement
import io.github.danix29.piggybank.core.StatementRow
import io.github.danix29.piggybank.data.MovementEntity
import io.github.danix29.piggybank.ui.PiggyTheme
import io.github.danix29.piggybank.ui.Root
import io.github.danix29.piggybank.ui.StatementSheet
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
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId

/** Made-up shops and amounts. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = NoticeListenerTest.QuietApp::class, qualifiers = "es-rES-w384dp-h824dp-xhdpi")
class Phase6ScreenTest {
    @get:Rule val compose = createComposeRule()
    private val app = ApplicationProvider.getApplicationContext<PiggyApp>()
    private val zone = ZoneId.systemDefault()

    private fun spend(uid: String, day: LocalDate, minor: Long, concept: String = "Tienda Ejemplo") = MovementEntity(
        uid = uid, amountMinor = -minor, concept = concept, kind = Kind.CARD, at = day.atTime(12, 0).atZone(zone).toInstant().toEpochMilli(),
        accountId = "cash", category = Category.FOOD,
    )

    private fun show() = compose.setContent {
        val state by observeUi(app.database.dao()).collectAsState(UiState())
        PiggyTheme(true) { Surface { Root(state, Preferences(lock = false)) } }
    }

    @Test fun `home shows last week once and the analysis lists the new sections`() {
        val lastWeek = LocalDate.now().with(DayOfWeek.MONDAY).minusDays(3)
        runBlocking { app.database.dao().addMovement(spend("w1", lastWeek, 4_200)) }
        show()
        compose.waitUntil(5_000) { compose.onAllNodesWithTextCount("Tu semana pasada") > 0 }
        compose.onNodeWithText("Entendido").performScrollTo().performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTextCount("Tu semana pasada") == 0 }
        compose.onNodeWithText("Análisis").performClick()
        compose.onNodeWithText("Comparar").performScrollTo().assertExists()
        compose.onNodeWithText("Comercios del año ${LocalDate.now().year}").performScrollTo().assertExists()
        compose.onNodeWithText("Coste real por ámbito").performScrollTo().assertExists()
    }

    @Test fun `the first steps card shows until it is hidden and the home blocks follow the settings`() {
        runBlocking { app.database.dao().addMovement(spend("o1", LocalDate.now().minusDays(1), 1_000)) }
        show()
        compose.waitUntil(5_000) { compose.onAllNodesWithTextCount("Para empezar, en tres pasos") > 0 }
        compose.onNodeWithText("Ocultar").performScrollTo().performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTextCount("Para empezar, en tres pasos") == 0 }
        runBlocking { app.ledger.setSetting("home.hidden", "breakdown,balances") }
        compose.waitForIdle()
        assertEquals(0, compose.onAllNodesWithTextCount("Saldos"))
    }

    @Test fun `big letters do not break the home, the analysis or the settings`() {
        runBlocking { app.database.dao().addMovement(spend("f1", LocalDate.now().minusDays(1), 1_000)) }
        compose.setContent {
            val state by observeUi(app.database.dao()).collectAsState(UiState())
            val density = androidx.compose.ui.platform.LocalDensity.current
            androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(density.density, 1.8f)) {
                PiggyTheme(true) { Surface { Root(state, Preferences(lock = false)) } }
            }
        }
        compose.waitUntil(5_000) { compose.onAllNodesWithTextCount("Inicio") > 0 }
        listOf("Historial", "Análisis", "Plan", "Ajustes").forEach { compose.onNodeWithText(it).performClick(); compose.waitForIdle() }
        compose.onNodeWithText("Buscar en ajustes").assertExists()
    }

    @Test fun `a statement shows its rows and imports only the ones kept`() {
        val day = LocalDate.of(2026, 12, 1)
        val rows = listOf(StatementRow(day, "UNO", Kind.CARD, -100), StatementRow(day, "DOS", Kind.CARD, -200))
        var imported: List<StatementRow>? = null
        compose.setContent {
            PiggyTheme(true) {
                StatementSheet(Statement(rows, consistent = true), UiState(accounts = listOf(io.github.danix29.piggybank.data.AccountEntity("cash", "Efectivo"))), 2, {}) { _, _, kept, _ -> imported = kept }
            }
        }
        compose.onNodeWithText("2 de 2 movimientos · quedan 1 archivos").assertExists()
        compose.onNodeWithText("UNO").performClick()
        compose.onNodeWithText("1 de 2 movimientos · quedan 1 archivos").assertExists()
        compose.onNodeWithText("Efectivo").performClick()
        compose.onNodeWithText("Importar").assertIsEnabled().performClick()
        assertEquals(listOf("DOS"), imported!!.map { it.concept })
    }
}

private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.onAllNodesWithTextCount(text: String) = onAllNodes(androidx.compose.ui.test.hasText(text)).fetchSemanticsNodes().size

package io.github.danix29.piggybank

import androidx.compose.material3.Surface
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import io.github.danix29.piggybank.core.Category
import io.github.danix29.piggybank.core.Frequency
import io.github.danix29.piggybank.core.Source
import io.github.danix29.piggybank.data.RawNotice
import io.github.danix29.piggybank.data.RecurringEntity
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
import java.time.LocalDate

/** Categories, rules and the plan, used the way a person would. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = NoticeListenerTest.QuietApp::class, qualifiers = "es-rES-w384dp-h824dp-xhdpi")
class Phase3ScreenTest {
    @get:Rule val compose = createComposeRule()
    private val app = ApplicationProvider.getApplicationContext<PiggyApp>()
    private val dao get() = app.database.dao()

    @Before fun show() {
        compose.setContent {
            val state by observeUi(app.database.dao()).collectAsState(UiState())
            PiggyTheme(true) { Surface { Root(state, Preferences(lock = false)) } }
        }
    }

    @Test fun `an own category is created from the settings`() {
        compose.onNodeWithText("Ajustes").performClick()
        compose.onNodeWithText("Mis categorías").performScrollTo().performClick()
        compose.onNodeWithText("Nueva categoría").performClick()
        compose.onNode(hasText("Nombre") and hasSetTextAction()).performTextInput("Mascotas")
        compose.onNodeWithText("Guardar").performScrollTo().performClick()
        compose.waitUntil(5_000) { runBlocking { dao.customCategories().size } == 1 }
        assertEquals(listOf("Mascotas", Category.OTHER), runBlocking { dao.customCategories().single().let { listOf(it.name, it.parent) } })
    }

    @Test fun `the movements in Otros are reviewed one after another`() {
        runBlocking {
            app.ledger.ingest(RawNotice(Source.B100, "a", "", "Compra de 9,00 € en KIOSCO UNO con tu tarjeta *1234", System.currentTimeMillis() - 90_000))
            app.ledger.ingest(RawNotice(Source.B100, "b", "", "Compra de 7,00 € en KIOSCO DOS con tu tarjeta *1234", System.currentTimeMillis() - 30_000))
        }
        compose.onNodeWithText("Historial").performClick()
        compose.waitUntil(5_000) { runCatching { compose.onNodeWithText("Revisar «Otros» (2)").assertExists() }.isSuccess }
        compose.onNodeWithText("Revisar «Otros» (2)").performClick()
        compose.onNodeWithText("Quedan 2").assertExists()
        compose.onNodeWithText("🛒 Supermercado").performScrollTo().performClick()
        compose.waitUntil(5_000) { runCatching { compose.onNodeWithText("Queda 1").assertExists() }.isSuccess }
        compose.onNodeWithText("Saltar").performClick()
        compose.onNodeWithText("No queda nada por revisar.").assertExists()
        assertEquals(listOf(Category.GROCERIES), runBlocking { dao.movements().map { it.category }.filter { it != Category.OTHER } })
    }

    @Test fun `a price that rose is offered in the plan and accepted`() {
        runBlocking {
            dao.putRecurring(
                RecurringEntity(
                    name = "Streaming Ejemplo", amountMinor = 999, accountId = "b100", category = Category.SUBSCRIPTIONS, frequency = Frequency.MONTHLY,
                    anchorDay = 5, nextDueDay = LocalDate.now().plusDays(10).toEpochDay(), lastChargeMinor = 1_299,
                ),
            )
        }
        compose.onNodeWithText("Plan").performClick()
        compose.waitUntil(5_000) { runCatching { compose.onNodeWithText("Han subido").assertExists() }.isSuccess }
        compose.onNodeWithText("Próximos 30 días").performScrollTo().assertExists()
        compose.onNodeWithText("Suscripciones").performScrollTo().assertExists()
        compose.onNodeWithText("Actualizar importe").performScrollTo().performClick()
        compose.waitUntil(5_000) { runBlocking { dao.recurring().single().amountMinor } == 1_299L }
        assertEquals(null, runBlocking { dao.recurring().single().lastChargeMinor })
    }
}

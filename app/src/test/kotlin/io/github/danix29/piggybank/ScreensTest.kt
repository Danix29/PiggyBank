package io.github.danix29.piggybank

import android.graphics.Bitmap
import androidx.compose.material3.Surface
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import io.github.danix29.piggybank.core.AssetType
import io.github.danix29.piggybank.core.Category
import io.github.danix29.piggybank.core.Frequency
import io.github.danix29.piggybank.core.Kind
import io.github.danix29.piggybank.core.Reason
import io.github.danix29.piggybank.core.Shortfall
import io.github.danix29.piggybank.core.Source
import io.github.danix29.piggybank.data.AccountEntity
import io.github.danix29.piggybank.data.AssetEntity
import io.github.danix29.piggybank.data.MovementEntity
import io.github.danix29.piggybank.data.RecurringEntity
import io.github.danix29.piggybank.ui.PiggyTheme
import io.github.danix29.piggybank.ui.Root
import io.github.danix29.piggybank.ui.UiState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDate

/** Renders every tab with synthetic data. Images go to build/screens. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = NoticeListenerTest.QuietApp::class, qualifiers = "es-rES-w384dp-h824dp-xhdpi")
class ScreensTest {
    @get:Rule val compose = createComposeRule()
    private val now = System.currentTimeMillis()
    private val soon = LocalDate.now().plusDays(2)

    private fun movement(id: Long, minor: Long, concept: String, category: Category, kind: Kind = Kind.CARD) = MovementEntity(
        id = id, uid = "$id", amountMinor = minor, concept = concept, kind = kind, at = now - id * 1_000, accountId = "b100", category = category,
    )

    /** A year of made-up history so the charts have something to draw. */
    private val history = (10L..370L).filter { it % 3 != 0L }.map { i ->
        val income = i % 28 == 0L
        movement(i, if (income) 60_000 + i * 50 else -(700 + (i * 7_919) % 5_200), listOf("Tienda Norte", "Mercado Sur", "Taller Este", "Cine Oeste")[(i % 4).toInt()], if (income) Category.TRANSFER else Category.entries[(i % 5).toInt()])
            .copy(at = now - i * 86_400_000L, kind = if (income) Kind.TRANSFER else Kind.CARD)
    }

    private val state = UiState(
        movements = history + listOf(
            movement(1, -2_340, "Supermercado Ejemplo", Category.GROCERIES),
            movement(2, 80_000, "Empresa Ejemplo", Category.TRANSFER, Kind.TRANSFER),
            movement(3, -1_250, "Café Ejemplo", Category.FOOD),
            movement(5, -5_000, "Aportación periódica", Category.INVESTMENT, Kind.TRANSFER),
            movement(4, -1_250, "Hostelería Norte", Category.FOOD).copy(reviewOf = 3, reviewReason = Reason.DIFFERENT_MERCHANT),
        ),
        sources = mapOf(1L to setOf(Source.B100, Source.GOOGLE_WALLET), 3L to setOf(Source.GOOGLE_WALLET), 4L to setOf(Source.B100)),
        accounts = listOf(
            AccountEntity("b100", "B100"), AccountEntity("b100_save", "Save B100"), AccountEntity("santander", "Santander"), AccountEntity("revolut", "Revolut"),
            AccountEntity("myinvestor", "MyInvestor"), AccountEntity("myinvestor_red", "MyInvestor Red"), AccountEntity("cash", "Efectivo"), AccountEntity("loan", "Préstamo"),
        ),
        balances = mapOf("b100" to 2_500, "b100_save" to 90_000, "santander" to 120_000, "myinvestor" to 2, "myinvestor_red" to 250_000, "cash" to 30_000, "loan" to 60_000),
        budgets = mapOf(Category.GROCERIES to 25_000, Category.FOOD to 1_000),
        recurring = listOf(RecurringEntity(1, "Gimnasio Ejemplo", 3_000, "b100", Category.OTHER, Frequency.MONTHLY, soon.dayOfMonth, soon.toEpochDay())),
        assets = listOf(
            AssetEntity(1, "Fondo Mundo Ejemplo", AssetType.FUND, "myinvestor", symbol = "F.F", units = 12.3456, unitsEstimated = true, investedMinor = 100_000, lastPrice = 92.5, dayChangePct = 0.42, priceAt = now - 900_000),
            AssetEntity(2, "Moneda Ejemplo", AssetType.CRYPTO, "revolut", symbol = "C-EUR", units = 0.004512, unitsEstimated = false, investedMinor = 22_000, lastPrice = 44_280.0, dayChangePct = -1.3, priceAt = now - 900_000),
            AssetEntity(4, "Fondo Europa Ejemplo", AssetType.FUND, "myinvestor", symbol = "E.F", units = 3.0, unitsEstimated = false, investedMinor = 32_000, lastPrice = 98.1, dayChangePct = -0.2, priceAt = now - 900_000),
            AssetEntity(3, "Plan Ejemplo", AssetType.PENSION, investedMinor = 80_000, manualValueMinor = 85_000),
        ),
        shortfalls = listOf(Shortfall(1, "b100", soon, 500)),
    )

    private fun show(dark: Boolean) = compose.setContent {
        PiggyTheme(dark) { Surface { Root(state, Preferences(theme = if (dark) ThemeMode.MOON else ThemeMode.SUN)) } }
    }

    private fun shoot(name: String): Bitmap {
        compose.waitForIdle()
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        File("build/screens").apply { mkdirs() }.resolve("$name.png").outputStream()
            .use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return bitmap
    }

    @Test fun `dark theme is pure black`() {
        show(dark = true)
        val home = shoot("home-dark")
        compose.onNodeWithText("Ingresos").performScrollTo().performClick()
        compose.onNodeWithText("Préstamo").performScrollTo()
        shoot("home-income-dark")
        assertEquals(0xFF000000.toInt(), home.getPixel(4, home.height / 2))
        assertEquals(0xFF000000.toInt(), home.getPixel(4, home.height - 4))
    }

    @Test fun `investments are followed from the home screen`() {
        show(dark = true)
        compose.onNodeWithText("Patrimonio total").performScrollTo()
        compose.onNodeWithText("1 aportación sin asignar").performScrollTo()
        shoot("home-investments-dark")
        compose.onNodeWithText("1 aportación sin asignar").performClick()
        compose.onNodeWithText("Aportaciones sin asignar").assertExists()
        shoot("investments-dark")
        compose.onNodeWithText("Fondo Europa Ejemplo").assertDoesNotExist()
        compose.onNodeWithText("2 valores", substring = true).performScrollTo().performClick()
        compose.onNodeWithText("Fondo Europa Ejemplo").performScrollTo()
        shoot("investments-open-dark")
        compose.onNodeWithText("Plan Ejemplo").performScrollTo()
        shoot("investments-end-dark")
        compose.onNodeWithText("Añadir inversión").performScrollTo().performClick()
        compose.onNodeWithText("Buscar por ISIN, ticker o nombre").assertExists()
    }

    @Test fun `the eye hides every amount`() {
        show(dark = true)
        compose.onNodeWithContentDescription("Ocultar importes").performClick()
        compose.onNodeWithContentDescription("Mostrar importes").assertExists()
        compose.onAllNodesWithText(Discreet.MASK).onFirst().assertExists()
        compose.onNodeWithContentDescription("Mostrar importes").performClick()
        compose.onNodeWithContentDescription("Ocultar importes").assertExists()
    }

    @Test fun `every tab opens`() {
        show(dark = true)
        compose.onNodeWithText("Historial").performClick()
        compose.onNodeWithText("Gastos").performClick()
        compose.onNodeWithText("Este mes").performClick()
        shoot("movements-dark")
        compose.openFirstDay()
        shoot("movements-open-dark")
        compose.onNodeWithText("Análisis").performClick()
        compose.onNodeWithText("CSV del año").performScrollTo()
        shoot("export-dark")
        compose.onNodeWithText("Análisis").performClick()
        shoot("analysis-dark")
        compose.onNodeWithText("Ritmo de gasto").performScrollTo()
        compose.onNodeWithText("Dónde más gastas").performScrollTo()
        shoot("analysis-end-dark")
        compose.onNodeWithText("Ahorro neto").performScrollTo()
        shoot("analysis-year-dark")
        compose.onAllNodesWithText("Ingresos").onFirst().performScrollTo().performClick()
        compose.onNodeWithText("De dónde viene el dinero").performScrollTo()
        shoot("analysis-income-dark")
        compose.onNodeWithText("Plan").performClick()
        shoot("planning-dark")
        compose.onNodeWithText("Ajustes").performClick()
        shoot("settings-dark")
        compose.onNodeWithText("Alertas de saldo").performScrollTo()
        shoot("settings-accounts-dark")
        compose.onNodeWithText("Importar extractos").assertIsEnabled()
        compose.onNodeWithText("Añadir cuenta").performScrollTo().performClick()
        compose.onNodeWithText("¿De qué app es?").assertExists()
        compose.onNodeWithText("Guardar copia").assertIsEnabled()
        compose.onNodeWithText(BuildConfig.VERSION_NAME).performScrollTo()
        shoot("settings-end-dark")
    }

    @Test fun `light theme renders`() {
        show(dark = false)
        shoot("home-light")
        compose.onNodeWithText("Préstamo").performScrollTo()
        shoot("home-accounts-light")
        compose.onNodeWithText("Análisis").performClick()
        shoot("analysis-light")
    }
}

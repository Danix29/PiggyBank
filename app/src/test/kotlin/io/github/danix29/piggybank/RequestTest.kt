package io.github.danix29.piggybank

import android.app.Activity
import android.content.Intent
import android.hardware.biometrics.BiometricManager
import android.net.Uri
import android.os.Bundle
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowBiometricManager
import java.io.ByteArrayInputStream

@RunWith(RobolectricTestRunner::class)
@Config(application = NoticeListenerTest.QuietApp::class, qualifiers = "es-rES-w384dp-h824dp-xhdpi")
class RequestTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val app = ApplicationProvider.getApplicationContext<PiggyApp>()
    private val file = Uri.parse("content://bank.example/statement.csv")
    private var reads = 0

    @Before fun offerFile() {
        shadowOf(app.contentResolver).registerInputStreamSupplier(file) {
            reads++
            ByteArrayInputStream("Fecha;Concepto;Importe;Saldo\n13/12/2026;Tienda;-1,00;9,00\n".toByteArray())
        }
    }

    private fun share(uri: Uri? = file) = Intent(app, MainActivity::class.java).setAction(Intent.ACTION_SEND).setType("text/csv").putExtra(Intent.EXTRA_STREAM, uri)

    @Test fun `only files offered by other apps are accepted`() {
        assertEquals(Request.ReadStatement(file), Request.of(share()))
        assertEquals(Request.ReadStatement(file), Request.of(Intent(Intent.ACTION_VIEW).setDataAndType(file, "application/pdf")))
        listOf("file:///data/data/io.github.danix29.piggybank/databases/piggybank.db", "https://example.com/a.pdf").forEach {
            assertEquals(Request.ReadStatement(null), Request.of(share(Uri.parse(it))))
        }
        assertEquals(Request.ReadStatement(null), Request.of(Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_TEXT, "hola")))
        assertEquals(Request.AddMovement, Request.of(Intent(Intent.ACTION_MAIN).putExtra(Request.ADD_MOVEMENT, true)))
        assertNull(Request.of(Intent(Intent.ACTION_MAIN)))
        assertNull(Request.of(null))
        assertNull("already answered", Request.of(share().addFlags(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY)))
    }

    private fun secureThePhone() = Shadow.extract<ShadowBiometricManager>(app.getSystemService(BiometricManager::class.java)).setCanAuthenticate(true)

    @Test fun `a shared statement waits for the fingerprint`() {
        app.settings.change { it.copy(lock = true) }
        secureThePhone()
        val locked = Robolectric.buildActivity(MainActivity::class.java, share()).setup()
        compose.onNodeWithText("Desbloquear").assertExists()
        compose.waitForIdle()
        assertEquals("not even opened", 0, reads)
        locked.pause().stop().destroy()
    }

    @Test fun `a shared statement opens its summary once`() {
        app.settings.change { it.copy(lock = false) }
        val controller = Robolectric.buildActivity(MainActivity::class.java, share()).setup()
        compose.waitUntil(5_000) { reads == 1 && runCatching { compose.onNodeWithText("¿En qué cuenta?").assertExists() }.isSuccess }
        val saved = Bundle()
        controller.saveInstanceState(saved).pause().stop().destroy()
        val again: Activity = Robolectric.buildActivity(MainActivity::class.java, share()).setup(saved).get()
        compose.waitForIdle()
        assertEquals("turning the phone does not read it again", 1, reads)
        again.finish()
    }

    @Test fun `an open app attends new requests`() {
        app.settings.change { it.copy(lock = false) }
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        controller.newIntent(Intent(app, MainActivity::class.java).putExtra(Request.ADD_MOVEMENT, true))
        compose.onNodeWithText("Nuevo movimiento").assertExists()
    }
}

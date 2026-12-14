package io.github.danix29.piggybank

import io.github.danix29.piggybank.sync.Change
import io.github.danix29.piggybank.sync.encodePush
import io.github.danix29.piggybank.sync.isTrustedBridgeHost
import io.github.danix29.piggybank.sync.syncNetwork
import androidx.work.NetworkType
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.util.Base64
import java.util.zip.GZIPInputStream

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class BridgeClientTest {
    private fun changes(n: Int) = List(n) { Change("u$it", 1, false, "2026-12-13", "Tienda número $it con un nombre algo largo", "Otros", "Gasto", -100L, "B100", false, "") }

    private fun parse(bytes: ByteArray) = Json.parseToJsonElement(bytes.decodeToString()).jsonObject

    @Test fun `big lists are compressed, small ones are not`() {
        assertTrue("changes" in parse(encodePush("s", changes(5), compress = true)))
        assertTrue("changes" in parse(encodePush("s", changes(300), compress = false)))
        val packed = parse(encodePush("s", changes(300), compress = true))
        assertFalse("changes" in packed)
        val text = GZIPInputStream(ByteArrayInputStream(Base64.getDecoder().decode(packed.getValue("gz").jsonPrimitive.content))).readBytes().decodeToString()
        assertEquals(300, Json.parseToJsonElement(text).jsonArray.size)
        assertEquals("s", packed.getValue("secret").jsonPrimitive.content)
        assertTrue(encodePush("s", changes(300), true).size < encodePush("s", changes(300), false).size / 2)
    }

    @Test fun `answers have to come from google`() {
        listOf("script.google.com", "script.googleusercontent.com").forEach { assertTrue(it, isTrustedBridgeHost(it)) }
        listOf("evil.com", "script.google.com.evil.com", "googleusercontent.com", "").forEach { assertFalse(it, isTrustedBridgeHost(it)) }
    }

    @Test fun `wi-fi only waits for a free network except on request`() {
        assertEquals(NetworkType.UNMETERED, syncNetwork(wifiOnly = true, now = false))
        assertEquals(NetworkType.CONNECTED, syncNetwork(wifiOnly = true, now = true))
        assertEquals(NetworkType.CONNECTED, syncNetwork(wifiOnly = false, now = false))
    }
}

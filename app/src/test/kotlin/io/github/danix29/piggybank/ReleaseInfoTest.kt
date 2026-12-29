package io.github.danix29.piggybank

import io.github.danix29.piggybank.core.OtaSignature
import io.github.danix29.piggybank.update.copyLimited
import java.util.Base64
import io.github.danix29.piggybank.update.isCheckDue
import io.github.danix29.piggybank.update.parseRelease
import io.github.danix29.piggybank.update.readLimited
import io.github.danix29.piggybank.update.sha256
import io.github.danix29.piggybank.update.shouldInstallOnOpen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException

class ReleaseInfoTest {
    private val hash = "a".repeat(64)
    private fun json(code: Any = 2, name: String = "1.0.1", sha: String = hash) =
        """{"versionCode": $code, "versionName": "$name", "sha256": "$sha", "future": true}"""

    @Test fun `only a release signed for this app is accepted`() {
        val seed = ByteArray(32) { it.toByte() }
        val keys = listOf(OtaSignature.publicKey(seed))
        val sig = Base64.getEncoder().encodeToString(OtaSignature.sign(seed, OtaSignature.message("app.id", 2, "1.0.1", hash)))
        val signed = parseRelease(json().dropLast(1) + ""","sigAlg":"ML-DSA-65","sig":"$sig"}""", 1)!!
        assertTrue(signed.isSignedFor("app.id", keys))
        assertFalse(signed.isSignedFor("other.app", keys))
        assertFalse(signed.copy(versionCode = 3).isSignedFor("app.id", keys))
        assertFalse(signed.copy(sha256 = "b".repeat(64)).isSignedFor("app.id", keys))
        assertFalse(signed.copy(sigAlg = "none").isSignedFor("app.id", keys))
        assertFalse(signed.copy(sig = "%%%").isSignedFor("app.id", keys))
        assertFalse(signed.copy(sig = (if (sig[0] == 'A') "B" else "A") + sig.drop(1)).isSignedFor("app.id", keys))
        assertFalse("an old release has no signature", parseRelease(json(), 1)!!.isSignedFor("app.id", keys))
    }

    @Test fun `newer version is accepted from our repository only`() {
        val release = parseRelease(json(), currentCode = 1)!!
        assertEquals("https://github.com/Danix29/PiggyBank/releases/download/v1.0.1/piggybank.apk", release.apkUrl)
        assertEquals(2, release.versionCode)
    }

    @Test fun `same or older version is ignored`() {
        assertNull(parseRelease(json(), currentCode = 2))
        assertNull(parseRelease(json(), currentCode = 3))
    }

    @Test fun `name cannot change the address`() {
        assertNull(parseRelease(json(name = "1.0/../../../evil"), 1))
        assertNull(parseRelease(json(name = ""), 1))
    }

    @Test fun `broken data is ignored`() {
        assertNull(parseRelease(json(sha = "123"), 1))
        assertNull(parseRelease("<html>not found</html>", 1))
        assertNull(parseRelease("{}", 1))
    }

    @Test fun `looks for updates again after six hours`() {
        val hour = 3_600_000L
        assertTrue(isCheckDue(last = 0, now = 100 * hour))
        assertFalse(isCheckDue(last = 100 * hour, now = 106 * hour - 1))
        assertTrue(isCheckDue(last = 100 * hour, now = 106 * hour))
        assertTrue("the clock was moved back", isCheckDue(last = 100 * hour, now = 99 * hour))
    }

    @Test fun `installs while opening, once per version`() {
        assertTrue(shouldInstallOnOpen(readyCode = 9, attemptedCode = 0, sinceOpened = 3_000))
        assertTrue(shouldInstallOnOpen(readyCode = 9, attemptedCode = 8, sinceOpened = 20_000))
        assertFalse("in the middle of use", shouldInstallOnOpen(readyCode = 9, attemptedCode = 0, sinceOpened = 20_001))
        assertFalse("already refused", shouldInstallOnOpen(readyCode = 9, attemptedCode = 9, sinceOpened = 3_000))
    }

    @Test fun `downloads stop at the limit`() {
        assertEquals("abc", "abc".byteInputStream().readLimited(3).decodeToString())
        assertThrows(IOException::class.java) { "abcd".byteInputStream().readLimited(3) }
        val out = ByteArrayOutputStream()
        assertThrows(IOException::class.java) { ByteArray(200_000).inputStream().copyLimited(out, 100_000) }
        assertTrue("nothing beyond the limit is written", out.size() <= 100_000)
    }

    @Test fun `hash of known content`() = assertEquals(
        "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", sha256("abc".byteInputStream()),
    )
}

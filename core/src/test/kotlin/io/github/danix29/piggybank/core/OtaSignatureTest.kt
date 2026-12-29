package io.github.danix29.piggybank.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class OtaSignatureTest {
    private val seed = ByteArray(32).also(FixedRandom(11)::nextBytes)
    private val public = OtaSignature.publicKey(seed)
    private val hash = "ab".repeat(32)
    private val message = OtaSignature.message("app.id", 23, "1.18.0", hash)
    private val signature = OtaSignature.sign(seed, message)

    private fun ByteArray.flipped(at: Int) = copyOf().also { it[at] = (it[at].toInt() xor 1).toByte() }

    @Test fun `a signed release verifies with its public key`() {
        assertEquals(1952, public.size)
        assertEquals(3309, signature.size)
        assertTrue(OtaSignature.verify(listOf(public), message, signature))
        val other = OtaSignature.publicKey(ByteArray(32))
        assertTrue("any of the embedded keys", OtaSignature.verify(listOf(other, public), message, signature))
        assertFalse(OtaSignature.verify(listOf(other), message, signature))
        assertFalse(OtaSignature.verify(emptyList(), message, signature))
    }

    @Test fun `one changed bit in the signature, key or message is refused`() {
        listOf(0, 48, 1600, signature.size - 1).forEach { assertFalse("sig $it", OtaSignature.verify(listOf(public), message, signature.flipped(it))) }
        listOf(0, 32, public.size - 1).forEach { assertFalse("key $it", OtaSignature.verify(listOf(public.flipped(it)), message, signature)) }
        message.indices.forEach { assertFalse("message $it", OtaSignature.verify(listOf(public), message.flipped(it), signature)) }
        assertFalse(OtaSignature.verify(listOf(public), message, signature.copyOf(100)))
        assertFalse(OtaSignature.verify(listOf(ByteArray(5)), message, signature))
    }

    @Test fun `every field of the release is part of what is signed`() {
        listOf(
            OtaSignature.message("app.id2", 23, "1.18.0", hash), OtaSignature.message("app.id", 24, "1.18.0", hash),
            OtaSignature.message("app.id", 23, "1.18.1", hash), OtaSignature.message("app.id", 23, "1.18.0", "cd".repeat(32)),
        ).forEach { assertFalse(OtaSignature.verify(listOf(public), it, signature)) }
        val expected = byteArrayOf(6) + "app.id".encodeToByteArray() + byteArrayOf(0, 0, 0, 23, 6) + "1.18.0".encodeToByteArray() + ByteArray(32) { 0xab.toByte() }
        assertArrayEquals(expected, message)
        assertThrows(IllegalArgumentException::class.java) { OtaSignature.message("app.id", 1, "1", "zz") }
    }

    @Test fun `the embedded keys are ML-DSA-65 keys`() {
        assertTrue(OTA_PUBLIC_KEYS.isNotEmpty())
        OTA_PUBLIC_KEYS.forEach { assertEquals(1952, it.size) }
        Base64.getEncoder().encodeToString(public)
    }
}

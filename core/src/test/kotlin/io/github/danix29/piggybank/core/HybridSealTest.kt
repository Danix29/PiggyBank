package io.github.danix29.piggybank.core

import org.bouncycastle.crypto.agreement.X25519Agreement
import org.bouncycastle.crypto.kems.MLKEMExtractor
import org.bouncycastle.crypto.params.MLKEMParameters
import org.bouncycastle.crypto.params.MLKEMPrivateKeyParameters
import org.bouncycastle.crypto.params.X25519PrivateKeyParameters
import org.bouncycastle.crypto.params.X25519PublicKeyParameters
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test
import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Repeatable bytes, so a failure can be reproduced. */
class FixedRandom(private var state: Long = 1) : SecureRandom() {
    override fun nextBytes(bytes: ByteArray) {
        for (i in bytes.indices) {
            state = state * 6364136223846793005L + 1442695040888963407L
            bytes[i] = (state ushr 56).toByte()
        }
    }
}

class HybridSealTest {
    private val key = HybridSeal.generate(FixedRandom(7))
    private val data = "una copia con datos".encodeToByteArray()
    private val sealed = HybridSeal.seal(data, key.publicKey(), FixedRandom(8))

    private fun ByteArray.flipped(at: Int) = copyOf().also { it[at] = (it[at].toInt() xor 1).toByte() }

    @Test fun `what is sealed for a public key opens with its private key`() {
        assertEquals(1216, key.publicKey().size)
        assertEquals(1146 + data.size + 16, sealed.size)
        assertArrayEquals(byteArrayOf('P'.code.toByte(), 'G'.code.toByte(), 'B'.code.toByte(), 'K'.code.toByte(), 2, 1), sealed.copyOf(6))
        assertArrayEquals(data, HybridSeal.open(sealed, key))
        assertArrayEquals("repeatable with the same randomness", sealed, HybridSeal.seal(data, key.publicKey(), FixedRandom(8)))
        assertFalse(sealed.contentEquals(HybridSeal.seal(data, key.publicKey(), SecureRandom())))
    }

    @Test fun `one changed bit anywhere is refused`() {
        // Magic, format, algorithm, key id, ephemeral key, ciphertext, IV, data and tag.
        listOf(0, 4, 5, 6, 14, 45, 46, 600, 1133, 1134, 1146, sealed.size - 1).forEach { at ->
            assertThrows("byte $at", GeneralSecurityException::class.java) { HybridSeal.open(sealed.flipped(at), key) }
        }
        assertThrows(GeneralSecurityException::class.java) { HybridSeal.open(sealed.copyOf(1146), key) }
        assertThrows(GeneralSecurityException::class.java) { HybridSeal.open(sealed.copyOf(sealed.size - 1), key) }
    }

    @Test fun `another key or a damaged public key does not open it`() {
        assertThrows(WrongRecoveryKey::class.java) { HybridSeal.open(sealed, HybridSeal.generate(FixedRandom(9))) }
        // One bit of either half of the public key: the copy made for it is useless.
        listOf(0, 31, 1215).forEach { at ->
            assertThrows("byte $at", GeneralSecurityException::class.java) {
                HybridSeal.open(HybridSeal.seal(data, key.publicKey().flipped(at), FixedRandom(8)), key)
            }
        }
        assertThrows(IllegalArgumentException::class.java) { HybridSeal.seal(data, ByteArray(10), FixedRandom()) }
    }

    /** Written from the specification, not from the code, to pin the format and the domain separation. */
    private fun openByHand(file: ByteArray, info: String): ByteArray {
        val eph = file.copyOfRange(14, 46)
        val ct = file.copyOfRange(46, 1134)
        val x = X25519PrivateKeyParameters(key.x25519, 0)
        val ssX = ByteArray(32).also { X25519Agreement().apply { init(x) }.calculateAgreement(X25519PublicKeyParameters(eph, 0), it, 0) }
        val ssM = MLKEMExtractor(MLKEMPrivateKeyParameters(MLKEMParameters.ml_kem_768, key.mlkemSeed)).extractSecret(ct)
        fun hmac(k: ByteArray, m: ByteArray) = Mac.getInstance("HmacSHA256").run { init(SecretKeySpec(k, "HmacSHA256")); doFinal(m) }
        val prk = hmac(ByteArray(32), ssX + ssM + eph + x.generatePublicKey().encoded + ct)
        val aes = hmac(prk, info.encodeToByteArray() + byteArrayOf(1))
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(aes, "AES"), GCMParameterSpec(128, file, 1134, 12))
        cipher.updateAAD(file, 0, 1146)
        return cipher.doFinal(file, 1146, file.size - 1146)
    }

    @Test fun `the key is derived with the documented transcript and domain`() {
        assertArrayEquals(data, openByHand(sealed, "piggybank-pgbk-v2-x25519-mlkem768"))
        assertThrows(GeneralSecurityException::class.java) { openByHand(sealed, "piggybank-pgbk-v1") }
    }

    @Test fun `the recovery file keeps the private key behind a password`() {
        val password = "una frase bien larga".toCharArray()
        val file = RecoveryFile.seal(key, password, FixedRandom(3))
        assertEquals(150, file.size)
        val back = RecoveryFile.open(file, password)
        assertArrayEquals(key.publicKey(), back.publicKey())
        assertArrayEquals(data, HybridSeal.open(sealed, back))
        assertThrows(GeneralSecurityException::class.java) { RecoveryFile.open(file, "otra frase distinta".toCharArray()) }
        listOf(0, 4, 5, 6, 22, 26, 38, file.size - 1).forEach { at ->
            assertThrows("byte $at", GeneralSecurityException::class.java) { RecoveryFile.open(file.flipped(at), password) }
        }
        assertThrows(IllegalArgumentException::class.java) { RecoveryFile.seal(key, "corta".toCharArray(), FixedRandom()) }
        // A file asking for billions of rounds would freeze the phone.
        val greedy = file.copyOf().also { it[22] = 0x7f }
        assertThrows(GeneralSecurityException::class.java) { RecoveryFile.open(greedy, password) }
    }
}

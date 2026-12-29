package io.github.danix29.piggybank.core

import org.bouncycastle.crypto.params.MLDSAParameters
import org.bouncycastle.crypto.params.MLDSAPrivateKeyParameters
import org.bouncycastle.crypto.params.MLDSAPublicKeyParameters
import org.bouncycastle.crypto.params.ParametersWithContext
import org.bouncycastle.crypto.signers.MLDSASigner
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream

/** ML-DSA-65 (FIPS 204) signatures of the releases the app installs by itself. */
object OtaSignature {
    const val ALGORITHM = "ML-DSA-65"
    const val SEED_SIZE = 32
    private const val PUBLIC_KEY_SIZE = 1952
    private val context = "piggybank-ota-v1".encodeToByteArray()
    private val parameters = MLDSAParameters.ml_dsa_65
    private val hashPattern = Regex("[0-9a-f]{64}")

    /** What is signed: never the JSON, whose bytes can be written in many ways. */
    fun message(applicationId: String, versionCode: Int, versionName: String, sha256: String): ByteArray {
        require(hashPattern.matches(sha256)) { "not a SHA-256" }
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).apply {
            fun text(value: String) {
                val encoded = value.encodeToByteArray()
                require(encoded.size <= 255)
                writeByte(encoded.size)
                write(encoded)
            }
            text(applicationId)
            writeInt(versionCode)
            text(versionName)
            write(ByteArray(32) { sha256.substring(it * 2, it * 2 + 2).toInt(16).toByte() })
        }
        return bytes.toByteArray()
    }

    fun publicKey(seed: ByteArray): ByteArray = private(seed).publicKey

    fun sign(seed: ByteArray, message: ByteArray): ByteArray =
        MLDSASigner().run {
            init(true, ParametersWithContext(private(seed), context))
            update(message, 0, message.size)
            generateSignature()
        }

    /** False, never an exception, for anything that does not fit. */
    fun verify(publicKeys: List<ByteArray>, message: ByteArray, signature: ByteArray): Boolean = publicKeys.any { key ->
        key.size == PUBLIC_KEY_SIZE && runCatching {
            MLDSASigner().run {
                init(false, ParametersWithContext(MLDSAPublicKeyParameters(parameters, key), context))
                update(message, 0, message.size)
                verifySignature(signature)
            }
        }.getOrDefault(false)
    }

    private fun private(seed: ByteArray): MLDSAPrivateKeyParameters {
        require(seed.size == SEED_SIZE) { "seed size" }
        return MLDSAPrivateKeyParameters(parameters, seed)
    }
}

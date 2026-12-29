package io.github.danix29.piggybank.core

import org.bouncycastle.crypto.agreement.X25519Agreement
import org.bouncycastle.crypto.digests.SHA256Digest
import org.bouncycastle.crypto.generators.HKDFBytesGenerator
import org.bouncycastle.crypto.kems.MLKEMExtractor
import org.bouncycastle.crypto.kems.MLKEMGenerator
import org.bouncycastle.crypto.params.HKDFParameters
import org.bouncycastle.crypto.params.MLKEMParameters
import org.bouncycastle.crypto.params.MLKEMPrivateKeyParameters
import org.bouncycastle.crypto.params.MLKEMPublicKeyParameters
import org.bouncycastle.crypto.params.X25519PrivateKeyParameters
import org.bouncycastle.crypto.params.X25519PublicKeyParameters
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

private const val X25519_SIZE = 32
private const val SEED_SIZE = 64
private const val CIPHERTEXT_SIZE = 1088
private const val IV_SIZE = 12
private const val TAG_SIZE = 16
private const val ALG_X25519_MLKEM768: Byte = 1
private val kem = MLKEMParameters.ml_kem_768

/** The copy was made for a different recovery key. */
class WrongRecoveryKey : GeneralSecurityException("wrong recovery key")

/** The private half. It is made to leave the phone: only [publicKey] stays. */
class RecoveryKey(internal val x25519: ByteArray, internal val mlkemSeed: ByteArray) {
    init {
        require(x25519.size == X25519_SIZE && mlkemSeed.size == SEED_SIZE)
    }

    internal fun x25519Private() = X25519PrivateKeyParameters(x25519, 0)
    internal fun mlkemPrivate() = MLKEMPrivateKeyParameters(kem, mlkemSeed)

    /** X25519 (32 bytes) followed by the ML-KEM-768 encapsulation key (1184). */
    fun publicKey(): ByteArray = x25519Private().generatePublicKey().encoded + mlkemPrivate().publicKey

    fun wipe() {
        x25519.fill(0)
        mlkemSeed.fill(0)
    }
}

/**
 * "PGBK" format 2: hybrid X25519 + ML-KEM-768, HKDF-SHA256 and AES-256-GCM, so whoever only holds the public key can
 * write copies but not read them. It does not tell who wrote a copy. Layout, big-endian:
 * magic (4), format (1), algorithm (1), key id (8), ephemeral X25519 key (32), ML-KEM ciphertext (1088), IV (12), data and tag.
 * Everything before the data is authenticated.
 */
object HybridSeal {
    const val FORMAT: Byte = 2
    const val PUBLIC_KEY_SIZE = 1216
    private const val INFO = "piggybank-pgbk-v2-x25519-mlkem768"
    private const val KEY_ID_SIZE = 8
    private const val EPHEMERAL_AT = 4 + 1 + 1 + KEY_ID_SIZE
    private const val CIPHERTEXT_AT = EPHEMERAL_AT + X25519_SIZE
    private const val IV_AT = CIPHERTEXT_AT + CIPHERTEXT_SIZE
    const val HEADER_SIZE = IV_AT + IV_SIZE
    private val mark = "PGBK".encodeToByteArray()

    fun generate(random: SecureRandom = SecureRandom()) =
        RecoveryKey(ByteArray(X25519_SIZE).also(random::nextBytes), ByteArray(SEED_SIZE).also(random::nextBytes))

    fun keyId(publicKey: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(publicKey).copyOf(KEY_ID_SIZE)

    fun seal(data: ByteArray, publicKey: ByteArray, random: SecureRandom = SecureRandom()): ByteArray {
        require(publicKey.size == PUBLIC_KEY_SIZE) { "public key size" }
        val recipient = publicKey.copyOf(X25519_SIZE)
        val encapsulationKey = MLKEMPublicKeyParameters(kem, publicKey.copyOfRange(X25519_SIZE, PUBLIC_KEY_SIZE))
        val ephemeral = X25519PrivateKeyParameters(random)
        val ephemeralPublic = ephemeral.generatePublicKey().encoded
        val encapsulated = MLKEMGenerator(random).generateEncapsulated(encapsulationKey)
        val ciphertext = encapsulated.encapsulation
        val iv = ByteArray(IV_SIZE).also(random::nextBytes)
        val head = mark + FORMAT + ALG_X25519_MLKEM768 + keyId(publicKey) + ephemeralPublic + ciphertext + iv
        val key = derive(agree(ephemeral, recipient), encapsulated.secret, ephemeralPublic, recipient, ciphertext)
        return head + gcm(Cipher.ENCRYPT_MODE, key, iv, head, data, 0, data.size)
    }

    fun open(file: ByteArray, recovery: RecoveryKey): ByteArray {
        if (file.size < HEADER_SIZE + TAG_SIZE || !file.copyOf(mark.size).contentEquals(mark) ||
            file[4] != FORMAT || file[5] != ALG_X25519_MLKEM768
        ) throw GeneralSecurityException("not a format 2 copy")
        val publicKey = recovery.publicKey()
        if (!file.copyOfRange(6, EPHEMERAL_AT).contentEquals(keyId(publicKey))) throw WrongRecoveryKey()
        val ephemeral = file.copyOfRange(EPHEMERAL_AT, CIPHERTEXT_AT)
        val ciphertext = file.copyOfRange(CIPHERTEXT_AT, IV_AT)
        val key = derive(
            agree(recovery.x25519Private(), ephemeral), MLKEMExtractor(recovery.mlkemPrivate()).extractSecret(ciphertext),
            ephemeral, publicKey.copyOf(X25519_SIZE), ciphertext,
        )
        return gcm(Cipher.DECRYPT_MODE, key, file.copyOfRange(IV_AT, HEADER_SIZE), file.copyOf(HEADER_SIZE), file, HEADER_SIZE, file.size - HEADER_SIZE)
    }

    private fun agree(own: X25519PrivateKeyParameters, other: ByteArray): ByteArray = try {
        ByteArray(X25519_SIZE).also { X25519Agreement().apply { init(own) }.calculateAgreement(X25519PublicKeyParameters(other, 0), it, 0) }
    } catch (e: IllegalStateException) {
        // A low-order point gives an all-zero secret, which the library refuses.
        throw GeneralSecurityException("bad X25519 key", e)
    }

    private fun derive(ssX25519: ByteArray, ssMlkem: ByteArray, ephemeral: ByteArray, recipient: ByteArray, ciphertext: ByteArray): ByteArray {
        val input = ssX25519 + ssMlkem + ephemeral + recipient + ciphertext
        val generator = HKDFBytesGenerator(SHA256Digest()).apply { init(HKDFParameters(input, null, INFO.encodeToByteArray())) }
        return ByteArray(32).also { generator.generateBytes(it, 0, it.size) }.also {
            input.fill(0)
            ssX25519.fill(0)
            ssMlkem.fill(0)
        }
    }
}

/**
 * The file that keeps a [RecoveryKey] outside the phone: "PGRK", format (1), algorithm (1), salt (16), PBKDF2 rounds (4),
 * IV (12) and the two private keys under AES-256-GCM. The header is authenticated.
 */
object RecoveryFile {
    const val EXTENSION = "piggykey"
    const val MIN_PASSWORD = 12
    const val MAX_BYTES = 150
    private const val FORMAT: Byte = 1
    private const val ITERATIONS = 600_000
    private const val MAX_ITERATIONS = 2_000_000
    private const val SALT_SIZE = 16
    private const val ROUNDS_AT = 4 + 1 + 1 + SALT_SIZE
    private const val IV_AT = ROUNDS_AT + 4
    private const val HEADER_SIZE = IV_AT + IV_SIZE
    private val mark = "PGRK".encodeToByteArray()

    fun seal(recovery: RecoveryKey, password: CharArray, random: SecureRandom = SecureRandom()): ByteArray {
        require(password.size >= MIN_PASSWORD)
        val salt = ByteArray(SALT_SIZE).also(random::nextBytes)
        val iv = ByteArray(IV_SIZE).also(random::nextBytes)
        val head = mark + FORMAT + ALG_X25519_MLKEM768 + salt + ByteBuffer.allocate(4).putInt(ITERATIONS).array() + iv
        val secret = recovery.x25519 + recovery.mlkemSeed
        try {
            return head + gcm(Cipher.ENCRYPT_MODE, stretch(password, salt, ITERATIONS), iv, head, secret, 0, secret.size)
        } finally {
            secret.fill(0)
        }
    }

    fun open(file: ByteArray, password: CharArray): RecoveryKey {
        if (file.size != MAX_BYTES || !file.copyOf(mark.size).contentEquals(mark) || file[4] != FORMAT || file[5] != ALG_X25519_MLKEM768) {
            throw GeneralSecurityException("not a recovery file")
        }
        val rounds = ByteBuffer.wrap(file, ROUNDS_AT, 4).int
        if (rounds !in ITERATIONS..MAX_ITERATIONS) throw GeneralSecurityException("unreasonable rounds")
        val key = stretch(password, file.copyOfRange(6, ROUNDS_AT), rounds)
        val secret = gcm(Cipher.DECRYPT_MODE, key, file.copyOfRange(IV_AT, HEADER_SIZE), file.copyOf(HEADER_SIZE), file, HEADER_SIZE, file.size - HEADER_SIZE)
        try {
            return RecoveryKey(secret.copyOf(X25519_SIZE), secret.copyOfRange(X25519_SIZE, secret.size))
        } finally {
            secret.fill(0)
        }
    }

    private fun stretch(password: CharArray, salt: ByteArray, rounds: Int): ByteArray {
        val spec = PBEKeySpec(password, salt, rounds, 256)
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }
}

/** Wipes [key] afterwards. */
private fun gcm(mode: Int, key: ByteArray, iv: ByteArray, header: ByteArray, input: ByteArray, from: Int, length: Int): ByteArray {
    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_SIZE * 8, iv))
    key.fill(0)
    cipher.updateAAD(header)
    return cipher.doFinal(input, from, length)
}

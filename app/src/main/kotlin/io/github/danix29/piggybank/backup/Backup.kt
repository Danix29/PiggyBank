package io.github.danix29.piggybank.backup

import io.github.danix29.piggybank.core.HybridSeal
import io.github.danix29.piggybank.core.RecoveryFile
import io.github.danix29.piggybank.core.RecoveryKey
import io.github.danix29.piggybank.core.WrongRecoveryKey
import io.github.danix29.piggybank.core.isPrice
import io.github.danix29.piggybank.core.normalizeTag
import io.github.danix29.piggybank.data.MAX_NOTE
import io.github.danix29.piggybank.data.Snapshot
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** Writes a new recovery key and reads it back: without that proof the password would be forgotten for nothing. */
fun createRecoveryFile(password: CharArray, write: (ByteArray) -> Unit, read: () -> ByteArray): ByteArray {
    val key = HybridSeal.generate()
    try {
        write(RecoveryFile.seal(key, password))
        val publicKey = key.publicKey()
        val probe = "piggybank".encodeToByteArray()
        val back = RecoveryFile.open(read(), password)
        check(HybridSeal.open(HybridSeal.seal(probe, publicKey), back).contentEquals(probe))
        back.wipe()
        return publicKey
    } finally {
        key.wipe()
    }
}

/** The half that may stay on the phone, from a recovery file. */
fun publicKeyOf(file: ByteArray, password: CharArray): ByteArray {
    val key = RecoveryFile.open(file, password)
    try {
        return key.publicKey()
    } finally {
        key.wipe()
    }
}

/** [message] is written for the user. */
class UnreadableBackup(message: String) : Exception(message)

/**
 * Format 1: "PGBK", format (1 byte), salt (16), IV (12) and the data in JSON, encrypted with AES-GCM under a password.
 * GCM also covers the header, so nothing in the file can be changed without noticing.
 * Format 2 ([HybridSeal]) is the same JSON for a public key.
 */
object Backup {
    const val EXTENSION = "piggybank"
    const val MIN_PASSWORD = 8
    const val MAX_BYTES = 20L * 1024 * 1024
    private const val FORMAT: Byte = 1
    private const val SALT = 16
    private const val IV = 12
    private const val TAG_BITS = 128
    private const val ITERATIONS = 210_000
    private val mark = "PGBK".encodeToByteArray()
    private val header = mark.size + 1 + SALT + IV
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun seal(snapshot: Snapshot, password: CharArray): ByteArray {
        require(password.size >= MIN_PASSWORD)
        val random = SecureRandom()
        val salt = ByteArray(SALT).also(random::nextBytes)
        val iv = ByteArray(IV).also(random::nextBytes)
        val head = mark + FORMAT + salt + iv
        val cipher = Cipher.getInstance(MODE).apply { init(Cipher.ENCRYPT_MODE, key(password, salt), GCMParameterSpec(TAG_BITS, iv)); updateAAD(head) }
        return checkSize(head + cipher.doFinal(json.encodeToString(snapshot).encodeToByteArray()))
    }

    /** A copy only the private half of [publicKey] opens. */
    fun seal(snapshot: Snapshot, publicKey: ByteArray): ByteArray =
        checkSize(HybridSeal.seal(json.encodeToString(snapshot).encodeToByteArray(), publicKey))

    private fun checkSize(sealed: ByteArray): ByteArray {
        if (sealed.size > MAX_BYTES) throw UnreadableBackup("Hay demasiados datos para una sola copia.")
        return sealed
    }

    /** True when the copy asks for a recovery file instead of a password. */
    fun needsRecoveryKey(file: ByteArray): Boolean =
        file.size > mark.size && file.copyOf(mark.size).contentEquals(mark) && file[mark.size] == HybridSeal.FORMAT

    fun open(file: ByteArray, recovery: RecoveryKey): Snapshot {
        if (file.size > MAX_BYTES) throw UnreadableBackup("El archivo pesa más de 20 MB.")
        val text = try {
            HybridSeal.open(file, recovery).decodeToString()
        } catch (_: WrongRecoveryKey) {
            throw UnreadableBackup("Esta copia se hizo con otra clave de recuperación.")
        } catch (_: GeneralSecurityException) {
            throw UnreadableBackup("El archivo está dañado.")
        }
        return read(text)
    }

    /** Everything is decrypted and checked here, before touching what the phone has. */
    fun open(file: ByteArray, password: CharArray): Snapshot {
        if (file.size > MAX_BYTES) throw UnreadableBackup("El archivo pesa más de 20 MB.")
        if (file.size <= header || !file.copyOf(mark.size).contentEquals(mark)) throw UnreadableBackup("No es una copia de PiggyBank.")
        if (needsRecoveryKey(file)) throw UnreadableBackup("Esta copia se abre con el archivo de recuperación.")
        if (file[mark.size] != FORMAT) throw newer()
        val salt = file.copyOfRange(mark.size + 1, mark.size + 1 + SALT)
        val text = try {
            val cipher = Cipher.getInstance(MODE)
            cipher.init(Cipher.DECRYPT_MODE, key(password, salt), GCMParameterSpec(TAG_BITS, file, header - IV, IV))
            cipher.updateAAD(file, 0, header)
            cipher.doFinal(file, header, file.size - header).decodeToString()
        } catch (_: GeneralSecurityException) {
            throw UnreadableBackup("La contraseña no es correcta o el archivo está dañado.")
        }
        return read(text)
    }

    private fun read(text: String): Snapshot {
        val snapshot = runCatching { json.decodeFromString<Snapshot>(text) }.getOrNull() ?: throw newer()
        if (snapshot.version != Snapshot.VERSION) throw newer()
        if (!isSound(snapshot)) throw UnreadableBackup("La copia está incompleta. No se ha cambiado nada.")
        return snapshot
    }

    private fun newer() = UnreadableBackup("La copia es de una versión más nueva. Actualiza PiggyBank y vuelve a intentarlo.")

    /** Every reference leads somewhere and every figure can be used. */
    private fun isSound(s: Snapshot): Boolean {
        fun <T> unique(values: List<T>) = values.toSet().size == values.size
        val movements = s.movements.map { it.id }.toSet()
        val assets = s.assets.map { it.id }.toSet()
        return unique(s.accounts.map { it.id }) && unique(s.movements.map { it.id }) && unique(s.movements.map { it.uid }) && unique(s.assets.map { it.id }) &&
            s.parts.all { it.movementId in movements } && s.movements.all { (it.assetId == null || it.assetId in assets) && it.uid.isNotBlank() && it.note.length <= MAX_NOTE } &&
            s.assetRules.all { it.assetId in assets } && splitsAreSound(s) && ownCategoriesAreSound(s) &&
            s.tags.all { it.movementId in movements && normalizeTag(it.tag) == it.tag } && s.templates.all { it.pattern.length <= 800 && runCatching { Regex(it.pattern) }.isSuccess } &&
            s.recurring.all { it.amountMinor > 0 } &&
            s.assets.all { it.name.isNotBlank() && it.units.isFinite() && it.units >= 0 && (it.lastPrice == null || isPrice(it.lastPrice)) && it.dayChangePct?.isFinite() != false }
    }

    /** Every own category that something points to exists, and its name is usable. */
    private fun ownCategoriesAreSound(s: Snapshot): Boolean {
        val ids = s.customCategories.map { it.id }.toSet()
        return unique(s.customCategories.map { it.name.trim().lowercase() }) && s.customCategories.all { it.name.isNotBlank() && it.name.length <= 24 } &&
            s.movements.all { it.subcategory == null || it.subcategory in ids } && s.rules.all { it.customId == null || it.customId in ids } &&
            s.advancedRules.all { it.customId == null || it.customId in ids }
    }

    private fun <T> unique(values: List<T>) = values.toSet().size == values.size

    /** Every split belongs to a movement and its lines add up to the amount. */
    private fun splitsAreSound(s: Snapshot): Boolean {
        val amounts = s.movements.associate { it.id to it.amountMinor }
        return s.splits.groupBy { it.movementId }.all { (id, lines) -> amounts[id] == lines.sumOf { it.amountMinor } && lines.size >= 2 }
    }

    private const val MODE = "AES/GCM/NoPadding"

    private val common = listOf("password", "contrasena", "contraseña", "12345678", "qwertyui", "abcdefgh", "piggybank", "11111111")

    /** A hint, not a rule: length counts most, then variety, and the usual words and runs count for nothing. */
    fun strength(password: CharArray): Strength {
        val text = String(password)
        val classes = listOf(text.any(Char::isLowerCase), text.any(Char::isUpperCase), text.any(Char::isDigit), text.any { !it.isLetterOrDigit() }).count { it }
        val lower = text.lowercase()
        val poor = text.toSet().size <= 3 || common.any { it in lower }
        return when {
            text.length < MIN_PASSWORD || poor -> Strength.WEAK
            text.length >= 14 || (text.length >= 10 && classes >= 3) -> Strength.STRONG
            else -> Strength.OK
        }
    }

    private fun key(password: CharArray, salt: ByteArray): SecretKey {
        val spec = PBEKeySpec(password, salt, ITERATIONS, 256)
        try {
            return SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded, "AES")
        } finally {
            spec.clearPassword()
        }
    }
}

enum class Strength(val label: String, val share: Float) {
    WEAK("Débil: alárgala o mezcla letras, números y símbolos.", 0.25f),
    OK("Aceptable. Mejor si es más larga.", 0.6f),
    STRONG("Fuerte.", 1f),
}

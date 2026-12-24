package io.github.danix29.piggybank.sync

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.edit
import io.github.danix29.piggybank.update.readLimited
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private val bridgeUrl = Regex("""https://script\.google\.com/macros/s/[\w-]+/exec""")

fun isBridgeUrl(url: String): Boolean = bridgeUrl.matches(url)

/** Keeps the address and secret of the private sheet, encrypted with a key that never leaves the phone. */
class BridgeStore(context: Context) {
    private val store = context.getSharedPreferences("bridge", Context.MODE_PRIVATE)
    private val json = Json

    val lastSuccess: Long get() = store.getLong("lastSuccess", 0)

    /** Cause of the last permanent failure, or null when the last try went well. */
    var lastError: String?
        get() = store.getString("lastError", null)
        set(value) = store.edit { if (value == null) remove("lastError") else putString("lastError", value) }

    /** Time of the last edit of the workbook already taken. */
    var editsSince: Long
        get() = store.getLong("editsSince", 0)
        set(value) = store.edit { putLong("editsSince", value) }

    var investmentsHash: Int
        get() = store.getInt("investmentsHash", 0)
        set(value) = store.edit { putInt("investmentsHash", value) }
    val isPaired: Boolean get() = store.contains("data")

    fun save(address: BridgeAddress) {
        val cipher = Cipher.getInstance(MODE).apply { init(Cipher.ENCRYPT_MODE, key()) }
        val data = cipher.iv + cipher.doFinal(json.encodeToString(address).encodeToByteArray())
        store.edit {
            putString("data", Base64.encodeToString(data, Base64.NO_WRAP))
            putBoolean("gzip", true)
            putLong("lastSuccess", System.currentTimeMillis())
        }
    }

    /** Null when not paired, or when the key is gone and the pairing has to be repeated. */
    fun load(): BridgeAddress? {
        val data = store.getString("data", null)?.let { Base64.decode(it, Base64.NO_WRAP) } ?: return null
        return runCatching {
            val cipher = Cipher.getInstance(MODE)
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, data, 0, IV))
            json.decodeFromString<BridgeAddress>(cipher.doFinal(data, IV, data.size - IV).decodeToString())
        }.getOrNull()
    }

    /** False once an older script refused compressed lists. A new pairing tries again. */
    var gzipOk: Boolean
        get() = store.getBoolean("gzip", true)
        set(value) = store.edit { putBoolean("gzip", value) }

    /** The pairing is forgotten. The key stays in the phone, but without the data nobody can read anything with it. */
    fun clear() = store.edit { clear() }

    fun markSuccess() = store.edit { putLong("lastSuccess", System.currentTimeMillis()) }

    private fun key(): SecretKey {
        val keys = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (keys.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256)
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE).apply { init(spec.build()) }.generateKey()
    }

    private companion object {
        const val KEYSTORE = "AndroidKeyStore"
        const val ALIAS = "bridge"
        const val MODE = "AES/GCM/NoPadding"
        const val IV = 12
    }
}

@Serializable
private data class Push(val secret: String, val action: String, val changes: List<Change>)

/** The same list, compressed and in base64: Apps Script cannot read a compressed request, but it can unpack a text. */
@Serializable
private data class PushPacked(val secret: String, val action: String, val gz: String)

/** The script answers from its own address or from the one Google hands the answer to. */
fun isTrustedBridgeHost(host: String): Boolean = host == "script.google.com" || host == "script.googleusercontent.com"

private const val PACK_FROM = 20_000

private val bridgeJson = Json { encodeDefaults = true }

/** Small batches go as they are: compressing them would save nothing. */
internal fun encodePush(secret: String, changes: List<Change>, compress: Boolean): ByteArray {
    val plain = bridgeJson.encodeToString(Push(secret, "push", changes)).encodeToByteArray()
    if (!compress || plain.size < PACK_FROM) return plain
    val packed = java.io.ByteArrayOutputStream().also { out ->
        java.util.zip.GZIPOutputStream(out).use { it.write(bridgeJson.encodeToString(changes).encodeToByteArray()) }
    }.toByteArray()
    return bridgeJson.encodeToString(PushPacked(secret, "push", Base64.encodeToString(packed, Base64.NO_WRAP))).encodeToByteArray()
}

@Serializable
private data class Reply(val ok: Boolean, val error: String? = null)

/** The same request would fail again: wrong secret, deleted script or data it does not accept. */
class PermanentBridgeException(message: String) : IOException(message)

private val replyJson = Json { ignoreUnknownKeys = true }
private val permanentErrors = setOf("denied", "bad request", "bad change", "bad changes", "unknown action", "post only", "bad edits", "bad rows", "bad date")

fun checkStatus(code: Int) {
    if (code == HttpURLConnection.HTTP_OK) return
    val temporary = code == 408 || code == 429 || code !in 400..499
    throw if (temporary) IOException("status $code") else PermanentBridgeException("status $code")
}

/** Causes of the script that are worth telling when the retries run out. */
val TRANSIENT_CAUSES = setOf("busy", "internal error")

fun checkReply(text: String) {
    val reply = runCatching { replyJson.decodeFromString<Reply>(text) }.getOrNull() ?: throw IOException("unexpected reply")
    if (reply.ok) return
    // "busy" and "internal error" will probably pass: they are retried, and kept as the cause to show if it does not.
    throw if (reply.error in permanentErrors) PermanentBridgeException(reply.error.orEmpty()) else IOException(reply.error?.takeIf { it in TRANSIENT_CAUSES } ?: "refused")
}

/** What went wrong, in words a person can act on. The message only holds the cause the sheet or Google gave, never data. */
fun explainBridgeError(message: String?): String = when {
    message == null || message.isBlank() -> "Sin errores."
    message == "denied" -> "La clave no coincide con la de tu hoja. Conéctala de nuevo: en el PC, «qr» y escanéalo aquí."
    message in setOf("bad request", "bad change", "bad changes", "unknown action", "bad edits", "bad rows", "bad date") ->
        "Tu hoja tiene una versión antigua del script. Pega el Code.gs nuevo y publica una versión nueva."
    message == "busy" -> "La hoja estaba ocupada con otra operación. Se reintentará sola."
    message == "internal error" -> "El script de Google ha fallado por dentro. Mira sus «Ejecuciones» en Apps Script; se reintentará con el próximo cambio."
    message == "post only" -> "La dirección no es la del script, o no está publicado para recibir datos."
    message == "redirect" -> "La dirección contesta desde un sitio que no es de Google. No se envía nada."
    message.startsWith("status 404") || message.startsWith("status 410") -> "La hoja o el script ya no existe en esa dirección."
    message.startsWith("status 401") || message.startsWith("status 403") -> "Google no deja entrar: el script debe publicarse con acceso para «Cualquier persona»."
    message.startsWith("status") -> "Google ha contestado con un error ($message). Se reintentará con el próximo cambio."
    else -> "La hoja ha rechazado el envío. Se reintentará con el próximo cambio."
}

/** What the PC shows in its QR: the address of the script and the secret, only for this phone. */
object PairingCode {
    private val hex = Regex("[0-9a-f]{64}")

    /** Null for anything that is not a valid pairing code, a malformed escape (%ZZ) included. */
    fun parse(text: String): BridgeAddress? = runCatching {
        if (!text.startsWith("piggybank://pair?") || text.length > 600) return@runCatching null
        val params = text.substringAfter('?').split('&').mapNotNull { it.split('=', limit = 2).takeIf { p -> p.size == 2 } }
            .associate { (k, v) -> k to java.net.URLDecoder.decode(v, "UTF-8") }
        val url = params["u"] ?: return@runCatching null
        val secret = params["k"] ?: return@runCatching null
        if (isBridgeUrl(url) && hex.matches(secret)) BridgeAddress(url, secret) else null
    }.getOrNull()
}

@Serializable
data class ExcelEdit(val uid: String, val category: String = "", val note: String = "", val editedAt: Long)

@Serializable
private data class EditsReply(val ok: Boolean = true, val more: Boolean = false, val edits: List<ExcelEdit> = emptyList())

@Serializable
data class InvestmentRow(val name: String, val type: String, val account: String, val symbol: String, val investedMinor: Long, val valueMinor: Long, val units: Double)

@Serializable
private data class PullEdits(val secret: String, val action: String, val since: Long)

@Serializable
private data class PushInvestments(val secret: String, val action: String, val rows: List<InvestmentRow>, val at: Long)

/**
 * [compress] is off when an older script refused it once: it then goes without, and [onRefused] lets the caller remember it.
 */
class BridgeClient(private val address: BridgeAddress, private val compress: Boolean = true, private val onRefused: () -> Unit = {}) {
    /** Throws unless the sheet confirms that everything was stored. */
    fun push(changes: List<Change>) {
        val body = encodePush(address.secret, changes, compress)
        try {
            send(body)
        } catch (e: PermanentBridgeException) {
            // A script from before the compression answers "bad request". The plain version tells the two cases apart.
            if (body.contentEquals(encodePush(address.secret, changes, false))) throw e
            onRefused()
            send(encodePush(address.secret, changes, false))
        }
    }

    /** What the workbook changed after [since], oldest first. An old script does not know the action and refuses it for good. */
    fun pullEdits(since: Long): List<ExcelEdit> {
        val all = mutableListOf<ExcelEdit>()
        var from = since
        repeat(MAX_PAGES) {
            val text = send(bridgeJson.encodeToString(PullEdits(address.secret, "pullEdits", from)).encodeToByteArray())
            val reply = replyJson.decodeFromString<EditsReply>(text)
            all += reply.edits
            from = reply.edits.maxOfOrNull { it.editedAt } ?: return all
            if (!reply.more) return all
        }
        return all
    }

    fun pushInvestments(rows: List<InvestmentRow>, at: Long) {
        send(bridgeJson.encodeToString(PushInvestments(address.secret, "investments", rows.take(MAX_INVESTMENTS), at)).encodeToByteArray())
    }

    private fun send(body: ByteArray): String {
        require(isBridgeUrl(address.url))
        val connection = URL(address.url).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.useCaches = false
            connection.connectTimeout = 20_000
            connection.readTimeout = 60_000
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            connection.outputStream.use { it.write(body) }
            val code = connection.responseCode
            if (!isTrustedBridgeHost(connection.url.host)) throw PermanentBridgeException("redirect")
            checkStatus(code)
            return connection.inputStream.use { it.readLimited(MAX_REPLY).decodeToString() }.also(::checkReply)
        } finally {
            connection.disconnect()
        }
    }

    private companion object {
        const val MAX_REPLY = 512L * 1024
        const val MAX_PAGES = 10
        const val MAX_INVESTMENTS = 200
    }
}

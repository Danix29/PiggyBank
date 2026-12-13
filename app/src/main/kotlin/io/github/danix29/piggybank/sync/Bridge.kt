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
    val isPaired: Boolean get() = store.contains("data")

    fun save(address: BridgeAddress) {
        val cipher = Cipher.getInstance(MODE).apply { init(Cipher.ENCRYPT_MODE, key()) }
        val data = cipher.iv + cipher.doFinal(json.encodeToString(address).encodeToByteArray())
        store.edit {
            putString("data", Base64.encodeToString(data, Base64.NO_WRAP))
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

@Serializable
private data class Reply(val ok: Boolean, val error: String? = null)

/** The same request would fail again: wrong secret, deleted script or data it does not accept. */
class PermanentBridgeException(message: String) : IOException(message)

private val replyJson = Json { ignoreUnknownKeys = true }
private val permanentErrors = setOf("denied", "bad request", "bad change", "bad changes", "unknown action", "post only")

fun checkStatus(code: Int) {
    if (code == HttpURLConnection.HTTP_OK) return
    val temporary = code == 408 || code == 429 || code !in 400..499
    throw if (temporary) IOException("status $code") else PermanentBridgeException("status $code")
}

fun checkReply(text: String) {
    val reply = runCatching { replyJson.decodeFromString<Reply>(text) }.getOrNull() ?: throw IOException("unexpected reply")
    if (reply.ok) return
    throw if (reply.error in permanentErrors) PermanentBridgeException("refused") else IOException("refused")
}

class BridgeClient(private val address: BridgeAddress) {
    /** Throws unless the sheet confirms that everything was stored. */
    fun push(changes: List<Change>) {
        require(isBridgeUrl(address.url))
        val connection = URL(address.url).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.useCaches = false
            connection.connectTimeout = 20_000
            connection.readTimeout = 60_000
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            connection.outputStream.use { it.write(json.encodeToString(Push(address.secret, "push", changes)).encodeToByteArray()) }
            checkStatus(connection.responseCode)
            checkReply(connection.inputStream.use { it.readLimited(MAX_REPLY).decodeToString() })
        } finally {
            connection.disconnect()
        }
    }

    private companion object {
        val json = Json { encodeDefaults = true }
        const val MAX_REPLY = 64L * 1024
    }
}

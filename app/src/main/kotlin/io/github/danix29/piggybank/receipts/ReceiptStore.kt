package io.github.danix29.piggybank.receipts

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Photos of receipts, encrypted one by one in the private folder of the app. The name is all the rest of the app keeps. */
class ReceiptStore(private val dir: File, private val key: () -> SecretKey) {
    private val valid = Regex("[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}")

    /** Returns the name to keep with the movement. */
    fun save(plain: ByteArray): String {
        dir.mkdirs()
        val name = UUID.randomUUID().toString()
        val cipher = Cipher.getInstance(MODE).apply { init(Cipher.ENCRYPT_MODE, key()) }
        val sealed = cipher.doFinal(plain)
        File(dir, name).writeBytes(byteArrayOf(cipher.iv.size.toByte()) + cipher.iv + sealed)
        return name
    }

    /** Null when it is not there or cannot be opened, which is what a name that does not belong to us gets as well. */
    fun load(name: String): ByteArray? {
        val file = fileOf(name)?.takeIf { it.isFile && it.length() in 1..MAX_BYTES } ?: return null
        return runCatching {
            val data = file.readBytes()
            val ivSize = data[0].toInt()
            Cipher.getInstance(MODE).run {
                init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, data, 1, ivSize))
                doFinal(data, 1 + ivSize, data.size - 1 - ivSize)
            }
        }.getOrNull()
    }

    fun delete(name: String) {
        fileOf(name)?.delete()
    }

    fun deleteAll() {
        dir.listFiles()?.forEach { it.delete() }
    }

    /** What no movement points to any more, for instance after an undo window passed. Returns how many were removed. */
    fun sweep(keep: Set<String>): Int = dir.listFiles().orEmpty().filter { it.name !in keep }.count { it.delete() }

    /** Never a path: only names made by [save] are accepted. */
    private fun fileOf(name: String): File? = if (valid.matches(name)) File(dir, name) else null

    private companion object {
        const val MODE = "AES/GCM/NoPadding"
        const val MAX_BYTES = 8L * 1024 * 1024
    }
}

/** The key lives in the secure hardware of the phone and never leaves it. */
fun keystoreKey(alias: String): SecretKey {
    val keys = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    (keys.getKey(alias, null) as? SecretKey)?.let { return it }
    val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
        .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256)
    return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply { init(spec.build()) }.generateKey()
}

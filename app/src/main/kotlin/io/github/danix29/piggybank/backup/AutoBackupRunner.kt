package io.github.danix29.piggybank.backup

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Base64
import io.github.danix29.piggybank.core.HybridSeal
import io.github.danix29.piggybank.data.Ledger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate

const val BACKUP_LAST = "backup.last"

/**
 * Copy made when the app opens, in the folder the user chose. It is encrypted either for a public key, whose private
 * half is not on the phone, or with a password kept in the Keystore.
 * It never runs in the background: only the user opening the app starts it.
 */
class AutoBackupRunner(private val context: Context, private val ledger: Ledger) {
    private val box = SecretBox(context, "autobackup", "autobackup")

    val enabled: Boolean get() = folder() != null && (publicKey() != null || box.get("password") != null)

    val usesRecoveryKey: Boolean get() = publicKey() != null

    private fun publicKey(): ByteArray? = box.get(PUBLIC_KEY)?.let { Base64.decode(it, Base64.NO_WRAP) }?.takeIf { it.size == HybridSeal.PUBLIC_KEY_SIZE }

    fun folder(): Uri? = box.get("folder")?.let(Uri::parse)

    fun enable(folder: Uri, password: CharArray) {
        box.put("folder", folder.toString())
        box.put("password", String(password))
        box.remove(PUBLIC_KEY)
    }

    /** From here on the phone keeps no password at all. */
    fun enable(folder: Uri, publicKey: ByteArray) {
        box.put("folder", folder.toString())
        box.put(PUBLIC_KEY, Base64.encodeToString(publicKey, Base64.NO_WRAP))
        box.remove("password")
    }

    fun disable() = box.clear()

    /** True when a copy was written. Any failure is silent: the next opening tries again. */
    suspend fun runIfDue(now: Long = System.currentTimeMillis(), today: LocalDate = LocalDate.now(), last: Long): Boolean = withContext(Dispatchers.IO) {
        val folder = folder() ?: return@withContext false
        val publicKey = publicKey()
        val password = if (publicKey == null) box.get("password")?.toCharArray() ?: return@withContext false else null
        if (!AutoBackupPlan.due(now, last)) return@withContext false
        try {
            // The key derivation and the folder access are slow: never on the main thread.
            val bytes = if (publicKey != null) Backup.seal(ledger.snapshot(), publicKey) else Backup.seal(ledger.snapshot(), password!!)
            write(folder, AutoBackupPlan.nameFor(today), bytes)
            rotate(folder)
            ledger.setSetting(BACKUP_LAST, now.toString())
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        } finally {
            password?.fill(' ')
        }
    }

    private companion object {
        const val PUBLIC_KEY = "publicKey"
    }

    private fun parent(tree: Uri) = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))

    private fun children(tree: Uri): List<Pair<String, Uri>> {
        val uri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val result = mutableListOf<Pair<String, Uri>>()
        context.contentResolver.query(uri, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_DOCUMENT_ID), null, null, null)?.use { c ->
            while (c.moveToNext()) result += c.getString(0) to DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(1))
        }
        return result
    }

    private fun write(tree: Uri, name: String, bytes: ByteArray) {
        // A second copy on the same day replaces the first, but only once the new one is completely written.
        val resolver = context.contentResolver
        val previous = children(tree).filter { it.first == name }.map { it.second }
        val file = DocumentsContract.createDocument(resolver, parent(tree), "application/octet-stream", name) ?: error("no file")
        try {
            (resolver.openOutputStream(file, "wt") ?: error("no stream")).use { it.write(bytes) }
        } catch (error: Exception) {
            runCatching { DocumentsContract.deleteDocument(resolver, file) }
            throw error
        }
        previous.forEach { runCatching { DocumentsContract.deleteDocument(resolver, it) } }
        // With the old one in the way the provider may have called the new one "name (1)".
        if (previous.isNotEmpty()) runCatching { DocumentsContract.renameDocument(resolver, file, name) }
    }

    private fun rotate(tree: Uri) {
        val all = children(tree)
        AutoBackupPlan.toDelete(all.map { it.first }).forEach { old ->
            all.filter { it.first == old }.forEach { runCatching { DocumentsContract.deleteDocument(context.contentResolver, it.second) } }
        }
    }
}

package io.github.danix29.piggybank.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import io.github.danix29.piggybank.backup.AutoBackupRunner
import io.github.danix29.piggybank.backup.BACKUP_LAST
import io.github.danix29.piggybank.backup.createRecoveryFile
import io.github.danix29.piggybank.backup.publicKeyOf
import io.github.danix29.piggybank.core.RecoveryFile
import io.github.danix29.piggybank.piggy
import io.github.danix29.piggybank.update.readLimited
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Turns the automatic copies into copies only a file kept outside the phone can open. Creating or importing that file
 * asks for the screen lock again, and without any lock it is not offered at all.
 */
@Composable
fun RecoveryKeyActions(auto: AutoBackupRunner, onDone: (String) -> Unit) {
    val app = LocalContext.current.piggy
    val secureConfirm = LocalSecureConfirm.current
    val scope = rememberCoroutineScope()
    var newFile by remember { mutableStateOf<Uri?>(null) }
    var oldFile by remember { mutableStateOf<Uri?>(null) }
    var publicKey by remember { mutableStateOf<ByteArray?>(null) }

    fun enable(folder: Uri, key: ByteArray) {
        auto.enable(folder, key)
        publicKey = null
        onDone("Copia automática con clave de recuperación activada. El móvil ya no guarda ninguna contraseña.")
        // Forget the last date so the first one is made at once.
        app.scope.launch { app.ledger.setSetting(BACKUP_LAST, null) }
    }

    val tree = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { folder ->
        val key = publicKey
        if (folder == null || key == null) return@rememberLauncherForActivityResult
        runCatching { app.contentResolver.takePersistableUriPermission(folder, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
        enable(folder, key)
    }

    fun ready(key: ByteArray) {
        val folder = auto.folder()
        if (folder != null) {
            enable(folder, key)
        } else {
            publicKey = key
            tree.launch(null)
        }
    }

    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { newFile = it }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { oldFile = it }
    val noLock = { onDone("Para usar una clave de recuperación el móvil necesita un bloqueo de pantalla.") }

    SecondaryButton("Crear clave de recuperación") {
        secureConfirm("Crear clave de recuperación", { create.launch("PiggyBank.${RecoveryFile.EXTENSION}") }, noLock)
    }
    SecondaryButton("Usar una clave que ya tengo") {
        secureConfirm("Usar clave de recuperación", { open.launch(arrayOf("*/*")) }, noLock)
    }

    newFile?.let { uri ->
        fun discard() {
            runCatching { DocumentsContract.deleteDocument(app.contentResolver, uri) }
        }
        NewPassword(
            onClose = { newFile = null; discard() },
            title = "Contraseña del archivo de recuperación",
            note = "Guarda el archivo y la contraseña fuera del móvil. Sin los dos, las copias automáticas no se pueden abrir.",
            minimum = RecoveryFile.MIN_PASSWORD,
            action = "Crear clave",
            secure = true,
        ) { password ->
            newFile = null
            onDone("Creando y comprobando la clave…")
            scope.launch {
                val key = withContext(Dispatchers.Default) {
                    runCatching {
                        createRecoveryFile(password, write = { app.write(uri, it) }, read = { app.readRecovery(uri) })
                    }.getOrNull().also { password.fill(' ') }
                }
                if (key == null) {
                    discard()
                    onDone("No se ha podido guardar y comprobar el archivo. No se ha cambiado nada.")
                } else {
                    ready(key)
                }
            }
        }
    }
    oldFile?.let { uri ->
        OpenPassword(onClose = { oldFile = null }, title = "Clave de recuperación", label = "Contraseña del archivo", action = "Usar clave", secure = true) { password ->
            oldFile = null
            scope.launch {
                val key = withContext(Dispatchers.Default) {
                    runCatching { publicKeyOf(app.readRecovery(uri), password) }.getOrNull().also { password.fill(' ') }
                }
                if (key == null) onDone("La contraseña no es correcta o no es un archivo de recuperación.") else ready(key)
            }
        }
    }
}

internal fun Context.readRecovery(uri: Uri): ByteArray =
    (contentResolver.openInputStream(uri) ?: error("no stream")).use { it.readLimited(RecoveryFile.MAX_BYTES.toLong()) }

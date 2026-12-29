package io.github.danix29.piggybank.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import io.github.danix29.piggybank.backup.AutoBackupRunner
import io.github.danix29.piggybank.backup.BACKUP_LAST
import io.github.danix29.piggybank.backup.Backup
import io.github.danix29.piggybank.backup.Strength
import io.github.danix29.piggybank.backup.UnreadableBackup
import io.github.danix29.piggybank.backup.preview
import io.github.danix29.piggybank.core.RecoveryFile
import io.github.danix29.piggybank.data.Snapshot
import io.github.danix29.piggybank.piggy
import io.github.danix29.piggybank.short
import io.github.danix29.piggybank.update.readLimited
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.LocalDate

/** The passwords live only in memory and only while the sheet is open. */
@Composable
fun BackupSection(state: UiState) {
    val app = LocalContext.current.piggy
    val confirm = LocalConfirm.current
    var message by rememberSaveable { mutableStateOf<String?>(null) }
    var working by remember { mutableStateOf(false) }
    var target by remember { mutableStateOf<Uri?>(null) }
    var origin by remember { mutableStateOf<Uri?>(null) }
    var sealed by remember { mutableStateOf<ByteArray?>(null) }
    var keyFile by remember { mutableStateOf<Uri?>(null) }
    var preview by remember { mutableStateOf<Snapshot?>(null) }
    var folder by remember { mutableStateOf<Uri?>(null) }
    val auto = remember { AutoBackupRunner(app, app.ledger) }
    var autoOn by remember { mutableStateOf(auto.enabled) }
    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { target = it }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { origin = it }
    val tree = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { folder = it }
    val openKey = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { keyFile = it }

    /** Not tied to the screen: half a copy or half a restore would be worse than none. */
    fun run(done: String, block: suspend () -> String?) {
        working = true
        message = null
        app.scope.launch {
            val outcome = try {
                block() ?: done
            } catch (e: UnreadableBackup) {
                e.message
            } catch (_: Exception) {
                "No se ha podido completar. No se ha cambiado nada en la app."
            }
            withContext(Dispatchers.Main) { message = outcome?.takeIf { it.isNotEmpty() }; working = false }
        }
    }

    val last = state.appSettings[BACKUP_LAST]?.toLongOrNull()
    Section("Copia de seguridad") {
        Muted(
            message ?: ("Un archivo cifrado con tu contraseña, para cambiar de móvil o por si lo pierdes. No incluye los avisos del banco ni la conexión con tu hoja." +
                (last?.let { " Última copia: ${java.time.Instant.ofEpochMilli(it).atZone(state.zone).toLocalDate().short()}." } ?: " Todavía no has hecho ninguna.")),
            Modifier.padding(bottom = 10.dp),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SecondaryButton(if (working) "Trabajando…" else "Guardar copia", enabled = !working) { create.launch("PiggyBank ${LocalDate.now()}.${Backup.EXTENSION}") }
            // Few file managers know the extension, so any file can be chosen and its content decides.
            SecondaryButton("Restaurar", enabled = !working) { sealed = null; open.launch(arrayOf("*/*")) }
        }
        Toggle(
            "Copia automática al abrir", if (autoOn) "En la carpeta elegida, cada 7 días como mucho, guardando las 4 últimas. Solo cuando abres la app." + (if (auto.usesRecoveryKey) " Se abren con tu archivo de recuperación." else " Con la contraseña guardada en el móvil.") else "Elige una carpeta y una contraseña. Solo se hace al abrir la app, nunca en segundo plano.",
            autoOn,
        ) { if (it) tree.launch(null) else { auto.disable(); autoOn = false } }
        RecoveryKeyActions(auto) { done -> autoOn = auto.enabled; message = done }
    }
    folder?.let { uri ->
        NewPassword(onClose = { folder = null }) { password ->
            folder = null
            runCatching { app.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
            auto.enable(uri, password)
            password.fill(' ')
            autoOn = auto.enabled
            message = "Copia automática activada. La primera se hará la próxima vez que abras la app."
            // Forget the last date so the first one is made at once.
            app.scope.launch { app.ledger.setSetting(BACKUP_LAST, null) }
        }
    }
    target?.let { uri ->
        NewPassword(onClose = { target = null; app.scope.launch { app.discard(uri) } }) { password ->
            target = null
            run("Copia guardada. Sin la contraseña no se podrá abrir.") {
                try {
                    app.write(uri, Backup.seal(app.ledger.snapshot(), password))
                    app.ledger.setSetting(BACKUP_LAST, System.currentTimeMillis().toString())
                    null
                } catch (e: Exception) {
                    app.discard(uri)
                    throw e
                } finally {
                    password.fill(' ')
                }
            }
        }
    }
    // The file itself says whether it wants a password or a recovery file.
    origin?.let { uri ->
        LaunchedEffect(uri) {
            val bytes = withContext(Dispatchers.IO) { runCatching { app.read(uri) }.getOrNull() }
            when {
                bytes == null -> { origin = null; message = "No se ha podido abrir el archivo, o pesa más de 20 MB." }
                Backup.needsRecoveryKey(bytes) -> { origin = null; sealed = bytes; openKey.launch(arrayOf("*/*")) }
                else -> sealed = bytes
            }
        }
    }
    val wantsPassword = origin != null
    sealed?.takeIf { wantsPassword }?.let { bytes ->
        OpenPassword(onClose = { origin = null; sealed = null }) { password ->
            origin = null
            sealed = null
            run("") {
                try {
                    // Decrypted and checked before anything changes; the user then sees what it holds.
                    val snapshot = Backup.open(bytes, password)
                    withContext(Dispatchers.Main) { preview = snapshot }
                    ""
                } finally {
                    password.fill(' ')
                }
            }
        }
    }
    keyFile?.let { uri ->
        val bytes = sealed
        if (bytes == null) {
            keyFile = null
        } else {
            OpenPassword(onClose = { keyFile = null; sealed = null }, title = "Restaurar copia", label = "Contraseña del archivo de recuperación", secure = true) { password ->
                keyFile = null
                sealed = null
                run("") {
                    try {
                        val key = runCatching { RecoveryFile.open(app.readRecovery(uri), password) }.getOrNull()
                            ?: throw UnreadableBackup("La contraseña no es correcta o no es un archivo de recuperación.")
                        val snapshot = try { Backup.open(bytes, key) } finally { key.wipe() }
                        withContext(Dispatchers.Main) { preview = snapshot }
                        ""
                    } finally {
                        password.fill(' ')
                    }
                }
            }
        }
    }
    preview?.let { snapshot ->
        val held = snapshot.preview()
        Sheet(onClose = { preview = null }) {
            Text("Esta copia tiene", style = MaterialTheme.typography.titleLarge)
            Line("${held.movements} movimientos")
            Line("${held.accounts} cuentas")
            Line("${held.assets} inversiones")
            Button(onClick = {
                preview = null
                run("Añadido lo que faltaba.") { "Añadidos ${app.ledger.mergeBackup(snapshot)} movimientos que no estaban." }
            }) { Text("Añadir solo lo que falte") }
            Muted("Mantiene lo que tienes ahora y suma los movimientos y cuentas de la copia que no estén.")
            SecondaryButton("Sustituir todo por la copia") {
                preview = null
                confirm("Restaurar copia") { run("Copia restaurada.") { app.ledger.restore(snapshot); null } }
            }
            TextButton(onClick = { preview = null }) { Text("Cancelar") }
        }
    }
}

internal fun Context.write(uri: Uri, bytes: ByteArray) =
    (contentResolver.openOutputStream(uri, "wt") ?: throw IOException()).use { it.write(bytes) }

private fun Context.read(uri: Uri): ByteArray = try {
    (contentResolver.openInputStream(uri) ?: throw IOException()).use { it.readLimited(Backup.MAX_BYTES) }
} catch (_: Exception) {
    throw UnreadableBackup("No se ha podido abrir el archivo, o pesa más de 20 MB.")
}

/** The picker creates the file before there is anything to write in it. */
private fun Context.discard(uri: Uri) {
    runCatching { DocumentsContract.deleteDocument(contentResolver, uri) }
}

@Composable
private fun PasswordField(value: String, label: String, error: String? = null, onChange: (String) -> Unit) = OutlinedTextField(
    value, onChange, Modifier.fillMaxWidth(), singleLine = true, label = { Text(label) }, isError = error != null,
    supportingText = error?.let { { Text(it) } }, visualTransformation = PasswordVisualTransformation(),
    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
)

@Composable
internal fun NewPassword(
    onClose: () -> Unit,
    title: String = "Contraseña de la copia",
    note: String = "Guárdala bien: nadie puede recuperarla.",
    minimum: Int = Backup.MIN_PASSWORD,
    action: String = "Guardar copia",
    secure: Boolean = false,
    onReady: (CharArray) -> Unit,
) {
    var first by remember { mutableStateOf("") }
    var second by remember { mutableStateOf("") }
    val short = first.length < minimum
    Sheet(onClose, secure) {
        Text(title, style = MaterialTheme.typography.titleLarge)
        Muted(note)
        PasswordField(first, "Contraseña", "Al menos $minimum caracteres.".takeIf { first.isNotEmpty() && short }) { first = it }
        if (first.isNotEmpty()) {
            val strength = Backup.strength(first.toCharArray())
            Bar(strength.share, if (strength == Strength.STRONG) LocalMoneyColors.current.income else if (strength == Strength.OK) MaterialTheme.colorScheme.primary else LocalMoneyColors.current.warning)
            Muted(strength.label)
        }
        PasswordField(second, "Repítela", "No coincide.".takeIf { second.isNotEmpty() && second != first }) { second = it }
        Row {
            Button(enabled = !short && first == second, onClick = { onReady(first.toCharArray()) }) { Text(action) }
            TextButton(onClick = onClose) { Text("Cancelar") }
        }
    }
}

@Composable
internal fun OpenPassword(
    onClose: () -> Unit,
    title: String = "Restaurar copia",
    label: String = "Contraseña de la copia",
    action: String = "Abrir copia",
    secure: Boolean = false,
    onReady: (CharArray) -> Unit,
) {
    var password by remember { mutableStateOf("") }
    Sheet(onClose, secure) {
        Text(title, style = MaterialTheme.typography.titleLarge)
        PasswordField(password, label) { password = it }
        Row {
            Button(enabled = password.isNotEmpty(), onClick = { onReady(password.toCharArray()) }) { Text(action) }
            TextButton(onClick = onClose) { Text("Cancelar") }
        }
    }
}

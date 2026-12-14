package io.github.danix29.piggybank.ui

import android.content.Context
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
import io.github.danix29.piggybank.backup.Backup
import io.github.danix29.piggybank.backup.Strength
import io.github.danix29.piggybank.backup.UnreadableBackup
import io.github.danix29.piggybank.piggy
import io.github.danix29.piggybank.update.readLimited
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.LocalDate

/** The passwords live only in memory and only while the sheet is open. */
@Composable
fun BackupSection() {
    val app = LocalContext.current.piggy
    val confirm = LocalConfirm.current
    var message by rememberSaveable { mutableStateOf<String?>(null) }
    var working by remember { mutableStateOf(false) }
    var target by remember { mutableStateOf<Uri?>(null) }
    var origin by remember { mutableStateOf<Uri?>(null) }
    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { target = it }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { origin = it }

    /** Not tied to the screen: half a copy or half a restore would be worse than none. */
    fun run(done: String, block: suspend () -> Unit) {
        working = true
        message = null
        app.scope.launch {
            val outcome = try {
                block()
                done
            } catch (e: UnreadableBackup) {
                e.message
            } catch (_: Exception) {
                "No se ha podido completar. No se ha cambiado nada en la app."
            }
            withContext(Dispatchers.Main) { message = outcome; working = false }
        }
    }

    Section("Copia de seguridad") {
        Muted(
            message ?: "Un archivo cifrado con tu contraseña, para cambiar de móvil o por si lo pierdes. No incluye los avisos del banco ni la conexión con tu hoja.",
            Modifier.padding(bottom = 10.dp),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SecondaryButton(if (working) "Trabajando…" else "Guardar copia", enabled = !working) { create.launch("PiggyBank ${LocalDate.now()}.${Backup.EXTENSION}") }
            // Few file managers know the extension, so any file can be chosen and its content decides.
            SecondaryButton("Restaurar", enabled = !working) { open.launch(arrayOf("*/*")) }
        }
    }
    target?.let { uri ->
        NewPassword(onClose = { target = null; app.scope.launch { app.discard(uri) } }) { password ->
            target = null
            run("Copia guardada. Sin la contraseña no se podrá abrir.") {
                try {
                    app.write(uri, Backup.seal(app.ledger.snapshot(), password))
                } catch (e: Exception) {
                    app.discard(uri)
                    throw e
                } finally {
                    password.fill(' ')
                }
            }
        }
    }
    origin?.let { uri ->
        OpenPassword(onClose = { origin = null }) { password ->
            origin = null
            confirm("Restaurar copia") {
                run("Copia restaurada.") {
                    try {
                        app.ledger.restore(Backup.open(app.read(uri), password))
                    } finally {
                        password.fill(' ')
                    }
                }
            }
        }
    }
}

private fun Context.write(uri: Uri, bytes: ByteArray) =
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
private fun NewPassword(onClose: () -> Unit, onReady: (CharArray) -> Unit) {
    var first by remember { mutableStateOf("") }
    var second by remember { mutableStateOf("") }
    val short = first.length < Backup.MIN_PASSWORD
    Sheet(onClose) {
        Text("Contraseña de la copia", style = MaterialTheme.typography.titleLarge)
        Muted("Guárdala bien: nadie puede recuperarla.")
        PasswordField(first, "Contraseña", "Al menos ${Backup.MIN_PASSWORD} caracteres.".takeIf { first.isNotEmpty() && short }) { first = it }
        if (first.isNotEmpty()) {
            val strength = Backup.strength(first.toCharArray())
            Bar(strength.share, if (strength == Strength.STRONG) LocalMoneyColors.current.income else if (strength == Strength.OK) MaterialTheme.colorScheme.primary else LocalMoneyColors.current.warning)
            Muted(strength.label)
        }
        PasswordField(second, "Repítela", "No coincide.".takeIf { second.isNotEmpty() && second != first }) { second = it }
        Row {
            Button(enabled = !short && first == second, onClick = { onReady(first.toCharArray()) }) { Text("Guardar copia") }
            TextButton(onClick = onClose) { Text("Cancelar") }
        }
    }
}

@Composable
private fun OpenPassword(onClose: () -> Unit, onReady: (CharArray) -> Unit) {
    var password by remember { mutableStateOf("") }
    var confirming by remember { mutableStateOf(false) }
    Sheet(onClose) {
        Text("Restaurar copia", style = MaterialTheme.typography.titleLarge)
        PasswordField(password, "Contraseña de la copia") { password = it }
        Text("Sustituye todo lo que hay ahora en la app por lo que hay en la copia.", color = LocalMoneyColors.current.warning)
        Row {
            Button(enabled = password.isNotEmpty(), onClick = { if (confirming) onReady(password.toCharArray()) else confirming = true }) {
                Text(if (confirming) "Sí, sustituir todo" else "Restaurar")
            }
            TextButton(onClick = onClose) { Text("Cancelar") }
        }
    }
}

package io.github.danix29.piggybank.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import io.github.danix29.piggybank.piggy
import kotlinx.coroutines.launch

/** Two taps and the fingerprint: it cannot be undone, and a backup is the only way back. */
@Composable
fun WipeSheet(onClose: () -> Unit) {
    val app = LocalContext.current.piggy
    val confirm = LocalConfirm.current
    var sure by remember { mutableStateOf(false) }
    Sheet(onClose) {
        Text("Borrar todos los datos", style = MaterialTheme.typography.titleLarge)
        Text("Se borran los movimientos, las cuentas, las inversiones, las reglas, los avisos y la conexión con tu hoja de Google.")
        Muted("No se borra nada de tu hoja de Google ni de tu Excel. Si quieres poder volver, guarda antes una copia.")
        Row {
            Button(
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError),
                onClick = {
                    if (!sure) sure = true
                    else confirm("Borrar todos los datos") { app.scope.launch { app.wipeAll() }; onClose() }
                },
            ) { Text(if (sure) "Sí, borrar todo" else "Borrar todo") }
            TextButton(onClick = onClose) { Text("Cancelar") }
        }
    }
}

package io.github.danix29.piggybank.ui

import android.content.Context
import android.os.PowerManager
import android.text.format.Formatter
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import io.github.danix29.piggybank.PiggyApp
import io.github.danix29.piggybank.capture.NoticeListener
import io.github.danix29.piggybank.piggy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A notice still on the screen of the phone has to stay stored, or it would be read again as a new payment. */
private const val KEEP_DAYS = 30L

private class Status(val movements: Int, val notices: Int, val bytes: Long)

private suspend fun PiggyApp.status(): Status = withContext(Dispatchers.IO) {
    val dao = database.dao()
    val file = getDatabasePath("piggybank.db")
    Status(dao.countMovements(), dao.countNotices(), listOf("", "-wal").sumOf { file.resolveSibling(file.name + it).length() })
}

fun Context.isUnrestricted(): Boolean = getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)

/** Looks at everything only when it is opened. */
@Composable
fun StatusSheet(onClose: () -> Unit) {
    val app = LocalContext.current.piggy
    val scope = rememberCoroutineScope()
    var changes by remember { mutableIntStateOf(0) }
    var status by remember { mutableStateOf<Status?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var working by remember { mutableStateOf(false) }
    LaunchedEffect(changes) { status = app.status() }

    @Composable
    fun check(title: String, on: Boolean, fix: () -> Unit) = Line(
        title, if (on) null else "Toca para arreglarlo", if (on) "Activo" else "Falta",
        if (on) MaterialTheme.colorScheme.onSurfaceVariant else LocalMoneyColors.current.warning, onClick = fix,
    )

    Sheet(onClose) {
        Text("Estado de la app", style = MaterialTheme.typography.titleLarge)
        Column {
            check("Leer los avisos del banco", NoticeListener.isAllowed(app)) { app.openListenerSettings() }
            check("Enviarte alertas", app.alerts.canNotify()) { app.openNotificationSettings() }
            check("Funcionar en segundo plano", app.isUnrestricted()) { app.openBatterySettings() }
        }
        val now = status
        Column {
            Line("Movimientos", value = now?.movements?.toString() ?: "…")
            Line("Avisos guardados", value = now?.notices?.toString() ?: "…")
            Line("Espacio de los datos", value = now?.let { Formatter.formatShortFileSize(app, it.bytes) } ?: "…")
        }
        Muted(message ?: "Los avisos se borran solos a los 90 días. Aquí puedes borrar ya los de más de $KEEP_DAYS. Tus movimientos no cambian.")
        SecondaryButton(if (working) "Limpiando…" else "Limpiar avisos antiguos ahora", enabled = !working) {
            working = true
            scope.launch {
                val deleted = runCatching { app.ledger.purge(KEEP_DAYS).also { app.database.compact() } }.getOrNull()
                message = when (deleted) {
                    null -> "No se ha podido limpiar."
                    0 -> "No había avisos tan antiguos."
                    1 -> "Borrado 1 aviso."
                    else -> "Borrados $deleted avisos."
                }
                working = false
                changes++
            }
        }
    }
}

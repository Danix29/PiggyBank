package io.github.danix29.piggybank.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import io.github.danix29.piggybank.PiggyApp
import io.github.danix29.piggybank.core.Statement
import io.github.danix29.piggybank.formatMoney
import io.github.danix29.piggybank.piggy
import io.github.danix29.piggybank.short
import io.github.danix29.piggybank.statement.StatementReader
import io.github.danix29.piggybank.statement.UnreadableStatement
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

private const val RECENT_DAYS = 7L

/** Only a recent statement says what there is in the account now. */
fun isRecent(statement: Statement, today: LocalDate): Boolean = statement.lastBalance != null && statement.rows.last().date >= today.minusDays(RECENT_DAYS)

/** One statement at a time, whether it was chosen in the settings or shared by the app of the bank. */
@Stable
class StatementImport(private val app: PiggyApp, private val scope: CoroutineScope) {
    var statement by mutableStateOf<Statement?>(null)
        private set
    var message by mutableStateOf<String?>(null)
        private set
    var reading by mutableStateOf(false)
        private set

    /** Nothing is stored until the user chooses the account. */
    fun read(uri: Uri?) {
        if (reading) return
        statement = null
        if (uri == null) {
            message = "No se ha compartido ningún archivo. Comparte el PDF o CSV del extracto."
            return
        }
        reading = true
        message = null
        scope.launch {
            try {
                statement = withContext(Dispatchers.IO) { StatementReader.read(app, uri) }
            } catch (e: UnreadableStatement) {
                message = e.message
            } finally {
                reading = false
            }
        }
    }

    fun discard() {
        statement = null
        StatementReader.release(app)
    }

    fun save(accountId: String, updateBalance: Boolean) {
        val read = statement ?: return
        statement = null
        StatementReader.release(app)
        // Not tied to the screen: leaving it halfway must not cancel the import.
        app.scope.launch {
            val result = runCatching { app.ledger.importStatement(accountId, read, updateBalance) }.getOrNull()
            val outcome = when {
                result == null -> "No se ha podido importar. No se ha cambiado nada."
                result.known == 0 -> "Añadidos ${result.added} movimientos."
                else -> "Añadidos ${result.added} movimientos. ${result.known} ya los tenías."
            }
            withContext(Dispatchers.Main) { message = outcome }
        }
    }
}

@Composable
fun rememberStatementImport(): StatementImport {
    val app = LocalContext.current.piggy
    val scope = rememberCoroutineScope()
    return remember { StatementImport(app, scope) }
}

@Composable
fun StatementSection(import: StatementImport) {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(import::read) }
    Section("Extractos del banco") {
        Muted(import.message ?: "Añade los movimientos de un PDF o CSV a la cuenta que elijas. Los que ya tengas no se repiten. También puedes compartirlo desde la app del banco.")
        SecondaryButton(if (import.reading) "Leyendo…" else "Importar extracto", enabled = !import.reading) {
            // Some file managers give CSV files odd types, so the content decides and not the type.
            picker.launch(arrayOf("application/pdf", "text/*", "application/csv", "application/vnd.ms-excel", "application/octet-stream"))
        }
    }
}

@Composable
fun StatementSheet(statement: Statement, state: UiState, onClose: () -> Unit, onImport: (String, Boolean) -> Unit) {
    var account by rememberSaveable { mutableStateOf<String?>(null) }
    var updateBalance by rememberSaveable { mutableStateOf(isRecent(statement, LocalDate.now())) }
    val rows = statement.rows
    val last = statement.lastBalance
    Sheet(onClose) {
        Text("${rows.size} movimientos", style = MaterialTheme.typography.titleLarge)
        Muted("Del ${rows.first().date.short()} al ${rows.last().date.short()}")
        Line("Ingresos", value = formatMoney(rows.sumOf { it.amountMinor.coerceAtLeast(0) }))
        Line("Gastos", value = formatMoney(-rows.sumOf { it.amountMinor.coerceAtMost(0) }))
        if (!statement.consistent) {
            val why = if (last == null) "El archivo no trae saldos, así que no puedo comprobar que esté todo." else "Los saldos del archivo no cuadran entre sí. Puede faltar algún movimiento."
            Text(why, color = LocalMoneyColors.current.warning)
        }
        if (statement.skipped > 0) Muted("${statement.skipped} en otra moneda o sin completar no se añadirán.")
        Text("¿En qué cuenta?", fontWeight = FontWeight.Medium)
        Choices(groupAccounts(state.shownAccounts, state.balances).flatMap { it.accounts }, state.accounts.find { it.id == account }, { it.label }, icon = { BankDot(bankOf(it.id)) }) { account = it.id }
        if (last != null) {
            Toggle("Actualizar el saldo", "A ${formatMoney(last)}, el último del extracto.", updateBalance) { updateBalance = it }
        }
        Row {
            Button(enabled = account != null, onClick = { onImport(account!!, updateBalance && last != null) }) { Text("Importar") }
            TextButton(onClick = onClose) { Text("Cancelar") }
        }
    }
}

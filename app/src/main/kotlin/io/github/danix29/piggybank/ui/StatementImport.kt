package io.github.danix29.piggybank.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.danix29.piggybank.PiggyApp
import io.github.danix29.piggybank.core.Statement
import io.github.danix29.piggybank.core.StatementRow
import io.github.danix29.piggybank.data.StatementResult
import io.github.danix29.piggybank.formatMoney
import io.github.danix29.piggybank.formatSigned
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

fun copiesNote(doubts: Int): String = if (doubts == 0) "" else " Hay $doubts que parecen repetidos: confírmalos en Movimientos."

/** Statements wait in a queue and are answered one at a time, whether chosen in the settings or shared by the app of the bank. */
@Stable
class StatementImport(private val app: PiggyApp, private val scope: CoroutineScope) {
    private val queue = mutableStateListOf<Statement>()
    val statement: Statement? get() = queue.firstOrNull()
    val waiting: Int get() = queue.size
    var message by mutableStateOf<String?>(null)
        private set
    var reading by mutableStateOf(false)
        private set

    /** What the last import added, so the screen can offer to undo it. */
    var undoable by mutableStateOf<StatementResult?>(null)
        private set

    fun read(uri: Uri?) = readAll(listOfNotNull(uri), missing = uri == null)

    /** Nothing is stored until the user chooses the account. A file that fails does not stop the others. */
    fun readAll(uris: List<Uri>, missing: Boolean = false) {
        if (reading) return
        if (missing || uris.isEmpty()) {
            message = "No se ha compartido ningún archivo. Comparte el PDF, CSV o Excel del extracto."
            return
        }
        reading = true
        message = null
        scope.launch {
            val failures = mutableListOf<String>()
            try {
                uris.forEach { uri ->
                    try {
                        queue += withContext(Dispatchers.IO) { StatementReader.read(app, uri) }
                    } catch (e: UnreadableStatement) {
                        failures += e.message.orEmpty()
                    }
                }
            } finally {
                reading = false
            }
            if (failures.isNotEmpty()) message = if (uris.size == 1) failures.single() else "${failures.size} de ${uris.size} archivos no se han podido leer."
        }
    }

    fun discard() {
        if (queue.isNotEmpty()) queue.removeAt(0)
        if (queue.isEmpty()) StatementReader.release(app)
    }

    fun consumeUndo() { undoable = null }

    /** [rows] are the ones the user kept. The balance is only taken from a statement that is whole. */
    fun save(accountId: String, updateBalance: Boolean, rows: List<StatementRow>, applyUnits: Boolean) {
        val read = statement ?: return
        discard()
        val chosen = read.copy(rows = rows.ifEmpty { return })
        val whole = rows.size == read.rows.size
        // Not tied to the screen: leaving it halfway must not cancel the import.
        app.scope.launch {
            val result = runCatching { app.ledger.importStatement(accountId, chosen, updateBalance && whole, applyUnits) }.getOrNull()
            withContext(Dispatchers.Main) {
                when {
                    result == null -> message = "No se ha podido importar. No se ha cambiado nada."
                    result.batch != null -> undoable = result
                    else -> message = "No había nada nuevo: ${result.known} movimientos ya los tenías." + copiesNote(result.doubts)
                }
            }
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
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris -> if (uris.isNotEmpty()) import.readAll(uris.take(12)) }
    Section("Extractos del banco") {
        Muted(import.message ?: "Añade los movimientos de uno o varios PDF, CSV o Excel (.xlsx) a la cuenta que elijas. Los que ya tengas no se repiten. También puedes compartirlos desde la app del banco.")
        SecondaryButton(if (import.reading) "Leyendo…" else "Importar extractos", enabled = !import.reading) {
            // Some file managers give CSV files odd types, so the content decides and not the type.
            picker.launch(arrayOf("application/pdf", "text/*", "application/csv", "application/vnd.ms-excel", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "application/octet-stream"))
        }
    }
}

private const val PREVIEW_ROWS = 60

/** The account the statement is most likely about: by its number, else the only one of the bank it names. */
fun guessAccount(statement: Statement, state: UiState): String? {
    statement.accountTail?.let { tail -> state.shownAccounts.singleOrNull { it.ibanTail == tail }?.let { return it.id } }
    val bank = when (statement.profile) { "revolut" -> Bank.REVOLUT; "trade-republic" -> Bank.TRADE_REPUBLIC; else -> return null }
    return state.shownAccounts.filter { bankOf(it.id) == bank }.singleOrNull()?.id
}

@Composable
fun StatementSheet(statement: Statement, state: UiState, waiting: Int = 1, onClose: () -> Unit, onImport: (String, Boolean, List<StatementRow>, Boolean) -> Unit) {
    var account by rememberSaveable(statement) { mutableStateOf(guessAccount(statement, state)) }
    var updateBalance by rememberSaveable(statement) { mutableStateOf(isRecent(statement, LocalDate.now())) }
    var applyUnits by rememberSaveable(statement) { mutableStateOf(true) }
    val skipped = remember(statement) { mutableStateListOf<Int>() }
    val kept = statement.rows.filterIndexed { i, _ -> i !in skipped }
    val last = statement.lastBalance
    val whole = kept.size == statement.rows.size
    Sheet(onClose) {
        Text("${kept.size} de ${statement.rows.size} movimientos" + if (waiting > 1) " · quedan ${waiting - 1} archivos" else "", style = MaterialTheme.typography.titleLarge)
        Muted("Del ${statement.rows.first().date.short()} al ${statement.rows.last().date.short()}")
        Line("Ingresos", value = formatMoney(kept.sumOf { it.amountMinor.coerceAtLeast(0) }))
        Line("Gastos", value = formatMoney(-kept.sumOf { it.amountMinor.coerceAtMost(0) }))
        if (!statement.consistent) {
            val why = if (last == null) "El archivo no trae saldos, así que no puedo comprobar que esté todo." else "Los saldos del archivo no cuadran entre sí. Puede faltar algún movimiento."
            Text(why, color = LocalMoneyColors.current.warning)
        }
        if (statement.skipped > 0) Muted("${statement.skipped} en otra moneda o sin completar no se añadirán.")
        Text("Quita los que no quieras", fontWeight = FontWeight.Medium)
        statement.rows.take(PREVIEW_ROWS).forEachIndexed { i, row ->
            Row(Modifier.fillMaxWidth().clickable { if (i in skipped) skipped.remove(i) else skipped.add(i) }, Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Checkbox(i !in skipped, { if (it) skipped.remove(i) else skipped.add(i) })
                Column(Modifier.weight(1f)) {
                    Text(row.concept.ifEmpty { "Sin concepto" }, maxLines = 1)
                    Muted(row.date.short() + (row.isin?.let { " · $it" } ?: ""))
                }
                Text(formatSigned(row.amountMinor))
            }
        }
        if (statement.rows.size > PREVIEW_ROWS) Muted("Y ${statement.rows.size - PREVIEW_ROWS} más, que se importan todos.")
        Text("¿En qué cuenta?", fontWeight = FontWeight.Medium)
        Choices(groupAccounts(state.shownAccounts, state.balances).flatMap { it.accounts }, state.accounts.find { it.id == account }, { it.label }, icon = { BankDot(bankOf(it.id)) }) { account = it.id }
        if (last != null && !whole) Muted("Con filas quitadas no se copia el saldo del extracto: solo se suman las nuevas posteriores al tuyo.")
        if (last != null && whole) {
            Toggle("Actualizar el saldo", "A ${formatMoney(last)}, el último del extracto.", updateBalance) { updateBalance = it }
        }
        if (statement.positions.isNotEmpty()) {
            Toggle("Poner las participaciones exactas", "${statement.positions.size} fondos con ISIN: se suman las compras y ventas del extracto.", applyUnits) { applyUnits = it }
        }
        Row {
            Button(enabled = account != null && kept.isNotEmpty(), onClick = { onImport(account!!, updateBalance && last != null && whole, kept, applyUnits && statement.positions.isNotEmpty()) }) { Text("Importar") }
            TextButton(onClick = onClose) { Text("Cancelar") }
        }
    }
}

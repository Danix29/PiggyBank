package io.github.danix29.piggybank.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import io.github.danix29.piggybank.core.ExportRow
import io.github.danix29.piggybank.core.csvOf
import io.github.danix29.piggybank.data.MovementEntity
import io.github.danix29.piggybank.piggy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

fun UiState.exportRows(movements: List<MovementEntity>): List<ExportRow> = movements.filter { !it.provisional }.map {
    ExportRow(it.date(zone), displayName(it.concept), categoryName(it), it.amountMinor, accountLabel(it.accountId).orEmpty(), it.note, tags[it.id].orEmpty(), it.currency)
}

/**
 * Asks where to save and writes a CSV there; the file is made on the phone and goes nowhere else.
 * The BOM lets Excel read the accents.
 */
@Composable
fun rememberCsvExport(state: UiState): (String, List<MovementEntity>) -> Unit {
    val app = LocalContext.current.piggy
    var pending by remember { mutableStateOf<List<ExportRow>?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        val rows = pending
        pending = null
        if (uri != null && rows != null) app.scope.launch(Dispatchers.IO) {
            runCatching { (app.contentResolver.openOutputStream(uri, "wt") ?: error("no stream")).use { it.write(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + csvOf(rows).encodeToByteArray()) } }
        }
    }
    return { name, movements -> pending = state.exportRows(movements); launcher.launch("$name.csv") }
}

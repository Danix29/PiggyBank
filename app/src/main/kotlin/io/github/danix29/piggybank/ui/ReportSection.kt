package io.github.danix29.piggybank.ui

import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import io.github.danix29.piggybank.core.LedgerLine
import io.github.danix29.piggybank.piggy
import io.github.danix29.piggybank.report.reportData
import io.github.danix29.piggybank.report.writeReport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.time.YearMonth

/** Exports of what the screen shows. The files are made on the phone and saved where the user says. */
@Composable
fun ReportSection(state: UiState, month: YearMonth, lines: List<LedgerLine>) {
    val app = LocalContext.current.piggy
    val export = rememberCsvExport(state)
    val pdf = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        if (uri != null) app.scope.launch(Dispatchers.IO) {
            val data = reportData(month.title(), lines, state.spendList(), month)
            runCatching { (app.contentResolver.openOutputStream(uri, "wt") ?: error("no stream")).use { writeReport(data, it) } }
        }
    }
    Section("Exportar") {
        Muted("Informe del mes en PDF o los movimientos en CSV. Se generan en tu móvil y los guardas donde quieras.")
        // A row would squeeze the last button to a sliver as tall as the screen.
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SecondaryButton("Informe PDF") { pdf.launch("PiggyBank ${month}.pdf") }
            SecondaryButton("CSV del mes") { export("PiggyBank $month", state.movementsIn(month)) }
            SecondaryButton("CSV del año") { export("PiggyBank ${month.year}", state.movements.filter { state.dayOf(it).year == month.year }) }
        }
    }
}

package io.github.danix29.piggybank.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.danix29.piggybank.SPANISH
import io.github.danix29.piggybank.core.AssetType
import io.github.danix29.piggybank.core.Flow
import io.github.danix29.piggybank.core.Slice
import io.github.danix29.piggybank.core.Span
import io.github.danix29.piggybank.core.WorthPoint
import io.github.danix29.piggybank.core.indexValueMinor
import io.github.danix29.piggybank.core.isManualStale
import io.github.danix29.piggybank.core.modifiedDietz
import io.github.danix29.piggybank.core.realizedGain
import io.github.danix29.piggybank.core.rebalance
import io.github.danix29.piggybank.core.withinSpan
import io.github.danix29.piggybank.core.xirr
import io.github.danix29.piggybank.data.AssetEntity
import io.github.danix29.piggybank.data.AssetEventKind
import io.github.danix29.piggybank.formatChange
import io.github.danix29.piggybank.formatMoney
import io.github.danix29.piggybank.formatSigned
import io.github.danix29.piggybank.parseTypedAmount
import io.github.danix29.piggybank.piggy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.DateTimeFormatter

private val shortDate = DateTimeFormatter.ofPattern("d MMM yyyy", SPANISH)

/** The net worth day by day, from the points saved each time the app was opened. */
@Composable
fun NetWorthChart(state: UiState) {
    var span by rememberSaveable { mutableStateOf(Span.ALL) }
    val today = LocalDate.now(state.zone).toEpochDay()
    val points = remember(state.netWorthPoints, span) { withinSpan(state.netWorthPoints.map { WorthPoint(it.day, it.totalMinor) }, span, today) }
    if (state.netWorthPoints.size < 2) {
        Muted("Cada día que abres la app se guarda un punto, y aquí verás la curva.", Modifier.padding(top = 8.dp))
        return
    }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 10.dp)) {
        Span.entries.forEach { FilterChip(span == it, { span = it }, { Text(it.label) }) }
    }
    if (points.size < 2) return Muted("No hay puntos en este periodo.")
    val color = MaterialTheme.colorScheme.primary
    val axis = MaterialTheme.colorScheme.outlineVariant
    val path = remember { Path() }
    Canvas(Modifier.fillMaxWidth().height(96.dp).padding(vertical = 6.dp)) {
        val low = points.minOf { it.minor }
        val span2 = (points.maxOf { it.minor } - low).coerceAtLeast(1).toFloat()
        val first = points.first().day
        val width = (points.last().day - first).coerceAtLeast(1).toFloat()
        drawLine(axis, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx())
        path.rewind()
        points.forEachIndexed { i, p ->
            val x = size.width * (p.day - first) / width
            val y = size.height - (p.minor - low) / span2 * size.height
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, color, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
    val change = points.last().minor - points.first().minor
    Muted("Desde el ${LocalDate.ofEpochDay(points.first().day).format(shortDate)}: ${formatSigned(change)}")
}

private fun UiState.flows(): List<Flow> {
    val contributions = movements.filter { it.assetId != null && !it.pending && it.contributedMinor != 0L }.map { Flow(it.date(zone).toEpochDay(), -it.contributedMinor) }
    val sales = assetEvents.filter { it.kind == AssetEventKind.SALE }.map { Flow(java.time.Instant.ofEpochMilli(it.at).atZone(zone).toLocalDate().toEpochDay(), it.amountMinor) }
    return contributions + sales
}

private fun UiState.income(): Long = assetEvents.filter { it.kind == AssetEventKind.DIVIDEND || it.kind == AssetEventKind.INTEREST }.sumOf { it.amountMinor }

/** Annualized return and the total with dividends. It only speaks when every euro invested has a dated contribution. */
@Composable
fun PerformanceCard(state: UiState) {
    val flows = remember(state.movements, state.assetEvents) { state.flows() }
    val portfolio = state.portfolio
    val today = LocalDate.now(state.zone).toEpochDay()
    val income = state.income()
    val costs = state.assetEvents.filter { it.kind == AssetEventKind.SALE }.sumOf { it.costMinor }
    val contributed = flows.filter { it.minor < 0 }.sumOf { -it.minor } - costs
    val covered = flows.isNotEmpty() && kotlin.math.abs(contributed - portfolio.investedMinor) <= maxOf(100L, portfolio.investedMinor / 100)
    Section("Rentabilidad") {
        val annual = if (covered) xirr(flows, today, portfolio.valueMinor + 0) else null
        val simple = if (covered) modifiedDietz(flows, flows.minOf { it.day }, today, portfolio.valueMinor) else null
        if (annual != null) {
            Text(formatChange(annual * 100) + " al año", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
            Muted("Contando la fecha de cada aportación (TIR anualizada).")
        }
        simple?.let { Line("En todo el periodo", "Ponderada por el tiempo invertido", formatChange(it * 100)) }
        portfolio.gainMinor?.let { gain ->
            Line("Ganancia con dividendos e intereses", if (income > 0) "Incluye ${formatMoney(income)} cobrados" else null, formatSigned(gain + income))
        }
        if (!covered) Muted("Para calcular la rentabilidad anualizada hacen falta las aportaciones con su fecha. Hay dinero aportado que no viene de movimientos.")
        else if (annual == null) Muted("Con menos de un mes de historia la cifra anualizada no significa nada.")
    }
}

/** Reparto de la cartera por tipo, divisa y liquidez, con la desviación respecto al objetivo. */
@Composable
fun AllocationSection(state: UiState, act: Act) {
    var editing by rememberSaveable { mutableStateOf(false) }
    val invested = state.portfolio.valueMinor
    if (invested <= 0) return
    val liquid = (state.netWorth - invested).coerceAtLeast(0)
    val byType = remember(state.assets, liquid) {
        state.assets.groupBy { it.type.label }.map { (label, list) -> Slice(label, list.sumOf { it.holding.currentValueMinor }) } +
            listOf(Slice(LIQUID, liquid)).filter { it.valueMinor > 0 }
    }
    val byCurrency = remember(state.assets) { state.assets.groupBy { it.quoteCurrency }.map { (c, list) -> Slice(c, list.sumOf { it.holding.currentValueMinor }) } }
    val targets = remember(state.appSettings) { targetsOf(state.appSettings) }
    Section("Reparto") {
        Muted("Por tipo (con tu liquidez)")
        Shares(byType)
        if (byCurrency.size > 1 || byCurrency.firstOrNull()?.label != "EUR") {
            Muted("Por divisa", Modifier.padding(top = 8.dp))
            Shares(byCurrency.filter { it.valueMinor > 0 })
        }
        val deviations = rebalance(byType, targets)
        if (deviations.isNotEmpty()) {
            Muted("Respecto a tu objetivo", Modifier.padding(top = 8.dp))
            deviations.forEach { d ->
                val move = if (kotlin.math.abs(d.moveMinor) < 100) "En su sitio" else (if (d.moveMinor > 0) "Añadir " else "Quitar ") + formatMoney(kotlin.math.abs(d.moveMinor))
                Line(d.label, "${"%.0f".format(d.currentPct)} % → ${"%.0f".format(d.targetPct)} %", move)
            }
        }
        SecondaryButton(if (targets.isEmpty()) "Fijar mi reparto objetivo" else "Cambiar mi reparto objetivo") { editing = true }
    }
    if (editing) TargetsEditor(state, targets, act) { editing = false }
}

private const val LIQUID = "Liquidez"
private const val TARGET = "target."

private fun targetsOf(settings: Map<String, String>): Map<String, Double> =
    settings.filterKeys { it.startsWith(TARGET) }.mapNotNull { (k, v) -> v.toDoubleOrNull()?.takeIf { it in 0.0..100.0 }?.let { k.removePrefix(TARGET) to it } }.toMap()

@Composable
private fun Shares(slices: List<Slice>) {
    val total = slices.sumOf { it.valueMinor }.coerceAtLeast(1)
    slices.sortedByDescending { it.valueMinor }.forEach { slice ->
        Line(slice.label, null, "${"%.0f".format(slice.valueMinor * 100.0 / total)} % · ${formatMoney(slice.valueMinor)}")
        Bar(slice.valueMinor.toFloat() / total)
    }
}

@Composable
private fun TargetsEditor(state: UiState, current: Map<String, Double>, act: Act, onClose: () -> Unit) {
    val labels = AssetType.entries.map { it.label } + LIQUID
    val values = remember { mutableStateMapOf<String, String>().apply { labels.forEach { put(it, current[it]?.let { v -> "%.0f".format(v) }.orEmpty()) } } }
    val parsed = labels.associateWith { values[it].orEmpty().replace(',', '.').trim() }
    val valid = parsed.values.all { it.isEmpty() || it.toDoubleOrNull()?.let { v -> v in 0.0..100.0 } == true }
    val sum = parsed.values.sumOf { it.toDoubleOrNull() ?: 0.0 }
    Sheet(onClose) {
        Text("Reparto objetivo", style = MaterialTheme.typography.titleLarge)
        Muted("Porcentaje que quieres en cada tipo. Deja en blanco lo que no quieras comparar.")
        labels.forEach { label ->
            OutlinedTextField(
                values[label].orEmpty(), { values[label] = it.take(5) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("$label (%)") },
                isError = parsed.getValue(label).let { it.isNotEmpty() && it.toDoubleOrNull()?.let { v -> v in 0.0..100.0 } != true },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            )
        }
        if (sum > 100.0) Text("Suman más de 100 %.", color = LocalMoneyColors.current.warning)
        Row {
            Button(enabled = valid && sum <= 100.0, onClick = {
                act { labels.forEach { setSetting(TARGET + it, parsed.getValue(it).takeIf { v -> v.isNotEmpty() }?.toDouble()?.toString()) } }
                onClose()
            }) { Text("Guardar") }
            TextButton(onClick = onClose) { Text("Cancelar") }
        }
    }
}

/** Dividends, interest and sales, year by year. The gain is an estimate and not a tax figure. */
@Composable
fun IncomeAndSalesSection(state: UiState, act: Act) {
    if (state.assetEvents.isEmpty()) return
    val names = state.assets.associate { it.id to it.name }
    val byYear = state.assetEvents.groupBy { java.time.Instant.ofEpochMilli(it.at).atZone(state.zone).year }.toSortedMap(reverseOrder())
    Section("Dividendos, ventas y traspasos") {
        byYear.forEach { (year, events) ->
            val income = events.filter { it.kind == AssetEventKind.DIVIDEND || it.kind == AssetEventKind.INTEREST }.sumOf { it.amountMinor }
            val gain = events.filter { it.kind == AssetEventKind.SALE }.sumOf { it.realizedMinor }
            Text(year.toString(), fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 6.dp))
            Muted("Cobrado ${formatMoney(income)} · Plusvalía estimada de ventas ${formatSigned(gain)}")
            events.sortedByDescending { it.at }.forEach { e ->
                val date = java.time.Instant.ofEpochMilli(e.at).atZone(state.zone).toLocalDate().format(shortDate)
                val detail = when (e.kind) {
                    AssetEventKind.SALE -> "$date · ganancia ${formatSigned(e.realizedMinor)}"
                    AssetEventKind.SWITCH -> "$date · a ${names[e.toAssetId] ?: "otro fondo"} · sin tributar"
                    else -> date
                }
                Line("${e.kind.label} · ${names[e.assetId] ?: "Inversión borrada"}", detail, formatMoney(e.amountMinor), onClick = { act { deleteAssetEvent(e.id) } })
            }
        }
        Muted("Toca uno para borrarlo del registro. Borrarlo no devuelve el coste a la inversión.")
    }
}

/** A manual value that nobody has touched for a month. Only on screen. */
@Composable
fun StaleValues(state: UiState) {
    val now = System.currentTimeMillis()
    val stale = state.assets.filter { isManualStale(it.symbol != null, it.priceAt, now) }
    if (stale.isEmpty()) return
    Panel(highlight = true, modifier = Modifier.padding(top = 10.dp)) {
        Text("Valor sin actualizar", fontWeight = FontWeight.Medium)
        Muted(stale.joinToString(", ") { it.name } + ": llevan más de 30 días con el mismo valor. Edítalos para ponerlo al día.")
    }
}

private val benchmarks = listOf("URTH" to "MSCI World", "^GSPC" to "S&P 500")

/** What the same contributions would be worth in an index. It asks for prices only when the button is pressed. */
@Composable
fun BenchmarkCard(state: UiState, act: Act) {
    val client = LocalContext.current.piggy.quotes
    val scope = rememberCoroutineScope()
    val symbol = state.appSettings["benchmark.symbol"]?.takeIf { s -> benchmarks.any { it.first == s } } ?: benchmarks.first().first
    var busy by remember { mutableStateOf(false) }
    var result by remember(symbol) { mutableStateOf<Pair<Long, Long>?>(null) }
    var failed by remember(symbol) { mutableStateOf(false) }
    val flows = remember(state.movements, state.assetEvents) { state.flows() }
    if (flows.none { it.minor < 0 }) return
    Section("Comparar con un índice") {
        Choices(benchmarks, benchmarks.first { it.first == symbol }, { it.second }) { act { setSetting("benchmark.symbol", it.first) } }
        SecondaryButton(if (busy) "Consultando…" else "Comparar") {
            busy = true; failed = false
            scope.launch {
                try {
                    val history = client.history(symbol)
                    val index = indexValueMinor(flows, history, history.last().price)
                    result = index?.let { state.portfolio.valueMinor to it }
                    failed = index == null
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    failed = true
                } finally {
                    busy = false
                }
            }
        }
        result?.let { (yours, index) ->
            Line("Tu cartera", null, formatMoney(yours))
            Line("Las mismas aportaciones en ${benchmarks.first { it.first == symbol }.second}", null, formatMoney(index))
            Text(
                (if (yours >= index) "Vas ${formatMoney(yours - index)} por delante." else "Vas ${formatMoney(index - yours)} por detrás."),
                fontWeight = FontWeight.Medium, color = if (yours >= index) LocalMoneyColors.current.income else LocalMoneyColors.current.warning,
            )
            Muted("Con el último cierre semanal del índice, sin comisiones ni impuestos.")
        }
        if (failed) Muted("No se ha podido comparar ahora. Prueba más tarde.")
    }
}

private fun percent(text: String): Double? = text.replace(',', '.').trim().toDoubleOrNull()?.takeIf { it > 0 && it <= 100 }

/** What can be done with an investment besides editing it. */
@Composable
fun AssetActions(asset: AssetEntity, state: UiState, act: Act) {
    var sheet by rememberSaveable { mutableStateOf<String?>(null) }
    val client = LocalContext.current.piggy.quotes
    val scope = rememberCoroutineScope()
    var message by remember { mutableStateOf<String?>(null) }
    Text("Movimientos de la inversión", fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 8.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SecondaryButton("Dividendo o interés") { sheet = "income" }
        SecondaryButton("Venta") { sheet = "sale" }
    }
    if (state.assets.size > 1) SecondaryButton("Traspasar a otro fondo") { sheet = "switch" }
    if (asset.symbol != null && asset.unitsEstimated) {
        SecondaryButton("Estimar participaciones con el precio de cada día") {
            scope.launch {
                message = try {
                    val history = client.history(asset.symbol)
                    act { estimateUnitsFromHistory(asset.id, history) }
                    "Hecho: participaciones recalculadas."
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    "No se ha podido leer el histórico de precios."
                }
            }
        }
        message?.let { Muted(it) }
    }
    when (sheet) {
        "income" -> IncomeSheet(asset, act) { sheet = null }
        "sale" -> SaleSheet(asset, act) { sheet = null }
        "switch" -> SwitchSheet(asset, state, act) { sheet = null }
    }
}

@Composable
private fun IncomeSheet(asset: AssetEntity, act: Act, onClose: () -> Unit) {
    var kind by rememberSaveable { mutableStateOf(AssetEventKind.DIVIDEND) }
    var amount by rememberSaveable { mutableStateOf("") }
    var date by rememberSaveable { mutableStateOf(LocalDate.now().format(typedDate)) }
    val minor = parseTypedAmount(amount)?.takeIf { it > 0 }
    val day = parseTypedDate(date)
    Sheet(onClose) {
        Text("Cobro de ${asset.name}", style = MaterialTheme.typography.titleLarge)
        Choices(listOf(AssetEventKind.DIVIDEND, AssetEventKind.INTEREST), kind, { it.label }) { kind = it }
        AmountField(amount, "Importe cobrado") { amount = it }
        DateField(date, "Fecha") { date = it }
        Muted("Cuenta para la rentabilidad total. No cambia tu saldo: si entró en tu banco, ya está en tus movimientos.")
        Row {
            Button(enabled = minor != null && day != null, onClick = { act { addAssetIncome(asset.id, kind, minor!!, day!!.atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()) }; onClose() }) { Text("Guardar") }
            TextButton(onClick = onClose) { Text("Cancelar") }
        }
    }
}

@Composable
private fun SaleSheet(asset: AssetEntity, act: Act, onClose: () -> Unit) {
    var share by rememberSaveable { mutableStateOf("100") }
    var proceeds by rememberSaveable { mutableStateOf("") }
    var date by rememberSaveable { mutableStateOf(LocalDate.now().format(typedDate)) }
    val fraction = percent(share)?.div(100)
    val minor = parseTypedAmount(proceeds)
    val day = parseTypedDate(date)
    val gain = if (fraction != null && minor != null) realizedGain(asset.investedMinor, fraction, minor) else null
    Sheet(onClose) {
        Text("Venta de ${asset.name}", style = MaterialTheme.typography.titleLarge)
        OutlinedTextField(share, { share = it.take(6) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Parte vendida (%)") }, isError = fraction == null, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
        AmountField(proceeds, "Lo que te han pagado") { proceeds = it }
        DateField(date, "Fecha") { date = it }
        gain?.let { Text("Ganancia estimada: ${formatSigned(it)}", color = if (it >= 0) LocalMoneyColors.current.income else LocalMoneyColors.current.expense, fontWeight = FontWeight.Medium) }
        Muted("Se resta de la inversión esa parte del coste y de las participaciones. No enlaces además el reintegro como retirada. Es una estimación, no un dato fiscal.")
        Row {
            Button(enabled = gain != null && day != null, onClick = { act { sellAsset(asset.id, fraction!!, minor!!, day!!.atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()) }; onClose() }) { Text("Registrar venta") }
            TextButton(onClick = onClose) { Text("Cancelar") }
        }
    }
}

@Composable
private fun SwitchSheet(asset: AssetEntity, state: UiState, act: Act, onClose: () -> Unit) {
    var target by remember { mutableStateOf<AssetEntity?>(null) }
    var share by rememberSaveable { mutableStateOf("100") }
    val fraction = percent(share)?.div(100)
    Sheet(onClose) {
        Text("Traspaso desde ${asset.name}", style = MaterialTheme.typography.titleLarge)
        Choices(state.assets.filter { it.id != asset.id }, target, { it.name }) { target = it }
        OutlinedTextField(share, { share = it.take(6) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Parte traspasada (%)") }, isError = fraction == null, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
        Muted("El coste y el valor pasan al otro fondo. Un traspaso no tributa: la plusvalía llega cuando vendas.")
        Row {
            Button(enabled = target != null && fraction != null, onClick = { act { switchFunds(asset.id, target!!.id, fraction!!, System.currentTimeMillis()) }; onClose() }) { Text("Traspasar") }
            TextButton(onClick = onClose) { Text("Cancelar") }
        }
    }
}

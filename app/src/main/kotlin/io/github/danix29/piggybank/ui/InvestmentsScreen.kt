package io.github.danix29.piggybank.ui

import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import io.github.danix29.piggybank.R
import io.github.danix29.piggybank.core.AssetType
import io.github.danix29.piggybank.core.Portfolio
import io.github.danix29.piggybank.data.AssetEntity
import io.github.danix29.piggybank.formatChange
import io.github.danix29.piggybank.formatMoney
import io.github.danix29.piggybank.formatSigned
import io.github.danix29.piggybank.formatUnits
import io.github.danix29.piggybank.piggy

/** What the screens know about the prices. */
@Stable
class Prices {
    var requests by mutableIntStateOf(0)
        private set
    internal var served = 0
    var message by mutableStateOf<String?>(null)
        internal set

    /** The manual button. */
    fun request() { requests++ }
}

/** Prices are only read while the app is on screen and unlocked. Leaving it cancels whatever is halfway. */
@Composable
fun rememberPrices(assets: List<AssetEntity>): Prices {
    val prices = remember { Prices() }
    val symbols = remember(assets) { assets.mapNotNullTo(sortedSetOf()) { it.symbol }.joinToString(" ") }
    if (symbols.isEmpty()) return prices
    val refresher = LocalContext.current.piggy.portfolio
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(symbols, prices.requests) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            val manual = prices.requests > prices.served
            prices.served = prices.requests
            if (manual) prices.message = null
            val result = refresher.refresh(force = manual)
            // An automatic search that fails says nothing: the last prices are still there.
            if (manual && result.failed > 0) {
                prices.message = if (result.updated == 0) "Sin conexión con las cotizaciones. Se mantienen las últimas."
                else "Sin actualizar: ${result.failed}. Se mantiene su última cotización."
            }
        }
    }
    return prices
}

@Composable
private fun gainColor(minor: Long): Color = when {
    minor > 0 -> LocalMoneyColors.current.income
    minor < 0 -> LocalMoneyColors.current.expense
    else -> MaterialTheme.colorScheme.onSurfaceVariant
}

@Composable
private fun Gain(gainMinor: Long?, gainPct: Double?) {
    if (gainMinor == null || gainPct == null) return Muted("Pon el dinero aportado para ver la ganancia.")
    Text("${formatSigned(gainMinor)} · ${formatChange(gainPct)}", color = gainColor(gainMinor), fontWeight = FontWeight.Medium)
}

private val AssetType.unitName: String
    get() = when (this) {
        AssetType.FUND, AssetType.PENSION -> "participaciones"
        AssetType.ETF_STOCK -> "títulos"
        AssetType.CRYPTO -> "unidades"
    }

/** Everything that is owned, and how much of it can be spent. */
@Composable
fun NetWorthSection(state: UiState) = Section("Patrimonio total") {
    val invested = state.portfolio.valueMinor
    val liquid = state.netWorth - invested
    val investedColor = MaterialTheme.colorScheme.primary
    val liquidColor = MaterialTheme.colorScheme.outline
    Text(formatMoney(state.netWorth), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
    // With debts there is no whole to divide.
    if (invested > 0 && liquid > 0) {
        Row(Modifier.fillMaxWidth().padding(vertical = 10.dp).height(8.dp).clip(RoundedCornerShape(4.dp)), Arrangement.spacedBy(2.dp)) {
            val whole = (invested + liquid).toFloat()
            listOf(liquid to liquidColor, invested to investedColor).forEach { (part, color) ->
                Box(Modifier.weight((part / whole).coerceAtLeast(0.008f)).fillMaxHeight().background(color))
            }
        }
    }
    LegendKey("Saldos ${formatMoney(liquid)}", liquidColor)
    LegendKey("Inversiones ${formatMoney(invested)}", investedColor)
    NetWorthChart(state)
}

/** Summary for the home screen. */
@Composable
fun InvestmentsSection(state: UiState, onOpen: () -> Unit) = Section("Inversiones") {
    val portfolio = state.portfolio
    Panel(onClick = onOpen) {
        Text(formatMoney(portfolio.valueMinor), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
        Gain(portfolio.gainMinor, portfolio.gainPct)
        portfolio.dayChangeMinor?.let { Muted("Última sesión ${formatSigned(it)}") }
    }
    state.portfolios.take(5).forEach { group ->
        Line(group.label, group.total.gainPct?.let(::formatChange), formatMoney(group.total.valueMinor), onClick = onOpen)
    }
    val count = state.unassigned.sumOf { it.movements.size }
    if (count > 0) {
        Line(
            if (count == 1) "1 aportación sin asignar" else "$count aportaciones sin asignar", "Di a qué inversión pertenecen",
            "Asignar", LocalMoneyColors.current.warning, onOpen,
        )
    }
}

@Composable
fun InvestmentsScreen(state: UiState, prices: Prices, act: Act, onClose: () -> Unit) {
    var editing by rememberSaveable { mutableStateOf<Long?>(null) }
    var adding by rememberSaveable { mutableStateOf(false) }
    var assigning by remember { mutableStateOf<Contributions?>(null) }
    val refreshing by LocalContext.current.piggy.portfolio.refreshing.collectAsStateWithLifecycle()
    val canRefresh = !refreshing && state.assets.any { it.symbol != null }
    BackHandler(onBack = onClose)

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            IconButton(onClick = onClose) { Glyph(R.drawable.ic_back, "Volver") }
            Text("Inversiones", style = MaterialTheme.typography.titleMedium)
            IconButton(onClick = prices::request, enabled = canRefresh) {
                Glyph(R.drawable.ic_refresh, "Actualizar cotizaciones", if (canRefresh) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outlineVariant)
            }
        }
        if (state.assets.isEmpty()) {
            Muted("Añade un fondo, ETF, acción, criptomoneda o plan. Su cotización solo se consulta con la app abierta.", Modifier.padding(vertical = 16.dp))
        } else {
            Summary(state.portfolio)
            Muted(prices.message ?: lastUpdate(state.assets, refreshing), Modifier.padding(top = 6.dp))
            StaleValues(state)
        }
        if (state.unassigned.isNotEmpty()) {
            Section("Aportaciones sin asignar") {
                state.unassigned.forEach { group ->
                    val times = if (group.movements.size == 1) "1 movimiento" else "${group.movements.size} movimientos"
                    Line(
                        group.name.ifEmpty { "Sin concepto" }, listOfNotNull(state.accountLabel(group.accountId), times).joinToString(" · "),
                        formatMoney(group.total), onClick = { assigning = group },
                    )
                }
            }
        }
        Section("Carteras") {
            state.portfolios.forEach { group ->
                val single = group.assets.singleOrNull()
                if (single != null) AssetPanel(single, state) { editing = single.id } else GroupPanel(group) { editing = it.id }
            }
        }
        Row(Modifier.padding(top = 10.dp)) { SecondaryButton("Añadir inversión") { adding = true } }
        if (state.assets.isNotEmpty()) {
            PerformanceCard(state)
            AllocationSection(state, act)
            IncomeAndSalesSection(state, act)
            BenchmarkCard(state, act)
        }
    }
    editing?.let { id -> state.assets.find { it.id == id } }?.let { AssetEditor(it, null, state, act) { editing = null } }
    if (adding) AssetEditor(null, null, state, act) { adding = false }
    assigning?.let { AssignSheet(it, state, act) { assigning = null } }
}

private fun lastUpdate(assets: List<AssetEntity>, refreshing: Boolean): String {
    val last = assets.filter { it.symbol != null && it.lastPrice != null }.maxOfOrNull { it.priceAt }
    return when {
        refreshing -> "Actualizando cotizaciones…"
        last == null -> "Sin cotizaciones todavía."
        System.currentTimeMillis() - last < 60_000 -> "Cotizaciones recién actualizadas."
        else -> "Última cotización: ${DateUtils.getRelativeTimeSpanString(last).toString().lowercase()}."
    }
}

@Composable
private fun Summary(portfolio: Portfolio) = Column(Modifier.padding(top = 12.dp), Arrangement.spacedBy(4.dp)) {
    Text(formatMoney(portfolio.valueMinor), style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.SemiBold)
    Gain(portfolio.gainMinor, portfolio.gainPct)
    val day = portfolio.dayChangeMinor?.let { " · Última sesión ${formatSigned(it)}" }.orEmpty()
    Muted("Aportado ${formatMoney(portfolio.investedMinor)}$day")
}

/** Several funds of the same account. Touching it shows them, and touching one of them edits it. */
@Composable
private fun GroupPanel(group: AssetGroup, onOpen: (AssetEntity) -> Unit) {
    var open by rememberSaveable(group.key) { mutableStateOf(false) }
    val total = group.total
    Panel(onClick = { open = !open }) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
            Text(group.label, Modifier.weight(1f), fontWeight = FontWeight.Medium)
            Text(formatMoney(total.valueMinor), fontWeight = FontWeight.Medium)
        }
        Gain(total.gainMinor, total.gainPct)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            BankDot(bankOf(group.key))
            val day = total.dayChangeMinor?.let { " · Última sesión ${formatSigned(it)}" }.orEmpty()
            Muted("Aportado ${formatMoney(total.investedMinor)}$day")
        }
        Muted("${group.assets.size} valores · ${if (open) "Toca para ocultarlos" else "Toca para verlos"}")
        if (open) group.assets.forEach { asset ->
            val holding = asset.holding
            val detail = listOfNotNull(holding.gainPct?.let(::formatChange), "Estimado".takeIf { asset.symbol != null && asset.unitsEstimated })
            Line(asset.name, detail.joinToString(" · ").ifEmpty { null }, formatMoney(holding.currentValueMinor), onClick = { onOpen(asset) })
        }
    }
}

@Composable
private fun AssetPanel(asset: AssetEntity, state: UiState, onClick: () -> Unit) = Panel(onClick = onClick) {
    val holding = asset.holding
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
        Text(asset.name, Modifier.weight(1f), fontWeight = FontWeight.Medium)
        Text(formatMoney(holding.currentValueMinor), fontWeight = FontWeight.Medium)
    }
    Gain(holding.gainMinor, holding.gainPct)
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        if (asset.accountId != null) BankDot(bankOf(asset.accountId))
        val details = listOfNotNull(
            asset.type.label, state.accountLabel(asset.accountId), "Aportado ${formatMoney(holding.investedMinor)}", holding.dayChangePct?.let { "Última sesión ${formatChange(it)}" },
        )
        Muted(details.joinToString(" · "))
    }
    if (asset.symbol != null) {
        Muted(if (asset.units > 0) "${formatUnits(asset.units)} ${asset.type.unitName}${if (asset.unitsEstimated) " · Estimado" else ""}" else "Esperando la primera cotización.")
    }
}

/** Offers the investments that exist, or a new one that starts with these contributions. */
@Composable
private fun AssignSheet(group: Contributions, state: UiState, act: Act, onClose: () -> Unit) {
    var creating by rememberSaveable { mutableStateOf(state.assets.isEmpty()) }
    if (creating) return AssetEditor(null, group, state, act, onClose)
    Sheet(onClose) {
        Text(group.name.ifEmpty { "Sin concepto" }, style = MaterialTheme.typography.titleLarge)
        Muted("¿A qué inversión pertenece? Las siguientes con el mismo concepto y cuenta se asignarán solas.")
        Column {
            state.assets.forEach { asset ->
                Line(asset.name, asset.type.label, onClick = {
                    act { assignContributions(group.movements.map { it.id }, asset.id) }
                    onClose()
                })
            }
        }
        SecondaryButton("Nueva inversión") { creating = true }
    }
}

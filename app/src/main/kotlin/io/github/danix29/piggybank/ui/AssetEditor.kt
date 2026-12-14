package io.github.danix29.piggybank.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import io.github.danix29.piggybank.core.AssetType
import io.github.danix29.piggybank.core.Quote
import io.github.danix29.piggybank.core.findIsin
import io.github.danix29.piggybank.core.parseUnits
import io.github.danix29.piggybank.data.AssetDraft
import io.github.danix29.piggybank.data.AssetEntity
import io.github.danix29.piggybank.formatMoney
import io.github.danix29.piggybank.formatUnits
import io.github.danix29.piggybank.invest.Found
import io.github.danix29.piggybank.parseTypedAmount
import io.github.danix29.piggybank.piggy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private const val MAX_NAME = 80

/** Cents are not enough for a coin worth less than one euro. */
private fun formatPrice(price: Double): String = if (price >= 1) formatMoney(Math.round(price * 100)) else "${formatUnits(price)} €"

@Composable
private fun UnitsField(value: String, label: String, onChange: (String) -> Unit) = OutlinedTextField(
    value, onChange, Modifier.fillMaxWidth(), singleLine = true, label = { Text(label) },
    isError = value.isNotBlank() && parseUnits(value) == null, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
)

/** Creates an investment when [asset] is null, starting with the [group] of contributions when there is one. */
@Composable
fun AssetEditor(asset: AssetEntity?, group: Contributions?, state: UiState, act: Act, onClose: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(asset?.name ?: group?.name.orEmpty()) }
    var type by rememberSaveable { mutableStateOf(asset?.type ?: AssetType.FUND) }
    var account by rememberSaveable { mutableStateOf(if (asset != null) asset.accountId else group?.accountId) }
    var isin by rememberSaveable { mutableStateOf(asset?.isin ?: group?.let { findIsin(it.name) }) }
    var symbol by rememberSaveable { mutableStateOf(asset?.symbol) }
    var quote by remember { mutableStateOf<Quote?>(null) }
    val initialUnits = remember { asset?.units?.takeIf { it > 0 }?.let(::formatUnits).orEmpty() }
    var units by rememberSaveable { mutableStateOf(initialUnits) }
    var exact by rememberSaveable { mutableStateOf(asset?.unitsEstimated == false) }
    val initialInvested = remember { asset?.investedMinor?.takeIf { it > 0 }?.let(::typed).orEmpty() }
    var invested by rememberSaveable { mutableStateOf(initialInvested) }
    var manual by rememberSaveable { mutableStateOf(asset?.manualValueMinor?.let(::typed).orEmpty()) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    var dropsBalance by rememberSaveable { mutableStateOf(false) }
    val balance = account?.let { state.balances[it] }?.takeIf { it > 0 }

    // What was not touched is sent as it was: the text is rounded and would look like a change.
    val investedMinor = if (invested == initialInvested) asset?.investedMinor?.takeIf { it > 0 } else parseTypedAmount(invested)
    val typedUnits = if (units == initialUnits) asset?.units?.takeIf { it > 0 } else parseUnits(units)
    val validFigures = if (symbol != null) units.isBlank() || typedUnits != null else manual.isBlank() || parseTypedAmount(manual) != null
    val valid = name.isNotBlank() && (invested.isBlank() || investedMinor != null) && validFigures

    Sheet(onClose) {
        Text(if (asset == null) "Nueva inversión" else "Editar inversión", style = MaterialTheme.typography.titleLarge)
        if (group != null) Muted("Con ${if (group.movements.size == 1) "1 aportación" else "${group.movements.size} aportaciones"}: ${formatMoney(group.total)}.")
        Choices(AssetType.entries, type, { it.label }) { type = it }
        if (symbol == null) {
            AssetSearch(initial = isin.orEmpty(), optional = type == AssetType.PENSION) { found, price, searched ->
                symbol = found.symbol
                quote = price
                isin = findIsin(searched) ?: isin
                if (type != AssetType.PENSION) type = found.type
                if (name.isBlank() || name == group?.name) name = found.name
            }
        } else {
            val price = quote?.price ?: asset?.lastPrice?.takeIf { asset.symbol == symbol }
            val currency = quote?.currency ?: asset?.quoteCurrency?.takeIf { asset.symbol == symbol }
            Line(
                "Cotiza como $symbol",
                price?.let { "Último precio: ${formatPrice(it)}" + (currency?.takeIf { c -> c != "EUR" }?.let { c -> " · cotiza en $c" } ?: "") } ?: "El precio llegará después de guardar.",
            )
            TextButton(onClick = { symbol = null; quote = null }) { Text("Cambiar o quitar la cotización") }
        }
        OutlinedTextField(name, { name = it.take(MAX_NAME) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Nombre") })
        AmountField(invested, "Dinero aportado") { invested = it }
        if (symbol != null) {
            UnitsField(units, if (exact || units.isBlank()) "Participaciones" else "Participaciones (estimadas)") { units = it; exact = it.isNotBlank() }
            if (units.isNotBlank()) Toggle("Son exactas", "Actívalo si coinciden con las de tu bróker.", exact) { exact = it }
            Muted("Copia las dos cifras de tu bróker. La que dejes en blanco se calcula con tus aportaciones y el precio actual.")
        } else {
            AmountField(manual, "Valor actual") { manual = it }
            Muted("Sin cotización, vale lo que pongas aquí más lo que aportes después.")
        }
        Text("Cuenta", fontWeight = FontWeight.Medium)
        Choices(groupAccounts(state.shownAccounts, state.balances).flatMap { it.accounts }, state.accounts.find { it.id == account }, { it.label }, icon = { BankDot(bankOf(it.id)) }) {
            account = if (account == it.id) null else it.id
            dropsBalance = false
        }
        if (balance != null) {
            // Otherwise the same money would be in both halves of the net worth.
            Toggle("Ese saldo es esta inversión", "Dejará de contar ${formatMoney(balance)} en Saldos, para no sumarlo dos veces.", dropsBalance) { dropsBalance = it }
        }
        Row {
            Button(
                enabled = valid,
                onClick = {
                    val draft = AssetDraft(
                        name = name, type = type, accountId = account, isin = isin, symbol = symbol, quote = quote, investedMinor = investedMinor,
                        units = typedUnits.takeIf { symbol != null }, unitsExact = exact && typedUnits != null,
                        manualValueMinor = parseTypedAmount(manual)?.takeIf { symbol == null },
                    )
                    val drop = account.takeIf { dropsBalance && balance != null }
                    act {
                        saveAsset(asset?.id, draft, group?.movements.orEmpty().map { it.id })
                        if (drop != null) setBalance(drop, null)
                    }
                    onClose()
                },
            ) { Text("Guardar") }
            TextButton(onClick = onClose) { Text("Cancelar") }
        }
        if (asset != null) AssetActions(asset, state, act)
        if (asset != null) {
            if (deleting) Muted("Sus movimientos se conservan en el historial.")
            TextButton(onClick = { if (deleting) { act { deleteAsset(asset.id) }; onClose() } else deleting = true }) {
                Text(if (deleting) "Toca otra vez para eliminarla" else "Eliminar inversión", color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

/** Asks only when told to. Choosing a result also reads its price. Closing the sheet cancels the request. */
@Composable
private fun AssetSearch(initial: String, optional: Boolean, onFound: (Found, Quote?, String) -> Unit) {
    val client = LocalContext.current.piggy.quotes
    val scope = rememberCoroutineScope()
    var query by rememberSaveable { mutableStateOf(initial) }
    var results by remember { mutableStateOf<List<Found>?>(null) }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }

    /** Null when it fails. */
    suspend fun <T> attempt(block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    fun ask(block: suspend () -> Unit) {
        busy = true
        scope.launch { try { block() } finally { busy = false } }
    }

    OutlinedTextField(
        query, { query = it }, Modifier.fillMaxWidth(), singleLine = true,
        label = { Text(if (optional) "Buscar por ISIN o nombre (opcional)" else "Buscar por ISIN, ticker o nombre") },
    )
    SecondaryButton(if (busy) "Buscando…" else "Buscar", enabled = !busy && query.trim().length >= 2) {
        ask { results = attempt { client.search(query) }; failed = results == null }
    }
    val found = results.orEmpty()
    if (failed) Muted("No se ha podido buscar. Puedes guardarla sin cotización y añadirla después.")
    else if (results != null && found.isEmpty()) Muted("Sin resultados. Prueba con el ISIN, que está en la ficha de tu bróker.")
    Column {
        found.forEach { item ->
            Line(
                item.name, listOf(item.type.label, item.symbol, item.market).filter { it.isNotEmpty() }.joinToString(" · "),
                onClick = { if (!busy) ask { onFound(item, attempt { client.quote(item.symbol, findIsin(query)) }, query) } },
            )
        }
    }
}

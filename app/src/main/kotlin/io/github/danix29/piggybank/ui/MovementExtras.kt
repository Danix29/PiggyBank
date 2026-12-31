package io.github.danix29.piggybank.ui

import io.github.danix29.piggybank.core.reimbursementCandidates
import io.github.danix29.piggybank.core.Purchase
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import io.github.danix29.piggybank.core.Category
import io.github.danix29.piggybank.core.normalizeTag
import io.github.danix29.piggybank.data.EUR
import io.github.danix29.piggybank.data.MovementEntity
import io.github.danix29.piggybank.data.PartEntity
import io.github.danix29.piggybank.formatMoney
import io.github.danix29.piggybank.parseTypedAmount
import io.github.danix29.piggybank.piggy
import io.github.danix29.piggybank.receipts.ReceiptImages
import io.github.danix29.piggybank.update.readLimited
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs

/** What a movement can carry besides its amount: tags, a split, a receipt, links to other movements. */
internal const val NO_TAG = ""

@androidx.compose.runtime.Composable
internal fun SectionTitle(text: String) = Text(text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
fun MovementExtras(movement: MovementEntity, state: UiState, act: Act, onSplit: () -> Unit, onLink: () -> Unit, onClose: () -> Unit) {
    val purchase = state.movement(movement.refundOf)
    if (purchase != null) {
        Panel {
            Text("Devolución de ${purchase.concept.ifEmpty { "una compra" }}", fontWeight = FontWeight.Medium)
            Muted("No cuenta como ingreso: reduce lo gastado en su categoría.")
            TextButton(onClick = { act { setRefundOf(movement.id, null) } }) { Text("No es una devolución") }
        }
    }
    Reimbursements(movement, state, act)
    if (movement.provisional) {
        Panel(highlight = true) {
            Text("Retención", fontWeight = FontWeight.Medium)
            Muted("No cuenta en ningún sitio hasta que llegue el cargo real, que la sustituye.")
            TextButton(onClick = { act { setProvisional(movement.id, false) } }) { Text("Ya no es una retención") }
        }
    }
    val splits = state.splits[movement.id].orEmpty()
    if (splits.isNotEmpty()) {
        Panel {
            Text("Dividido en ${splits.size} categorías", fontWeight = FontWeight.Medium)
            splits.forEach { Line("${it.category.icon}  ${it.category.label}", value = formatMoney(it.amountMinor, movement.currency)) }
        }
    }
    TagEditor(movement, state, act)
    ReceiptSection(movement)
    if (movement.currency == EUR && !movement.pending || movement.provisional) {
        Toggle("Dejar fuera de las estadísticas", "El dinero sí cuenta en el saldo de la cuenta.", movement.excluded) { on -> act { setExcluded(movement.id, on) } }
    }
    if (movement.amountMinor < 0 && !movement.provisional && movement.transferId == null && movement.currency == EUR) {
        Toggle("Es una retención", "Por ejemplo la de una gasolinera. Sale de las cuentas hasta que llegue el cargo real.", false) { act { setProvisional(movement.id, true) } }
    }
    if (movement.currency == EUR && movement.amountMinor != 0L && movement.transferId == null && !movement.pending) {
        TextButton(onClick = onSplit) { Text(if (splits.isEmpty()) "Dividir en categorías" else "Cambiar la división") }
    }
    if (movement.transferId == null && !movement.pending) TextButton(onClick = onLink) { Text("Es un traspaso con otro movimiento") }
    TextButton(onClick = { act { duplicate(movement.id) }; onClose() }) { Text("Duplicar") }
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun TagEditor(movement: MovementEntity, state: UiState, act: Act) {
    val own = state.tags[movement.id].orEmpty()
    var typed by rememberSaveable { mutableStateOf("") }
    SectionTitle("Etiquetas")
    val options = (own + state.allTags.take(10)).distinct()
    if (options.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { tag ->
            FilterChip(selected = tag in own, onClick = { act { setTags(movement.id, if (tag in own) own - tag else own + tag) } }, label = { Text("#$tag") })
        }
    }
    OutlinedTextField(
        typed, { typed = it.take(24) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Nueva etiqueta") }, prefix = { Text("#") },
        trailingIcon = {
            TextButton(enabled = normalizeTag(typed) != null, onClick = { act { setTags(movement.id, own + typed) }; typed = "" }) { Text("Añadir") }
        },
    )
}

@Composable
private fun ReceiptSection(movement: MovementEntity) {
    val context = LocalContext.current
    val app = context.piggy
    var image by remember(movement.receipt) { mutableStateOf<ImageBitmap?>(null) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(movement.receipt) {
        image = movement.receipt?.let { name -> withContext(Dispatchers.IO) { app.receipts.load(name)?.let { ReceiptImages.decode(it)?.asImageBitmap() } } }
    }

    /** Whatever the camera or the gallery gave: it is cut down, encrypted and the original is not kept. */
    fun keep(uri: Uri, temporary: File? = null) {
        app.scope.launch(Dispatchers.IO) {
            val saved = try {
                context.contentResolver.openInputStream(uri)?.use { it.readLimited(MAX_PHOTO) }?.let(ReceiptImages::compress)?.let { app.receipts.save(it) }
            } catch (_: Exception) {
                null
            } finally {
                temporary?.delete()
            }
            if (saved != null) app.ledger.setReceipt(movement.id, saved)
            withContext(Dispatchers.Main) { failed = saved == null }
        }
    }
    val photo = remember { File(File(context.cacheDir, "capture").apply { mkdirs() }, "receipt.jpg") }
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri -> uri?.let { keep(it) } }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { done ->
        if (done) keep(FileProvider.getUriForFile(context, "${context.packageName}.files", photo), photo) else photo.delete()
    }

    SectionTitle("Tique")
    image?.let { Image(it, "Foto del tique", Modifier.fillMaxWidth().heightIn(max = 240.dp), contentScale = ContentScale.Fit) }
    if (failed) Text("No se ha podido guardar la foto.", color = MaterialTheme.colorScheme.error)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SecondaryButton("Hacer foto") { failed = false; camera.launch(FileProvider.getUriForFile(context, "${context.packageName}.files", photo)) }
        SecondaryButton("Elegir foto") { failed = false; gallery.launch("image/*") }
        if (movement.receipt != null) TextButton(onClick = { app.scope.launch { app.ledger.setReceipt(movement.id, null) } }) { Text("Quitar") }
    }
    Muted("Se guarda cifrada en el móvil y no sale de él.")
}

private const val MAX_PHOTO = 15L * 1024 * 1024

/** The notices that were joined into this payment, so a wrong merge can be seen before it is undone. */
@Composable
fun PartsHistory(movementId: Long, zone: ZoneId) {
    val dao = LocalContext.current.piggy.database.dao()
    val parts by produceState(emptyList<PartEntity>(), movementId) { value = withContext(Dispatchers.IO) { dao.parts(movementId) } }
    if (parts.isEmpty()) return
    Panel {
        Text("Se juntaron estos avisos", fontWeight = FontWeight.Medium)
        parts.forEach { part ->
            val time = Instant.ofEpochMilli(part.at).atZone(zone).toLocalTime().withSecond(0).withNano(0)
            Line("${part.source.label} · $time", part.concept.ifEmpty { null }, formatMoney(part.amountMinor, part.currency))
        }
    }
}

/** Splits a payment between categories. The lines have to add up to the whole before it can be saved. */
@Composable
fun SplitEditor(movement: MovementEntity, state: UiState, act: Act, onClose: () -> Unit) {
    val total = abs(movement.amountMinor)
    val sign = if (movement.amountMinor < 0) -1 else 1
    val open = Category.entries.filter { !it.internal }
    val rows = remember {
        mutableStateListOf<Pair<Category, String>>().apply {
            val saved = state.splits[movement.id].orEmpty()
            if (saved.isNotEmpty()) saved.forEach { add(it.category to typed(it.amountMinor)) }
            else {
                add((movement.category.takeIf { !it.internal } ?: Category.OTHER) to typed(total))
                add(Category.OTHER to "")
            }
        }
    }
    val amounts = rows.map { parseTypedAmount(it.second) }
    val left = total - amounts.sumOf { it ?: 0 }
    val valid = rows.size >= 2 && amounts.all { it != null && it > 0 } && left == 0L
    Sheet(onClose) {
        Text("Dividir ${formatMoney(total, movement.currency)}", style = MaterialTheme.typography.titleLarge)
        rows.forEachIndexed { i, row ->
            Choices(open, row.first, { "${it.icon} ${it.label}" }) { rows[i] = it to row.second }
            AmountField(row.second, "Importe de la línea ${i + 1}") { rows[i] = row.first to it }
        }
        Text(
            when { left == 0L -> "Cuadra con el total."; left > 0 -> "Faltan ${formatMoney(left)}."; else -> "Sobran ${formatMoney(-left)}." },
            color = if (left == 0L) MaterialTheme.colorScheme.onSurfaceVariant else LocalMoneyColors.current.warning,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SecondaryButton("Añadir línea", enabled = rows.size < 6) { rows.add(Category.OTHER to if (left > 0) typed(left) else "") }
            if (rows.size > 2) TextButton(onClick = { rows.removeAt(rows.lastIndex) }) { Text("Quitar la última") }
        }
        Row {
            Button(enabled = valid, onClick = { act { setSplits(movement.id, rows.mapIndexed { i, r -> r.first to sign * amounts[i]!! }) }; onClose() }) { Text("Guardar") }
            if (state.splits[movement.id] != null) TextButton(onClick = { act { setSplits(movement.id, emptyList()) }; onClose() }) { Text("Quitar la división") }
            TextButton(onClick = onClose) { Text("Cancelar") }
        }
    }
}

/** Money that goes from one account of the user to another. Neither an expense nor an income. */
@Composable
fun TransferEditor(state: UiState, act: Act, onClose: () -> Unit) {
    var from by rememberSaveable { mutableStateOf<String?>(null) }
    var into by rememberSaveable { mutableStateOf<String?>(null) }
    var amount by rememberSaveable { mutableStateOf("") }
    var concept by rememberSaveable { mutableStateOf("Traspaso") }
    var date by rememberSaveable { mutableStateOf(LocalDate.now().format(typedDate)) }
    val minor = parseTypedAmount(amount)?.takeIf { it > 0 }
    val day = parseTypedDate(date)
    val accounts = groupAccounts(state.shownAccounts, state.balances).flatMap { it.accounts }
    Sheet(onClose) {
        Text("Traspaso entre mis cuentas", style = MaterialTheme.typography.titleLarge)
        Muted("Sale de")
        Choices(accounts, accounts.find { it.id == from }, { it.label }, icon = { BankDot(bankOf(it.id)) }) { from = it.id }
        Muted("Entra en")
        Choices(accounts, accounts.find { it.id == into }, { it.label }, icon = { BankDot(bankOf(it.id)) }) { into = it.id }
        AmountField(amount, "Importe") { amount = it }
        OutlinedTextField(concept, { concept = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Concepto") })
        DateField(date) { date = it }
        Row {
            Button(
                enabled = minor != null && day != null && from != null && into != null && from != into,
                onClick = { act { addTransfer(from!!, into!!, minor!!, concept, noonOf(day!!, state.zone)) }; onClose() },
            ) { Text("Guardar") }
            TextButton(onClick = onClose) { Text("Cancelar") }
        }
    }
}

/** The other leg of a move of money that the app did not recognize by itself. */
@Composable
fun LinkTransferSheet(movement: MovementEntity, state: UiState, act: Act, onClose: () -> Unit) {
    val week = 7L * 86_400_000
    val candidates = remember(movement, state) {
        state.movements.filter { it.id != movement.id && it.transferId == null && !it.pending && it.amountMinor == -movement.amountMinor && abs(it.at - movement.at) <= week }
            .sortedBy { abs(it.at - movement.at) }.take(8)
    }
    Sheet(onClose) {
        Text("¿Con cuál se corresponde?", style = MaterialTheme.typography.titleLarge)
        Muted("El mismo importe, al otro lado, en la misma semana. Los dos dejarán de contar como gasto e ingreso.")
        if (candidates.isEmpty()) Muted("No hay ninguno.")
        candidates.forEach { other ->
            MovementRow(other, state, showDate = true, onClick = { act { linkTransfers(movement.id, other.id) }; onClose() })
        }
    }
}

/** Links what friends send back to the expense it pays, so only the own part counts as spent. */
@Composable
private fun Reimbursements(movement: MovementEntity, state: UiState, act: Act) {
    var choosing by rememberSaveable(movement.id) { mutableStateOf(false) }
    if (movement.pending || movement.internal && !movement.excluded || movement.currency != EUR) return
    if (movement.amountMinor > 0) {
        if (movement.refundOf != null) return
        TextButton(onClick = { choosing = true }) { Text("Es una devolución o la parte de un gasto") }
        if (!choosing) return
        val candidates = remember(state, movement.id) {
            val past = state.movements.filter { it.amountMinor < 0 && !it.pending && !it.internal && it.currency == EUR }
                .map { Purchase(it.id, it.concept, it.amountMinor, it.accountId, it.at, state.refunded[it.id] ?: 0) }
            reimbursementCandidates(movement.amountMinor, movement.at, movement.concept, past).take(30).mapNotNull { state.movement(it.id) }
        }
        Sheet({ choosing = false }) {
            Text("¿De qué gasto?", style = MaterialTheme.typography.titleLarge)
            if (candidates.isEmpty()) Muted("No hay ningún gasto cercano por ese importe o más.")
            candidates.forEach { expense -> MovementRow(expense, state, showDate = true) { act { setRefundOf(movement.id, expense.id) }; choosing = false } }
        }
        return
    }
    val given = state.refunded[movement.id] ?: 0
    val left = -movement.amountMinor - given
    if (given > 0) Panel {
        Text("Tu parte: ${formatMoney(left)}", fontWeight = FontWeight.Medium)
        Muted("De ${formatMoney(-movement.amountMinor)} te han devuelto ${formatMoney(given)}.")
        state.movements.filter { it.refundOf == movement.id }.forEach { back ->
            Line(back.concept.ifEmpty { "Sin concepto" }, "Toca para quitarlo", formatMoney(back.amountMinor), onClick = { act { setRefundOf(back.id, null) } })
        }
    }
    if (left <= 0) return
    TextButton(onClick = { choosing = true }) { Text("Me han devuelto parte o todo") }
    if (!choosing) return
    val incoming = remember(state, movement.id, left) {
        state.movements.filter {
            it.amountMinor in 1..left && it.refundOf == null && !it.pending && !it.internal &&
                it.category != Category.SALARY && it.currency == EUR && it.at - movement.at in -7 * DAY..45 * DAY
        }.sortedBy { abs(it.at - movement.at) }.take(40)
    }
    var picked by rememberSaveable(movement.id) { mutableStateOf(emptyList<Long>()) }
    val total = incoming.filter { it.id in picked }.sumOf { it.amountMinor }
    Sheet({ choosing = false }) {
        Text("¿Quién te ha devuelto?", style = MaterialTheme.typography.titleLarge)
        if (incoming.isEmpty()) Muted("No hay ingresos cercanos que quepan en este gasto.")
        incoming.forEach { back ->
            MovementRow(back, state, showDate = true, selected = back.id in picked) { picked = if (back.id in picked) picked - back.id else picked + back.id }
        }
        if (total > left) Muted("Lo marcado supera el gasto: quita alguno.")
        Button(enabled = total in 1..left, onClick = { val ids = picked; act { ids.forEach { setRefundOf(it, movement.id) } }; picked = emptyList(); choosing = false }) {
            Text(if (total > 0) "Descontar ${formatMoney(total)}" else "Descontar")
        }
    }
}

private const val DAY = 86_400_000L

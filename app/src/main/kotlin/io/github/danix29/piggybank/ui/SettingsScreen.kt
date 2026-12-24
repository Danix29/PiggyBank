package io.github.danix29.piggybank.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings as SystemSettings
import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.danix29.piggybank.BuildConfig
import io.github.danix29.piggybank.Preferences
import io.github.danix29.piggybank.R
import io.github.danix29.piggybank.ThemeMode
import io.github.danix29.piggybank.capture.NoticeListener
import io.github.danix29.piggybank.core.AmountParser
import io.github.danix29.piggybank.core.Category
import io.github.danix29.piggybank.core.HomeLayout
import io.github.danix29.piggybank.core.SettingsIndex
import io.github.danix29.piggybank.core.Source
import io.github.danix29.piggybank.core.Templates
import io.github.danix29.piggybank.data.AccountEntity
import io.github.danix29.piggybank.data.NoticeEntity
import io.github.danix29.piggybank.data.NoticeStatus
import io.github.danix29.piggybank.formatMoney
import io.github.danix29.piggybank.parseTypedAmount
import io.github.danix29.piggybank.piggy
import io.github.danix29.piggybank.sync.ImportFile
import io.github.danix29.piggybank.sync.Importer
import io.github.danix29.piggybank.sync.PairingCode
import io.github.danix29.piggybank.sync.SyncWorker
import io.github.danix29.piggybank.sync.explainBridgeError
import io.github.danix29.piggybank.update.UpdateState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import kotlin.math.roundToInt

internal fun Context.open(intent: Intent) = runCatching { startActivity(intent) }

/** Shown until the app can work on its own; each step disappears once it is done. */
@Composable
fun SetupCard() {
    val context = LocalContext.current
    var resumed by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) { resumed++; onPauseOrDispose { } }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { resumed++ }
    val listening = remember(resumed) { NoticeListener.isAllowed(context) }
    val notifying = remember(resumed) { context.piggy.alerts.canNotify() }
    val unrestricted = remember(resumed) { context.isUnrestricted() }
    val reading = remember(resumed) { NoticeListener.isEnabled(context) }
    if ((listening || !reading) && notifying && unrestricted) return

    Section("Para empezar") {
        if (!listening && reading) {
            Panel(highlight = true) {
                Text("Leer los avisos del banco", fontWeight = FontWeight.Medium)
                Muted("Solo se leen las apps que elijas. Si Android lo bloquea, abre la información de la app, toca ⋮ y «Permitir ajustes restringidos».")
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(onClick = { context.openListenerSettings() }) { Text("Dar permiso") }
                    TextButton(onClick = { context.openAppInfo() }) { Text("Info de la app") }
                }
            }
        }
        if (!notifying && Build.VERSION.SDK_INT >= 33) {
            Panel {
                Text("Enviarte alertas", fontWeight = FontWeight.Medium)
                Muted("Para avisarte de saldo insuficiente y presupuestos.")
                SecondaryButton("Permitir", onClick = { ask.launch(Manifest.permission.POST_NOTIFICATIONS) })
            }
        }
        if (!unrestricted) {
            Panel {
                Text("Funcionar en segundo plano", fontWeight = FontWeight.Medium)
                Muted("Evita que el móvil cierre la app y se pierdan avisos.")
                SecondaryButton("Permitir", onClick = { context.openBatterySettings() })
            }
        }
    }
}

internal fun Context.openListenerSettings() = open(
    Intent(SystemSettings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).putExtra(
        SystemSettings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, ComponentName(this, NoticeListener::class.java).flattenToString(),
    ),
)

internal fun Context.openAppInfo() =
    open(Intent(SystemSettings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))

/** Not distributed through Play, and a notification reader needs to stay alive. */
@SuppressLint("BatteryLife")
internal fun Context.openBatterySettings() =
    open(Intent(SystemSettings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.fromParts("package", packageName, null)))

@Composable
fun SettingsScreen(state: UiState, preferences: Preferences, act: Act, import: StatementImport, onInvest: () -> Unit) {
    val settings = LocalContext.current.piggy.settings
    var account by remember { mutableStateOf<AccountEntity?>(null) }
    var adding by rememberSaveable { mutableStateOf(false) }
    var showUnread by rememberSaveable { mutableStateOf(false) }
    var wiping by rememberSaveable { mutableStateOf(false) }
    var showStatus by rememberSaveable { mutableStateOf(false) }
    var showRules by rememberSaveable { mutableStateOf(false) }
    var showCategories by rememberSaveable { mutableStateOf(false) }

    var query by rememberSaveable { mutableStateOf("") }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 8.dp)) {
    androidx.compose.runtime.CompositionLocalProvider(LocalSearch provides query) {
        OutlinedTextField(
            query, { query = it }, Modifier.fillMaxWidth().padding(top = 8.dp), singleLine = true, label = { Text("Buscar en ajustes") },
            trailingIcon = { if (query.isNotEmpty()) TextButton(onClick = { query = "" }) { Text("Borrar") } },
        )
        if (!SettingsIndex.matchesAny(query)) Muted("Ningún ajuste coincide con «${query.trim()}».", Modifier.padding(top = 16.dp))
        Section("Pantalla de inicio") {
            val layout = HomeLayout.of(state.appSettings["home.order"], state.appSettings["home.hidden"])
            Muted("Oculta o cambia de sitio los bloques de Inicio.")
            layout.order.forEachIndexed { i, block ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { Toggle(block.label, null, block !in layout.hidden) { act { setSetting("home.hidden", layout.toggle(block).hiddenSetting().ifEmpty { null }) } } }
                    TextButton(enabled = i > 0, onClick = { act { setSetting("home.order", layout.move(block, -1).orderSetting()) } }) { Text("↑") }
                    TextButton(enabled = i < layout.order.lastIndex, onClick = { act { setSetting("home.order", layout.move(block, 1).orderSetting()) } }) { Text("↓") }
                }
            }
        }
        Section("Tema") { ThemeSlider(preferences.theme) { mode -> settings.change { it.copy(theme = mode) } } }
        Section("Apps que escucho") {
            val context = LocalContext.current
            var reading by remember { mutableStateOf(NoticeListener.isEnabled(context)) }
            Toggle("Leer avisos del banco", "Apágalo si solo usas extractos o apuntas a mano: Android deja de arrancar el lector.", reading) { on ->
                NoticeListener.setEnabled(context, on)
                reading = on
            }
            Source.entries.forEach { source ->
                Toggle(source.label, null, source in preferences.sources) { on ->
                    settings.change { it.copy(sources = if (on) it.sources + source else it.sources - source) }
                }
            }
        }
        Section("Cuentas y saldos") {
            AccountGroups(groupAccounts(state.shownAccounts, state.balances), state.balances, missing = "Poner saldo") { account = it }
            SecondaryButton("Añadir cuenta") { adding = true }
        }
        Section("Inversiones") {
            val count = state.assets.size
            Line(
                if (count == 0) "Sigue tus fondos, acciones y planes" else if (count == 1) "1 inversión" else "$count inversiones",
                "Cotizaciones públicas, solo con la app abierta", if (count == 0) "Añadir" else formatMoney(state.portfolio.valueMinor), onClick = onInvest,
            )
        }
        StatementSection(import)
        Section("Alertas de saldo") {
            val days = preferences.alertDays
            Text("Avisar $days ${if (days == 1) "día" else "días"} antes del cobro")
            Slider(
                days.toFloat(), { v -> settings.change { it.copy(alertDays = v.roundToInt()) } },
                Modifier.semantics { contentDescription = "Días de antelación"; stateDescription = "$days" },
                valueRange = 1f..7f, steps = 5,
            )
        }
        Section("Seguridad") {
            Toggle("Bloqueo con huella", "También oculta la app en recientes y capturas.", preferences.lock) { on ->
                settings.change { it.copy(lock = on) }
            }
            if (preferences.lock) {
                Muted("Volver a pedirla tras estar fuera", Modifier.padding(top = 8.dp, bottom = 4.dp))
                Choices(
                    Preferences.LOCK_CHOICES, preferences.lockAfterSec,
                    { when (it) { 0 -> "Al instante"; 30 -> "30 s"; 60 -> "1 min"; 300 -> "5 min"; else -> "Nunca" } },
                ) { value -> settings.change { it.copy(lockAfterSec = value) } }
            }
            Toggle("Alertas sin importes", "Las notificaciones no dicen cuánto: solo que hay algo que mirar.", preferences.hideAmountsInAlerts) { on ->
                settings.change { it.copy(hideAmountsInAlerts = on) }
            }
        }
        Section("Categorías") {
            val own = state.customCategories.size
            Line("Mis categorías", if (own == 0) "Crea las tuyas o fusiona dos" else if (own == 1) "1 categoría propia" else "$own categorías propias", onClick = { showCategories = true })
        }
        Section("Reglas y comercios") {
            Line("Reglas y lo que he aprendido", "Tus reglas, los nombres de comercio y lo aprendido", onClick = { showRules = true })
        }
        val unrecognized = state.unread.count { it.status == NoticeStatus.UNRECOGNIZED }
        Section("Avisos no usados") {
            Line(
                if (unrecognized == 0) "Todo reconocido" else "$unrecognized sin reconocer",
                "Los que ignoré o no supe leer", onClick = { showUnread = true },
            )
        }
        SyncSection()
        BackupSection(state)
        Section("Estado de la app") {
            Line("Permisos, datos y limpieza", onClick = { showStatus = true })
            Line("Borrar todos los datos", "Deja la app como recién instalada", onClick = { wiping = true })
        }
        UpdateSection()
    }
        Text(
            BuildConfig.VERSION_NAME, Modifier.align(Alignment.End).padding(top = 32.dp),
            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline,
        )
    }

    account?.let { AccountEditor(it, state, act) { account = null } }
    if (adding) AccountEditor(null, state, act) { adding = false }
    if (wiping) WipeSheet { wiping = false }
    if (showStatus) StatusSheet { showStatus = false }
    if (showCategories) CategoriesSheet(state, act) { showCategories = false }
    if (showRules) RulesSheet(state, act) { showRules = false }
    if (showUnread) UnreadSheet(state, act) { showUnread = false }
}

@Composable
private fun ThemeSlider(mode: ThemeMode, onChange: (ThemeMode) -> Unit) {
    val names = mapOf(ThemeMode.SUN to "Claro", ThemeMode.AUTO to "Automático, como el móvil", ThemeMode.MOON to "Negro AMOLED")
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Glyph(R.drawable.ic_sun, null)
        Slider(
            mode.ordinal.toFloat(), { v -> ThemeMode.entries[v.roundToInt()].let { if (it != mode) onChange(it) } },
            Modifier.weight(1f).semantics { contentDescription = "Tema"; stateDescription = names.getValue(mode) },
            valueRange = 0f..2f, steps = 1,
            // Three positions, not a progress bar: both sides of the thumb look the same.
            colors = SliderDefaults.colors(
                activeTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                inactiveTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                activeTickColor = MaterialTheme.colorScheme.onSurfaceVariant,
                inactiveTickColor = MaterialTheme.colorScheme.onSurfaceVariant,
            ),
        )
        Glyph(R.drawable.ic_moon, null)
    }
    Muted(names.getValue(mode))
}

@Composable
fun Toggle(title: String, detail: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(checked, role = Role.Switch, onValueChange = onChange).heightIn(min = 52.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title)
            if (detail != null) Muted(detail)
        }
        Switch(checked, onCheckedChange = null)
    }
}

@Composable
private fun UpdateSection() {
    val updater = LocalContext.current.piggy.updater
    val update by updater.state.collectAsStateWithLifecycle()
    val busy = update is UpdateState.Checking || update is UpdateState.Downloading || update is UpdateState.Installing
    Section("Actualizaciones") {
        val message = when (val u = update) {
            UpdateState.Idle -> "Se buscan solas al abrir la app."
            UpdateState.Checking -> "Buscando…"
            UpdateState.UpToDate -> "Tienes la última versión."
            is UpdateState.Downloading -> "Descargando la ${u.versionName}…"
            is UpdateState.Ready -> "La ${u.versionName} está lista."
            is UpdateState.Installing -> "Instalando…"
            is UpdateState.Failed -> u.message
        }
        Muted(message, Modifier.padding(bottom = 10.dp))
        SecondaryButton(if (update is UpdateState.Ready) "Instalar ahora" else "Buscar actualización", enabled = !busy) {
            updater.check(installNow = true)
        }
        val settings = LocalContext.current.piggy.settings
        val beta by remember { settings.preferences }.collectAsStateWithLifecycle()
        Toggle("Versiones de prueba", "Recibe antes las versiones nuevas, que pueden fallar. Úsalo en un solo móvil.", beta.beta) { on -> settings.change { it.copy(beta = on) } }
    }
}

@Composable
private fun SyncSection() {
    val context = LocalContext.current
    val app = context.piggy
    val waiting by remember(app) { app.database.dao().observeOutboxSize() }.collectAsStateWithLifecycle(0)
    val confirm = LocalConfirm.current
    var paired by remember { mutableStateOf(app.bridge.isPaired) }
    var scanMessage by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf(app.bridge.lastError) }
    /** The code is read in front of the screen, in the foreground. A different sheet would receive every future movement, so it is confirmed. */
    fun scan() {
        val scanner = com.google.mlkit.vision.codescanner.GmsBarcodeScanning.getClient(
            context, com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions.Builder().setBarcodeFormats(com.google.mlkit.vision.barcode.common.Barcode.FORMAT_QR_CODE).build(),
        )
        scanner.startScan().addOnSuccessListener { code ->
            val address = PairingCode.parse(code.rawValue.orEmpty())
            if (address == null) { scanMessage = "Ese QR no es el de PiggyBank."; return@addOnSuccessListener }
            fun save() {
                app.bridge.save(address)
                app.bridge.lastError = null
                paired = true
                error = null
                scanMessage = "Conectado con tu hoja."
                SyncWorker.request(context, now = true)
            }
            if (app.bridge.isPaired && app.bridge.load() != address) confirm("Cambiar la hoja de Google") { save() } else save()
        }.addOnFailureListener { scanMessage = "No se ha podido abrir el lector de QR en este móvil." }
    }
    Section("Sincronización") {
        scanMessage?.let { Muted(it, Modifier.padding(bottom = 6.dp)) }
        if (!paired) {
            Muted("Sin conectar. En el PC: «python -m piggybank_desktop qr», y escanéalo aquí. También vale la conexión por USB.")
            SecondaryButton("Escanear QR del PC") { scan() }
            return@Section
        }
        error?.let { Text(explainBridgeError(it), color = LocalMoneyColors.current.warning, modifier = Modifier.padding(bottom = 8.dp)) }
        val last = DateUtils.getRelativeTimeSpanString(app.bridge.lastSuccess).toString().lowercase()
        Muted(if (waiting == 0) "Todo enviado a tu hoja de Google." else "$waiting pendientes. Último envío: $last.", Modifier.padding(bottom = 10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SecondaryButton("Sincronizar ahora", enabled = waiting > 0) { SyncWorker.request(context, now = true) }
            SecondaryButton("Cambiar clave (QR)") { scan() }
        }
        val settings = app.settings
        val wifi by remember { settings.preferences }.collectAsStateWithLifecycle()
        Toggle("Solo con Wi-Fi", "El envío automático espera a una red sin datos móviles. El botón funciona siempre.", wifi.wifiOnly) { on -> settings.change { it.copy(wifiOnly = on) } }
    }
}

/** Appears when the PC has left a file in the private folder of the app. */
@Composable
fun ImportCard() {
    val app = LocalContext.current.piggy
    var file by remember { mutableStateOf<ImportFile?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var invalid by remember { mutableStateOf(false) }
    var replacesBridge by remember { mutableStateOf(false) }
    var confirming by remember { mutableStateOf(false) }
    var working by remember { mutableStateOf(false) }
    val confirm = LocalConfirm.current
    var resumed by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) { resumed++; onPauseOrDispose { } }
    LaunchedEffect(resumed) {
        withContext(Dispatchers.IO) {
            if (file != null || working || !app.importFile.exists()) return@withContext
            if (ImportFile.isStale(app.importFile, System.currentTimeMillis())) {
                app.importFile.delete()
                message = "El archivo del PC llevaba más de un día en el móvil y se ha borrado. Prepáralo otra vez."
                return@withContext
            }
            val read = ImportFile.read(app.importFile)
            // Another sheet would receive every future movement, so replacing it is never silent.
            replacesBridge = read?.bridge != null && app.bridge.isPaired && app.bridge.load() != read.bridge
            invalid = read == null
            // Invalid or not, it holds personal data: it does not stay around.
            if (invalid) app.importFile.delete()
            message = if (invalid) "El archivo preparado en el PC no es válido y se ha borrado." else null
            file = read
        }
    }

    fun discard() {
        app.scope.launch { app.importFile.delete() }
        file = null
        message = null
        invalid = false
        confirming = false
    }

    fun import(ready: ImportFile) {
        working = true
        app.scope.launch {
            val done = runCatching { Importer(app.database, app.ledger).run(ready) }.isSuccess
            if (done) {
                ready.bridge?.let(app.bridge::save)
                app.importFile.delete()
                SyncWorker.request(app, now = true)
                file = null
            }
            message = if (done) "Importado correctamente." else "No se ha podido importar. No se ha cambiado nada."
            confirming = false
            working = false
        }
    }

    val ready = file
    if (ready == null && message == null) return
    Section("Datos del PC") {
        Panel(highlight = ready != null) {
            Text(message ?: "Datos listos para importar", fontWeight = FontWeight.Medium)
            if (ready != null) {
                listOfNotNull(
                    ready.movements.size.takeIf { it > 0 }?.let { if (ready.replaceCategories) "Categorías revisadas de $it movimientos" else "$it movimientos" },
                    ready.accounts.size.takeIf { it > 0 }?.let { "$it cuentas" },
                    ready.assets.size.takeIf { it > 0 }?.let { if (it == 1) "1 inversión" else "$it inversiones" },
                    ready.recurring.size.takeIf { it > 0 }?.let { "$it pagos recurrentes" },
                    "Conexión con tu hoja de Google".takeIf { ready.bridge != null },
                ).forEach { Muted("· $it") }
                if (replacesBridge) {
                    Text(
                        "Cambia la conexión actual: tus movimientos se enviarán a otra hoja. Acepta solo si lo has preparado tú.",
                        color = LocalMoneyColors.current.warning,
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (ready != null) {
                    val label = if (working) "Importando…" else if (confirming) "Sí, cambiar la hoja" else "Importar"
                    Button(enabled = !working, onClick = {
                        if (replacesBridge && !confirming) confirming = true
                        else if (replacesBridge) confirm("Cambiar la hoja de Google") { import(ready) }
                        else import(ready)
                    }) { Text(label) }
                }
                if (ready != null || invalid) TextButton(enabled = !working, onClick = ::discard) { Text("Descartar") }
            }
        }
    }
}

/** Creates an account when [account] is null. */
@Composable
private fun AccountEditor(account: AccountEntity?, state: UiState, act: Act, onClose: () -> Unit) {
    val current = account?.let { state.balances[it.id] }
    val initial = current?.let(::typed).orEmpty()
    var name by rememberSaveable { mutableStateOf(account?.label.orEmpty()) }
    var bank by rememberSaveable { mutableStateOf(Bank.OTHER) }
    var text by rememberSaveable { mutableStateOf(initial) }
    var negative by rememberSaveable { mutableStateOf((current ?: 0) < 0) }
    var removing by rememberSaveable { mutableStateOf(false) }
    var fallback by rememberSaveable { mutableStateOf(account?.defaultCategory) }
    var low by rememberSaveable { mutableStateOf(account?.minBalanceMinor?.let(::typed).orEmpty()) }
    var asOfText by rememberSaveable { mutableStateOf("") }
    val asOf = asOfText.trim().takeIf { it.isNotEmpty() }?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
    val asOfBad = asOfText.isNotBlank() && (asOf == null || asOf.isAfter(LocalDate.now()))
    val minor = parseTypedAmount(text)?.let { if (negative) -it else it }
    val nameError = accountNameError(name, account?.id, state.accounts)

    Sheet(onClose) {
        Text(if (account == null) "Nueva cuenta" else "Editar cuenta", style = MaterialTheme.typography.titleLarge)
        OutlinedTextField(
            name, { name = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Nombre") },
            isError = name.isNotEmpty() && nameError != null, supportingText = nameError?.takeIf { name.isNotEmpty() }?.let { { Text(it) } },
        )
        if (account == null) {
            Muted("¿De qué app es?")
            Choices(Bank.entries.filter { it != Bank.CASH }, bank, { it.label.ifEmpty { "Otra" } }, icon = { BankDot(it) }) { bank = it }
        }
        AmountField(text, "Saldo actual") { text = it }
        Toggle("Saldo negativo", "Para deudas o tarjetas de crédito.", negative) { negative = it }
        OutlinedTextField(
            asOfText, { asOfText = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("A fecha (AAAA-MM-DD, vacío = hoy)") },
            isError = asOfBad, supportingText = { Text(if (asOfBad) "Una fecha válida y que no sea futura." else "«A esta fecha tenía este saldo»: cuenta desde el día siguiente.") },
        )
        Muted("Copia el saldo que muestra tu banco. Los movimientos siguientes lo actualizarán.")
        if (account != null) {
            Text("Categoría por defecto", fontWeight = FontWeight.Medium)
            Muted("Para lo que no reconozco de esta cuenta.")
            Choices(Category.entries.filter { !it.internal }, fallback, { "${it.icon} ${it.label}" }) { fallback = if (fallback == it) null else it }
            AmountField(low, "Avisarme si baja de") { low = it }
        }
        Row {
            Button(
                enabled = nameError == null && !asOfBad && (text.isBlank() || minor != null) && (low.isBlank() || parseTypedAmount(low) != null),
                onClick = {
                    // An untouched balance is not a new starting point: it would hide movements still to arrive.
                    val balance = minor?.takeIf { account == null || it != current }
                    val limit = parseTypedAmount(low)
                    act {
                        if (account == null) addAccount(bank.prefix, name, balance, asOf)
                        else { editAccount(account.id, name, balance, asOf); setAccountRules(account.id, fallback, limit) }
                    }
                    onClose()
                },
            ) { Text("Guardar") }
            if (current != null) TextButton(onClick = { act { setBalance(account.id, null) }; onClose() }) { Text("Dejar de calcular") }
        }
        if (account != null && canRemove(account.id)) {
            if (removing) Muted("Sus movimientos se conservan sin cuenta. Sus pagos recurrentes se borran.")
            TextButton(onClick = { if (removing) { act { removeAccount(account.id) }; onClose() } else removing = true }) {
                Text(if (removing) "Toca otra vez para quitarla" else "Quitar cuenta", color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

@Composable
private fun UnreadSheet(state: UiState, act: Act, onClose: () -> Unit) {
    val remove = LocalUndoable.current
    val clipboard = LocalClipboardManager.current
    var teaching by remember { mutableStateOf<NoticeEntity?>(null) }
    var noting by remember { mutableStateOf<NoticeEntity?>(null) }
    teaching?.let { return TeachSheet(it, act) { teaching = null } }
    noting?.let { notice ->
        val money = AmountParser.findAll(notice.text).firstOrNull()
        return MovementEditor(
            null, state, act, prefill = Prefill(money?.takeIf { it.currency == "EUR" }?.minor, notice.title, notice.source.accountId, notice.originAt),
            onSaved = { act { dismissNotice(notice.id) } }, onClose = { noting = null },
        )
    }
    Sheet(onClose) {
        Text("Avisos no usados", style = MaterialTheme.typography.titleLarge)
        if (state.unread.isEmpty()) Muted("No hay ninguno.")
        state.unread.sortedBy { it.status != NoticeStatus.UNRECOGNIZED }.take(50).forEach { notice ->
            Panel(highlight = notice.status == NoticeStatus.UNRECOGNIZED) {
                Muted(notice.source.label)
                if (notice.title.isNotBlank()) Text(notice.title, fontWeight = FontWeight.Medium)
                Text(notice.text)
                if (notice.status == NoticeStatus.UNRECOGNIZED) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(onClick = { noting = notice }) { Text("Apuntarlo") }
                        TextButton(onClick = { teaching = notice }) { Text("Enseñar a leerlo") }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(onClick = { clipboard.setText(AnnotatedString("${notice.source.label}: ${Templates.anonymize(notice.text)}")) }) { Text("Copiar sin datos") }
                        TextButton(onClick = { remove("Aviso ignorado") { dismissNoticeUndoable(notice.id) } }) { Text("Ignorar") }
                    }
                }
            }
        }
    }
}

internal fun Context.openNotificationSettings() =
    open(Intent(SystemSettings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(SystemSettings.EXTRA_APP_PACKAGE, packageName))

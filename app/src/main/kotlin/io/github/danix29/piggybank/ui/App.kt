package io.github.danix29.piggybank.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.danix29.piggybank.Preferences
import io.github.danix29.piggybank.R
import io.github.danix29.piggybank.Request
import io.github.danix29.piggybank.backup.AutoBackupRunner
import io.github.danix29.piggybank.backup.BACKUP_LAST
import io.github.danix29.piggybank.data.Ledger
import io.github.danix29.piggybank.piggy
import kotlinx.coroutines.launch
import java.time.LocalDate

private enum class Tab(val label: String, @param:DrawableRes val icon: Int) {
    HOME("Inicio", R.drawable.ic_home),
    MOVEMENTS("Historial", R.drawable.ic_list),
    ANALYSIS("Análisis", R.drawable.ic_chart),
    PLANNING("Plan", R.drawable.ic_plan),
    SETTINGS("Ajustes", R.drawable.ic_settings),
}

/** Runs a ledger change outside the screen, so closing the app does not cut it halfway. */
typealias Act = (suspend Ledger.() -> Unit) -> Unit

@Composable
fun Root(state: UiState, preferences: Preferences, request: Request? = null, onAnswered: () -> Unit = {}) {
    val app = LocalContext.current.piggy
    var tab by rememberSaveable { mutableStateOf(Tab.HOME) }
    var openId by rememberSaveable { mutableStateOf<Long?>(null) }
    var adding by rememberSaveable { mutableStateOf(false) }
    var investing by rememberSaveable { mutableStateOf(false) }
    val prices = rememberPrices(state.assets)
    val import = rememberStatementImport()
    val snackbar = remember { SnackbarHostState() }
    var news by rememberSaveable { mutableStateOf(app.settings.isNewVersion(io.github.danix29.piggybank.BuildConfig.VERSION_CODE)) }
    LaunchedEffect(request) {
        when (request) {
            is Request.ReadStatement -> if (request.more.isEmpty()) import.read(request.uri) else import.readAll(listOfNotNull(request.uri) + request.more)
            Request.AddMovement -> adding = true
            Request.OpenInvestments -> investing = true
            Request.PickStatement -> { investing = false; tab = Tab.SETTINGS }
            null -> return@LaunchedEffect
        }
        onAnswered()
    }
    LaunchedEffect(import.message) { import.message?.let { snackbar.showSnackbar(it) } }
    val act: Act = remember(app) { { block -> app.scope.launch { app.ledger.block() } } }

    val scope = rememberCoroutineScope()
    val remove: (String, suspend Ledger.() -> (suspend Ledger.() -> Unit)?) -> Unit = remember(app, scope) {
        { message, block ->
            app.scope.launch {
                val undo = app.ledger.block()
                if (undo != null) scope.launch {
                    val answer = snackbar.showSnackbar(message, actionLabel = "Deshacer", duration = SnackbarDuration.Short)
                    if (answer == SnackbarResult.ActionPerformed) app.scope.launch { app.ledger.undo() }
                }
            }
        }
    }
    val offer: (String, String, suspend Ledger.() -> Unit) -> Unit = remember(app, scope) {
        { message, label, block ->
            scope.launch {
                if (snackbar.showSnackbar(message, actionLabel = label, duration = SnackbarDuration.Long) == SnackbarResult.ActionPerformed) app.scope.launch { app.ledger.block() }
            }
        }
    }
    LaunchedEffect(import.undoable) {
        val result = import.undoable ?: return@LaunchedEffect
        import.consumeUndo()
        val text = if (result.known == 0) "Añadidos ${result.added} movimientos." else "Añadidos ${result.added} movimientos. ${result.known} ya los tenías." + copiesNote(result.doubts)
        offer(text + if (result.unitsUpdated > 0) " Participaciones de ${result.unitsUpdated} fondos puestas." else "", "Deshacer") { undoImport(result.batch!!, result.before) }
    }
    val wide = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp >= 600
    val loaded = state.accounts.isNotEmpty()
    // One point a day, only when the app is opened: nothing runs in the background.
    LaunchedEffect(loaded) {
        if (loaded) act { recordNetWorth(LocalDate.now(state.zone).toEpochDay(), state.netWorth - state.portfolio.valueMinor, state.portfolio.valueMinor) }
    }
    // The copy in the chosen folder is made when the app opens, never in the background.
    LaunchedEffect(loaded) {
        if (loaded) AutoBackupRunner(app, app.ledger).runIfDue(last = state.appSettings[BACKUP_LAST]?.toLongOrNull() ?: 0L)
    }
    CompositionLocalProvider(LocalUndoable provides remove, LocalOffer provides offer) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            if (!wide) NavigationBar(containerColor = MaterialTheme.colorScheme.background) {
                Tab.entries.forEach {
                    NavigationBarItem(
                        selected = tab == it && !investing, onClick = { tab = it; investing = false },
                        icon = { Glyph(it.icon, null) }, label = { Text(it.label, maxLines = 1) },
                    )
                }
            }
        },
        floatingActionButton = {
            if (tab == Tab.MOVEMENTS && !investing) {
                FloatingActionButton(onClick = { adding = true }) {
                    Glyph(R.drawable.ic_add, "Añadir movimiento", MaterialTheme.colorScheme.onPrimaryContainer)
                }
            }
        },
    ) { padding ->
        Row(Modifier.fillMaxSize().padding(padding)) {
        // Wide screens (a tablet, or the phone on its side) get the navigation at the side and a column that does not stretch.
        if (wide) NavigationRail(containerColor = MaterialTheme.colorScheme.background) {
            Tab.entries.forEach {
                NavigationRailItem(
                    selected = tab == it && !investing, onClick = { tab = it; investing = false },
                    icon = { Glyph(it.icon, null) }, label = { Text(it.label, maxLines = 1) },
                )
            }
        }
        Box(Modifier.weight(1f).fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Box(Modifier.fillMaxSize().widthIn(max = 840.dp)) {
            if (investing) InvestmentsScreen(state, prices, act, onClose = { investing = false }) else when (tab) {
                Tab.HOME -> HomeScreen(state, act, onOpen = { openId = it }, onPlan = { tab = Tab.PLANNING }, onInvest = { investing = true }, onSettings = { tab = Tab.SETTINGS })
                Tab.MOVEMENTS -> MovementsScreen(state, act, onOpen = { openId = it })
                Tab.ANALYSIS -> AnalysisScreen(state, onOpen = { openId = it })
                Tab.PLANNING -> PlanningScreen(state, act)
                Tab.SETTINGS -> SettingsScreen(state, preferences, act, import, onInvest = { investing = true })
            }
            if (import.reading) LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        }
        }
    }
    if (news) WhatsNewSheet { news = false }
    import.statement?.let { StatementSheet(it, state, import.waiting, onClose = import::discard, onImport = import::save) }
    state.movement(openId)?.let { MovementSheet(it, state, act, onClose = { openId = null }) }
    if (adding) MovementEditor(null, state, act, onClose = { adding = false })
    }
}

/** Covers the few seconds until Android closes the app and opens the new version. */
@Composable
fun UpdatingScreen(versionName: String) {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(verticalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterVertically), horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator()
            Text("Actualizando a la $versionName…")
        }
    }
}

@Composable
fun LockScreen(onUnlock: () -> Unit) {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(verticalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterVertically), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("PiggyBank", style = MaterialTheme.typography.headlineMedium)
            Button(onClick = onUnlock) { Text("Desbloquear") }
        }
    }
}

/** Shown once after each update. The text travels inside the app, so it needs no connection. */
@Composable
fun WhatsNewSheet(onClose: () -> Unit) = Sheet(onClose) {
    Text("Novedades de la ${io.github.danix29.piggybank.BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.titleLarge)
    stringResource(io.github.danix29.piggybank.R.string.whats_new).split("\n").filter { it.isNotBlank() }.forEach { Text("· $it") }
    Button(onClick = onClose) { Text("Entendido") }
}

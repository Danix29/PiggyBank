package io.github.danix29.piggybank

import android.app.Application
import android.content.Context
import android.util.Log
import androidx.work.Configuration
import androidx.work.ExistingWorkPolicy
import io.github.danix29.piggybank.alerts.Alerts
import io.github.danix29.piggybank.alerts.Debounce
import io.github.danix29.piggybank.backup.AutoBackupRunner
import io.github.danix29.piggybank.data.Ledger
import io.github.danix29.piggybank.data.PiggyDatabase
import io.github.danix29.piggybank.invest.PortfolioRefresher
import io.github.danix29.piggybank.invest.QuoteClient
import io.github.danix29.piggybank.receipts.ReceiptStore
import io.github.danix29.piggybank.receipts.keystoreKey
import io.github.danix29.piggybank.sync.BridgeStore
import io.github.danix29.piggybank.sync.ImportFile
import io.github.danix29.piggybank.sync.SyncWorker
import io.github.danix29.piggybank.update.Updater
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File

const val TAG = "PiggyBank"
private const val ALERT_DELAY = 2_000L

open class PiggyApp : Application(), Configuration.Provider {
    /** Failures are logged by type only: messages could contain bank data. */
    private val onError = CoroutineExceptionHandler { _, e -> Log.e(TAG, "background task failed: ${e.javaClass.simpleName}") }
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + onError)

    val settings by lazy { Settings(this) }
    val database by lazy { PiggyDatabase.open(this) }
    val alerts by lazy { Alerts(this, database, settings, hints) }
    private val alertCheck by lazy { Debounce(scope, ALERT_DELAY) { alerts.check() } }
    val bridge by lazy { BridgeStore(this) }
    val hints by lazy { WorkHints(this) }
    val receipts by lazy { ReceiptStore(File(filesDir, "receipts")) { keystoreKey("receipts") } }
    val ledger by lazy { Ledger(database, hints = hints, receipts = receipts, onChange = { alertCheck.trigger(); syncPending() }) }
    private val lazyQuotes = lazy { QuoteClient() }
    val quotes by lazyQuotes
    val portfolio by lazy { PortfolioRefresher(database.dao(), ledger, quotes) }
    val importFile get() = File(getExternalFilesDir(null), ImportFile.NAME)
    val updater by lazy { Updater(this, scope, beta = { settings.preferences.value.beta }) }

    override fun onCreate() {
        super.onCreate()
        Alerts.createChannels(this)
        startBackgroundWork()
    }

    @Suppress("OVERRIDE_DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // Exchange rates are asked again in a moment; nothing else is kept only in memory.
        if (lazyQuotes.isInitialized()) quotes.clear()
    }

    /** On demand: starting only to listen to notices does not need it. */
    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().setMinimumLoggingLevel(Log.WARN).build()

    private suspend fun syncPending(policy: ExistingWorkPolicy = ExistingWorkPolicy.REPLACE) {
        if (!bridge.isPaired) return
        val waiting = database.dao().hasOutbox()
        hints.hasPendingOutbox = waiting
        if (waiting) SyncWorker.request(this, policy = policy)
    }

    protected open fun startBackgroundWork() {
        scope.launch { resumePending() }
    }

    /** Finishes what an earlier process left halfway. Without anything pending the database is not even opened. */
    suspend fun resumePending() {
        val first = hints.isFirstStart(BuildConfig.VERSION_CODE)
        if (first || hints.hasPendingNotices) ledger.processPending()
        if (first || hints.hasPendingOutbox) resumeSync()
    }

    /** After this the app is as new, apart from its settings. The files of the user outside the app are not touched. */
    suspend fun wipeAll() {
        ledger.wipe()
        bridge.clear()
        AutoBackupRunner(this, ledger).disable()
        importFile.delete()
        Updater.deleteDownloads(this)
    }

    /** Picks up what an earlier failure left behind, without disturbing a send already scheduled. */
    suspend fun resumeSync() = syncPending(ExistingWorkPolicy.KEEP)
}

val Context.piggy: PiggyApp get() = applicationContext as PiggyApp

package io.github.danix29.piggybank

import android.app.Application
import android.content.Context
import android.util.Log
import io.github.danix29.piggybank.alerts.Alerts
import io.github.danix29.piggybank.alerts.DailyCheckWorker
import io.github.danix29.piggybank.data.Ledger
import io.github.danix29.piggybank.data.PiggyDatabase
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

open class PiggyApp : Application() {
    /** Failures are logged by type only: messages could contain bank data. */
    private val onError = CoroutineExceptionHandler { _, e -> Log.e(TAG, "background task failed: ${e.javaClass.simpleName}") }
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + onError)

    val settings by lazy { Settings(this) }
    val database by lazy { PiggyDatabase.open(this) }
    val alerts by lazy { Alerts(this, database, settings) }
    val bridge by lazy { BridgeStore(this) }
    val ledger by lazy { Ledger(database, onChange = { alerts.check(); SyncWorker.request(this) }) }
    val importFile get() = File(getExternalFilesDir(null), ImportFile.NAME)
    val updater by lazy { Updater(this, scope) }

    override fun onCreate() {
        super.onCreate()
        alerts.createChannels()
        startBackgroundWork()
    }

    protected open fun startBackgroundWork() {
        DailyCheckWorker.schedule(this)
        scope.launch { ledger.processPending() }
        SyncWorker.request(this)
    }
}

val Context.piggy: PiggyApp get() = applicationContext as PiggyApp

package io.github.danix29.piggybank

import android.app.Application
import android.content.Context
import android.util.Log
import androidx.work.Configuration
import androidx.work.ExistingWorkPolicy
import io.github.danix29.piggybank.alerts.Alerts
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

open class PiggyApp : Application(), Configuration.Provider {
    /** Failures are logged by type only: messages could contain bank data. */
    private val onError = CoroutineExceptionHandler { _, e -> Log.e(TAG, "background task failed: ${e.javaClass.simpleName}") }
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + onError)

    val settings by lazy { Settings(this) }
    val database by lazy { PiggyDatabase.open(this) }
    val alerts by lazy { Alerts(this, database, settings) }
    val bridge by lazy { BridgeStore(this) }
    val ledger by lazy { Ledger(database, onChange = { alerts.check(); syncPending() }) }
    val importFile get() = File(getExternalFilesDir(null), ImportFile.NAME)
    val updater by lazy { Updater(this, scope) }

    override fun onCreate() {
        super.onCreate()
        Alerts.createChannels(this)
        startBackgroundWork()
    }

    /** On demand: starting only to listen to notices does not need it. */
    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().setMinimumLoggingLevel(Log.WARN).build()

    private suspend fun syncPending(policy: ExistingWorkPolicy = ExistingWorkPolicy.REPLACE) {
        if (bridge.isPaired && database.dao().hasOutbox()) SyncWorker.request(this, policy = policy)
    }

    protected open fun startBackgroundWork() {
        scope.launch {
            ledger.processPending()
            resumeSync()
        }
    }

    /** Picks up what an earlier failure left behind, without disturbing a send already scheduled. */
    suspend fun resumeSync() = syncPending(ExistingWorkPolicy.KEEP)
}

val Context.piggy: PiggyApp get() = applicationContext as PiggyApp

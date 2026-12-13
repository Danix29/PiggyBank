package io.github.danix29.piggybank

import android.app.Application
import android.content.Context
import android.util.Log
import io.github.danix29.piggybank.alerts.Alerts
import io.github.danix29.piggybank.alerts.DailyCheckWorker
import io.github.danix29.piggybank.data.Ledger
import io.github.danix29.piggybank.data.PiggyDatabase
import io.github.danix29.piggybank.update.Updater
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

const val TAG = "PiggyBank"

open class PiggyApp : Application() {
    /** Failures are logged by type only: messages could contain bank data. */
    private val onError = CoroutineExceptionHandler { _, e -> Log.e(TAG, "background task failed: ${e.javaClass.simpleName}") }
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + onError)

    val settings by lazy { Settings(this) }
    val database by lazy { PiggyDatabase.open(this) }
    val alerts by lazy { Alerts(this, database, settings) }
    val ledger by lazy { Ledger(database, onChange = { alerts.check() }) }
    val updater by lazy { Updater(this, scope) }

    override fun onCreate() {
        super.onCreate()
        alerts.createChannels()
        startBackgroundWork()
    }

    protected open fun startBackgroundWork() {
        DailyCheckWorker.schedule(this)
        scope.launch { ledger.processPending() }
    }
}

val Context.piggy: PiggyApp get() = applicationContext as PiggyApp

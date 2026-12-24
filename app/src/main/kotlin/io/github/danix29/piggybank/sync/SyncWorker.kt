package io.github.danix29.piggybank.sync

import android.content.Context
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import io.github.danix29.piggybank.TAG
import io.github.danix29.piggybank.piggy
import kotlinx.coroutines.CancellationException
import java.io.IOException
import java.time.ZoneId
import java.util.concurrent.TimeUnit

enum class SyncOutcome { RETRY, GIVE_UP }

private const val MAX_RETRIES = 5

/**
 * The app is exempt from battery savings, so an endless retry would keep waking the phone.
 * Nothing is lost by giving up: the queue stays and goes out with the next movement or the daily check.
 */
fun outcomeOf(error: Exception, attempt: Int): SyncOutcome =
    if (error is IOException && error !is PermanentBridgeException && attempt < MAX_RETRIES) SyncOutcome.RETRY else SyncOutcome.GIVE_UP

/** The button of the user always goes through, on any network. */
fun syncNetwork(wifiOnly: Boolean, now: Boolean): NetworkType = if (wifiOnly && !now) NetworkType.UNMETERED else NetworkType.CONNECTED

class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext.piggy
        val address = app.bridge.load() ?: return Result.success()
        return try {
            val client = BridgeClient(address, app.bridge.gzipOk) { app.bridge.gzipOk = false }
            sendPending(app.database, ZoneId.systemDefault()) { client.push(it) }
            app.hints.hasPendingOutbox = app.database.dao().hasOutbox()
            app.bridge.markSuccess()
            app.bridge.lastError = null
            exchangeExtras(app, client)
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "sync failed: ${e.javaClass.simpleName}, attempt $runAttemptCount")
            if (e is PermanentBridgeException || e.message in TRANSIENT_CAUSES) app.bridge.lastError = e.message
            if (outcomeOf(e, runAttemptCount) == SyncOutcome.RETRY) Result.retry() else Result.failure()
        }
    }

    /**
     * What the workbook changed comes in, and the summary of the investments goes out. A script that does not know these
     * actions yet is not a failure of the sync: the movements already went through.
     */
    private suspend fun exchangeExtras(app: io.github.danix29.piggybank.PiggyApp, client: BridgeClient) {
        try {
            val edits = client.pullEdits(app.bridge.editsSince)
            if (edits.isNotEmpty()) {
                app.ledger.applyExcelEdits(edits)
                app.bridge.editsSince = edits.maxOf { it.editedAt }
            }
            val dao = app.database.dao()
            val rows = investmentRows(dao.assets(), dao.accounts())
            if (rows.isNotEmpty() && rows.hashCode() != app.bridge.investmentsHash) {
                client.pushInvestments(rows, System.currentTimeMillis())
                app.bridge.investmentsHash = rows.hashCode()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: PermanentBridgeException) {
            Log.w(TAG, "script without the new actions: ${e.message}")
        } catch (e: kotlinx.serialization.SerializationException) {
            // A reply that is not what this version expects: the movements went through, so the extras wait for the next sync.
            Log.w(TAG, "extras not understood: ${e.javaClass.simpleName}")
        } catch (e: IOException) {
            Log.w(TAG, "extras postponed: ${e.javaClass.simpleName}")
        }
    }

    companion object {
        private const val NAME = "sync"

        /** The short wait groups a wallet notice with the bank one that follows. */
        fun request(context: Context, now: Boolean = false, policy: ExistingWorkPolicy = ExistingWorkPolicy.REPLACE) {
            if (!context.piggy.bridge.isPaired) return
            val request = OneTimeWorkRequestBuilder<SyncWorker>()
                .setConstraints(
                    Constraints.Builder().setRequiredNetworkType(syncNetwork(context.piggy.settings.preferences.value.wifiOnly, now)).setRequiresBatteryNotLow(!now).build(),
                )
                .setInitialDelay(if (now) 0 else 60, TimeUnit.SECONDS)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 5, TimeUnit.MINUTES).build()
            WorkManager.getInstance(context).enqueueUniqueWork(NAME, policy, request)
        }
    }
}

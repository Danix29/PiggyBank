package io.github.danix29.piggybank.alerts

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import io.github.danix29.piggybank.TAG
import io.github.danix29.piggybank.piggy
import kotlinx.coroutines.CancellationException
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

/** Reschedules itself every day so it stays at nine across clock changes. */
class DailyCheckWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext.piggy
        try {
            app.ledger.processPending()
            app.ledger.purge()
            app.alerts.check()
            app.alerts.warnIfNotListening()
            app.resumeSync()
            app.alerts.warnIfNotSynced(app.bridge)
        } catch (e: CancellationException) {
            // Whoever cancelled decides what comes next; scheduling here would leave two chains running.
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "daily check failed: ${e.javaClass.simpleName}")
        }
        schedule(applicationContext, ExistingWorkPolicy.APPEND_OR_REPLACE)
        return Result.success()
    }

    companion object {
        private const val NAME = "daily-check"

        fun schedule(context: Context, policy: ExistingWorkPolicy = ExistingWorkPolicy.KEEP) {
            val request = OneTimeWorkRequestBuilder<DailyCheckWorker>()
                .setInitialDelay(millisUntilNextCheck(ZonedDateTime.now()), TimeUnit.MILLISECONDS).build()
            WorkManager.getInstance(context).enqueueUniqueWork(NAME, policy, request)
        }
    }
}

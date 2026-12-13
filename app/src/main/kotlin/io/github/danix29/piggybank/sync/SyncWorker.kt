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
import java.time.ZoneId
import java.util.concurrent.TimeUnit

class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext.piggy
        val address = app.bridge.load() ?: return Result.success()
        return try {
            val client = BridgeClient(address)
            sendPending(app.database.dao(), ZoneId.systemDefault()) { client.push(it) }
            app.bridge.markSuccess()
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "sync failed: ${e.javaClass.simpleName}")
            Result.retry()
        }
    }

    companion object {
        private const val NAME = "sync"

        /** The short wait groups a wallet notice with the bank one that follows. */
        fun request(context: Context, now: Boolean = false) {
            if (!context.piggy.bridge.isPaired) return
            val request = OneTimeWorkRequestBuilder<SyncWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setInitialDelay(if (now) 0 else 60, TimeUnit.SECONDS)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES).build()
            WorkManager.getInstance(context).enqueueUniqueWork(NAME, ExistingWorkPolicy.REPLACE, request)
        }
    }
}

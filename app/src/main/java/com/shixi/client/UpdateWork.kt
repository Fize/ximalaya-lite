package com.shixi.client

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import java.util.concurrent.TimeUnit

/**
 * Background scheduling for [AppUpdater].
 *
 * - `update-check`: periodic, every 24h (flex 6h) while auto-update is on.
 * - `update-check-now`: one-off, on cold start (throttled to 6h) and when the channel changes.
 * - `update-download`: one-off, when a check finds a release; Wi-Fi only unless the user allows otherwise.
 *
 * Workers never install: Android blocks background activity starts and installing would stop
 * playback, so the app offers the verified APK the next time it is in the foreground.
 */
object UpdateWork {
    private const val CHECK = "update-check"
    private const val CHECK_NOW = "update-check-now"
    private const val DOWNLOAD = "update-download"
    private val networked = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    /** Reconciles the periodic check with the switch; safe to call on every start. */
    fun schedule(context: Context) {
        val work = WorkManager.getInstance(context)
        if (!AppUpdater.supported || !AppUpdater.autoUpdate(context)) {
            work.cancelUniqueWork(CHECK); work.cancelUniqueWork(CHECK_NOW); work.cancelUniqueWork(DOWNLOAD)
            return
        }
        val request = PeriodicWorkRequestBuilder<UpdateCheckWorker>(AppUpdater.CHECK_INTERVAL_HOURS, TimeUnit.HOURS, 6, TimeUnit.HOURS)
            .setConstraints(networked)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.MINUTES)
            .build()
        // UPDATE keeps the running schedule instead of restarting the 24h period on every launch.
        work.enqueueUniquePeriodicWork(CHECK, ExistingPeriodicWorkPolicy.UPDATE, request)
    }

    /** Cold start: reconcile, then check if the last check is older than the throttle. */
    fun onAppStart(context: Context) {
        if (!AppUpdater.supported) return
        AppUpdater.restore(context)
        schedule(context)
        if (AppUpdater.autoUpdate(context) && System.currentTimeMillis() - AppUpdater.lastCheckAt(context) >= AppUpdater.THROTTLE_MS) checkNow(context, force = false)
    }

    fun checkNow(context: Context, force: Boolean = true) {
        if (!AppUpdater.supported) return
        val request = OneTimeWorkRequestBuilder<UpdateCheckWorker>()
            .setConstraints(networked)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.MINUTES)
            .setInputData(workDataOf(UpdateCheckWorker.FORCE to force))
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(CHECK_NOW, if (force) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP, request)
    }

    /** [userRequested] downloads on any network: the user tapped "download" knowing the size. */
    fun download(context: Context, userRequested: Boolean) {
        if (!AppUpdater.supported) return
        val network = if (!userRequested && AppUpdater.wifiOnly(context)) NetworkType.UNMETERED else NetworkType.CONNECTED
        val constraints = Constraints.Builder().setRequiredNetworkType(network)
            .apply { if (!userRequested) setRequiresBatteryNotLow(true).setRequiresStorageNotLow(true) }.build()
        val request = OneTimeWorkRequestBuilder<UpdateDownloadWorker>()
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 10, TimeUnit.MINUTES)
            .build()
        // A user tap replaces a background download that is still waiting for Wi-Fi.
        WorkManager.getInstance(context).enqueueUniqueWork(DOWNLOAD, if (userRequested) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP, request)
    }
}

class UpdateCheckWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    companion object { const val FORCE = "force" }

    override suspend fun doWork(): Result {
        if (!AppUpdater.supported) return Result.success()
        val force = inputData.getBoolean(FORCE, false)
        if (!force && !AppUpdater.autoUpdate(applicationContext)) return Result.success()
        return try {
            val found = AppUpdater.check(applicationContext, manual = force)
            if (found != null && AppUpdater.autoUpdate(applicationContext)) UpdateWork.download(applicationContext, userRequested = false)
            Result.success()
        } catch (e: UpdateNetworkException) {
            if (runAttemptCount < 5) Result.retry() else Result.failure()
        } catch (e: Exception) { Result.failure() }
    }
}

class UpdateDownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = try {
        AppUpdater.download(applicationContext)
        Result.success()
    } catch (e: UpdateNetworkException) {
        // The partial file stays; the next attempt resumes with a Range request.
        if (runAttemptCount < 8) Result.retry() else Result.failure()
    } catch (e: Exception) { Result.failure() }
}

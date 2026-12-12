package com.shilapi.xcertplay.update

import android.content.Context
import android.net.ConnectivityManager
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import com.shilapi.xcertplay.CarPlayBackgroundSession
import java.util.concurrent.TimeUnit

internal object BackgroundUpdatePolicy {
    /** A stored but inactive session is connecting or recovering. Active sessions are safe. */
    fun connectionBusy(hasSession: Boolean, active: Boolean): Boolean = hasSession && !active
}

internal class BackgroundUpdateWorker(context: Context, parameters: WorkerParameters) :
    Worker(context, parameters) {
    override fun doWork(): Result {
        if (!UpdateAvailability.backgroundChecksEnabled(applicationContext)) return Result.success()
        GeelyUpdates.attach(applicationContext)
        if (BackgroundUpdatePolicy.connectionBusy(
                CarPlayBackgroundSession.hasSession(),
                CarPlayBackgroundSession.active,
            )) {
            return retryOrGiveUp("session busy")
        }
        val now = System.currentTimeMillis()
        if (!UpdateAvailability.shouldCheck(applicationContext, now)) return Result.success()
        val connectivity = applicationContext.getSystemService(ConnectivityManager::class.java)
            ?: return Result.success()
        val network = runCatching { InternetNetworkSelector.select(connectivity) }
            .onFailure { Log.i(TAG, "network lookup failed", it) }
            .getOrNull() ?: return retryOrGiveUp("no validated network")
        val installedVersion = applicationContext.packageManager
            .getPackageInfo(applicationContext.packageName, 0).versionName
        // A dev build with no parsable version would otherwise show a permanent banner.
        if (installedVersion == null || UpdateVersion.parse(installedVersion) == null) return Result.success()
        return try {
            val release = UpdateReleaseLookup.latest(
                installedVersion = installedVersion,
                userAgent = "DiPlay/$installedVersion",
                openConnection = network::openConnection,
            )
            if (release == null) UpdateAvailability.clear(applicationContext)
            else UpdateAvailability.save(applicationContext, release)
            UpdateAvailability.recordAttempt(applicationContext, now)
            UpdateAvailability.recordResult(applicationContext, now, if (release == null) "up to date" else "found ${release.tagName}")
            Result.success()
        } catch (failure: Exception) {
            Log.i(TAG, "background update check failed", failure)
            val problem = UpdateProblem.of(failure, internet = true)
            // A rate limit or a refused request does not pass in minutes; the next hourly run tries again.
            if (problem == UpdateProblem.RATE_LIMIT || (failure is UpdateHttpException && failure.status < 500)) {
                UpdateAvailability.recordResult(applicationContext, now, "fetch failed: ${problem.diagnostic}")
                Result.success()
            } else {
                retryOrGiveUp("fetch failed: ${problem.diagnostic} (${failure.javaClass.simpleName})")
            }
        }
    }

    private fun retryOrGiveUp(reason: String): Result {
        UpdateAvailability.recordResult(applicationContext, System.currentTimeMillis(), "$reason (attempt ${runAttemptCount + 1})")
        return if (runAttemptCount < MAX_ATTEMPTS) Result.retry() else Result.success()
    }

    private companion object {
        const val TAG = "DiPlay-Update"
        const val MAX_ATTEMPTS = 3
    }
}

internal object BackgroundUpdateScheduler {
    private const val PERIODIC_WORK = "diplay-periodic-update-check"
    private const val OPEN_WORK = "diplay-open-update-check"

    fun schedule(context: Context) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val manager = WorkManager.getInstance(context.applicationContext)
        // Every hour. An unauthenticated GitHub client may ask 60 times an hour, so this leaves room for the button.
        val periodic = PeriodicWorkRequestBuilder<BackgroundUpdateWorker>(60, TimeUnit.MINUTES, 15, TimeUnit.MINUTES)
            .setConstraints(constraints)
            .setInitialDelay(10, TimeUnit.MINUTES)
            .setBackoffCriteria(BackoffPolicy.LINEAR, 15, TimeUnit.MINUTES)
            .build()
        // UPDATE replaces the daily schedule of an older build, and keeps the timing of an hourly one.
        manager.enqueueUniquePeriodicWork(PERIODIC_WORK, ExistingPeriodicWorkPolicy.UPDATE, periodic)

        val afterOpen = OneTimeWorkRequestBuilder<BackgroundUpdateWorker>()
            .setConstraints(constraints)
            .setInitialDelay(2, TimeUnit.MINUTES)
            .setBackoffCriteria(BackoffPolicy.LINEAR, 30, TimeUnit.MINUTES)
            .build()
        manager.enqueueUniqueWork(OPEN_WORK, ExistingWorkPolicy.KEEP, afterOpen)
    }
}

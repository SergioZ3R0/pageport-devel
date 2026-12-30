package com.pageport.notes.data.sync

import android.content.Context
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
import com.pageport.notes.PageportApp
import com.pageport.notes.core.ProfileInfo
import java.util.concurrent.TimeUnit

/** Runs a sync for one profile in the background. Fails gracefully when the user must re-authorize. */
class SyncWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {

  override suspend fun doWork(): Result {
    val app = applicationContext as PageportApp
    val profileId = inputData.getString(KEY_PROFILE_ID) ?: ProfileInfo.DEFAULT_PROFILE_ID
    // Ignore work left over for a profile that was deleted.
    if (profileId != ProfileInfo.DEFAULT_PROFILE_ID && app.profileStore.profiles.value.none { it.id == profileId }) {
      return Result.success()
    }
    val container = app.containerFor(profileId)
    if (!container.syncManager.isConnected()) return Result.success()
    return when (container.syncManager.sync()) {
      is SyncState.Error -> if (runAttemptCount < 4) Result.retry() else Result.success()
      else -> Result.success()
    }
  }

  companion object {
    const val KEY_PROFILE_ID = "profileId"
  }
}

object SyncScheduler {
  private const val PERIODIC_WORK_PREFIX = "pageport-periodic-sync"
  private const val IMMEDIATE_WORK_PREFIX = "pageport-sync-now"
  private const val LEGACY_PERIODIC_WORK = "pageport-periodic-sync"
  private const val LEGACY_IMMEDIATE_WORK = "pageport-sync-now"

  private val networkConstraints =
    Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

  private fun periodicName(profileId: String) = "$PERIODIC_WORK_PREFIX-$profileId"

  private fun immediateName(profileId: String) = "$IMMEDIATE_WORK_PREFIX-$profileId"

  /** Every 15 minutes (WorkManager minimum) while the device has network, for one profile. */
  fun ensurePeriodic(context: Context, profileId: String) {
    val request =
      PeriodicWorkRequestBuilder<SyncWorker>(15, TimeUnit.MINUTES)
        .setConstraints(networkConstraints)
        .setInputData(workDataOf(SyncWorker.KEY_PROFILE_ID to profileId))
        .build()
    WorkManager.getInstance(context)
      .enqueueUniquePeriodicWork(periodicName(profileId), ExistingPeriodicWorkPolicy.KEEP, request)
  }

  /** One immediate best-effort sync for one profile; ignored if one is already queued or running. */
  fun syncNow(context: Context, profileId: String) {
    val request =
      OneTimeWorkRequestBuilder<SyncWorker>()
        .setConstraints(networkConstraints)
        .setInputData(workDataOf(SyncWorker.KEY_PROFILE_ID to profileId))
        .build()
    WorkManager.getInstance(context).enqueueUniqueWork(immediateName(profileId), ExistingWorkPolicy.KEEP, request)
  }

  /** Cancels the periodic and immediate sync of one profile (after disconnecting or deleting it). */
  fun cancelProfile(context: Context, profileId: String) {
    WorkManager.getInstance(context).cancelUniqueWork(periodicName(profileId))
    WorkManager.getInstance(context).cancelUniqueWork(immediateName(profileId))
  }

  /** Cancels the unnamed work scheduled by versions without profiles. */
  fun cancelLegacy(context: Context) {
    WorkManager.getInstance(context).cancelUniqueWork(LEGACY_PERIODIC_WORK)
    WorkManager.getInstance(context).cancelUniqueWork(LEGACY_IMMEDIATE_WORK)
  }
}

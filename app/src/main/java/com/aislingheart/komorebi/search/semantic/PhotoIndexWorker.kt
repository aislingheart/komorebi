package com.aislingheart.komorebi.search.semantic

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

class PhotoIndexWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val forceFull = inputData.getBoolean(KEY_FORCE_FULL, false)
        return runCatching {
            PhotoSemanticEngine.syncPhotos(
                context = applicationContext,
                maxPhotosOverride = null,
                forceFullRebuild = forceFull,
            )
            Result.success()
        }.getOrElse {
            Result.retry()
        }
    }

    companion object {
        private const val WORK_NAME = "semantic_photo_indexer"
        private const val PERIODIC_WORK_NAME = "semantic_photo_indexer_periodic"
        private const val KEY_FORCE_FULL = "force_full_rebuild"

        fun enqueue(context: Context, forceFullRebuild: Boolean = false) {
            val data = Data.Builder()
                .putBoolean(KEY_FORCE_FULL, forceFullRebuild)
                .build()
            val request = OneTimeWorkRequestBuilder<PhotoIndexWorker>()
                .setInputData(data)
                .build()
            WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                WORK_NAME,
                if (forceFullRebuild) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP,
                request,
            )
        }

        fun schedulePeriodic(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiresCharging(false)
                .setRequiresBatteryNotLow(true)
                .build()
            val request = PeriodicWorkRequestBuilder<PhotoIndexWorker>(6, TimeUnit.HOURS)
                .setConstraints(constraints)
                .build()
            WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
                PERIODIC_WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request,
            )
        }
    }
}

/*
 * License: MIT License
 *
 * Feature Module: Search Engine
 * File: BackgroundIndexWorker.kt
 * Description: Unified WorkManager background indexer with foreground progress notification
 *              and user-configurable periodic auto-index intervals (Off, Hourly, 6h, 12h, Daily, Weekly).
 */

package com.aislingheart.komorebi.search

import android.content.Context
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.aislingheart.komorebi.data.repository.SettingsRepository
import com.aislingheart.komorebi.search.semantic.PhotoIndexWorker
import com.aislingheart.komorebi.search.semantic.PhotoSemanticEngine
import kotlinx.coroutines.CancellationException
import java.util.concurrent.TimeUnit

enum class AutoIndexInterval(
    val key: String,
    val label: String,
    val shortLabel: String,
    val hours: Long,
) {
    OFF(key = "off", label = "Off", shortLabel = "Off", hours = 0L),
    HOURLY(key = "hourly", label = "Hourly", shortLabel = "Hourly", hours = 1L),
    EVERY_6_HOURS(key = "6h", label = "Every 6 hours", shortLabel = "6h", hours = 6L),
    EVERY_12_HOURS(key = "12h", label = "Every 12 hours", shortLabel = "12h", hours = 12L),
    DAILY(key = "daily", label = "Daily", shortLabel = "Daily", hours = 24L),
    WEEKLY(key = "weekly", label = "Weekly", shortLabel = "Weekly", hours = 168L),
    ;

    val isEnabled: Boolean
        get() = hours > 0L

    companion object {
        val DEFAULT: AutoIndexInterval = EVERY_6_HOURS

        fun fromKey(raw: String?): AutoIndexInterval {
            val normalized = raw?.trim()?.lowercase().orEmpty()
            return entries.firstOrNull { it.key == normalized } ?: DEFAULT
        }
    }
}

class BackgroundIndexWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun getForegroundInfo(): ForegroundInfo {
        val mode = inputData.getString(KEY_MODE) ?: MODE_FULL_DELTA
        val title = when (mode) {
            MODE_PHOTOS -> "Indexing Photos"
            MODE_DOCUMENTS -> "Indexing Documents"
            MODE_DOMAIN -> "Rebuilding Index"
            else -> "Syncing Search Index"
        }
        return IndexNotificationManager.buildForegroundInfo(
            context = applicationContext,
            workId = id,
            title = title,
            text = "Preparing background index…",
        )
    }

    override suspend fun doWork(): Result {
        val mode = inputData.getString(KEY_MODE) ?: MODE_FULL_DELTA
        val domainId = inputData.getString(KEY_DOMAIN_ID)
        val forceFull = inputData.getBoolean(KEY_FORCE_FULL, false)
        val isPeriodic = inputData.getBoolean(KEY_IS_PERIODIC, false)
        val photoLimitOverride = if (inputData.hasKeyWithValueOfType(KEY_PHOTO_LIMIT, Int::class.java)) {
            inputData.getInt(KEY_PHOTO_LIMIT, 0)
        } else {
            null
        }

        IndexNotificationManager.attach(applicationContext)
        IndexNotificationManager.setActiveWorkId(id)

        // Promote to a foreground dataSync service when OS allows (reliable long-running ML Kit / OCR sync).
        // Periodic runs started while the app is backgrounded may receive ForegroundServiceStartNotAllowedException
        // on Android 12+; in that case we continue cleanly as a normal WorkManager job and post progress notifications.
        if (!isPeriodic || SettingsRepository(applicationContext).isIndexNotificationsEnabled()) {
            runCatching { setForeground(getForegroundInfo()) }
                .onFailure { err ->
                    Log.d(TAG, "Foreground promotion skipped (${err.javaClass.simpleName}); continuing in background")
                }
        }

        return try {
            val summary = when (mode) {
                MODE_PHOTOS -> {
                    val stats = PhotoSemanticEngine.syncPhotos(
                        context = applicationContext,
                        maxPhotosOverride = photoLimitOverride,
                        forceFullRebuild = forceFull,
                    )
                    "Photo index ready · ${stats.totalIndexed} photos indexed"
                }
                MODE_DOCUMENTS -> {
                    val repo = SettingsRepository(applicationContext)
                    if (!repo.getBoolean(SettingsRepository.KEY_INDEX_DOC_CONTENT_ENABLED, false)) {
                        return Result.success()
                    }
                    val stats = DocumentContentIndexer.syncDocuments(
                        context = applicationContext,
                        forceFullRebuild = forceFull,
                    )
                    "Document index ready · ${stats.totalIndexed} documents indexed"
                }
                MODE_DOMAIN -> {
                    val targetDomain = domainId.orEmpty()
                    if (targetDomain.isNotBlank()) {
                        SearchIndex.rebuildDomain(applicationContext, targetDomain)
                        val health = SearchIndex.getIndexHealth(applicationContext)
                        val domainLabel = health.domains.firstOrNull { it.id == targetDomain }?.title ?: "Search"
                        val count = health.domains.firstOrNull { it.id == targetDomain }?.itemCount ?: health.totalIndexedItems
                        "$domainLabel rebuilt · $count items indexed"
                    } else {
                        null
                    }
                }
                else -> {
                    SearchIndex.deltaSyncAll(applicationContext)
                    val photoStats = runCatching {
                        PhotoSemanticEngine.syncPhotos(
                            context = applicationContext,
                            maxPhotosOverride = null,
                            forceFullRebuild = false,
                        )
                    }.getOrNull()
                    SettingsRepository(applicationContext).setLastAutoIndexRunMs(System.currentTimeMillis())
                    val health = SearchIndex.getIndexHealth(applicationContext)
                    val photosUpdated = photoStats?.newlyIndexed ?: 0
                    if (!isPeriodic || photosUpdated > 0 || health.totalIndexedItems > 0) {
                        "Search index up to date · ${health.totalIndexedItems} total items"
                    } else {
                        null
                    }
                }
            }

            if (summary != null) {
                IndexNotificationManager.showCompletionNotification(
                    context = applicationContext,
                    title = if (isPeriodic) "Auto-Index Complete" else "Indexing Complete",
                    summaryText = summary,
                )
            }
            Result.success()
        } catch (ce: CancellationException) {
            clearActiveDomainsOnCancel()
            IndexNotificationManager.cancelProgressNotification(applicationContext)
            throw ce
        } catch (t: Throwable) {
            Log.w(TAG, "Background indexing ($mode) failed, scheduling retry: ${t.message}", t)
            clearActiveDomainsOnCancel()
            IndexNotificationManager.cancelProgressNotification(applicationContext)
            Result.retry()
        } finally {
            IndexNotificationManager.clearActiveWorkId(id)
        }
    }

    private fun clearActiveDomainsOnCancel() {
        val current = IndexProgressBus.progress.value
        for ((domain, state) in current) {
            if (state.active) {
                IndexProgressBus.finish(domain, state.processed, state.total, "Cancelled")
            }
        }
    }

    companion object {
        private const val TAG = "BackgroundIndexWorker"

        const val KEY_MODE = "mode"
        const val KEY_DOMAIN_ID = "domain_id"
        const val KEY_FORCE_FULL = "force_full"
        const val KEY_IS_PERIODIC = "is_periodic"
        const val KEY_PHOTO_LIMIT = "photo_limit"

        const val MODE_FULL_DELTA = "full_delta"
        const val MODE_PHOTOS = "photos"
        const val MODE_DOCUMENTS = "documents"
        const val MODE_DOMAIN = "domain"

        const val WORK_NAME_PERIODIC = "komorebi_auto_index_periodic"
        const val WORK_NAME_FULL_DELTA = "komorebi_bg_index_full_delta"
        const val WORK_NAME_PHOTOS = "komorebi_bg_index_photos"
        const val WORK_NAME_DOCUMENTS = "komorebi_bg_index_documents"
        const val WORK_NAME_DOMAIN_PREFIX = "komorebi_bg_index_domain_"
        const val TAG_MANUAL_SYNC = "komorebi_manual_bg_index"
    }
}

object BackgroundIndexScheduler {

    fun getInterval(context: Context): AutoIndexInterval =
        AutoIndexInterval.fromKey(SettingsRepository(context.applicationContext).getAutoIndexIntervalKey())

    fun setInterval(context: Context, interval: AutoIndexInterval) {
        val appContext = context.applicationContext
        SettingsRepository(appContext).setAutoIndexIntervalKey(interval.key)
        scheduleAutoIndex(appContext, interval, replaceExisting = true)
    }

    fun syncScheduleFromSettings(context: Context) {
        val appContext = context.applicationContext
        val interval = getInterval(appContext)
        scheduleAutoIndex(appContext, interval, replaceExisting = false)
    }

    fun scheduleAutoIndex(
        context: Context,
        interval: AutoIndexInterval,
        replaceExisting: Boolean = true,
    ) {
        val appContext = context.applicationContext
        val wm = WorkManager.getInstance(appContext)

        // Cancel legacy separate periodic workers so the user's unified interval controls everything.
        runCatching { PhotoIndexWorker.cancelPeriodic(appContext) }
        runCatching { DocumentContentIndexWorker.cancelPeriodic(appContext) }

        if (!interval.isEnabled) {
            wm.cancelUniqueWork(BackgroundIndexWorker.WORK_NAME_PERIODIC)
            return
        }

        val constraints = Constraints.Builder()
            .setRequiresBatteryNotLow(true)
            .build()

        val data = Data.Builder()
            .putString(BackgroundIndexWorker.KEY_MODE, BackgroundIndexWorker.MODE_FULL_DELTA)
            .putBoolean(BackgroundIndexWorker.KEY_IS_PERIODIC, true)
            .build()

        val request = PeriodicWorkRequestBuilder<BackgroundIndexWorker>(interval.hours, TimeUnit.HOURS)
            .setConstraints(constraints)
            .setInputData(data)
            .build()

        wm.enqueueUniquePeriodicWork(
            BackgroundIndexWorker.WORK_NAME_PERIODIC,
            if (replaceExisting) ExistingPeriodicWorkPolicy.UPDATE else ExistingPeriodicWorkPolicy.KEEP,
            request,
        )
    }

    fun enqueueFullDelta(context: Context) {
        val data = Data.Builder()
            .putString(BackgroundIndexWorker.KEY_MODE, BackgroundIndexWorker.MODE_FULL_DELTA)
            .putBoolean(BackgroundIndexWorker.KEY_IS_PERIODIC, false)
            .build()
        enqueueManualWork(
            context = context,
            uniqueWorkName = BackgroundIndexWorker.WORK_NAME_FULL_DELTA,
            data = data,
            replace = false,
        )
    }

    fun enqueuePhotosSync(
        context: Context,
        forceFullRebuild: Boolean = false,
        maxPhotosOverride: Int? = null,
    ) {
        val builder = Data.Builder()
            .putString(BackgroundIndexWorker.KEY_MODE, BackgroundIndexWorker.MODE_PHOTOS)
            .putBoolean(BackgroundIndexWorker.KEY_FORCE_FULL, forceFullRebuild)
            .putBoolean(BackgroundIndexWorker.KEY_IS_PERIODIC, false)
        if (maxPhotosOverride != null) {
            builder.putInt(BackgroundIndexWorker.KEY_PHOTO_LIMIT, maxPhotosOverride)
        }
        enqueueManualWork(
            context = context,
            uniqueWorkName = BackgroundIndexWorker.WORK_NAME_PHOTOS,
            data = builder.build(),
            replace = forceFullRebuild,
        )
    }

    fun enqueueDocumentsSync(
        context: Context,
        forceFullRebuild: Boolean = false,
    ) {
        val data = Data.Builder()
            .putString(BackgroundIndexWorker.KEY_MODE, BackgroundIndexWorker.MODE_DOCUMENTS)
            .putBoolean(BackgroundIndexWorker.KEY_FORCE_FULL, forceFullRebuild)
            .putBoolean(BackgroundIndexWorker.KEY_IS_PERIODIC, false)
            .build()
        enqueueManualWork(
            context = context,
            uniqueWorkName = BackgroundIndexWorker.WORK_NAME_DOCUMENTS,
            data = data,
            replace = forceFullRebuild,
        )
    }

    fun enqueueDomainRebuild(context: Context, domainId: String) {
        val data = Data.Builder()
            .putString(BackgroundIndexWorker.KEY_MODE, BackgroundIndexWorker.MODE_DOMAIN)
            .putString(BackgroundIndexWorker.KEY_DOMAIN_ID, domainId)
            .putBoolean(BackgroundIndexWorker.KEY_FORCE_FULL, true)
            .putBoolean(BackgroundIndexWorker.KEY_IS_PERIODIC, false)
            .build()
        enqueueManualWork(
            context = context,
            uniqueWorkName = "${BackgroundIndexWorker.WORK_NAME_DOMAIN_PREFIX}$domainId",
            data = data,
            replace = true,
        )
    }

    fun cancelActiveSyncs(context: Context) {
        val appContext = context.applicationContext
        WorkManager.getInstance(appContext).cancelAllWorkByTag(BackgroundIndexWorker.TAG_MANUAL_SYNC)
        val current = IndexProgressBus.progress.value
        for ((domain, state) in current) {
            if (state.active) {
                IndexProgressBus.finish(domain, state.processed, state.total, "Cancelled")
            }
        }
        IndexNotificationManager.cancelProgressNotification(appContext)
    }

    private fun enqueueManualWork(
        context: Context,
        uniqueWorkName: String,
        data: Data,
        replace: Boolean,
    ) {
        val appContext = context.applicationContext
        IndexNotificationManager.attach(appContext)
        val request = OneTimeWorkRequestBuilder<BackgroundIndexWorker>()
            .setInputData(data)
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .addTag(BackgroundIndexWorker.TAG_MANUAL_SYNC)
            .build()
        WorkManager.getInstance(appContext).enqueueUniqueWork(
            uniqueWorkName,
            if (replace) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP,
            request,
        )
    }
}

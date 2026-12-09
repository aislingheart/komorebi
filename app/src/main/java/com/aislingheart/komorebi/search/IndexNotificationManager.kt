/*
 * License: MIT License
 *
 * Feature Module: Search Engine
 * File: IndexNotificationManager.kt
 * Description: Live indexing progress notifications & WorkManager ForegroundInfo builder
 *              driven by IndexProgressBus.
 */

package com.aislingheart.komorebi.search

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.ForegroundInfo
import androidx.work.WorkManager
import com.aislingheart.komorebi.R
import com.aislingheart.komorebi.data.repository.SettingsRepository
import com.aislingheart.komorebi.ui.activities.IndexControlActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

data class IndexNotificationContent(
    val title: String,
    val text: String,
    val max: Int,
    val progress: Int,
    val indeterminate: Boolean,
)

object IndexNotificationManager {
    const val CHANNEL_ID = "komorebi_indexing_progress"
    const val NOTIFICATION_ID_PROGRESS = 1042
    const val NOTIFICATION_ID_COMPLETE = 1043

    internal const val UPDATE_THROTTLE_MS = 400L

    private val attached = AtomicBoolean(false)
    private val observerScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val activeWorkId = AtomicReference<UUID?>(null)

    @Volatile
    private var lastDomainId: String? = null

    @Volatile
    private var lastPercent: Int = -1

    @Volatile
    private var lastPostedAtMs: Long = 0L

    @Volatile
    private var progressNotificationVisible: Boolean = false

    fun setActiveWorkId(workId: UUID?) {
        activeWorkId.set(workId)
    }

    fun clearActiveWorkId(workId: UUID) {
        activeWorkId.compareAndSet(workId, null)
    }

    fun canPostNotifications(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED

    fun createNotificationChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                ?: return
            if (manager.getNotificationChannel(CHANNEL_ID) != null) return
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Search Indexing",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "Live progress notifications for file, document, and photo background indexing"
                setShowBadge(false)
            }
            manager.createNotificationChannel(channel)
        }
    }

    internal fun formatDomainTitle(domainId: String): String = when (domainId) {
        IndexProgressBus.DOMAIN_PHOTOS -> "Indexing Photos"
        IndexProgressBus.DOMAIN_DOCUMENTS -> "Indexing Documents"
        IndexProgressBus.DOMAIN_FILES -> "Indexing Files & Media"
        else -> "Indexing Search Data"
    }

    internal fun formatProgressContent(progress: DomainIndexProgress): IndexNotificationContent {
        val title = formatDomainTitle(progress.domainId)
        return if (progress.total > 0) {
            val tail = progress.statusText.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
            IndexNotificationContent(
                title = title,
                text = "${progress.processed} / ${progress.total} (${progress.percent}%)$tail",
                max = 100,
                progress = progress.percent,
                indeterminate = false,
            )
        } else {
            IndexNotificationContent(
                title = title,
                text = progress.statusText.ifBlank { "Scanning device…" },
                max = 0,
                progress = 0,
                indeterminate = true,
            )
        }
    }

    internal fun shouldDispatchUpdate(
        lastDomainId: String?,
        lastPercent: Int,
        lastPostedAtMs: Long,
        current: DomainIndexProgress,
        nowMs: Long,
        minIntervalMs: Long = UPDATE_THROTTLE_MS,
    ): Boolean {
        if (lastDomainId != current.domainId) return true
        if (current.total > 0 && current.percent == 100 && lastPercent != 100) return true
        return (nowMs - lastPostedAtMs) >= minIntervalMs
    }

    private fun buildContentPendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, IndexControlActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        return PendingIntent.getActivity(
            context,
            NOTIFICATION_ID_PROGRESS,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    fun buildProgressNotification(
        context: Context,
        title: String,
        text: String,
        max: Int = 0,
        progress: Int = 0,
        indeterminate: Boolean = true,
        cancelWorkId: UUID? = activeWorkId.get(),
    ): Notification {
        createNotificationChannel(context)
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_name)
            .setContentTitle(title)
            .setContentText(text)
            .setProgress(max, progress, indeterminate)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setContentIntent(buildContentPendingIntent(context))

        if (cancelWorkId != null) {
            val cancelIntent = WorkManager.getInstance(context.applicationContext)
                .createCancelPendingIntent(cancelWorkId)
            builder.addAction(
                R.drawable.rounded_close_24,
                "Cancel",
                cancelIntent,
            )
        }
        return builder.build()
    }

    fun buildForegroundInfo(
        context: Context,
        workId: UUID,
        title: String,
        text: String,
    ): ForegroundInfo {
        val notification = buildProgressNotification(
            context = context,
            title = title,
            text = text,
            indeterminate = true,
            cancelWorkId = workId,
        )
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(
                NOTIFICATION_ID_PROGRESS,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        } else {
            ForegroundInfo(NOTIFICATION_ID_PROGRESS, notification)
        }
    }

    fun attach(context: Context) {
        if (!attached.compareAndSet(false, true)) return
        val appContext = context.applicationContext
        createNotificationChannel(appContext)
        observerScope.launch {
            IndexProgressBus.progress.collect { map ->
                val activeDomain = map.values
                    .filter { it.active }
                    .maxByOrNull { it.updatedAtMs }

                if (activeDomain == null) {
                    if (progressNotificationVisible) {
                        cancelProgressNotification(appContext)
                    }
                    lastDomainId = null
                    lastPercent = -1
                    return@collect
                }

                val notificationsEnabled = SettingsRepository(appContext).isIndexNotificationsEnabled()
                if (!notificationsEnabled || !canPostNotifications(appContext)) {
                    if (progressNotificationVisible && activeWorkId.get() == null) {
                        cancelProgressNotification(appContext)
                    }
                    return@collect
                }

                val nowMs = System.currentTimeMillis()
                if (!shouldDispatchUpdate(lastDomainId, lastPercent, lastPostedAtMs, activeDomain, nowMs)) {
                    return@collect
                }

                val content = formatProgressContent(activeDomain)
                val notification = buildProgressNotification(
                    context = appContext,
                    title = content.title,
                    text = content.text,
                    max = content.max,
                    progress = content.progress,
                    indeterminate = content.indeterminate,
                    cancelWorkId = activeWorkId.get(),
                )
                postSafely(appContext, NOTIFICATION_ID_PROGRESS, notification)
                progressNotificationVisible = true
                lastDomainId = activeDomain.domainId
                lastPercent = if (activeDomain.total > 0) activeDomain.percent else -1
                lastPostedAtMs = nowMs
            }
        }
    }

    fun showCompletionNotification(
        context: Context,
        title: String,
        summaryText: String,
    ) {
        val appContext = context.applicationContext
        cancelProgressNotification(appContext)
        if (!SettingsRepository(appContext).isIndexNotificationsEnabled()) return
        if (!canPostNotifications(appContext)) return
        createNotificationChannel(appContext)

        val notification = NotificationCompat.Builder(appContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_name)
            .setContentTitle(title)
            .setContentText(summaryText)
            .setAutoCancel(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(buildContentPendingIntent(appContext))
            .build()

        postSafely(appContext, NOTIFICATION_ID_COMPLETE, notification)
    }

    fun cancelProgressNotification(context: Context) {
        progressNotificationVisible = false
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return
        runCatching { manager.cancel(NOTIFICATION_ID_PROGRESS) }
    }

    private fun postSafely(context: Context, id: Int, notification: Notification) {
        if (!canPostNotifications(context)) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return
        runCatching { manager.notify(id, notification) }
    }
}

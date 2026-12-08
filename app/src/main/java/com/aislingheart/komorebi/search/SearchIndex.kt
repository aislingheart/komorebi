/*
 * Copyright (c) 2026 sameerasw.com
 * License: MIT License
 *
 * Feature Module: Search Engine
 * File: SearchIndex.kt
 * Description: Decoupled, stale-while-revalidate per-domain universal search index manager
 *              with ContentObserver delta-sync, lazy-icon launchable apps, cached entity routes,
 *              query latency telemetry, and Index Control Center health APIs.
 */

package com.aislingheart.komorebi.search

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.CalendarContract
import android.provider.ContactsContract
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import com.aislingheart.komorebi.data.local.KomorebiDatabase
import com.aislingheart.komorebi.data.repository.SettingsRepository
import com.aislingheart.komorebi.domain.model.NotificationApp
import com.aislingheart.komorebi.domain.model.PixelSearchResultItem
import com.aislingheart.komorebi.domain.model.SearchableItem
import com.aislingheart.komorebi.domain.registry.SearchRegistry
import com.aislingheart.komorebi.search.semantic.PhotoIndexWorker
import com.aislingheart.komorebi.search.semantic.PhotoSemanticEngine
import com.aislingheart.komorebi.utils.AppUtil
import com.aislingheart.komorebi.utils.ContactsSearchUtil
import com.aislingheart.komorebi.utils.FileSearchUtil
import com.aislingheart.komorebi.utils.PermissionUtils
import com.aislingheart.komorebi.utils.SystemSettingsSearchUtil
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

typealias IndexedAppEntry = com.aislingheart.komorebi.utils.IndexedAppEntry

data class IndexedPlaceRoute(
    val id: String,
    val label: String,
    val address: String,
    val sourceLabel: String,
    val typeTag: String,
)

data class DomainHealth(
    val id: String,
    val title: String,
    val itemCount: Int,
    val lastSyncedMs: Long,
    val lastDurationMs: Long,
    val status: String,
)

data class IndexHealthSummary(
    val domains: List<DomainHealth>,
    val averageQueryLatencyMs: Long,
    val databaseSizeBytes: Long,
    val lastDeltaSyncMs: Long,
    val totalIndexedItems: Int,
)

object SearchIndex {

    const val DOMAIN_APPS = "apps"
    const val DOMAIN_CONTACTS = "contacts"
    const val DOMAIN_FILES = "files"
    const val DOMAIN_SETTINGS = "settings"
    const val DOMAIN_SYSTEM_SETTINGS = "system_settings"
    const val DOMAIN_SHORTCUTS = "shortcuts"
    const val DOMAIN_APP_FUNCTIONS = "app_functions"
    const val DOMAIN_PROVIDERS = "providers"
    const val DOMAIN_ENTITY_ROUTES = "entity_routes"
    const val DOMAIN_PHOTOS = "photos"
    const val DOMAIN_DOCUMENTS = "documents"

    data class Snapshot(
        val apps: List<NotificationApp>,
        val contacts: List<PixelSearchResultItem.ContactItem>,
        val files: FileSearchUtil.FileIndex,
        val settings: List<SearchableItem>,
        val systemSettings: List<PixelSearchResultItem.SystemSettingItem>,
        val shortcuts: List<DiscoveredShortcut>,
        val appFunctions: List<AppFunctionItem>,
        val providers: List<SearchProvider>,
        val includeUnsupportedFeatures: Boolean,
        val includeLegacyFeatures: Boolean,
        val hadContactsPermission: Boolean,
        val hadMediaPermission: Boolean,
        val hadStoragePermission: Boolean,
        val builtAtMs: Long,
    ) {
        constructor(
            apps: List<NotificationApp>,
            contacts: List<PixelSearchResultItem.ContactItem>,
            files: FileSearchUtil.FileIndex,
            settings: List<SearchableItem>,
            systemSettings: List<PixelSearchResultItem.SystemSettingItem>,
            shortcuts: List<DiscoveredShortcut>,
            appFunctions: List<AppFunctionItem>,
            providers: List<SearchProvider>,
            includeUnsupportedFeatures: Boolean,
            includeLegacyFeatures: Boolean,
            hadContactsPermission: Boolean,
            hadFilesPermission: Boolean,
            builtAtMs: Long,
        ) : this(
            apps = apps,
            contacts = contacts,
            files = files,
            settings = settings,
            systemSettings = systemSettings,
            shortcuts = shortcuts,
            appFunctions = appFunctions,
            providers = providers,
            includeUnsupportedFeatures = includeUnsupportedFeatures,
            includeLegacyFeatures = includeLegacyFeatures,
            hadContactsPermission = hadContactsPermission,
            hadMediaPermission = hadFilesPermission,
            hadStoragePermission = hadFilesPermission,
            builtAtMs = builtAtMs,
        )

        val hadFilesPermission: Boolean
            get() = hadMediaPermission || hadStoragePermission

        fun isFresh(
            now: Long,
            unsupported: Boolean,
            legacy: Boolean,
            contactsPerm: Boolean,
            mediaPerm: Boolean,
            storagePerm: Boolean,
        ): Boolean =
            now - builtAtMs <= TTL_MS &&
                includeUnsupportedFeatures == unsupported &&
                includeLegacyFeatures == legacy &&
                hadContactsPermission == contactsPerm &&
                hadMediaPermission == mediaPerm &&
                hadStoragePermission == storagePerm

        fun isFresh(
            now: Long,
            unsupported: Boolean,
            legacy: Boolean,
            contactsPerm: Boolean,
            filesPerm: Boolean,
        ): Boolean =
            isFresh(
                now = now,
                unsupported = unsupported,
                legacy = legacy,
                contactsPerm = contactsPerm,
                mediaPerm = filesPerm,
                storagePerm = filesPerm,
            )
    }

    private class DomainState<T>(
        val id: String,
        val title: String,
        initial: T,
    ) {
        val mutex = Mutex()
        @Volatile var data: T = initial
        @Volatile var lastUpdatedMs: Long = 0L
        @Volatile var itemCount: Int = 0
        @Volatile var lastBuildDurationMs: Long = 0L
        @Volatile var isRefreshing: Boolean = false
        @Volatile var dirty: Boolean = true

        fun statusLabel(enabled: Boolean = true): String = when {
            isRefreshing -> "Indexing"
            !enabled -> "Disabled"
            lastUpdatedMs > 0L && !dirty -> "Ready"
            lastUpdatedMs > 0L && dirty -> "Stale"
            else -> "Idle"
        }
    }

    private const val TTL_MS = 5 * 60_000L
    private const val ROUTES_TTL_MS = 10 * 60_000L
    private const val LATENCY_WINDOW_SIZE = 32

    private val indexScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val buildMutex = Mutex()
    private val observerLock = Any()

    // Independent per-domain state holders
    private val indexedAppsState = DomainState<List<IndexedAppEntry>>(DOMAIN_APPS, "Launchable Apps", emptyList())
    private val fullAppsState = DomainState<List<NotificationApp>>("apps_legacy", "Installed Apps", emptyList())
    private val contactsState = DomainState<List<PixelSearchResultItem.ContactItem>>(DOMAIN_CONTACTS, "Contacts", emptyList())
    private val filesState = DomainState<FileSearchUtil.FileIndex>(DOMAIN_FILES, "Files & Media FTS4", FileSearchUtil.FileIndex())
    private val settingsState = DomainState<List<SearchableItem>>(DOMAIN_SETTINGS, "Komorebi Settings", emptyList())
    private val systemSettingsState = DomainState<List<PixelSearchResultItem.SystemSettingItem>>(DOMAIN_SYSTEM_SETTINGS, "System Settings", emptyList())
    private val shortcutsState = DomainState<List<DiscoveredShortcut>>(DOMAIN_SHORTCUTS, "App Shortcuts", emptyList())
    private val appFunctionsState = DomainState<List<AppFunctionItem>>(DOMAIN_APP_FUNCTIONS, "App Functions", emptyList())
    private val providersState = DomainState<List<SearchProvider>>(DOMAIN_PROVIDERS, "Search Providers", emptyList())
    private val entityRoutesState = DomainState<List<IndexedPlaceRoute>>(DOMAIN_ENTITY_ROUTES, "Places & Routes", emptyList())

    @Volatile private var snapshot: Snapshot? = null
    @Volatile private var receiverRegistered = false
    @Volatile private var observersRegistered = false
    @Volatile private var lastDeltaSyncMs: Long = 0L
    @Volatile private var lastPhotosSyncedMs: Long = 0L
    @Volatile private var lastPhotosDurationMs: Long = 0L
    @Volatile private var photosRefreshing: Boolean = false
    @Volatile private var lastDocsSyncedMs: Long = 0L
    @Volatile private var lastDocsDurationMs: Long = 0L
    @Volatile private var docsRefreshing: Boolean = false

    @Volatile private var packageRefreshJob: Job? = null
    @Volatile private var contactsRefreshJob: Job? = null
    @Volatile private var filesRefreshJob: Job? = null
    @Volatile private var backgroundSnapshotJob: Job? = null

    @Volatile private var lastSettingsUnsupported: Boolean = false
    @Volatile private var lastSettingsLegacy: Boolean = false

    // Rolling query latency tracker
    private val latencyLock = Any()
    private val latencySamples = LongArray(LATENCY_WINDOW_SIZE)
    private var latencyCursor = 0
    private var latencyCount = 0

    val indexedApps: List<IndexedAppEntry>
        get() = indexedAppsState.data

    fun recordQueryLatencyMs(ms: Long) {
        val clamped = ms.coerceAtLeast(0L)
        synchronized(latencyLock) {
            latencySamples[latencyCursor] = clamped
            latencyCursor = (latencyCursor + 1) % LATENCY_WINDOW_SIZE
            if (latencyCount < LATENCY_WINDOW_SIZE) latencyCount++
        }
    }

    fun averageQueryLatencyMs(): Long = synchronized(latencyLock) {
        if (latencyCount == 0) return@synchronized 0L
        var sum = 0L
        for (i in 0 until latencyCount) {
            sum += latencySamples[i]
        }
        sum / latencyCount
    }

    fun resetLatencySamples() {
        synchronized(latencyLock) {
            latencySamples.fill(0L)
            latencyCursor = 0
            latencyCount = 0
        }
    }

    private val packageReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val changedPkg = intent?.data?.schemeSpecificPart
            onPackageChanged(context?.applicationContext, changedPkg)
        }
    }

    private fun onPackageChanged(appContext: Context?, packageName: String?) {
        // Stale-while-revalidate: NEVER clear existing data; mark ONLY package-sensitive domains dirty
        indexedAppsState.dirty = true
        fullAppsState.dirty = true
        shortcutsState.dirty = true
        appFunctionsState.dirty = true
        providersState.dirty = true

        NavigationApps.invalidateCache()
        AppUtil.invalidateIconCache(packageName)
        SearchProviderDiscovery.invalidateCaches()

        if (appContext != null) {
            packageRefreshJob?.cancel()
            packageRefreshJob = indexScope.launch {
                delay(400L)
                refreshIndexedApps(appContext, force = true)
                refreshProviders(appContext, force = true)
                refreshShortcuts(appContext, force = true)
                refreshAppFunctions(appContext, force = true)
                if (fullAppsState.lastUpdatedMs > 0L) {
                    refreshFullApps(appContext, force = true)
                }
                rebuildSnapshotFromDomains(appContext)
            }
        }
    }

    /**
     * Non-blocking IO warmup prioritizing fast domains first:
     * apps -> settings -> providers & routes -> contacts -> files delta sync -> shortcuts.
     */
    fun prewarm(context: Context) {
        val appContext = context.applicationContext
        ensureInvalidationReceiver(appContext)
        ensureContentObservers(appContext)
        indexScope.launch {
            runCatching { ensureApps(appContext) }
            runCatching {
                val repo = SettingsRepository(appContext)
                val unsupported = repo.getBoolean(SettingsRepository.KEY_ENABLE_UNSUPPORTED_FEATURES, false)
                val legacy = repo.getBoolean(SettingsRepository.KEY_SHOW_LEGACY_FEATURES, false)
                refreshSettings(appContext, unsupported, legacy, force = false)
                refreshSystemSettings(appContext, force = false)
            }
            runCatching { refreshProviders(appContext, force = false) }
            runCatching { getCachedRoutes(appContext) }
            if (hasContactsPermission(appContext)) {
                runCatching { refreshContacts(appContext, force = false) }
            }
            if (hasMediaPermission(appContext) || hasStoragePermission(appContext)) {
                runCatching { syncFilesDeltaInternal(appContext, forceFullRebuild = false) }
            }
            runCatching { refreshShortcuts(appContext, force = false) }
            runCatching { refreshAppFunctions(appContext, force = false) }
            lastDeltaSyncMs = System.currentTimeMillis()
        }
    }

    /**
     * Non-blocking accessor for launchable apps (returns immediately with cached data and
     * triggers a background refresh if empty or dirty).
     */
    fun getIndexedApps(context: Context): List<IndexedAppEntry> {
        val appContext = context.applicationContext
        ensureInvalidationReceiver(appContext)
        val current = indexedAppsState.data
        if (current.isEmpty() || indexedAppsState.dirty) {
            indexScope.launch {
                runCatching { refreshIndexedApps(appContext, force = indexedAppsState.dirty) }
            }
        }
        return current
    }

    /**
     * Fast launchable-app suspend accessor (<2ms when warm; never waits for files/contacts/shortcuts
     * and never decodes app icons into Bitmaps).
     */
    suspend fun ensureApps(context: Context): List<IndexedAppEntry> = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        ensureInvalidationReceiver(appContext)
        val current = indexedAppsState.data
        if (current.isNotEmpty()) {
            if (indexedAppsState.dirty) {
                indexScope.launch {
                    runCatching { refreshIndexedApps(appContext, force = true) }
                }
            }
            return@withContext current
        }
        refreshIndexedApps(appContext, force = false)
    }

    /**
     * Returns cached Saved Places + Contacts Postal Addresses + Upcoming Calendar Locations so
     * per-keystroke entity resolution never hits Contacts/Calendar ContentResolver IPC.
     */
    suspend fun getCachedRoutes(context: Context): List<IndexedPlaceRoute> = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        ensureContentObservers(appContext)
        val now = System.currentTimeMillis()
        val stale = entityRoutesState.dirty || (now - entityRoutesState.lastUpdatedMs > ROUTES_TTL_MS)
        if (entityRoutesState.lastUpdatedMs > 0L) {
            if (stale) {
                indexScope.launch {
                    runCatching { refreshEntityRoutes(appContext, force = true) }
                }
            }
            return@withContext entityRoutesState.data
        }
        refreshEntityRoutes(appContext, force = false)
    }

    suspend fun get(
        context: Context,
        includeUnsupportedFeatures: Boolean,
        includeLegacyFeatures: Boolean,
    ): Snapshot = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        ensureInvalidationReceiver(appContext)
        ensureContentObservers(appContext)
        val contactsPerm = hasContactsPermission(appContext)
        val mediaPerm = hasMediaPermission(appContext)
        val storagePerm = hasStoragePermission(appContext)
        val now = System.currentTimeMillis()

        val existing = snapshot
        if (existing != null) {
            val flagsAndPermsMatch =
                existing.includeUnsupportedFeatures == includeUnsupportedFeatures &&
                    existing.includeLegacyFeatures == includeLegacyFeatures &&
                    existing.hadContactsPermission == contactsPerm &&
                    existing.hadMediaPermission == mediaPerm &&
                    existing.hadStoragePermission == storagePerm

            if (flagsAndPermsMatch) {
                val isFresh = existing.isFresh(
                    now,
                    includeUnsupportedFeatures,
                    includeLegacyFeatures,
                    contactsPerm,
                    mediaPerm,
                    storagePerm,
                ) && !anyCoreDomainDirty()

                if (!isFresh) {
                    // Stale-while-revalidate: trigger background refresh and serve existing immediately
                    scheduleBackgroundSnapshotRefresh(
                        appContext = appContext,
                        includeUnsupportedFeatures = includeUnsupportedFeatures,
                        includeLegacyFeatures = includeLegacyFeatures,
                        contactsPerm = contactsPerm,
                        mediaPerm = mediaPerm,
                        storagePerm = storagePerm,
                    )
                }
                return@withContext existing
            }
        }

        buildMutex.withLock {
            val recheckedNow = System.currentTimeMillis()
            val recheckedContactsPerm = hasContactsPermission(appContext)
            val recheckedMediaPerm = hasMediaPermission(appContext)
            val recheckedStoragePerm = hasStoragePermission(appContext)
            snapshot?.let { current ->
                if (current.isFresh(
                        recheckedNow,
                        includeUnsupportedFeatures,
                        includeLegacyFeatures,
                        recheckedContactsPerm,
                        recheckedMediaPerm,
                        recheckedStoragePerm,
                    ) && !anyCoreDomainDirty()
                ) {
                    return@withContext current
                }
            }
            val built = build(
                context = appContext,
                includeUnsupportedFeatures = includeUnsupportedFeatures,
                includeLegacyFeatures = includeLegacyFeatures,
                contactsPerm = recheckedContactsPerm,
                mediaPerm = recheckedMediaPerm,
                storagePerm = recheckedStoragePerm,
                builtAtMs = recheckedNow,
            )
            snapshot = built
            built
        }
    }

    /**
     * Stale-while-revalidate invalidation: marks domains dirty and clears auxiliary caches
     * WITHOUT nulling out existing cached data so searches continue serving results immediately.
     */
    fun invalidate() {
        indexedAppsState.dirty = true
        fullAppsState.dirty = true
        contactsState.dirty = true
        filesState.dirty = true
        settingsState.dirty = true
        systemSettingsState.dirty = true
        shortcutsState.dirty = true
        appFunctionsState.dirty = true
        providersState.dirty = true
        entityRoutesState.dirty = true

        SearchProviderDiscovery.invalidateCaches()
        NavigationApps.invalidateCache()
        AppUtil.invalidateIconCache()
    }

    fun peek(): Snapshot? = snapshot

    suspend fun getIndexHealth(context: Context): IndexHealthSummary = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        val db = KomorebiDatabase.getInstance(appContext)
        val ftsFileCount = runCatching { db.fileDao().countAll() }.getOrDefault(filesState.itemCount)
        val docCount = runCatching { db.documentDao().count() }.getOrDefault(0)
        val photoCount = runCatching { PhotoSemanticEngine.getIndexedCount(appContext) }.getOrDefault(0)
        val docContentEnabled = SettingsRepository(appContext)
            .getBoolean(SettingsRepository.KEY_INDEX_DOC_CONTENT_ENABLED, false)

        val domains = listOf(
            DomainHealth(
                id = DOMAIN_APPS,
                title = "Launchable Apps",
                itemCount = maxOf(indexedAppsState.itemCount, fullAppsState.itemCount),
                lastSyncedMs = maxOf(indexedAppsState.lastUpdatedMs, fullAppsState.lastUpdatedMs),
                lastDurationMs = indexedAppsState.lastBuildDurationMs,
                status = indexedAppsState.statusLabel(),
            ),
            DomainHealth(
                id = DOMAIN_CONTACTS,
                title = "Contacts",
                itemCount = contactsState.itemCount,
                lastSyncedMs = contactsState.lastUpdatedMs,
                lastDurationMs = contactsState.lastBuildDurationMs,
                status = contactsState.statusLabel(enabled = hasContactsPermission(appContext)),
            ),
            DomainHealth(
                id = DOMAIN_FILES,
                title = "Files & Media FTS4",
                itemCount = ftsFileCount,
                lastSyncedMs = filesState.lastUpdatedMs,
                lastDurationMs = filesState.lastBuildDurationMs,
                status = when {
                    filesState.isRefreshing -> "Indexing"
                    !hasMediaPermission(appContext) && !hasStoragePermission(appContext) -> "Permission needed"
                    ftsFileCount > 0 -> "Ready"
                    filesState.lastUpdatedMs > 0L -> "Ready"
                    else -> "Idle"
                },
            ),
            DomainHealth(
                id = DOMAIN_SHORTCUTS,
                title = "App Shortcuts",
                itemCount = shortcutsState.itemCount,
                lastSyncedMs = shortcutsState.lastUpdatedMs,
                lastDurationMs = shortcutsState.lastBuildDurationMs,
                status = shortcutsState.statusLabel(),
            ),
            DomainHealth(
                id = DOMAIN_PHOTOS,
                title = "Semantic Photos",
                itemCount = photoCount,
                lastSyncedMs = lastPhotosSyncedMs,
                lastDurationMs = lastPhotosDurationMs,
                status = when {
                    photosRefreshing -> "Indexing"
                    photoCount > 0 -> "Ready"
                    else -> "Idle"
                },
            ),
            DomainHealth(
                id = DOMAIN_DOCUMENTS,
                title = "Document Contents",
                itemCount = docCount,
                lastSyncedMs = lastDocsSyncedMs,
                lastDurationMs = lastDocsDurationMs,
                status = when {
                    docsRefreshing -> "Indexing"
                    !docContentEnabled -> "Opt-in off"
                    docCount > 0 || lastDocsSyncedMs > 0L -> "Ready"
                    else -> "Idle"
                },
            ),
        )

        IndexHealthSummary(
            domains = domains,
            averageQueryLatencyMs = averageQueryLatencyMs(),
            databaseSizeBytes = runCatching { KomorebiDatabase.databaseSizeBytes(appContext) }.getOrDefault(0L),
            lastDeltaSyncMs = lastDeltaSyncMs,
            totalIndexedItems = domains.sumOf { it.itemCount },
        )
    }

    suspend fun rebuildDomain(context: Context, domainId: String) = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        when (domainId) {
            DOMAIN_APPS -> {
                AppUtil.invalidateIconCache()
                NavigationApps.invalidateCache()
                refreshIndexedApps(appContext, force = true)
                if (fullAppsState.lastUpdatedMs > 0L) {
                    refreshFullApps(appContext, force = true)
                }
            }
            DOMAIN_CONTACTS -> {
                refreshContacts(appContext, force = true)
                refreshEntityRoutes(appContext, force = true)
            }
            DOMAIN_FILES -> {
                syncFilesDeltaInternal(appContext, forceFullRebuild = true)
                if (snapshot != null && (hasMediaPermission(appContext) || hasStoragePermission(appContext))) {
                    refreshInMemoryFiles(appContext, force = true)
                }
            }
            DOMAIN_SETTINGS -> {
                val repo = SettingsRepository(appContext)
                val unsupported = repo.getBoolean(SettingsRepository.KEY_ENABLE_UNSUPPORTED_FEATURES, false)
                val legacy = repo.getBoolean(SettingsRepository.KEY_SHOW_LEGACY_FEATURES, false)
                refreshSettings(appContext, unsupported, legacy, force = true)
            }
            DOMAIN_SYSTEM_SETTINGS -> {
                refreshSystemSettings(appContext, force = true)
            }
            DOMAIN_SHORTCUTS -> {
                SearchProviderDiscovery.invalidateCaches()
                refreshShortcuts(appContext, force = true)
            }
            DOMAIN_APP_FUNCTIONS -> {
                SearchProviderDiscovery.invalidateCaches()
                refreshAppFunctions(appContext, force = true)
            }
            DOMAIN_PROVIDERS -> {
                SearchProviderDiscovery.invalidateCaches()
                refreshProviders(appContext, force = true)
            }
            DOMAIN_ENTITY_ROUTES -> {
                refreshEntityRoutes(appContext, force = true)
            }
            DOMAIN_PHOTOS -> {
                photosRefreshing = true
                val start = System.currentTimeMillis()
                try {
                    PhotoSemanticEngine.clearIndex(appContext)
                    PhotoSemanticEngine.indexBatch(appContext, maxToIndex = 120)
                    PhotoIndexWorker.enqueue(appContext)
                    PhotoIndexWorker.schedulePeriodic(appContext)
                    lastPhotosSyncedMs = System.currentTimeMillis()
                    lastPhotosDurationMs = lastPhotosSyncedMs - start
                } finally {
                    photosRefreshing = false
                }
            }
            DOMAIN_DOCUMENTS -> {
                docsRefreshing = true
                val start = System.currentTimeMillis()
                try {
                    DocumentContentIndexer.syncDocuments(appContext, forceFullRebuild = true)
                    lastDocsSyncedMs = System.currentTimeMillis()
                    lastDocsDurationMs = lastDocsSyncedMs - start
                } finally {
                    docsRefreshing = false
                }
            }
        }
        lastDeltaSyncMs = System.currentTimeMillis()
        rebuildSnapshotFromDomains(appContext)
    }

    suspend fun deltaSyncAll(context: Context) = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        ensureInvalidationReceiver(appContext)
        ensureContentObservers(appContext)
        coroutineScope {
            val appsJob = async { runCatching { refreshIndexedApps(appContext, force = true) } }
            val contactsJob = async {
                if (hasContactsPermission(appContext)) {
                    runCatching { refreshContacts(appContext, force = true) }
                }
            }
            val filesJob = async {
                if (hasMediaPermission(appContext) || hasStoragePermission(appContext)) {
                    runCatching { syncFilesDeltaInternal(appContext, forceFullRebuild = false) }
                }
            }
            val shortcutsJob = async { runCatching { refreshShortcuts(appContext, force = true) } }
            val routesJob = async { runCatching { refreshEntityRoutes(appContext, force = true) } }
            val docsJob = async {
                val docEnabled = SettingsRepository(appContext)
                    .getBoolean(SettingsRepository.KEY_INDEX_DOC_CONTENT_ENABLED, false)
                if (docEnabled) {
                    docsRefreshing = true
                    val start = System.currentTimeMillis()
                    try {
                        runCatching { DocumentContentIndexer.syncDocuments(appContext, forceFullRebuild = false) }
                        lastDocsSyncedMs = System.currentTimeMillis()
                        lastDocsDurationMs = lastDocsSyncedMs - start
                    } finally {
                        docsRefreshing = false
                    }
                }
            }
            appsJob.await()
            contactsJob.await()
            filesJob.await()
            shortcutsJob.await()
            routesJob.await()
            docsJob.await()
        }
        lastDeltaSyncMs = System.currentTimeMillis()
        rebuildSnapshotFromDomains(appContext)
    }

    private fun anyCoreDomainDirty(): Boolean =
        indexedAppsState.dirty ||
            fullAppsState.dirty ||
            contactsState.dirty ||
            filesState.dirty ||
            settingsState.dirty ||
            systemSettingsState.dirty ||
            shortcutsState.dirty ||
            appFunctionsState.dirty ||
            providersState.dirty

    private fun scheduleBackgroundSnapshotRefresh(
        appContext: Context,
        includeUnsupportedFeatures: Boolean,
        includeLegacyFeatures: Boolean,
        contactsPerm: Boolean,
        mediaPerm: Boolean,
        storagePerm: Boolean,
    ) {
        if (backgroundSnapshotJob?.isActive == true) return
        backgroundSnapshotJob = indexScope.launch {
            buildMutex.withLock {
                val now = System.currentTimeMillis()
                val rebuilt = build(
                    context = appContext,
                    includeUnsupportedFeatures = includeUnsupportedFeatures,
                    includeLegacyFeatures = includeLegacyFeatures,
                    contactsPerm = contactsPerm,
                    mediaPerm = mediaPerm,
                    storagePerm = storagePerm,
                    builtAtMs = now,
                )
                snapshot = rebuilt
            }
        }
    }

    private fun rebuildSnapshotFromDomains(appContext: Context) {
        val current = snapshot ?: return
        snapshot = current.copy(
            apps = if (fullAppsState.data.isNotEmpty()) fullAppsState.data else current.apps,
            contacts = contactsState.data,
            files = if (filesState.data.mediaItems.isNotEmpty() || filesState.data.documentItems.isNotEmpty()) {
                filesState.data
            } else {
                current.files
            },
            settings = if (settingsState.data.isNotEmpty()) settingsState.data else current.settings,
            systemSettings = if (systemSettingsState.data.isNotEmpty()) systemSettingsState.data else current.systemSettings,
            shortcuts = shortcutsState.data,
            appFunctions = appFunctionsState.data,
            providers = if (providersState.data.isNotEmpty()) providersState.data else current.providers,
            hadContactsPermission = hasContactsPermission(appContext),
            hadMediaPermission = hasMediaPermission(appContext),
            hadStoragePermission = hasStoragePermission(appContext),
            builtAtMs = System.currentTimeMillis(),
        )
    }

    private suspend fun refreshIndexedApps(context: Context, force: Boolean): List<IndexedAppEntry> =
        indexedAppsState.mutex.withLock {
            if (!force && !indexedAppsState.dirty && indexedAppsState.data.isNotEmpty()) {
                return@withLock indexedAppsState.data
            }
            indexedAppsState.isRefreshing = true
            val start = System.currentTimeMillis()
            try {
                val entries = AppUtil.getLaunchableAppEntries(context, includeSelf = true)
                indexedAppsState.data = entries
                indexedAppsState.itemCount = entries.size
                indexedAppsState.lastUpdatedMs = System.currentTimeMillis()
                indexedAppsState.lastBuildDurationMs = indexedAppsState.lastUpdatedMs - start
                indexedAppsState.dirty = false
                entries
            } finally {
                indexedAppsState.isRefreshing = false
            }
        }

    private suspend fun refreshFullApps(context: Context, force: Boolean): List<NotificationApp> =
        fullAppsState.mutex.withLock {
            if (!force && !fullAppsState.dirty && fullAppsState.data.isNotEmpty()) {
                return@withLock fullAppsState.data
            }
            fullAppsState.isRefreshing = true
            val start = System.currentTimeMillis()
            try {
                val apps = AppUtil.getInstalledApps(context, includeSelf = true)
                fullAppsState.data = apps
                fullAppsState.itemCount = apps.size
                fullAppsState.lastUpdatedMs = System.currentTimeMillis()
                fullAppsState.lastBuildDurationMs = fullAppsState.lastUpdatedMs - start
                fullAppsState.dirty = false
                apps
            } finally {
                fullAppsState.isRefreshing = false
            }
        }

    private suspend fun refreshContacts(context: Context, force: Boolean): List<PixelSearchResultItem.ContactItem> =
        contactsState.mutex.withLock {
            if (!hasContactsPermission(context)) {
                contactsState.data = emptyList()
                contactsState.itemCount = 0
                contactsState.dirty = false
                return@withLock emptyList()
            }
            if (!force && !contactsState.dirty && contactsState.lastUpdatedMs > 0L) {
                return@withLock contactsState.data
            }
            contactsState.isRefreshing = true
            val start = System.currentTimeMillis()
            try {
                val loaded = ContactsSearchUtil.loadAll(context)
                contactsState.data = loaded
                contactsState.itemCount = loaded.size
                contactsState.lastUpdatedMs = System.currentTimeMillis()
                contactsState.lastBuildDurationMs = contactsState.lastUpdatedMs - start
                contactsState.dirty = false
                loaded
            } finally {
                contactsState.isRefreshing = false
            }
        }

    private suspend fun syncFilesDeltaInternal(
        context: Context,
        forceFullRebuild: Boolean,
    ): FileSearchUtil.DeltaSyncStats =
        filesState.mutex.withLock {
            filesState.isRefreshing = true
            try {
                val stats = FileSearchUtil.syncMediaStoreDelta(context, forceFullRebuild = forceFullRebuild)
                filesState.itemCount = stats.totalIndexed
                filesState.lastUpdatedMs = System.currentTimeMillis()
                filesState.lastBuildDurationMs = stats.durationMs
                filesState.dirty = false
                stats
            } finally {
                filesState.isRefreshing = false
            }
        }

    private suspend fun refreshInMemoryFiles(context: Context, force: Boolean): FileSearchUtil.FileIndex =
        filesState.mutex.withLock {
            if (!hasMediaPermission(context) && !hasStoragePermission(context)) {
                filesState.data = FileSearchUtil.FileIndex()
                filesState.itemCount = 0
                filesState.dirty = false
                return@withLock filesState.data
            }
            if (!force && !filesState.dirty && filesState.lastUpdatedMs > 0L) {
                return@withLock filesState.data
            }
            filesState.isRefreshing = true
            val start = System.currentTimeMillis()
            try {
                val built = FileSearchUtil.buildFileIndex(context)
                filesState.data = built
                filesState.itemCount = built.mediaItems.size + built.documentItems.size
                filesState.lastUpdatedMs = System.currentTimeMillis()
                filesState.lastBuildDurationMs = filesState.lastUpdatedMs - start
                filesState.dirty = false
                built
            } finally {
                filesState.isRefreshing = false
            }
        }

    private suspend fun refreshSettings(
        context: Context,
        unsupported: Boolean,
        legacy: Boolean,
        force: Boolean,
    ): List<SearchableItem> =
        settingsState.mutex.withLock {
            val flagsChanged = unsupported != lastSettingsUnsupported || legacy != lastSettingsLegacy
            if (!force && !flagsChanged && !settingsState.dirty && settingsState.data.isNotEmpty()) {
                return@withLock settingsState.data
            }
            settingsState.isRefreshing = true
            val start = System.currentTimeMillis()
            try {
                val items = SearchRegistry.indexItems(context, unsupported, legacy)
                lastSettingsUnsupported = unsupported
                lastSettingsLegacy = legacy
                settingsState.data = items
                settingsState.itemCount = items.size
                settingsState.lastUpdatedMs = System.currentTimeMillis()
                settingsState.lastBuildDurationMs = settingsState.lastUpdatedMs - start
                settingsState.dirty = false
                items
            } finally {
                settingsState.isRefreshing = false
            }
        }

    private suspend fun refreshSystemSettings(
        context: Context,
        force: Boolean,
    ): List<PixelSearchResultItem.SystemSettingItem> =
        systemSettingsState.mutex.withLock {
            if (!force && !systemSettingsState.dirty && systemSettingsState.data.isNotEmpty()) {
                return@withLock systemSettingsState.data
            }
            systemSettingsState.isRefreshing = true
            val start = System.currentTimeMillis()
            try {
                val items = SystemSettingsSearchUtil.all(context)
                systemSettingsState.data = items
                systemSettingsState.itemCount = items.size
                systemSettingsState.lastUpdatedMs = System.currentTimeMillis()
                systemSettingsState.lastBuildDurationMs = systemSettingsState.lastUpdatedMs - start
                systemSettingsState.dirty = false
                items
            } finally {
                systemSettingsState.isRefreshing = false
            }
        }

    private suspend fun refreshShortcuts(context: Context, force: Boolean): List<DiscoveredShortcut> =
        shortcutsState.mutex.withLock {
            if (!force && !shortcutsState.dirty && shortcutsState.lastUpdatedMs > 0L) {
                return@withLock shortcutsState.data
            }
            shortcutsState.isRefreshing = true
            val start = System.currentTimeMillis()
            try {
                val items = SearchProviderDiscovery.getAllShortcuts(context)
                shortcutsState.data = items
                shortcutsState.itemCount = items.size
                shortcutsState.lastUpdatedMs = System.currentTimeMillis()
                shortcutsState.lastBuildDurationMs = shortcutsState.lastUpdatedMs - start
                shortcutsState.dirty = false
                items
            } finally {
                shortcutsState.isRefreshing = false
            }
        }

    private suspend fun refreshAppFunctions(context: Context, force: Boolean): List<AppFunctionItem> =
        appFunctionsState.mutex.withLock {
            if (!force && !appFunctionsState.dirty && appFunctionsState.lastUpdatedMs > 0L) {
                return@withLock appFunctionsState.data
            }
            appFunctionsState.isRefreshing = true
            val start = System.currentTimeMillis()
            try {
                val items = SearchProviderDiscovery.indexAppFunctions(context)
                appFunctionsState.data = items
                appFunctionsState.itemCount = items.size
                appFunctionsState.lastUpdatedMs = System.currentTimeMillis()
                appFunctionsState.lastBuildDurationMs = appFunctionsState.lastUpdatedMs - start
                appFunctionsState.dirty = false
                items
            } finally {
                appFunctionsState.isRefreshing = false
            }
        }

    private suspend fun refreshProviders(context: Context, force: Boolean): List<SearchProvider> =
        providersState.mutex.withLock {
            if (!force && !providersState.dirty && providersState.data.isNotEmpty()) {
                return@withLock providersState.data
            }
            providersState.isRefreshing = true
            val start = System.currentTimeMillis()
            try {
                val items = SearchProviderDiscovery.discoverProviders(context)
                providersState.data = items
                providersState.itemCount = items.size
                providersState.lastUpdatedMs = System.currentTimeMillis()
                providersState.lastBuildDurationMs = providersState.lastUpdatedMs - start
                providersState.dirty = false
                items
            } finally {
                providersState.isRefreshing = false
            }
        }

    private suspend fun refreshEntityRoutes(context: Context, force: Boolean): List<IndexedPlaceRoute> =
        entityRoutesState.mutex.withLock {
            val now = System.currentTimeMillis()
            if (!force && !entityRoutesState.dirty && entityRoutesState.lastUpdatedMs > 0L &&
                now - entityRoutesState.lastUpdatedMs <= ROUTES_TTL_MS
            ) {
                return@withLock entityRoutesState.data
            }
            entityRoutesState.isRefreshing = true
            val start = System.currentTimeMillis()
            try {
                val routes = loadPlaceRoutes(context)
                entityRoutesState.data = routes
                entityRoutesState.itemCount = routes.size
                entityRoutesState.lastUpdatedMs = System.currentTimeMillis()
                entityRoutesState.lastBuildDurationMs = entityRoutesState.lastUpdatedMs - start
                entityRoutesState.dirty = false
                routes
            } finally {
                entityRoutesState.isRefreshing = false
            }
        }

    private fun loadPlaceRoutes(context: Context): List<IndexedPlaceRoute> {
        val routes = ArrayList<IndexedPlaceRoute>(32)
        val seen = HashSet<String>(32)

        fun add(route: IndexedPlaceRoute) {
            val dedupeKey = "${route.label.lowercase()}|${route.address.lowercase()}"
            if (seen.add(dedupeKey)) {
                routes.add(route)
            }
        }

        // 1. Saved Places in SettingsRepository
        runCatching {
            val repo = SettingsRepository(context)
            repo.getHomeAddress()?.takeIf { it.isNotBlank() }?.let { addr ->
                add(IndexedPlaceRoute("saved:home", "Home", addr.trim(), "Saved Place", "home"))
            }
            repo.getWorkAddress()?.takeIf { it.isNotBlank() }?.let { addr ->
                add(IndexedPlaceRoute("saved:work", "Work", addr.trim(), "Saved Place", "work"))
            }
        }

        // 2. Contacts Postal Addresses + Me Profile
        if (hasContactsPermission(context)) {
            val profileDataUri = Uri.withAppendedPath(ContactsContract.Profile.CONTENT_URI, "data")
            val uris = listOf(
                ContactsContract.CommonDataKinds.StructuredPostal.CONTENT_URI to "Contacts",
                profileDataUri to "My Profile",
            )
            for ((uri, source) in uris) {
                runCatching {
                    val projection = arrayOf(
                        ContactsContract.CommonDataKinds.StructuredPostal.DISPLAY_NAME,
                        ContactsContract.CommonDataKinds.StructuredPostal.FORMATTED_ADDRESS,
                        ContactsContract.CommonDataKinds.StructuredPostal.TYPE,
                        ContactsContract.CommonDataKinds.StructuredPostal.LABEL,
                    )
                    val isProfile = uri == profileDataUri
                    val selection = if (isProfile) "${ContactsContract.Data.MIMETYPE} = ?" else null
                    val selectionArgs = if (isProfile) {
                        arrayOf(ContactsContract.CommonDataKinds.StructuredPostal.CONTENT_ITEM_TYPE)
                    } else {
                        null
                    }
                    context.contentResolver.query(uri, projection, selection, selectionArgs, null)?.use { cursor ->
                        val nameIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.StructuredPostal.DISPLAY_NAME)
                        val addrIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.StructuredPostal.FORMATTED_ADDRESS)
                        val typeIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.StructuredPostal.TYPE)
                        val labelIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.StructuredPostal.LABEL)
                        var scanned = 0
                        while (cursor.moveToNext() && scanned < 200) {
                            scanned++
                            val address = if (addrIdx >= 0) cursor.getString(addrIdx)?.trim() else null
                            if (address.isNullOrBlank()) continue
                            val name = if (nameIdx >= 0) cursor.getString(nameIdx).orEmpty().trim() else ""
                            val type = if (typeIdx >= 0) cursor.getInt(typeIdx) else ContactsContract.CommonDataKinds.StructuredPostal.TYPE_OTHER
                            val customLabel = if (labelIdx >= 0) cursor.getString(labelIdx).orEmpty().trim() else ""

                            val typeName = when (type) {
                                ContactsContract.CommonDataKinds.StructuredPostal.TYPE_HOME -> "Home"
                                ContactsContract.CommonDataKinds.StructuredPostal.TYPE_WORK -> "Work"
                                else -> customLabel.ifBlank { "Address" }
                            }
                            val typeTag = when (type) {
                                ContactsContract.CommonDataKinds.StructuredPostal.TYPE_HOME -> "home"
                                ContactsContract.CommonDataKinds.StructuredPostal.TYPE_WORK -> "work"
                                else -> "address"
                            }
                            val label = if (name.isNotBlank()) "$name ($typeName)" else typeName
                            add(
                                IndexedPlaceRoute(
                                    id = "contact:$label:$address",
                                    label = label,
                                    address = address,
                                    sourceLabel = source,
                                    typeTag = typeTag,
                                ),
                            )
                        }
                    }
                }
            }
        }

        // 3. Upcoming Calendar Event Locations
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            runCatching {
                val now = System.currentTimeMillis()
                val projection = arrayOf(
                    CalendarContract.Events._ID,
                    CalendarContract.Events.TITLE,
                    CalendarContract.Events.EVENT_LOCATION,
                    CalendarContract.Events.DTSTART,
                )
                val selection =
                    "${CalendarContract.Events.EVENT_LOCATION} IS NOT NULL AND " +
                        "${CalendarContract.Events.EVENT_LOCATION} != '' AND " +
                        "${CalendarContract.Events.DTSTART} >= ?"
                val selectionArgs = arrayOf((now - 86_400_000L).toString())
                context.contentResolver.query(
                    CalendarContract.Events.CONTENT_URI,
                    projection,
                    selection,
                    selectionArgs,
                    "${CalendarContract.Events.DTSTART} ASC",
                )?.use { cursor ->
                    val titleIdx = cursor.getColumnIndex(CalendarContract.Events.TITLE)
                    val locIdx = cursor.getColumnIndex(CalendarContract.Events.EVENT_LOCATION)
                    var scanned = 0
                    while (cursor.moveToNext() && scanned < 100) {
                        scanned++
                        val location = if (locIdx >= 0) cursor.getString(locIdx)?.trim() else null
                        if (location.isNullOrBlank()) continue
                        val title = if (titleIdx >= 0) cursor.getString(titleIdx).orEmpty().trim() else "Event"
                        add(
                            IndexedPlaceRoute(
                                id = "cal:$title:$location",
                                label = title.ifBlank { "Event" },
                                address = location,
                                sourceLabel = "Calendar",
                                typeTag = "calendar",
                            ),
                        )
                    }
                }
            }
        }

        return routes
    }

    private fun hasContactsPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) ==
            PackageManager.PERMISSION_GRANTED

    private fun hasMediaPermission(context: Context): Boolean =
        PermissionUtils.hasMediaPermissions(context)

    private fun hasStoragePermission(context: Context): Boolean =
        PermissionUtils.hasManageExternalStoragePermission(context) ||
            PermissionUtils.hasStoragePermission(context)

    private fun ensureInvalidationReceiver(context: Context) {
        if (receiverRegistered) return
        synchronized(this) {
            if (receiverRegistered) return
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_PACKAGE_ADDED)
                addAction(Intent.ACTION_PACKAGE_REMOVED)
                addAction(Intent.ACTION_PACKAGE_CHANGED)
                addDataScheme("package")
            }
            runCatching {
                ContextCompat.registerReceiver(
                    context.applicationContext,
                    packageReceiver,
                    filter,
                    ContextCompat.RECEIVER_NOT_EXPORTED,
                )
                receiverRegistered = true
            }
        }
    }

    private fun ensureContentObservers(context: Context) {
        if (observersRegistered) return
        synchronized(observerLock) {
            if (observersRegistered) return
            val appContext = context.applicationContext
            val mainHandler = runCatching { Handler(Looper.getMainLooper()) }.getOrNull() ?: return
            runCatching {
                val contactsObserver = object : ContentObserver(mainHandler) {
                    override fun onChange(selfChange: Boolean) {
                        contactsState.dirty = true
                        entityRoutesState.dirty = true
                        contactsRefreshJob?.cancel()
                        contactsRefreshJob = indexScope.launch {
                            delay(1_500L)
                            if (hasContactsPermission(appContext)) {
                                runCatching { refreshContacts(appContext, force = true) }
                            }
                            runCatching { refreshEntityRoutes(appContext, force = true) }
                            rebuildSnapshotFromDomains(appContext)
                        }
                    }
                }
                val filesObserver = object : ContentObserver(mainHandler) {
                    override fun onChange(selfChange: Boolean) {
                        filesState.dirty = true
                        filesRefreshJob?.cancel()
                        filesRefreshJob = indexScope.launch {
                            delay(2_500L)
                            if (hasMediaPermission(appContext) || hasStoragePermission(appContext)) {
                                runCatching { syncFilesDeltaInternal(appContext, forceFullRebuild = false) }
                                lastDeltaSyncMs = System.currentTimeMillis()
                            }
                        }
                    }
                }
                appContext.contentResolver.registerContentObserver(
                    ContactsContract.Contacts.CONTENT_URI,
                    true,
                    contactsObserver,
                )
                appContext.contentResolver.registerContentObserver(
                    MediaStore.Files.getContentUri("external"),
                    true,
                    filesObserver,
                )
                observersRegistered = true
            }
        }
    }

    private suspend fun build(
        context: Context,
        includeUnsupportedFeatures: Boolean,
        includeLegacyFeatures: Boolean,
        contactsPerm: Boolean,
        mediaPerm: Boolean,
        storagePerm: Boolean,
        builtAtMs: Long,
    ): Snapshot = coroutineScope {
        val appContext = context.applicationContext
        val indexedAppsDeferred = async { runCatching { refreshIndexedApps(appContext, force = false) } }
        val appsDeferred = async { refreshFullApps(appContext, force = false) }
        val contactsDeferred = async {
            if (contactsPerm) refreshContacts(appContext, force = false) else emptyList()
        }
        val filesDeferred = async {
            if (mediaPerm || storagePerm) refreshInMemoryFiles(appContext, force = false) else FileSearchUtil.FileIndex()
        }
        val settingsDeferred = async {
            refreshSettings(appContext, includeUnsupportedFeatures, includeLegacyFeatures, force = false)
        }
        val systemSettingsDeferred = async { refreshSystemSettings(appContext, force = false) }
        val shortcutsDeferred = async { refreshShortcuts(appContext, force = false) }
        val appFunctionsDeferred = async { refreshAppFunctions(appContext, force = false) }
        val providersDeferred = async { refreshProviders(appContext, force = false) }
        val routesDeferred = async { runCatching { refreshEntityRoutes(appContext, force = false) } }

        indexedAppsDeferred.await()
        routesDeferred.await()

        Snapshot(
            apps = appsDeferred.await(),
            contacts = contactsDeferred.await(),
            files = filesDeferred.await(),
            settings = settingsDeferred.await(),
            systemSettings = systemSettingsDeferred.await(),
            shortcuts = shortcutsDeferred.await(),
            appFunctions = appFunctionsDeferred.await(),
            providers = providersDeferred.await(),
            includeUnsupportedFeatures = includeUnsupportedFeatures,
            includeLegacyFeatures = includeLegacyFeatures,
            hadContactsPermission = contactsPerm,
            hadMediaPermission = mediaPerm,
            hadStoragePermission = storagePerm,
            builtAtMs = builtAtMs,
        )
    }
}

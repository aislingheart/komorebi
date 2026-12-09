/*
 * Copyright (c) 2026 sameerasw.com
 * License: MIT License
 *
 * Feature Module: Application Activities
 * File: IndexControlActivity.kt
 * Description: Index Control Center, Photo Semantic Search controls, and whole-device
 *              Document Content Search configuration with live progress indicators.
 */

package com.aislingheart.komorebi.ui.activities

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.work.WorkManager
import com.aislingheart.komorebi.R
import com.aislingheart.komorebi.data.repository.SettingsRepository
import com.aislingheart.komorebi.search.AutoIndexInterval
import com.aislingheart.komorebi.search.BackgroundIndexScheduler
import com.aislingheart.komorebi.search.BackgroundIndexWorker
import com.aislingheart.komorebi.search.DocumentContentIndexWorker
import com.aislingheart.komorebi.search.DomainHealth
import com.aislingheart.komorebi.search.DomainIndexProgress
import com.aislingheart.komorebi.search.IndexHealthSummary
import com.aislingheart.komorebi.search.IndexNotificationManager
import com.aislingheart.komorebi.search.IndexProgressBus
import com.aislingheart.komorebi.search.SearchIndex
import com.aislingheart.komorebi.search.semantic.PhotoSemanticEngine
import com.aislingheart.komorebi.ui.core.cards.IconToggleItem
import com.aislingheart.komorebi.ui.core.containers.RoundedCardContainer
import com.aislingheart.komorebi.ui.core.komorebi.KomorebiHeroActionPill
import com.aislingheart.komorebi.ui.core.komorebi.KomorebiIconBadge
import com.aislingheart.komorebi.ui.core.komorebi.KomorebiSectionHeader
import com.aislingheart.komorebi.ui.core.komorebi.KomorebiStatusChip
import com.aislingheart.komorebi.ui.core.komorebi.pixelSettingsCanvasColor
import com.aislingheart.komorebi.ui.core.komorebi.pixelSettingsCardColor
import com.aislingheart.komorebi.ui.core.komorebi.pixelSettingsTopBarScrolledColor
import com.aislingheart.komorebi.ui.theme.KomorebiTheme
import com.aislingheart.komorebi.utils.FileSearchUtil
import com.aislingheart.komorebi.utils.HapticUtil
import com.aislingheart.komorebi.utils.PermissionUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class IndexControlActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            KomorebiTheme {
                IndexControlScreen(onBack = { finish() })
            }
        }
    }
}

@OptIn(
    ExperimentalMaterial3Api::class,
    ExperimentalMaterial3ExpressiveApi::class,
    ExperimentalLayoutApi::class,
)
@Composable
fun IndexControlScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val view = LocalView.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val repo = remember(context) { SettingsRepository(context) }

    val progressMap by IndexProgressBus.progress.collectAsState()
    val filesProgress = progressMap[IndexProgressBus.DOMAIN_FILES]
    val docsProgress = progressMap[IndexProgressBus.DOMAIN_DOCUMENTS]
    val photosProgress = progressMap[IndexProgressBus.DOMAIN_PHOTOS]

    val manualWorkInfos by remember(context) {
        WorkManager.getInstance(context.applicationContext)
            .getWorkInfosByTagFlow(BackgroundIndexWorker.TAG_MANUAL_SYNC)
    }.collectAsState(initial = emptyList())
    val hasActiveBackgroundJob = remember(manualWorkInfos) {
        manualWorkInfos.any { !it.state.isFinished }
    }

    var summary by remember { mutableStateOf<IndexHealthSummary?>(null) }
    var rebuildingDomainId by remember { mutableStateOf<String?>(null) }

    var autoIndexInterval by remember {
        mutableStateOf(BackgroundIndexScheduler.getInterval(context))
    }
    var indexNotificationsEnabled by remember {
        mutableStateOf(repo.isIndexNotificationsEnabled())
    }
    var hasNotificationPermission by remember {
        mutableStateOf(IndexNotificationManager.canPostNotifications(context))
    }
    var lastAutoRunMs by remember {
        mutableLongStateOf(repo.getLastAutoIndexRunMs())
    }
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        hasNotificationPermission = granted || IndexNotificationManager.canPostNotifications(context)
    }

    var indexedPhotoCount by remember { mutableIntStateOf(0) }
    var devicePhotoCount by remember { mutableIntStateOf(0) }
    var photoLimitInput by remember {
        val saved = repo.getPhotoIndexLimit()
        mutableStateOf(if (saved > 0) saved.toString() else "")
    }

    var hasAllFilesAccess by remember {
        mutableStateOf(PermissionUtils.hasManageExternalStoragePermission(context))
    }

    var docContentEnabled by remember {
        mutableStateOf(repo.getBoolean(SettingsRepository.KEY_INDEX_DOC_CONTENT_ENABLED, false))
    }
    var skipNoisyFolders by remember {
        mutableStateOf(repo.getBoolean(SettingsRepository.KEY_INDEX_SKIP_NOISY_FOLDERS, true))
    }
    var includedFolders by remember {
        mutableStateOf(
            FileSearchUtil.parseFolderList(repo.getString(SettingsRepository.KEY_INDEX_INCLUDED_FOLDERS, ""))
                .toList(),
        )
    }
    var excludedFolders by remember {
        mutableStateOf(
            FileSearchUtil.parseFolderList(repo.getString(SettingsRepository.KEY_INDEX_EXCLUDED_FOLDERS, ""))
                .toList(),
        )
    }

    var newIncludedInput by remember { mutableStateOf("") }
    var newExcludedInput by remember { mutableStateOf("") }

    suspend fun reloadHealth() {
        summary = SearchIndex.getIndexHealth(context)
        indexedPhotoCount = PhotoSemanticEngine.getIndexedCount(context)
        devicePhotoCount = PhotoSemanticEngine.getDevicePhotoCount(context)
        hasAllFilesAccess = PermissionUtils.hasManageExternalStoragePermission(context)
        hasNotificationPermission = IndexNotificationManager.canPostNotifications(context)
        lastAutoRunMs = repo.getLastAutoIndexRunMs()
    }

    fun parsePhotoLimit(): Int {
        val trimmed = photoLimitInput.trim()
        if (trimmed.isEmpty()) return 0
        return trimmed.toIntOrNull()?.coerceAtLeast(0) ?: 0
    }

    fun runPhotoSync(forceFullRebuild: Boolean) {
        if (photosProgress?.active == true) return
        val limit = parsePhotoLimit()
        repo.setPhotoIndexLimit(limit)
        photoLimitInput = if (limit > 0) limit.toString() else ""
        BackgroundIndexScheduler.enqueuePhotosSync(
            context = context,
            forceFullRebuild = forceFullRebuild,
            maxPhotosOverride = limit,
        )
    }

    fun runDocumentSync(forceFullRebuild: Boolean) {
        if (docsProgress?.active == true) return
        if (!docContentEnabled) {
            docContentEnabled = true
            repo.putBoolean(SettingsRepository.KEY_INDEX_DOC_CONTENT_ENABLED, true)
        }
        BackgroundIndexScheduler.enqueueDocumentsSync(
            context = context,
            forceFullRebuild = forceFullRebuild,
        )
    }

    LaunchedEffect(Unit) {
        reloadHealth()
    }

    // Refresh counts automatically whenever a background or foreground sync completes
    LaunchedEffect(filesProgress?.active, docsProgress?.active, photosProgress?.active, hasActiveBackgroundJob) {
        if (!hasActiveBackgroundJob) {
            rebuildingDomainId = null
        }
        if (filesProgress?.active == false || docsProgress?.active == false || photosProgress?.active == false || !hasActiveBackgroundJob) {
            reloadHealth()
        }
    }

    // Re-check All Files Access, notification permission & index counts when returning from Android Settings
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasAllFilesAccess = PermissionUtils.hasManageExternalStoragePermission(context)
                hasNotificationPermission = IndexNotificationManager.canPostNotifications(context)
                scope.launch { reloadHealth() }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val activeHeaderProgress = remember(filesProgress, docsProgress, photosProgress) {
        listOfNotNull(filesProgress, docsProgress, photosProgress).firstOrNull { it.active }
    }

    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val scrollState = rememberScrollState()
    val canvasColor = pixelSettingsCanvasColor()
    val scrolledBarColor = pixelSettingsTopBarScrolledColor()

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = canvasColor,
        topBar = {
            LargeTopAppBar(
                title = {
                    Text(
                        text = "Index Control",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    IconButton(
                        onClick = {
                            HapticUtil.performVirtualKeyHaptic(view)
                            onBack()
                        },
                    ) {
                        Icon(
                            painter = painterResource(id = R.drawable.rounded_arrow_back_24),
                            contentDescription = stringResource(R.string.action_back),
                        )
                    }
                },
                actions = {
                    if (hasActiveBackgroundJob || activeHeaderProgress != null) {
                        Box(
                            modifier = Modifier.padding(end = 16.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(22.dp),
                                strokeWidth = 2.5.dp,
                            )
                        }
                    } else {
                        KomorebiHeroActionPill(
                            label = "Delta Sync",
                            iconRes = R.drawable.rounded_sync_24,
                            onClick = {
                                HapticUtil.performVirtualKeyHaptic(view)
                                BackgroundIndexScheduler.enqueueFullDelta(context)
                            },
                            modifier = Modifier.padding(end = 12.dp),
                        )
                    }
                },
                scrollBehavior = scrollBehavior,
                colors = TopAppBarDefaults.largeTopAppBarColors(
                    containerColor = canvasColor,
                    scrolledContainerColor = scrolledBarColor,
                ),
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(scrollState)
                .padding(horizontal = 16.dp)
                .navigationBarsPadding(),
        ) {
            Spacer(modifier = Modifier.height(6.dp))

            // Live syncing header banner whenever Files, Docs, Photos, or Background Worker are indexing
            if (activeHeaderProgress != null || hasActiveBackgroundJob) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.72f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 12.dp),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.weight(1f),
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                )
                                Text(
                                    text = when (activeHeaderProgress?.domainId) {
                                        IndexProgressBus.DOMAIN_PHOTOS -> "Syncing Photo Semantic Index"
                                        IndexProgressBus.DOMAIN_DOCUMENTS -> "Indexing Whole-Device Documents"
                                        IndexProgressBus.DOMAIN_FILES -> "Syncing Files & Media"
                                        else -> "Background Indexing Running"
                                    },
                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (hasActiveBackgroundJob) {
                                TextButton(
                                    onClick = {
                                        HapticUtil.performVirtualKeyHaptic(view)
                                        BackgroundIndexScheduler.cancelActiveSyncs(context)
                                    },
                                ) {
                                    Text(
                                        text = "Cancel",
                                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    )
                                }
                            }
                        }
                        if (activeHeaderProgress != null) {
                            DomainLiveProgressBar(progress = activeHeaderProgress)
                        } else {
                            LinearProgressIndicator(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp)
                                    .clip(CircleShape),
                            )
                            Text(
                                text = "Continues in the background if you leave this screen",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.85f),
                            )
                        }
                    }
                }
            }

            // Top Summary Metric Tiles
            val health = summary
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                IndexMetricTile(
                    label = "Avg Latency",
                    value = if (health == null || health.averageQueryLatencyMs <= 0L) {
                        "—"
                    } else {
                        "${health.averageQueryLatencyMs} ms"
                    },
                    iconRes = R.drawable.rounded_speed_24,
                    modifier = Modifier.weight(1f),
                )
                IndexMetricTile(
                    label = "FTS4 DB",
                    value = FileSearchUtil.formatFileSize(health?.databaseSizeBytes ?: 0L),
                    iconRes = R.drawable.rounded_memory_24,
                    modifier = Modifier.weight(1f),
                )
                IndexMetricTile(
                    label = "Delta Sync",
                    value = formatRelativeTime(health?.lastDeltaSyncMs ?: 0L),
                    iconRes = R.drawable.rounded_sync_24,
                    modifier = Modifier.weight(1f),
                )
            }

            // Background Indexing & Auto-Index Schedule
            KomorebiSectionHeader(
                title = "Background & Auto-Index",
                trailingText = autoIndexInterval.label,
            )

            RoundedCardContainer {
                IconToggleItem(
                    iconRes = R.drawable.rounded_notifications_24,
                    title = "Indexing Progress Notifications",
                    description = "Show live progress and completion updates while indexing runs in the background",
                    isChecked = indexNotificationsEnabled,
                    onCheckedChange = { enabled ->
                        indexNotificationsEnabled = enabled
                        repo.setIndexNotificationsEnabled(enabled)
                        if (enabled) {
                            IndexNotificationManager.createNotificationChannel(context)
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                !IndexNotificationManager.canPostNotifications(context)
                            ) {
                                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            }
                        } else {
                            IndexNotificationManager.cancelProgressNotification(context)
                        }
                    },
                )

                if (indexNotificationsEnabled && !hasNotificationPermission &&
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.72f),
                        shape = RoundedCornerShape(4.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = "Allow notifications to see live indexing progress",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onTertiaryContainer,
                                modifier = Modifier.weight(1f).padding(end = 10.dp),
                            )
                            FilledTonalButton(
                                onClick = {
                                    HapticUtil.performVirtualKeyHaptic(view)
                                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                },
                            ) {
                                Text("Allow")
                            }
                        }
                    }
                }

                AutoIndexScheduleCard(
                    selectedInterval = autoIndexInterval,
                    lastAutoRunMs = lastAutoRunMs,
                    onSelectInterval = { interval ->
                        HapticUtil.performVirtualKeyHaptic(view)
                        autoIndexInterval = interval
                        BackgroundIndexScheduler.setInterval(context, interval)
                    },
                )
            }

            // Dedicated Photo Semantic Search Card
            KomorebiSectionHeader(
                title = "Photo Semantic Search",
                trailingText = if (devicePhotoCount > 0) {
                    "$indexedPhotoCount / $devicePhotoCount"
                } else {
                    "$indexedPhotoCount indexed"
                },
            )

            RoundedCardContainer {
                PhotoSemanticControlCard(
                    indexedCount = indexedPhotoCount,
                    deviceCount = devicePhotoCount,
                    limitInput = photoLimitInput,
                    onLimitInputChange = { raw ->
                        photoLimitInput = raw.filter { it.isDigit() }.take(7)
                    },
                    isSyncing = photosProgress?.active == true,
                    liveProgress = photosProgress,
                    onSync = {
                        HapticUtil.performVirtualKeyHaptic(view)
                        runPhotoSync(forceFullRebuild = false)
                    },
                    onRebuild = {
                        HapticUtil.performVirtualKeyHaptic(view)
                        runPhotoSync(forceFullRebuild = true)
                    },
                    onClear = {
                        HapticUtil.performVirtualKeyHaptic(view)
                        if (photosProgress?.active == true) return@PhotoSemanticControlCard
                        scope.launch {
                            PhotoSemanticEngine.clearIndex(context)
                            reloadHealth()
                        }
                    },
                )
            }

            // Per-domain health cards
            KomorebiSectionHeader(
                title = "Search Index Domains",
                trailingText = health?.let { "${it.totalIndexedItems} items" },
            )

            RoundedCardContainer {
                val domains = health?.domains.orEmpty()
                if (domains.isEmpty()) {
                    Surface(
                        color = pixelSettingsCardColor(),
                        shape = RoundedCornerShape(4.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp, vertical = 18.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                            )
                            Text(
                                text = "Loading index health…",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                } else {
                    domains.forEach { domain ->
                        val domainLiveProgress = when (domain.id) {
                            SearchIndex.DOMAIN_FILES -> filesProgress
                            SearchIndex.DOMAIN_DOCUMENTS -> docsProgress
                            SearchIndex.DOMAIN_PHOTOS -> photosProgress
                            else -> null
                        }
                        val isDomainRebuilding = rebuildingDomainId == domain.id ||
                            domainLiveProgress?.active == true
                        DomainHealthCard(
                            domain = domain,
                            iconRes = domainIconRes(domain.id),
                            isRebuilding = isDomainRebuilding,
                            liveProgress = domainLiveProgress,
                            onRebuild = {
                                HapticUtil.performVirtualKeyHaptic(view)
                                if (rebuildingDomainId != null) return@DomainHealthCard
                                if (domain.id == SearchIndex.DOMAIN_PHOTOS) {
                                    runPhotoSync(forceFullRebuild = true)
                                    return@DomainHealthCard
                                }
                                if (domain.id == SearchIndex.DOMAIN_DOCUMENTS) {
                                    runDocumentSync(forceFullRebuild = true)
                                    return@DomainHealthCard
                                }
                                rebuildingDomainId = domain.id
                                BackgroundIndexScheduler.enqueueDomainRebuild(context, domain.id)
                            },
                        )
                    }
                }
            }

            // Whole-Device Document Search & Folder Rules
            val docDomainCount = health?.domains
                ?.firstOrNull { it.id == SearchIndex.DOMAIN_DOCUMENTS }
                ?.itemCount ?: 0

            KomorebiSectionHeader(
                title = "Document & Folder Rules",
                trailingText = if (docContentEnabled) "$docDomainCount indexed" else "Off",
            )

            RoundedCardContainer {
                if (!hasAllFilesAccess) {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.85f),
                        shape = RoundedCornerShape(4.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Icon(
                                    painter = painterResource(id = R.drawable.rounded_lock_24),
                                    contentDescription = "All Files Access required",
                                    tint = MaterialTheme.colorScheme.onErrorContainer,
                                    modifier = Modifier.size(20.dp),
                                )
                                Text(
                                    text = "All Files Access Recommended",
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                )
                            }
                            Text(
                                text = "Android restricts standard MediaStore from seeing non-media documents (.pdf, .docx, .md, .txt, .json). Grant All Files Access so Komorebi can index documents across your whole device.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                            )
                            Button(
                                onClick = {
                                    HapticUtil.performVirtualKeyHaptic(view)
                                    PermissionUtils.openManageExternalStorageSettings(context)
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.error,
                                    contentColor = MaterialTheme.colorScheme.onError,
                                ),
                            ) {
                                Text(text = "Grant All Files Access")
                            }
                        }
                    }
                }

                IconToggleItem(
                    iconRes = R.drawable.rounded_description_24,
                    title = "Whole-Device Document Content Search",
                    description = "Searches text across your entire device by default inside .pdf, .docx, .odt, .pptx, .xlsx, .md, .txt, .json, .csv, .xml, .yaml, and .log files",
                    isChecked = docContentEnabled,
                    onCheckedChange = { enabled ->
                        docContentEnabled = enabled
                        repo.putBoolean(SettingsRepository.KEY_INDEX_DOC_CONTENT_ENABLED, enabled)
                        if (enabled) {
                            runDocumentSync(forceFullRebuild = false)
                        } else {
                            DocumentContentIndexWorker.cancel(context)
                            scope.launch { reloadHealth() }
                        }
                    },
                )

                // Document sync action bar + live progress bar
                Surface(
                    color = pixelSettingsCardColor(),
                    shape = RoundedCornerShape(4.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            FilledTonalButton(
                                onClick = {
                                    HapticUtil.performVirtualKeyHaptic(view)
                                    runDocumentSync(forceFullRebuild = false)
                                },
                                enabled = docsProgress?.active != true,
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(
                                    painter = painterResource(id = R.drawable.rounded_sync_24),
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(text = "Sync Docs Now", maxLines = 1)
                            }

                            OutlinedButton(
                                onClick = {
                                    HapticUtil.performVirtualKeyHaptic(view)
                                    runDocumentSync(forceFullRebuild = true)
                                },
                                enabled = docsProgress?.active != true,
                            ) {
                                Icon(
                                    painter = painterResource(id = R.drawable.rounded_refresh_24),
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(text = "Rebuild")
                            }
                        }

                        if (docsProgress != null && docsProgress.active) {
                            DomainLiveProgressBar(progress = docsProgress)
                        }
                    }
                }

                IconToggleItem(
                    iconRes = R.drawable.rounded_folder_24,
                    title = "Skip Cache & WhatsApp Media",
                    description = "Exclude Android/data, .thumbnails, .git, node_modules, WhatsApp statuses, cache, and temp folders",
                    isChecked = skipNoisyFolders,
                    onCheckedChange = { enabled ->
                        skipNoisyFolders = enabled
                        repo.putBoolean(SettingsRepository.KEY_INDEX_SKIP_NOISY_FOLDERS, enabled)
                        rebuildingDomainId = SearchIndex.DOMAIN_FILES
                        BackgroundIndexScheduler.enqueueDomainRebuild(context, SearchIndex.DOMAIN_FILES)
                    },
                )
            }

            KomorebiSectionHeader(
                title = "Folder Filters",
                trailingText = "Applies to Files & Docs",
            )

            RoundedCardContainer {
                FolderChipsCard(
                    title = "Included Folders",
                    subtitle = if (includedFolders.isEmpty()) {
                        "Whole device is indexed by default (all non-excluded folders)"
                    } else {
                        "Only files inside these folders are indexed"
                    },
                    folders = includedFolders,
                    inputValue = newIncludedInput,
                    onInputChange = { newIncludedInput = it },
                    placeholder = "e.g. Documents, Download",
                    quickSuggestions = listOf("Documents", "Download", "DCIM", "Notes")
                        .filter { suggestion -> includedFolders.none { it.equals(suggestion, ignoreCase = true) } },
                    onAddFolder = { folder ->
                        val cleaned = folder.trim().trim('/')
                        if (cleaned.isNotEmpty() && includedFolders.none { it.equals(cleaned, ignoreCase = true) }) {
                            val updated = includedFolders + cleaned
                            includedFolders = updated
                            newIncludedInput = ""
                            repo.putString(
                                SettingsRepository.KEY_INDEX_INCLUDED_FOLDERS,
                                FileSearchUtil.serializeFolderList(updated),
                            )
                            rebuildingDomainId = SearchIndex.DOMAIN_FILES
                            BackgroundIndexScheduler.enqueueDomainRebuild(context, SearchIndex.DOMAIN_FILES)
                        }
                    },
                    onRemoveFolder = { folder ->
                        val updated = includedFolders.filterNot { it == folder }
                        includedFolders = updated
                        repo.putString(
                            SettingsRepository.KEY_INDEX_INCLUDED_FOLDERS,
                            FileSearchUtil.serializeFolderList(updated),
                        )
                        rebuildingDomainId = SearchIndex.DOMAIN_FILES
                        BackgroundIndexScheduler.enqueueDomainRebuild(context, SearchIndex.DOMAIN_FILES)
                    },
                )

                FolderChipsCard(
                    title = "Excluded Folders",
                    subtitle = "Files inside these folders are skipped during delta sync",
                    folders = excludedFolders,
                    inputValue = newExcludedInput,
                    onInputChange = { newExcludedInput = it },
                    placeholder = "e.g. WhatsApp, Telegram",
                    quickSuggestions = listOf("WhatsApp", "Telegram", "Screenshots", "Recordings")
                        .filter { suggestion -> excludedFolders.none { it.equals(suggestion, ignoreCase = true) } },
                    onAddFolder = { folder ->
                        val cleaned = folder.trim().trim('/')
                        if (cleaned.isNotEmpty() && excludedFolders.none { it.equals(cleaned, ignoreCase = true) }) {
                            val updated = excludedFolders + cleaned
                            excludedFolders = updated
                            newExcludedInput = ""
                            repo.putString(
                                SettingsRepository.KEY_INDEX_EXCLUDED_FOLDERS,
                                FileSearchUtil.serializeFolderList(updated),
                            )
                            rebuildingDomainId = SearchIndex.DOMAIN_FILES
                            BackgroundIndexScheduler.enqueueDomainRebuild(context, SearchIndex.DOMAIN_FILES)
                        }
                    },
                    onRemoveFolder = { folder ->
                        val updated = excludedFolders.filterNot { it == folder }
                        excludedFolders = updated
                        repo.putString(
                            SettingsRepository.KEY_INDEX_EXCLUDED_FOLDERS,
                            FileSearchUtil.serializeFolderList(updated),
                        )
                        rebuildingDomainId = SearchIndex.DOMAIN_FILES
                        BackgroundIndexScheduler.enqueueDomainRebuild(context, SearchIndex.DOMAIN_FILES)
                    },
                )
            }

            Spacer(modifier = Modifier.height(28.dp))
        }
    }
}

@Composable
private fun DomainLiveProgressBar(
    progress: DomainIndexProgress,
    modifier: Modifier = Modifier,
) {
    val fraction = progress.fraction
    val statusLine = if (progress.total > 0) {
        val tail = progress.statusText.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
        "${progress.processed} / ${progress.total} (${progress.percent}%)$tail"
    } else {
        progress.statusText.ifBlank { "Scanning…" }
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (fraction != null) {
            LinearProgressIndicator(
                progress = { fraction },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(CircleShape),
            )
        } else {
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(CircleShape),
            )
        }
        Text(
            text = statusLine,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun PhotoSemanticControlCard(
    indexedCount: Int,
    deviceCount: Int,
    limitInput: String,
    onLimitInputChange: (String) -> Unit,
    isSyncing: Boolean,
    liveProgress: DomainIndexProgress?,
    onSync: () -> Unit,
    onRebuild: () -> Unit,
    onClear: () -> Unit,
) {
    Surface(
        color = pixelSettingsCardColor(),
        shape = RoundedCornerShape(4.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                KomorebiIconBadge(
                    iconRes = R.drawable.rounded_image_search_24,
                    contentDescription = "Photo Semantic Search",
                    active = indexedCount > 0 || isSyncing,
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = "On-Device Neural Photo Index",
                        style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "Indexed: $indexedCount / $deviceCount device photos",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            // Model badge
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        painter = painterResource(id = R.drawable.rounded_auto_awesome_24),
                        contentDescription = null,
                        modifier = Modifier.size(15.dp),
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                    Text(
                        text = PhotoSemanticEngine.MODEL_NAME,
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            if (liveProgress != null && liveProgress.active) {
                DomainLiveProgressBar(progress = liveProgress)
            }

            // Customizable index limit + Sync button
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = limitInput,
                    onValueChange = onLimitInputChange,
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                    enabled = !isSyncing,
                    label = { Text(text = "Photos to index") },
                    placeholder = {
                        Text(
                            text = "All (leave blank for all)",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    },
                    shape = RoundedCornerShape(14.dp),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Number,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(
                        onDone = {
                            if (!isSyncing) onSync()
                        },
                    ),
                )

                Button(
                    onClick = onSync,
                    enabled = !isSyncing,
                    shape = RoundedCornerShape(14.dp),
                ) {
                    if (isSyncing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                    } else {
                        Icon(
                            painter = painterResource(id = R.drawable.rounded_sync_24),
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(text = "Sync")
                    }
                }
            }

            // Secondary actions: Rebuild & Clear
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = onRebuild,
                    enabled = !isSyncing,
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        painter = painterResource(id = R.drawable.rounded_refresh_24),
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(text = "Rebuild")
                }

                TextButton(
                    onClick = onClear,
                    enabled = !isSyncing && indexedCount > 0,
                ) {
                    Icon(
                        painter = painterResource(id = R.drawable.rounded_delete_24),
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(text = "Clear")
                }
            }
        }
    }
}

@Composable
private fun IndexMetricTile(
    label: String,
    value: String,
    iconRes: Int,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(20.dp),
        color = pixelSettingsCardColor(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                painter = painterResource(id = iconRes),
                contentDescription = label,
                modifier = Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun DomainHealthCard(
    domain: DomainHealth,
    iconRes: Int,
    isRebuilding: Boolean,
    liveProgress: DomainIndexProgress? = null,
    onRebuild: () -> Unit,
) {
    val isActive = domain.status == "Ready" || domain.status == "Indexing"
    val freshnessText = buildString {
        append("${domain.itemCount} items")
        if (domain.lastSyncedMs > 0L) {
            append(" · ")
            append(formatRelativeTime(domain.lastSyncedMs))
        }
        if (domain.lastDurationMs > 0L) {
            append(" (${domain.lastDurationMs} ms)")
        }
    }

    Surface(
        color = pixelSettingsCardColor(),
        shape = RoundedCornerShape(4.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                KomorebiIconBadge(
                    iconRes = iconRes,
                    contentDescription = domain.title,
                    active = isActive,
                )

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Text(
                        text = domain.title,
                        style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = freshnessText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                KomorebiStatusChip(
                    label = if (isRebuilding) "Syncing" else domain.status,
                    active = isActive || isRebuilding,
                )

                if (isRebuilding) {
                    Box(
                        modifier = Modifier.size(36.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                        )
                    }
                } else {
                    IconButton(
                        onClick = onRebuild,
                        modifier = Modifier.size(36.dp),
                    ) {
                        Icon(
                            painter = painterResource(id = R.drawable.rounded_refresh_24),
                            contentDescription = "Rebuild ${domain.title}",
                            modifier = Modifier.size(20.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            if (liveProgress != null && liveProgress.active) {
                DomainLiveProgressBar(progress = liveProgress)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FolderChipsCard(
    title: String,
    subtitle: String,
    folders: List<String>,
    inputValue: String,
    onInputChange: (String) -> Unit,
    placeholder: String,
    quickSuggestions: List<String>,
    onAddFolder: (String) -> Unit,
    onRemoveFolder: (String) -> Unit,
) {
    Surface(
        color = pixelSettingsCardColor(),
        shape = RoundedCornerShape(4.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (folders.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    folders.forEach { folder ->
                        InputChip(
                            selected = true,
                            onClick = { onRemoveFolder(folder) },
                            label = {
                                Text(
                                    text = folder,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            trailingIcon = {
                                Icon(
                                    painter = painterResource(id = R.drawable.rounded_close_24),
                                    contentDescription = "Remove $folder",
                                    modifier = Modifier.size(16.dp),
                                )
                            },
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = inputValue,
                    onValueChange = onInputChange,
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                    placeholder = {
                        Text(
                            text = placeholder,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    },
                    shape = RoundedCornerShape(14.dp),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(
                        onDone = {
                            if (inputValue.isNotBlank()) {
                                onAddFolder(inputValue)
                            }
                        },
                    ),
                )
                FilledTonalIconButton(
                    onClick = {
                        if (inputValue.isNotBlank()) {
                            onAddFolder(inputValue)
                        }
                    },
                    enabled = inputValue.isNotBlank(),
                ) {
                    Icon(
                        painter = painterResource(id = R.drawable.rounded_add_24),
                        contentDescription = "Add folder",
                        modifier = Modifier.size(20.dp),
                    )
                }
            }

            if (quickSuggestions.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    quickSuggestions.take(4).forEach { suggestion ->
                        AssistChip(
                            onClick = { onAddFolder(suggestion) },
                            label = { Text(text = "+ $suggestion") },
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AutoIndexScheduleCard(
    selectedInterval: AutoIndexInterval,
    lastAutoRunMs: Long,
    onSelectInterval: (AutoIndexInterval) -> Unit,
) {
    Surface(
        color = pixelSettingsCardColor(),
        shape = RoundedCornerShape(4.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                KomorebiIconBadge(
                    iconRes = R.drawable.rounded_schedule_24,
                    contentDescription = "Auto-Index Schedule",
                    active = selectedInterval.isEnabled,
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = "Auto-Index Interval",
                        style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = if (selectedInterval.isEnabled) {
                            val lastPart = if (lastAutoRunMs > 0L) {
                                " · Last run ${formatRelativeTime(lastAutoRunMs)}"
                            } else {
                                ""
                            }
                            "Syncs files, documents, and photos in background (${selectedInterval.label.lowercase()})$lastPart"
                        } else {
                            "Automatic background indexing is paused; run manually anytime"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                AutoIndexInterval.entries.forEach { interval ->
                    FilterChip(
                        selected = interval == selectedInterval,
                        onClick = { onSelectInterval(interval) },
                        label = { Text(text = interval.shortLabel) },
                    )
                }
            }
        }
    }
}

private fun domainIconRes(domainId: String): Int = when (domainId) {
    SearchIndex.DOMAIN_APPS -> R.drawable.rounded_apps_24
    SearchIndex.DOMAIN_CONTACTS -> R.drawable.rounded_person_24
    SearchIndex.DOMAIN_FILES -> R.drawable.rounded_folder_24
    SearchIndex.DOMAIN_SHORTCUTS -> R.drawable.rounded_bolt_24
    SearchIndex.DOMAIN_PHOTOS -> R.drawable.rounded_image_search_24
    SearchIndex.DOMAIN_DOCUMENTS -> R.drawable.rounded_description_24
    else -> R.drawable.rounded_check_circle_24
}

private fun formatRelativeTime(timestampMs: Long): String {
    if (timestampMs <= 0L) return "Never"
    val diffMs = (System.currentTimeMillis() - timestampMs).coerceAtLeast(0L)
    val seconds = diffMs / 1_000L
    return when {
        seconds < 45L -> "Just now"
        seconds < 3_600L -> "${seconds / 60L}m ago"
        seconds < 86_400L -> "${seconds / 3_600L}h ago"
        else -> "${seconds / 86_400L}d ago"
    }
}

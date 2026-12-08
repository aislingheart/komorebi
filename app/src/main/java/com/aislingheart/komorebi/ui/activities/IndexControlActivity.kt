/*
 * Copyright (c) 2026 sameerasw.com
 * License: MIT License
 *
 * Feature Module: Application Activities
 * File: IndexControlActivity.kt
 * Description: Index Control Center & opt-in Document Content Search configuration screen.
 */

package com.aislingheart.komorebi.ui.activities

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aislingheart.komorebi.R
import com.aislingheart.komorebi.data.repository.SettingsRepository
import com.aislingheart.komorebi.search.DocumentContentIndexWorker
import com.aislingheart.komorebi.search.DomainHealth
import com.aislingheart.komorebi.search.IndexHealthSummary
import com.aislingheart.komorebi.search.SearchIndex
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class IndexControlActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val repo = remember { SettingsRepository(this) }
            val isPitchBlack = remember {
                repo.getBoolean(SettingsRepository.KEY_PITCH_BLACK_THEME_ENABLED, false)
            }
            KomorebiTheme(pitchBlackTheme = isPitchBlack) {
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
    val scope = rememberCoroutineScope()
    val repo = remember(context) { SettingsRepository(context) }

    var summary by remember { mutableStateOf<IndexHealthSummary?>(null) }
    var isSyncingAll by remember { mutableStateOf(false) }
    var rebuildingDomainId by remember { mutableStateOf<String?>(null) }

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
    }

    LaunchedEffect(Unit) {
        reloadHealth()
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
                    if (isSyncingAll) {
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
                                scope.launch {
                                    isSyncingAll = true
                                    try {
                                        SearchIndex.deltaSyncAll(context)
                                        reloadHealth()
                                    } finally {
                                        isSyncingAll = false
                                    }
                                }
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
                        val isDomainRebuilding = rebuildingDomainId == domain.id
                        DomainHealthCard(
                            domain = domain,
                            iconRes = domainIconRes(domain.id),
                            isRebuilding = isDomainRebuilding,
                            onRebuild = {
                                HapticUtil.performVirtualKeyHaptic(view)
                                if (rebuildingDomainId != null) return@DomainHealthCard
                                scope.launch {
                                    rebuildingDomainId = domain.id
                                    try {
                                        SearchIndex.rebuildDomain(context, domain.id)
                                        reloadHealth()
                                    } finally {
                                        rebuildingDomainId = null
                                    }
                                }
                            },
                        )
                    }
                }
            }

            // Opt-in Document Search & Folder Filters
            KomorebiSectionHeader(title = "Document & Folder Rules")

            RoundedCardContainer {
                IconToggleItem(
                    iconRes = R.drawable.rounded_description_24,
                    title = "Index PDF / MD / TXT Contents",
                    description = "Search text inside local PDFs, Markdown, JSON, CSV, and notes on-device",
                    isChecked = docContentEnabled,
                    onCheckedChange = { enabled ->
                        docContentEnabled = enabled
                        repo.putBoolean(SettingsRepository.KEY_INDEX_DOC_CONTENT_ENABLED, enabled)
                        if (enabled) {
                            DocumentContentIndexWorker.enqueueNow(context, forceFullRebuild = false)
                            DocumentContentIndexWorker.schedulePeriodic(context)
                        } else {
                            DocumentContentIndexWorker.cancel(context)
                        }
                        scope.launch { reloadHealth() }
                    },
                )

                IconToggleItem(
                    iconRes = R.drawable.rounded_folder_24,
                    title = "Skip Cache & WhatsApp Media",
                    description = "Exclude Android/data, .thumbnails, WhatsApp statuses, cache, and temp folders",
                    isChecked = skipNoisyFolders,
                    onCheckedChange = { enabled ->
                        skipNoisyFolders = enabled
                        repo.putBoolean(SettingsRepository.KEY_INDEX_SKIP_NOISY_FOLDERS, enabled)
                        scope.launch {
                            rebuildingDomainId = SearchIndex.DOMAIN_FILES
                            try {
                                withContext(Dispatchers.IO) {
                                    FileSearchUtil.syncMediaStoreDelta(context, forceFullRebuild = true)
                                }
                                reloadHealth()
                            } finally {
                                rebuildingDomainId = null
                            }
                        }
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
                        "All non-excluded storage folders are indexed"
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
                            scope.launch {
                                SearchIndex.rebuildDomain(context, SearchIndex.DOMAIN_FILES)
                                reloadHealth()
                            }
                        }
                    },
                    onRemoveFolder = { folder ->
                        val updated = includedFolders.filterNot { it == folder }
                        includedFolders = updated
                        repo.putString(
                            SettingsRepository.KEY_INDEX_INCLUDED_FOLDERS,
                            FileSearchUtil.serializeFolderList(updated),
                        )
                        scope.launch {
                            SearchIndex.rebuildDomain(context, SearchIndex.DOMAIN_FILES)
                            reloadHealth()
                        }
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
                            scope.launch {
                                SearchIndex.rebuildDomain(context, SearchIndex.DOMAIN_FILES)
                                reloadHealth()
                            }
                        }
                    },
                    onRemoveFolder = { folder ->
                        val updated = excludedFolders.filterNot { it == folder }
                        excludedFolders = updated
                        repo.putString(
                            SettingsRepository.KEY_INDEX_EXCLUDED_FOLDERS,
                            FileSearchUtil.serializeFolderList(updated),
                        )
                        scope.launch {
                            SearchIndex.rebuildDomain(context, SearchIndex.DOMAIN_FILES)
                            reloadHealth()
                        }
                    },
                )
            }

            Spacer(modifier = Modifier.height(28.dp))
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
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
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

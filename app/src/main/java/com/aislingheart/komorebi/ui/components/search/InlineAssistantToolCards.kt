/*
 * Copyright (c) 2026 sameerasw.com
 * License: MIT License
 *
 * Feature Module: UI - Search Components
 * File: InlineAssistantToolCards.kt
 * Description: Material 3 Expressive inline live result cards for read-only assistant tools
 *              (Health Overview, Sleep Stats, Step Count, Device Info, Notification Digest,
 *              Free Slots, and Tasks) that render automatically as you type without pressing Enter.
 */

package com.aislingheart.komorebi.ui.components.search

import android.content.Intent
import android.provider.Settings
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aislingheart.komorebi.R
import com.aislingheart.komorebi.assistant.AssistantTask
import com.aislingheart.komorebi.assistant.HealthConnectManager
import com.aislingheart.komorebi.assistant.TasksRepository
import com.aislingheart.komorebi.assistant.tools.CalendarWriteTool
import com.aislingheart.komorebi.assistant.tools.DeviceTools
import com.aislingheart.komorebi.launcher.ActiveNotificationItem
import com.aislingheart.komorebi.launcher.ActiveNotificationStore
import com.aislingheart.komorebi.search.UniversalLocalSearch
import com.aislingheart.komorebi.utils.HapticUtil
import java.text.NumberFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val SleepDeepColor = Color(0xFF7986CB)
private val SleepRemColor = Color(0xFFBA68C8)
private val SleepLightColor = Color(0xFF4FC3F7)
private val SleepAwakeColor = Color(0xFFFFB74D)
private val StepsAccentColor = Color(0xFF4DB6AC)
private val HeartAccentColor = Color(0xFFE57373)
private val WeightAccentColor = Color(0xFF9575CD)

private val InlineTimeFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

private val INLINE_TOOL_IDS = setOf(
    "tool_health_summary",
    "tool_sleep_stats",
    "tool_steps",
    "tool_device_info",
    "tool_notification_digest",
    "tool_find_free_slots",
    "tool_list_tasks",
)

fun isInlineAssistantToolAction(actionId: String): Boolean = actionId in INLINE_TOOL_IDS

@Composable
fun InlineAssistantToolCard(
    actionId: String,
    query: String,
    containerColor: Color,
    isTopmost: Boolean,
    onCopyText: (label: String, value: String, toastMessage: String) -> Unit,
    onFinishSearch: () -> Unit,
    modifier: Modifier = Modifier,
) {
    when (actionId) {
        "tool_health_summary" -> InlineHealthCard(
            mode = HealthCardMode.OVERVIEW,
            containerColor = containerColor,
            isTopmost = isTopmost,
            modifier = modifier,
        )
        "tool_sleep_stats" -> InlineHealthCard(
            mode = HealthCardMode.SLEEP,
            containerColor = containerColor,
            isTopmost = isTopmost,
            modifier = modifier,
        )
        "tool_steps" -> InlineHealthCard(
            mode = HealthCardMode.STEPS,
            containerColor = containerColor,
            isTopmost = isTopmost,
            modifier = modifier,
        )
        "tool_device_info" -> InlineDeviceInfoCard(
            containerColor = containerColor,
            isTopmost = isTopmost,
            onCopyText = onCopyText,
            onFinishSearch = onFinishSearch,
            modifier = modifier,
        )
        "tool_notification_digest" -> InlineNotificationDigestCard(
            containerColor = containerColor,
            isTopmost = isTopmost,
            onFinishSearch = onFinishSearch,
            modifier = modifier,
        )
        "tool_find_free_slots" -> InlineFreeSlotsCard(
            query = query,
            containerColor = containerColor,
            isTopmost = isTopmost,
            modifier = modifier,
        )
        "tool_list_tasks" -> InlineTaskListCard(
            containerColor = containerColor,
            isTopmost = isTopmost,
            modifier = modifier,
        )
    }
}

private enum class HealthCardMode { OVERVIEW, SLEEP, STEPS }

private sealed interface HealthCardState {
    data object Loading : HealthCardState
    data object Unavailable : HealthCardState
    data object UpdateRequired : HealthCardState
    data class NeedsPermission(val backgroundBlocked: Boolean, val missingMetric: String? = null) : HealthCardState
    data class Error(val reason: String) : HealthCardState
    data class Ready(val snapshot: HealthConnectManager.HealthSnapshot) : HealthCardState
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun InlineHealthCard(
    mode: HealthCardMode,
    containerColor: Color,
    isTopmost: Boolean,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val view = LocalView.current
    var refreshTick by remember { mutableIntStateOf(0) }
    var state by remember {
        val cached = HealthConnectManager.peekCachedSnapshot()
        mutableStateOf<HealthCardState>(
            if (cached != null) HealthCardState.Ready(cached) else HealthCardState.Loading,
        )
    }

    LaunchedEffect(mode, refreshTick) {
        val force = refreshTick > 0
        if (force || state !is HealthCardState.Ready) {
            if (force) state = HealthCardState.Loading
            state = withContext(Dispatchers.IO) {
                when (HealthConnectManager.availability(context)) {
                    "available" -> {
                        val read = HealthConnectManager.readSnapshotCached(context, forceRefresh = force)
                        read.fold(
                            onSuccess = { snap ->
                                val requiredMetric = when (mode) {
                                    HealthCardMode.SLEEP -> "Sleep"
                                    HealthCardMode.STEPS -> "Steps"
                                    HealthCardMode.OVERVIEW -> null
                                }
                                when {
                                    snap.missingPermissions -> HealthCardState.NeedsPermission(backgroundBlocked = false)
                                    requiredMetric != null && requiredMetric in snap.missingMetrics ->
                                        HealthCardState.NeedsPermission(
                                            backgroundBlocked = false,
                                            missingMetric = requiredMetric,
                                        )
                                    snap.backgroundReadBlocked && !hasAnyHealthData(snap.map) ->
                                        HealthCardState.NeedsPermission(backgroundBlocked = true)
                                    else -> HealthCardState.Ready(snap)
                                }
                            },
                            onFailure = { err ->
                                HealthCardState.Error(
                                    err.localizedMessage?.takeIf { it.isNotBlank() } ?: err.javaClass.simpleName,
                                )
                            },
                        )
                    }
                    "update_required" -> HealthCardState.UpdateRequired
                    else -> HealthCardState.Unavailable
                }
            }
        }
    }

    val (title, iconRes, accentColor) = when (mode) {
        HealthCardMode.OVERVIEW -> Triple("Health Overview", R.drawable.rounded_monitor_heart_24, HeartAccentColor)
        HealthCardMode.SLEEP -> Triple("Sleep", R.drawable.rounded_bedtime_24, SleepDeepColor)
        HealthCardMode.STEPS -> Triple("Steps", R.drawable.rounded_steps_24, StepsAccentColor)
    }

    InlineCardShell(
        containerColor = containerColor,
        isTopmost = isTopmost,
        modifier = modifier,
    ) {
        InlineCardHeader(
            title = title,
            badge = "Health Connect",
            iconRes = iconRes,
            accentColor = accentColor,
            trailingAction = {
                IconButton(
                    onClick = {
                        HapticUtil.performVirtualKeyHaptic(view)
                        refreshTick++
                    },
                    modifier = Modifier.size(32.dp),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.rounded_refresh_24),
                        contentDescription = "Refresh",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp),
                    )
                }
            },
            onHeaderClick = {
                HapticUtil.performVirtualKeyHaptic(view)
                HealthConnectManager.openHealthConnectSettings(context)
            },
        )

        AnimatedContent(
            targetState = state,
            transitionSpec = { fadeIn() togetherWith fadeOut() },
            label = "inline_health_state",
        ) { current ->
            when (current) {
                HealthCardState.Loading -> InlineLoadingRow("Reading Health Connect…")
                HealthCardState.Unavailable -> InlineMessageRow(
                    text = "Health Connect isn't available on this device.",
                )
                HealthCardState.UpdateRequired -> InlineActionCallout(
                    message = "Health Connect needs an update before data can be read.",
                    actionLabel = "Update",
                    onAction = { HealthConnectManager.openHealthConnectSettings(context) },
                )
                is HealthCardState.NeedsPermission -> InlineActionCallout(
                    message = when {
                        current.backgroundBlocked ->
                            "Allow background access in Health Connect to preview health stats in search."
                        current.missingMetric != null ->
                            "Grant ${current.missingMetric} access in Health Connect to see stats here."
                        else ->
                            "Grant Health Connect permissions to view sleep, steps, and heart rate inline."
                    },
                    actionLabel = "Grant access",
                    onAction = { HealthConnectManager.requestPermissions(context) },
                )
                is HealthCardState.Error -> InlineMessageRow(
                    text = "Couldn't read health data (${current.reason}).",
                )
                is HealthCardState.Ready -> {
                    val data = current.snapshot.map
                    when (mode) {
                        HealthCardMode.OVERVIEW -> HealthOverviewBody(
                            data = data,
                            missingMetrics = current.snapshot.missingMetrics,
                            onGrantMissing = { HealthConnectManager.requestPermissions(context) },
                        )
                        HealthCardMode.SLEEP -> SleepStatsBody(data = data)
                        HealthCardMode.STEPS -> StepsStatsBody(data = data)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HealthOverviewBody(
    data: Map<String, Any?>,
    missingMetrics: Set<String>,
    onGrantMissing: () -> Unit,
) {
    val sleepMin = (data["sleepMinutesLastNight"] as? Long) ?: 0L
    val stepsToday = (data["stepsToday"] as? Long) ?: 0L
    val stepsYesterday = (data["stepsYesterday"] as? Long) ?: 0L
    val stepsAvg7 = (data["stepsAvg7"] as? Long) ?: 0L
    val hasSteps = stepsToday > 0L || stepsYesterday > 0L || stepsAvg7 > 0L
    val latestHr = data["latestHr"] as? Int
    val hrAvg7 = data["hrAvg7"] as? Int
    val hrMin7 = data["hrMin7"] as? Int
    val hrMax7 = data["hrMax7"] as? Int
    val weightKg = data["latestWeightKg"] as? Double
    val exercises = parseExercises(data)

    if (sleepMin <= 0L && !hasSteps && latestHr == null && weightKg == null && exercises.isEmpty()) {
        InlineMessageRow("No health data recorded in the last 7 days.")
        return
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (sleepMin > 0L) {
            SleepSummaryTile(data = data)
        }

        val tiles = buildList<@Composable (Modifier) -> Unit> {
            if (hasSteps) {
                add { mod ->
                    val sub = buildList {
                        if (stepsAvg7 > 0L) add("7d avg ${formatCompactNumber(stepsAvg7)}")
                        else if (stepsYesterday > 0L) add("Yest ${formatCompactNumber(stepsYesterday)}")
                    }.joinToString(" · ")
                    InlineMetricTile(
                        iconRes = R.drawable.rounded_steps_24,
                        accentColor = StepsAccentColor,
                        label = "Steps",
                        value = formatWithCommas(stepsToday),
                        unit = null,
                        subtitle = sub.ifBlank { "Today" },
                        modifier = mod,
                    )
                }
            }
            if (latestHr != null) {
                add { mod ->
                    val sub = buildList {
                        if (hrAvg7 != null && hrAvg7 > 0) add("Avg $hrAvg7")
                        if (hrMin7 != null && hrMax7 != null && hrMin7 > 0 && hrMax7 > 0) add("$hrMin7–$hrMax7")
                    }.joinToString(" · ")
                    InlineMetricTile(
                        iconRes = R.drawable.rounded_ecg_heart_24,
                        accentColor = HeartAccentColor,
                        label = "Heart rate",
                        value = latestHr.toString(),
                        unit = "bpm",
                        subtitle = sub.ifBlank { "Latest" },
                        modifier = mod,
                    )
                }
            }
            if (weightKg != null) {
                add { mod ->
                    InlineMetricTile(
                        iconRes = R.drawable.rounded_scale_24,
                        accentColor = WeightAccentColor,
                        label = "Weight",
                        value = String.format(Locale.US, "%.1f", weightKg),
                        unit = "kg",
                        subtitle = "Latest",
                        modifier = mod,
                    )
                }
            }
        }

        if (tiles.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                tiles.forEach { renderTile ->
                    renderTile(Modifier.weight(1f))
                }
            }
        }

        if (exercises.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                exercises.take(4).forEach { (name, mins) ->
                    InlineInfoPill(
                        iconRes = R.drawable.rounded_fitness_center_24,
                        text = "$name · ${formatDurationMin(mins)}",
                    )
                }
            }
        }

        if (missingMetrics.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "Not granted: ${missingMetrics.joinToString(", ")}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "Grant",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onGrantMissing)
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SleepSummaryTile(data: Map<String, Any?>) {
    val total = (data["sleepMinutesLastNight"] as? Long) ?: 0L
    val deep = (data["sleepDeepMin"] as? Long) ?: 0L
    val rem = (data["sleepRemMin"] as? Long) ?: 0L
    val light = (data["sleepLightMin"] as? Long) ?: 0L
    val awake = (data["sleepAwakeMin"] as? Long) ?: 0L
    val avg7 = (data["sleepAvg7Min"] as? Long) ?: 0L
    val start = (data["sleepStart"] as? String)?.let(::formatIsoTime).orEmpty()
    val end = (data["sleepEnd"] as? String)?.let(::formatIsoTime).orEmpty()

    val subCardColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f)

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = subCardColor,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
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
                ) {
                    Icon(
                        painter = painterResource(R.drawable.rounded_bedtime_24),
                        contentDescription = null,
                        tint = SleepDeepColor,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = formatDurationMin(total),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    if (start.isNotEmpty() && end.isNotEmpty()) {
                        Text(
                            text = "$start–$end",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (avg7 > 0L) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f),
                    ) {
                        Text(
                            text = "7d avg ${formatDurationMin(avg7)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        )
                    }
                }
            }

            val stageSum = deep + rem + light + awake
            if (stageSum > 0L) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(7.dp)
                        .clip(CircleShape),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    if (deep > 0L) {
                        Box(
                            modifier = Modifier
                                .weight(deep.toFloat())
                                .fillMaxHeight()
                                .background(SleepDeepColor),
                        )
                    }
                    if (rem > 0L) {
                        Box(
                            modifier = Modifier
                                .weight(rem.toFloat())
                                .fillMaxHeight()
                                .background(SleepRemColor),
                        )
                    }
                    if (light > 0L) {
                        Box(
                            modifier = Modifier
                                .weight(light.toFloat())
                                .fillMaxHeight()
                                .background(SleepLightColor),
                        )
                    }
                    if (awake > 0L) {
                        Box(
                            modifier = Modifier
                                .weight(awake.toFloat())
                                .fillMaxHeight()
                                .background(SleepAwakeColor),
                        )
                    }
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (deep > 0L) StageLegendDot("Deep", formatDurationMin(deep), SleepDeepColor)
                    if (rem > 0L) StageLegendDot("REM", formatDurationMin(rem), SleepRemColor)
                    if (light > 0L) StageLegendDot("Light", formatDurationMin(light), SleepLightColor)
                    if (awake > 0L) StageLegendDot("Awake", formatDurationMin(awake), SleepAwakeColor)
                }
            }
        }
    }
}

@Composable
private fun StageLegendDot(label: String, value: String, color: Color) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(color),
        )
        Text(
            text = "$label $value",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun SleepStatsBody(data: Map<String, Any?>) {
    val sleepMin = (data["sleepMinutesLastNight"] as? Long) ?: 0L
    val avg7 = (data["sleepAvg7Min"] as? Long) ?: 0L
    val history = parseHistory(data["sleepHistory"], "minutes")

    if (sleepMin <= 0L && history.isEmpty()) {
        InlineMessageRow("No sleep sessions recorded in the last 7 days.")
        return
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (sleepMin > 0L) {
            SleepSummaryTile(data = data)
        } else if (avg7 > 0L) {
            InlineMessageRow("No sleep synced yet for last night · 7-night avg ${formatDurationMin(avg7)}")
        }

        if (history.isNotEmpty()) {
            InlineMiniBarChart(
                title = "7-night history",
                entries = history.map { (day, mins) ->
                    BarChartEntry(
                        label = day,
                        value = mins.toFloat(),
                        valueLabel = formatCompactDuration(mins),
                    )
                },
                accentColor = SleepDeepColor,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StepsStatsBody(data: Map<String, Any?>) {
    val today = (data["stepsToday"] as? Long) ?: 0L
    val yesterday = (data["stepsYesterday"] as? Long) ?: 0L
    val avg7 = (data["stepsAvg7"] as? Long) ?: 0L
    val history = parseHistory(data["stepsHistory"], "steps")
    val hasAny = today > 0L || yesterday > 0L || avg7 > 0L || history.any { it.second > 0L }

    if (!hasAny) {
        InlineMessageRow("No step data recorded in the last 7 days.")
        return
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = formatWithCommas(today),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = "steps today",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 3.dp),
                )
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (yesterday > 0L) {
                    InlineStatTag("Yest ${formatCompactNumber(yesterday)}")
                }
                if (avg7 > 0L) {
                    InlineStatTag("Avg ${formatCompactNumber(avg7)}/d")
                }
            }
        }

        if (history.isNotEmpty()) {
            InlineMiniBarChart(
                title = "Last 7 days",
                entries = history.map { (day, count) ->
                    BarChartEntry(
                        label = day,
                        value = count.toFloat(),
                        valueLabel = if (count > 0L) formatCompactNumber(count) else "–",
                    )
                },
                accentColor = StepsAccentColor,
            )
        }
    }
}

private data class BarChartEntry(
    val label: String,
    val value: Float,
    val valueLabel: String,
)

@Composable
private fun InlineMiniBarChart(
    title: String,
    entries: List<BarChartEntry>,
    accentColor: Color,
) {
    val maxVal = entries.maxOfOrNull { it.value }?.coerceAtLeast(1f) ?: 1f
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                entries.forEachIndexed { idx, entry ->
                    val isLatest = idx == entries.lastIndex
                    val fraction = (entry.value / maxVal).coerceIn(0.08f, 1f)
                    Column(
                        modifier = Modifier.weight(1f),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = entry.valueLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isLatest) {
                                MaterialTheme.colorScheme.onSurface
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            fontWeight = if (isLatest) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1,
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(0.55f)
                                .height(40.dp),
                            contentAlignment = Alignment.BottomCenter,
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .fillMaxHeight(if (entry.value > 0f) fraction else 0.08f)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(
                                        if (isLatest) accentColor else accentColor.copy(alpha = 0.42f),
                                    ),
                            )
                        }
                        Text(
                            text = entry.label,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun InlineDeviceInfoCard(
    containerColor: Color,
    isTopmost: Boolean,
    onCopyText: (label: String, value: String, toastMessage: String) -> Unit,
    onFinishSearch: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val view = LocalView.current
    var refreshTick by remember { mutableIntStateOf(0) }
    var snapshot by remember { mutableStateOf<DeviceTools.DeviceSnapshot?>(null) }

    LaunchedEffect(refreshTick) {
        snapshot = withContext(Dispatchers.IO) {
            DeviceTools.readSnapshot(context)
        }
    }

    val snap = snapshot
    InlineCardShell(
        containerColor = containerColor,
        isTopmost = isTopmost,
        modifier = modifier,
    ) {
        InlineCardHeader(
            title = snap?.deviceName ?: "Device Info",
            badge = snap?.osVersion ?: "Device",
            iconRes = R.drawable.rounded_phone_android_24,
            accentColor = MaterialTheme.colorScheme.primary,
            trailingAction = {
                IconButton(
                    onClick = {
                        HapticUtil.performVirtualKeyHaptic(view)
                        refreshTick++
                    },
                    modifier = Modifier.size(32.dp),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.rounded_refresh_24),
                        contentDescription = "Refresh",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp),
                    )
                }
            },
            onHeaderClick = {
                HapticUtil.performVirtualKeyHaptic(view)
                runCatching {
                    context.startActivity(
                        Intent(Settings.ACTION_DEVICE_INFO_SETTINGS)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                }
                onFinishSearch()
            },
        )

        if (snap == null) {
            InlineLoadingRow("Reading device stats…")
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    snap.batteryPercent?.let { pct ->
                        val tempPart = snap.batteryTempC?.let { String.format(Locale.US, "%.1f°C", it) }
                        val sub = listOfNotNull(snap.batteryStatus, tempPart).joinToString(" · ")
                        InlineProgressMetricTile(
                            label = "Battery",
                            value = "$pct%",
                            subtitle = sub,
                            progress = pct / 100f,
                            accentColor = if (pct <= 20) HeartAccentColor else StepsAccentColor,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (snap.ramAvailBytes != null && snap.ramTotalBytes != null && snap.ramTotalBytes > 0L) {
                        val usedFraction = 1f - (snap.ramAvailBytes.toFloat() / snap.ramTotalBytes.toFloat())
                        InlineProgressMetricTile(
                            label = "RAM free",
                            value = "${formatGib(snap.ramAvailBytes)} GB",
                            subtitle = "of ${formatGib(snap.ramTotalBytes)} GB",
                            progress = usedFraction.coerceIn(0f, 1f),
                            accentColor = SleepLightColor,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (snap.storageAvailBytes != null && snap.storageTotalBytes != null && snap.storageTotalBytes > 0L) {
                        val usedFraction = 1f - (snap.storageAvailBytes.toFloat() / snap.storageTotalBytes.toFloat())
                        InlineProgressMetricTile(
                            label = "Storage free",
                            value = "${formatGib(snap.storageAvailBytes)} GB",
                            subtitle = "of ${formatGib(snap.storageTotalBytes)} GB",
                            progress = usedFraction.coerceIn(0f, 1f),
                            accentColor = SleepDeepColor,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (snap.screenWidthPx != null && snap.screenHeightPx != null) {
                        val dpi = snap.screenDensityDpi?.let { " · $it dpi" }.orEmpty()
                        InlineInfoPill(text = "${snap.screenWidthPx}×${snap.screenHeightPx}$dpi")
                    }
                    snap.uptimeLabel?.let { InlineInfoPill(text = "Up $it") }
                    snap.localIp?.let { ip ->
                        InlineInfoPill(
                            text = "IP $ip",
                            onClick = {
                                HapticUtil.performVirtualKeyHaptic(view)
                                onCopyText("Local IP", ip, "Copied $ip")
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun InlineProgressMetricTile(
    label: String,
    value: String,
    subtitle: String,
    progress: Float,
    accentColor: Color,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f),
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = value,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(progress.coerceIn(0.04f, 1f))
                        .fillMaxHeight()
                        .clip(CircleShape)
                        .background(accentColor),
                )
            }
            if (subtitle.isNotBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun InlineNotificationDigestCard(
    containerColor: Color,
    isTopmost: Boolean,
    onFinishSearch: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val hasAccess = remember { ActiveNotificationStore.hasAccess(context) }
    val items = remember(hasAccess) {
        if (hasAccess) ActiveNotificationStore.all() else emptyList()
    }
    val grouped = remember(items) {
        items.groupBy { it.appLabel }.entries
            .sortedByDescending { it.value.size }
            .take(4)
    }

    InlineCardShell(
        containerColor = containerColor,
        isTopmost = isTopmost,
        modifier = modifier,
    ) {
        InlineCardHeader(
            title = "Notification Digest",
            badge = if (!hasAccess) "Permission" else "${items.size} active",
            iconRes = R.drawable.rounded_notifications_unread_24,
            accentColor = MaterialTheme.colorScheme.primary,
        )

        when {
            !hasAccess -> InlineActionCallout(
                message = "Grant Notification access to preview active notifications inline.",
                actionLabel = "Settings",
                onAction = {
                    runCatching {
                        context.startActivity(
                            Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    }
                },
            )
            grouped.isEmpty() -> InlineMessageRow("All clear — no active notifications.")
            else -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                grouped.forEach { (appLabel, appNotifs) ->
                    val latest: ActiveNotificationItem = appNotifs.first()
                    val preview = buildString {
                        if (latest.title.isNotBlank()) append(latest.title)
                        if (latest.text.isNotBlank()) {
                            if (isNotEmpty()) append(" · ")
                            append(latest.text)
                        }
                    }.ifBlank { "Active notification" }

                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable {
                                HapticUtil.performVirtualKeyHaptic(view)
                                if (ActiveNotificationStore.open(context, latest)) {
                                    onFinishSearch()
                                }
                            },
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(1.dp),
                            ) {
                                Text(
                                    text = appLabel,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = preview,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (appNotifs.size > 1) {
                                InlineStatTag("${appNotifs.size}")
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun InlineFreeSlotsCard(
    query: String,
    containerColor: Color,
    isTopmost: Boolean,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var snapshot by remember(query) { mutableStateOf<CalendarWriteTool.FreeSlotsSnapshot?>(null) }

    LaunchedEffect(query) {
        snapshot = withContext(Dispatchers.IO) {
            val mins = Regex("(\\d{1,3})\\s*(min|minute|minutes|m)\\b", RegexOption.IGNORE_CASE)
                .find(query)
                ?.groupValues
                ?.get(1)
                ?: "30"
            CalendarWriteTool.readFreeSlots(context, mapOf("durationMinutes" to mins))
        }
    }

    val snap = snapshot
    InlineCardShell(
        containerColor = containerColor,
        isTopmost = isTopmost,
        modifier = modifier,
    ) {
        InlineCardHeader(
            title = "Free Slots",
            badge = snap?.let { "${it.minDurationMinutes}m+ · ${it.workdayRange}" } ?: "Calendar",
            iconRes = R.drawable.rounded_schedule_24,
            accentColor = MaterialTheme.colorScheme.primary,
        )

        when {
            snap == null -> InlineLoadingRow("Checking calendar…")
            !snap.hasPermission -> InlineMessageRow("Calendar permission is required to check free slots.")
            snap.error != null -> InlineMessageRow(snap.error)
            snap.slots.isEmpty() -> InlineMessageRow("No open ${snap.minDurationMinutes}m+ windows left today.")
            else -> FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                snap.slots.forEach { slot ->
                    InlineInfoPill(
                        text = "${slot.startLabel}–${slot.endLabel} (${formatDurationMin(slot.durationMinutes)})",
                    )
                }
            }
        }
    }
}

@Composable
private fun InlineTaskListCard(
    containerColor: Color,
    isTopmost: Boolean,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val view = LocalView.current
    var tasks by remember { mutableStateOf<List<AssistantTask>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        tasks = withContext(Dispatchers.IO) {
            TasksRepository.list(context, includeDone = false)
        }
        loaded = true
    }

    val nowMs = remember(tasks) { System.currentTimeMillis() }
    InlineCardShell(
        containerColor = containerColor,
        isTopmost = isTopmost,
        modifier = modifier,
    ) {
        InlineCardHeader(
            title = "Tasks",
            badge = if (!loaded) "Tasks" else "${tasks.size} pending",
            iconRes = R.drawable.rounded_checklist_24,
            accentColor = MaterialTheme.colorScheme.primary,
        )

        when {
            !loaded -> InlineLoadingRow("Loading tasks…")
            tasks.isEmpty() -> InlineMessageRow("No pending tasks.")
            else -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                tasks.take(5).forEach { task ->
                    val dueLabel = remember(task.id, task.dueAt, nowMs) {
                        UniversalLocalSearch.formatDueLabel(task.dueAt, nowMs)
                    }
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable {
                                HapticUtil.performConfirmHaptic(view)
                                TasksRepository.toggleCompleted(context, task.id)
                                tasks = TasksRepository.list(context, includeDone = false)
                            },
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 4.dp, end = 10.dp, top = 4.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Checkbox(
                                checked = task.done,
                                onCheckedChange = {
                                    HapticUtil.performConfirmHaptic(view)
                                    TasksRepository.toggleCompleted(context, task.id)
                                    tasks = TasksRepository.list(context, includeDone = false)
                                },
                                colors = CheckboxDefaults.colors(
                                    checkedColor = MaterialTheme.colorScheme.primary,
                                    uncheckedColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    checkmarkColor = MaterialTheme.colorScheme.onPrimary,
                                ),
                                modifier = Modifier.size(34.dp),
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = task.title,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    textDecoration = if (task.done) TextDecoration.LineThrough else TextDecoration.None,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (!dueLabel.isNullOrBlank()) {
                                    Text(
                                        text = dueLabel,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }
                }
                if (tasks.size > 5) {
                    Text(
                        text = "+${tasks.size - 5} more",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 6.dp, top = 2.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun InlineCardShell(
    containerColor: Color,
    isTopmost: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = containerColor,
        border = if (isTopmost) {
            BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f))
        } else {
            null
        },
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            content()
        }
    }
}

@Composable
private fun InlineCardHeader(
    title: String,
    badge: String,
    @DrawableRes iconRes: Int,
    accentColor: Color,
    trailingAction: (@Composable () -> Unit)? = null,
    onHeaderClick: (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (onHeaderClick != null) {
                    Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(onClick = onHeaderClick)
                } else {
                    Modifier
                },
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(accentColor.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                tint = accentColor,
                modifier = Modifier.size(18.dp),
            )
        }
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.85f),
            ) {
                Text(
                    text = badge,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    maxLines = 1,
                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                )
            }
        }
        trailingAction?.invoke()
    }
}

@Composable
private fun InlineMetricTile(
    @DrawableRes iconRes: Int,
    accentColor: Color,
    label: String,
    value: String,
    unit: String?,
    subtitle: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f),
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Icon(
                    painter = painterResource(iconRes),
                    contentDescription = null,
                    tint = accentColor,
                    modifier = Modifier.size(15.dp),
                )
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    text = value,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!unit.isNullOrBlank()) {
                    Text(
                        text = unit,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 2.dp),
                    )
                }
            }
            if (subtitle.isNotBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun InlineInfoPill(
    text: String,
    @DrawableRes iconRes: Int? = null,
    onClick: (() -> Unit)? = null,
) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.07f),
        modifier = if (onClick != null) {
            Modifier
                .clip(CircleShape)
                .clickable(onClick = onClick)
        } else {
            Modifier
        },
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            if (iconRes != null) {
                Icon(
                    painter = painterResource(iconRes),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(13.dp),
                )
            }
            Text(
                text = text,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun InlineStatTag(text: String) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
        )
    }
}

@Composable
private fun InlineLoadingRow(label: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(16.dp),
            strokeWidth = 2.dp,
            color = MaterialTheme.colorScheme.primary,
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun InlineMessageRow(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun InlineActionCallout(
    message: String,
    actionLabel: String,
    onAction: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        FilledTonalButton(
            onClick = onAction,
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
            modifier = Modifier.height(34.dp),
        ) {
            Text(
                text = actionLabel,
                style = MaterialTheme.typography.labelMedium,
            )
        }
    }
}

private fun hasAnyHealthData(data: Map<String, Any?>): Boolean {
    val sleep = (data["sleepMinutesLastNight"] as? Long) ?: 0L
    val sleepHist = (data["sleepHistory"] as? List<*>)?.isNotEmpty() == true
    val stepsToday = (data["stepsToday"] as? Long) ?: 0L
    val stepsYest = (data["stepsYesterday"] as? Long) ?: 0L
    val stepsAvg = (data["stepsAvg7"] as? Long) ?: 0L
    val hr = data["latestHr"] as? Int
    val weight = data["latestWeightKg"] as? Double
    val ex = (data["exercises"] as? List<*>)?.isNotEmpty() == true
    return sleep > 0L || sleepHist || stepsToday > 0L || stepsYest > 0L || stepsAvg > 0L ||
        hr != null || weight != null || ex
}

private fun parseExercises(data: Map<String, Any?>): List<Pair<String, Long>> =
    (data["exercises"] as? List<*>)?.mapNotNull { entry ->
        (entry as? Map<*, *>)?.let {
            val title = it["title"]?.toString()?.takeIf { s -> s.isNotBlank() } ?: "Workout"
            val minutes = (it["minutes"] as? Long) ?: 0L
            if (minutes > 0L) title to minutes else null
        }
    }.orEmpty()

private fun parseHistory(raw: Any?, valueKey: String): List<Pair<String, Long>> =
    (raw as? List<*>)?.mapNotNull { entry ->
        (entry as? Map<*, *>)?.let {
            val day = shortWeekday(it["date"]?.toString())
            val value = (it[valueKey] as? Long) ?: 0L
            if (day.isNotEmpty()) day to value else null
        }
    }.orEmpty()

private fun shortWeekday(dateIso: String?): String = runCatching {
    when (LocalDate.parse(dateIso).dayOfWeek.name.take(3)) {
        "MON" -> "Mon"
        "TUE" -> "Tue"
        "WED" -> "Wed"
        "THU" -> "Thu"
        "FRI" -> "Fri"
        "SAT" -> "Sat"
        else -> "Sun"
    }
}.getOrDefault("")

private fun formatDurationMin(minutes: Long): String {
    val h = minutes / 60
    val m = minutes % 60
    return when {
        h > 0 && m > 0 -> "${h}h ${m}m"
        h > 0 -> "${h}h"
        else -> "${m}m"
    }
}

private fun formatCompactDuration(minutes: Long): String {
    if (minutes <= 0L) return "–"
    val hours = minutes / 60.0
    return if (hours >= 1.0) {
        val rounded = (hours * 10.0).roundToInt() / 10.0
        if (rounded % 1.0 == 0.0) "${rounded.toInt()}h" else "${rounded}h"
    } else {
        "${minutes}m"
    }
}

private fun formatWithCommas(value: Long): String =
    NumberFormat.getIntegerInstance(Locale.getDefault()).format(value)

private fun formatCompactNumber(value: Long): String = when {
    value >= 10_000L -> String.format(Locale.US, "%.1fk", value / 1000.0)
    value >= 1_000L -> String.format(Locale.US, "%.1fk", value / 1000.0)
    else -> value.toString()
}

private fun formatIsoTime(iso: String): String = runCatching {
    Instant.parse(iso).atZone(ZoneId.systemDefault()).format(InlineTimeFormatter)
}.getOrDefault("")

private fun formatGib(bytes: Long): String =
    String.format(Locale.US, "%.1f", bytes / (1024.0 * 1024.0 * 1024.0))

/*
 * Copyright (c) 2026 sameerasw.com
 * License: MIT License
 *
 * Feature Module: UI - Search Components
 * File: ZeroQueryNowStrip.kt
 * Description: Material 3 Expressive embedded Now Mode dashboard (and legacy ZeroQueryNowStrip
 *              wrapper) displaying time-of-day header, rich Now Playing controls, full-width
 *              on-screen smart action cards, embedded clipboard card, 4-column frequent apps grid,
 *              and 1-tap quick routines strip.
 */

package com.aislingheart.komorebi.ui.components.search

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.annotation.DrawableRes
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.aislingheart.komorebi.R
import com.aislingheart.komorebi.assistant.AssistantRoutine
import com.aislingheart.komorebi.search.ActiveMediaSnapshot
import com.aislingheart.komorebi.search.FrequentAppTile
import com.aislingheart.komorebi.search.ScreenSmartChip
import com.aislingheart.komorebi.search.SmartChipKind
import com.aislingheart.komorebi.search.ZeroQueryNowProvider
import com.aislingheart.komorebi.search.ZeroQueryNowState
import com.aislingheart.komorebi.utils.ClipboardContent
import com.aislingheart.komorebi.utils.HapticUtil
import java.time.LocalTime
import java.util.Locale

@Composable
fun ZeroQueryNowStrip(
    state: ZeroQueryNowState,
    containerColor: Color,
    onLaunchApp: (String) -> Unit,
    onChipFeedback: (String) -> Unit,
    onRefreshMedia: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!state.hasContent) return
    NowModeDashboard(
        state = state,
        containerColor = containerColor,
        onLaunchApp = onLaunchApp,
        onChipFeedback = onChipFeedback,
        onRefreshMedia = onRefreshMedia,
        modifier = modifier,
    )
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
fun NowModeDashboard(
    state: ZeroQueryNowState,
    containerColor: Color,
    onLaunchApp: (String) -> Unit,
    onLongPressApp: (FrequentAppTile) -> Unit = {},
    onChipFeedback: (String) -> Unit,
    onRefreshMedia: () -> Unit,
    onOpenIndexStatus: () -> Unit = {},
    onOpenRoutines: () -> Unit = {},
    routines: List<AssistantRoutine> = emptyList(),
    onRunRoutine: (AssistantRoutine) -> Unit = {},
    onOpenRoutineBuilder: () -> Unit = {},
    clipboardContent: ClipboardContent? = null,
    onClipboardOpenUrl: (String) -> Unit = {},
    onClipboardCopy: (String, String) -> Unit = { _, _ -> },
    onClipboardSaveLink: (String, String) -> Unit = { _, _ -> },
    onClipboardShowQr: (String) -> Unit = {},
    onClipboardCall: (String) -> Unit = {},
    onClipboardText: (String) -> Unit = {},
    onClipboardCompose: (String) -> Unit = {},
    onClipboardUseColor: (String) -> Unit = {},
    onClipboardDismiss: () -> Unit = {},
    onSaveQuicklink: (url: String, label: String) -> Unit = { _, _ -> },
    fallbackApps: List<FrequentAppTile> = emptyList(),
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val view = LocalView.current

    val timeLabel = remember(state.hourBucketLabel) {
        state.hourBucketLabel.ifBlank {
            ZeroQueryNowProvider.hourBucketLabel(LocalTime.now().hour)
        }
    }

    val displayApps = remember(state.frequentApps, fallbackApps) {
        val seen = HashSet<String>(8)
        buildList(8) {
            for (app in state.frequentApps) {
                if (size < 8 && seen.add(app.packageName)) add(app)
            }
            for (app in fallbackApps) {
                if (size < 8 && seen.add(app.packageName)) add(app)
            }
        }
    }

    val hasAnyActiveCard = state.activeMedia != null ||
        state.smartChips.isNotEmpty() ||
        clipboardContent != null ||
        displayApps.isNotEmpty()

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 1. Header Greeting / Context Bar
        NowModeHeaderBar(
            timeLabel = timeLabel,
            onOpenIndexStatus = {
                HapticUtil.performUIHaptic(view)
                onOpenIndexStatus()
            },
            onOpenRoutines = {
                HapticUtil.performUIHaptic(view)
                onOpenRoutines()
            },
        )

        // 2. Rich Now Playing Card
        state.activeMedia?.let { media ->
            RichNowPlayingCard(
                media = media,
                containerColor = containerColor,
                onOpenApp = {
                    if (media.packageName.isNotBlank()) {
                        HapticUtil.performUIHaptic(view)
                        onLaunchApp(media.packageName)
                    }
                },
                onSkipPrevious = {
                    HapticUtil.performUIHaptic(view)
                    ZeroQueryNowProvider.skipMediaPrevious(context)
                    onRefreshMedia()
                },
                onTogglePlayPause = {
                    HapticUtil.performUIHaptic(view)
                    ZeroQueryNowProvider.toggleMediaPlayback(context)
                    onRefreshMedia()
                },
                onSkipNext = {
                    HapticUtil.performUIHaptic(view)
                    ZeroQueryNowProvider.skipMediaNext(context)
                    onRefreshMedia()
                },
            )
        }

        // 3. Full-width On-Screen Context & Smart Actions Cards
        if (state.smartChips.isNotEmpty()) {
            OnScreenEntityCardsSection(
                sourceAppLabel = state.sourceAppLabel,
                chips = state.smartChips,
                containerColor = containerColor,
                onFeedback = onChipFeedback,
                onSaveQuicklink = onSaveQuicklink,
            )
        }

        // 4. Embedded Clipboard Smart Card
        clipboardContent?.let { clip ->
            NowModeClipboardCard(
                content = clip,
                containerColor = containerColor,
                onOpenUrl = onClipboardOpenUrl,
                onCopy = onClipboardCopy,
                onSaveLink = onClipboardSaveLink,
                onShowQr = onClipboardShowQr,
                onCall = onClipboardCall,
                onText = onClipboardText,
                onCompose = onClipboardCompose,
                onUseColor = onClipboardUseColor,
                onDismiss = onClipboardDismiss,
            )
        }

        // 5. Frequent Right Now Apps 4-column Grid (up to 8 apps across 2 rows)
        if (displayApps.isNotEmpty()) {
            FrequentAppsGridCard(
                timeLabel = timeLabel,
                apps = displayApps,
                containerColor = containerColor,
                onLaunchApp = { packageName ->
                    HapticUtil.performUIHaptic(view)
                    onLaunchApp(packageName)
                },
                onLongPressApp = { app ->
                    HapticUtil.performVirtualKeyHaptic(view)
                    onLongPressApp(app)
                },
            )
        }

        // 6. Quick Routines Strip
        QuickRoutinesStripCard(
            routines = routines,
            containerColor = containerColor,
            onRunRoutine = { routine ->
                HapticUtil.performUIHaptic(view)
                onRunRoutine(routine)
            },
            onOpenRoutineBuilder = {
                HapticUtil.performUIHaptic(view)
                onOpenRoutineBuilder()
            },
        )

        // 7. Minimal status card when fresh install / nothing active yet
        if (!hasAnyActiveCard) {
            NowModeEmptyStatusCard(
                containerColor = containerColor,
                onOpenIndexStatus = {
                    HapticUtil.performUIHaptic(view)
                    onOpenIndexStatus()
                },
                onOpenRoutineBuilder = {
                    HapticUtil.performUIHaptic(view)
                    onOpenRoutineBuilder()
                },
            )
        }
    }
}

@Composable
private fun NowModeHeaderBar(
    timeLabel: String,
    onOpenIndexStatus: () -> Unit,
    onOpenRoutines: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(1.dp),
        ) {
            Text(
                text = timeLabel,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "Now Mode",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            HeaderQuickPill(
                label = "Index",
                iconRes = R.drawable.rounded_speed_24,
                onClick = onOpenIndexStatus,
            )
            HeaderQuickPill(
                label = "Routines",
                iconRes = R.drawable.rounded_auto_awesome_24,
                onClick = onOpenRoutines,
            )
        }
    }
}

@Composable
private fun HeaderQuickPill(
    label: String,
    @DrawableRes iconRes: Int,
    onClick: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .clip(CircleShape)
            .clickable(onClick = onClick),
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(
                painter = painterResource(id = iconRes),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(14.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun RichNowPlayingCard(
    media: ActiveMediaSnapshot,
    containerColor: Color,
    onOpenApp: () -> Unit,
    onSkipPrevious: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSkipNext: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        color = containerColor,
        tonalElevation = 2.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .clickable(enabled = media.packageName.isNotBlank(), onClick = onOpenApp)
                    .padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(
                            if (media.isPlaying) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerHighest
                            },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(id = R.drawable.rounded_music_note_24),
                        contentDescription = null,
                        tint = if (media.isPlaying) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.size(24.dp),
                    )
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = if (media.isPlaying) {
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerHighest
                            },
                        ) {
                            Text(
                                text = if (media.isPlaying) "Playing • ${media.appLabel}" else "Paused • ${media.appLabel}",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = if (media.isPlaying) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                            )
                        }
                    }

                    Text(
                        text = media.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )

                    if (media.artist.isNotBlank()) {
                        Text(
                            text = media.artist,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                FilledTonalIconButton(
                    onClick = onSkipPrevious,
                    modifier = Modifier.size(42.dp),
                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    ),
                ) {
                    Icon(
                        painter = painterResource(id = R.drawable.rounded_skip_previous_24),
                        contentDescription = "Previous track",
                        modifier = Modifier.size(20.dp),
                    )
                }

                FilledTonalButton(
                    onClick = onTogglePlayPause,
                    shape = CircleShape,
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                ) {
                    Icon(
                        painter = painterResource(
                            id = if (media.isPlaying) {
                                R.drawable.rounded_pause_24
                            } else {
                                R.drawable.rounded_play_arrow_24
                            },
                        ),
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (media.isPlaying) "Pause" else "Play",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                }

                FilledTonalIconButton(
                    onClick = onSkipNext,
                    modifier = Modifier.size(42.dp),
                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    ),
                ) {
                    Icon(
                        painter = painterResource(id = R.drawable.rounded_skip_next_24),
                        contentDescription = "Next track",
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OnScreenEntityCardsSection(
    sourceAppLabel: String?,
    chips: List<ScreenSmartChip>,
    containerColor: Color,
    onFeedback: (String) -> Unit,
    onSaveQuicklink: (url: String, label: String) -> Unit,
) {
    val context = LocalContext.current
    val view = LocalView.current

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                painter = painterResource(id = R.drawable.rounded_auto_awesome_24),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(14.dp),
            )
            Text(
                text = if (!sourceAppLabel.isNullOrBlank()) {
                    "On screen • $sourceAppLabel"
                } else {
                    "On screen context"
                },
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        chips.forEach { chip ->
            OnScreenEntityActionCard(
                chip = chip,
                containerColor = containerColor,
                onPrimaryAction = {
                    HapticUtil.performUIHaptic(view)
                    val feedback = when (chip.kind) {
                        SmartChipKind.EMAIL -> {
                            val opened = runCatching {
                                context.startActivity(
                                    Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:${chip.value}")).apply {
                                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    },
                                )
                                true
                            }.getOrDefault(false)
                            if (opened) "Composing to ${chip.value}" else ZeroQueryNowProvider.executeSmartChip(context, chip)
                        }
                        else -> ZeroQueryNowProvider.executeSmartChip(context, chip)
                    }
                    onFeedback(feedback)
                },
                onSecondaryAction = {
                    HapticUtil.performUIHaptic(view)
                    when (chip.kind) {
                        SmartChipKind.URL -> {
                            val normalizedUrl = normalizeUrl(chip.value)
                            val host = runCatching { Uri.parse(normalizedUrl).host }.getOrNull()
                                ?.takeIf { it.isNotBlank() } ?: chip.label
                            onSaveQuicklink(normalizedUrl, host)
                        }
                        SmartChipKind.PHONE -> {
                            val opened = runCatching {
                                context.startActivity(
                                    Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:${Uri.encode(chip.value)}")).apply {
                                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    },
                                )
                                true
                            }.getOrDefault(false)
                            onFeedback(if (opened) "Messaging ${chip.label}" else "Could not open messages")
                        }
                        SmartChipKind.EMAIL, SmartChipKind.ADDRESS -> {
                            copySimple(context, chip.label, chip.value)
                            onFeedback("Copied ${chip.value}")
                        }
                        else -> Unit
                    }
                },
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OnScreenEntityActionCard(
    chip: ScreenSmartChip,
    containerColor: Color,
    onPrimaryAction: () -> Unit,
    onSecondaryAction: () -> Unit,
) {
    val (badgeBg, badgeFg, categoryLabel) = when (chip.kind) {
        SmartChipKind.OTP_CODE -> Triple(
            MaterialTheme.colorScheme.primaryContainer,
            MaterialTheme.colorScheme.onPrimaryContainer,
            "Verification code",
        )
        SmartChipKind.URL -> Triple(
            MaterialTheme.colorScheme.secondaryContainer,
            MaterialTheme.colorScheme.onSecondaryContainer,
            "Link on screen",
        )
        SmartChipKind.ADDRESS -> Triple(
            MaterialTheme.colorScheme.tertiaryContainer,
            MaterialTheme.colorScheme.onTertiaryContainer,
            "Address",
        )
        SmartChipKind.PHONE -> Triple(
            MaterialTheme.colorScheme.tertiaryContainer,
            MaterialTheme.colorScheme.onTertiaryContainer,
            "Phone number",
        )
        SmartChipKind.EMAIL -> Triple(
            MaterialTheme.colorScheme.secondaryContainer,
            MaterialTheme.colorScheme.onSecondaryContainer,
            "Email address",
        )
        SmartChipKind.DATE_TIME -> Triple(
            MaterialTheme.colorScheme.secondaryContainer,
            MaterialTheme.colorScheme.onSecondaryContainer,
            "Date & time",
        )
        SmartChipKind.TRACKING_OR_FLIGHT -> Triple(
            MaterialTheme.colorScheme.surfaceContainerHighest,
            MaterialTheme.colorScheme.onSurface,
            "Tracking / Flight",
        )
    }

    val (primaryLabel, primaryIconRes) = when (chip.kind) {
        SmartChipKind.OTP_CODE -> "Copy" to R.drawable.rounded_content_copy_24
        SmartChipKind.URL -> "Open" to R.drawable.rounded_open_in_new_24
        SmartChipKind.ADDRESS -> "Navigate" to R.drawable.rounded_navigation_24
        SmartChipKind.PHONE -> "Call" to R.drawable.rounded_call_24
        SmartChipKind.EMAIL -> "Compose" to R.drawable.rounded_mail_24
        SmartChipKind.DATE_TIME -> "Create Event" to R.drawable.rounded_calendar_clock_24
        SmartChipKind.TRACKING_OR_FLIGHT -> "Copy" to R.drawable.rounded_content_copy_24
    }

    val secondarySpec: Pair<String, Int>? = when (chip.kind) {
        SmartChipKind.URL -> "Save Quicklink" to R.drawable.rounded_bookmark_24
        SmartChipKind.PHONE -> "Text" to R.drawable.rounded_chat_bubble_24
        SmartChipKind.EMAIL -> "Copy" to R.drawable.rounded_content_copy_24
        SmartChipKind.ADDRESS -> "Copy" to R.drawable.rounded_content_copy_24
        else -> null
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        color = containerColor,
        tonalElevation = 1.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(badgeBg),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(id = chipIconRes(chip.kind)),
                        contentDescription = null,
                        tint = badgeFg,
                        modifier = Modifier.size(20.dp),
                    )
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = categoryLabel,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                    Text(
                        text = if (chip.kind == SmartChipKind.OTP_CODE) chip.value else chip.label,
                        style = if (chip.kind == SmartChipKind.OTP_CODE) {
                            MaterialTheme.typography.headlineSmall
                        } else {
                            MaterialTheme.typography.titleSmall
                        },
                        fontFamily = if (chip.kind == SmartChipKind.OTP_CODE || chip.kind == SmartChipKind.TRACKING_OR_FLIGHT) {
                            FontFamily.Monospace
                        } else {
                            FontFamily.Default
                        },
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (chip.kind == SmartChipKind.URL && chip.value != chip.label) {
                        Text(
                            text = chip.value,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                FilledTonalButton(
                    onClick = onPrimaryAction,
                    shape = CircleShape,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                ) {
                    Icon(
                        painter = painterResource(id = primaryIconRes),
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = primaryLabel,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                }

                if (secondarySpec != null) {
                    OutlinedButton(
                        onClick = onSecondaryAction,
                        shape = CircleShape,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                    ) {
                        Icon(
                            painter = painterResource(id = secondarySpec.second),
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = secondarySpec.first,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NowModeClipboardCard(
    content: ClipboardContent,
    containerColor: Color,
    onOpenUrl: (String) -> Unit,
    onCopy: (String, String) -> Unit,
    onSaveLink: (String, String) -> Unit,
    onShowQr: (String) -> Unit,
    onCall: (String) -> Unit,
    onText: (String) -> Unit,
    onCompose: (String) -> Unit,
    onUseColor: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val (typeLabel, preview, iconRes) = when (content) {
        is ClipboardContent.Url -> Triple("URL", content.url, R.drawable.rounded_link_24)
        is ClipboardContent.Phone -> Triple("Phone", content.number, R.drawable.rounded_call_24)
        is ClipboardContent.Email -> Triple("Email", content.address, R.drawable.rounded_mail_24)
        is ClipboardContent.HexColor -> Triple("Color", content.code, R.drawable.rounded_content_copy_24)
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        color = containerColor,
        tonalElevation = 1.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.secondaryContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(id = iconRes),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.size(18.dp),
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Clipboard • $typeLabel",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = preview.take(90),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.size(32.dp),
                ) {
                    Icon(
                        painter = painterResource(id = R.drawable.rounded_close_24),
                        contentDescription = "Dismiss clipboard",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                when (content) {
                    is ClipboardContent.Url -> {
                        FilledTonalButton(
                            onClick = { onOpenUrl(content.url) },
                            shape = CircleShape,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        ) { Text("Open", style = MaterialTheme.typography.labelMedium) }
                        OutlinedButton(
                            onClick = { onSaveLink(content.url, content.host) },
                            shape = CircleShape,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        ) { Text("Save Quicklink", style = MaterialTheme.typography.labelMedium) }
                        TextButton(onClick = { onCopy(typeLabel, content.url) }) { Text("Copy") }
                        TextButton(onClick = { onShowQr(content.url) }) { Text("QR") }
                    }
                    is ClipboardContent.Phone -> {
                        FilledTonalButton(
                            onClick = { onCall(content.number) },
                            shape = CircleShape,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        ) { Text("Call", style = MaterialTheme.typography.labelMedium) }
                        OutlinedButton(
                            onClick = { onText(content.number) },
                            shape = CircleShape,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        ) { Text("Text", style = MaterialTheme.typography.labelMedium) }
                        TextButton(onClick = { onCopy(typeLabel, content.number) }) { Text("Copy") }
                    }
                    is ClipboardContent.Email -> {
                        FilledTonalButton(
                            onClick = { onCompose(content.address) },
                            shape = CircleShape,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        ) { Text("Compose", style = MaterialTheme.typography.labelMedium) }
                        TextButton(onClick = { onCopy(typeLabel, content.address) }) { Text("Copy") }
                    }
                    is ClipboardContent.HexColor -> {
                        FilledTonalButton(
                            onClick = { onUseColor(content.code) },
                            shape = CircleShape,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        ) { Text("Use", style = MaterialTheme.typography.labelMedium) }
                        TextButton(onClick = { onCopy(typeLabel, content.code) }) { Text("Copy") }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FrequentAppsGridCard(
    timeLabel: String,
    apps: List<FrequentAppTile>,
    containerColor: Color,
    onLaunchApp: (String) -> Unit,
    onLongPressApp: (FrequentAppTile) -> Unit,
) {
    val rows = remember(apps) { apps.take(8).chunked(4) }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        color = containerColor,
        tonalElevation = 1.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    painter = painterResource(id = R.drawable.rounded_schedule_24),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(15.dp),
                )
                Text(
                    text = "$timeLabel apps",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            rows.forEach { rowApps ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    rowApps.forEach { app ->
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(16.dp))
                                .combinedClickable(
                                    onClick = { onLaunchApp(app.packageName) },
                                    onLongClick = { onLongPressApp(app) },
                                )
                                .padding(vertical = 6.dp, horizontal = 4.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            if (app.icon != null) {
                                Image(
                                    bitmap = app.icon,
                                    contentDescription = app.appName,
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier
                                        .size(44.dp)
                                        .clip(RoundedCornerShape(13.dp)),
                                )
                            } else {
                                Box(
                                    modifier = Modifier
                                        .size(44.dp)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.secondaryContainer),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        painter = painterResource(id = R.drawable.rounded_apps_24),
                                        contentDescription = app.appName,
                                        tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                        modifier = Modifier.size(22.dp),
                                    )
                                }
                            }

                            Text(
                                text = app.appName,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }

                    repeat((4 - rowApps.size).coerceAtLeast(0)) {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickRoutinesStripCard(
    routines: List<AssistantRoutine>,
    containerColor: Color,
    onRunRoutine: (AssistantRoutine) -> Unit,
    onOpenRoutineBuilder: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        color = containerColor,
        tonalElevation = 1.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        painter = painterResource(id = R.drawable.rounded_auto_awesome_24),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(15.dp),
                    )
                    Text(
                        text = "Quick Routines",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Surface(
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable(onClick = onOpenRoutineBuilder),
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primaryContainer,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            painter = painterResource(id = R.drawable.rounded_add_24),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = "New Routine",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                }
            }

            if (routines.isNotEmpty()) {
                LazyRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(horizontal = 2.dp),
                ) {
                    items(
                        items = routines,
                        key = { it.id },
                    ) { routine ->
                        val displayName = remember(routine.name) {
                            routine.name.trim().replaceFirstChar { ch ->
                                if (ch.isLowerCase()) ch.titlecase(Locale.getDefault()) else ch.toString()
                            }
                        }
                        Surface(
                            modifier = Modifier
                                .clip(RoundedCornerShape(16.dp))
                                .clickable { onRunRoutine(routine) },
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(
                                    painter = painterResource(id = R.drawable.rounded_play_arrow_24),
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.size(16.dp),
                                )
                                Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                    Text(
                                        text = displayName,
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = "${routine.steps.size} ${if (routine.steps.size == 1) "step" else "steps"}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.72f),
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                Text(
                    text = "Automate multi-step actions like Bedtime or Focus with one tap.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun NowModeEmptyStatusCard(
    containerColor: Color,
    onOpenIndexStatus: () -> Unit,
    onOpenRoutineBuilder: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        color = containerColor,
        tonalElevation = 1.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(id = R.drawable.rounded_auto_awesome_24),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Ready for what's next",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "Now Playing controls, on-screen smart actions, and time-aware apps appear here automatically as you use your phone.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilledTonalButton(
                    onClick = onOpenIndexStatus,
                    shape = CircleShape,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                ) {
                    Text("Index Status", style = MaterialTheme.typography.labelMedium)
                }
                OutlinedButton(
                    onClick = onOpenRoutineBuilder,
                    shape = CircleShape,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                ) {
                    Text("New Routine", style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

private fun normalizeUrl(raw: String): String =
    if (raw.startsWith("http://", ignoreCase = true) || raw.startsWith("https://", ignoreCase = true)) {
        raw
    } else {
        "https://$raw"
    }

private fun copySimple(context: Context, label: String, value: String) {
    runCatching {
        ContextCompat.getSystemService(context, ClipboardManager::class.java)
            ?.setPrimaryClip(ClipData.newPlainText(label, value))
    }
}

@DrawableRes
private fun chipIconRes(kind: SmartChipKind): Int = when (kind) {
    SmartChipKind.OTP_CODE -> R.drawable.rounded_key_24
    SmartChipKind.URL -> R.drawable.rounded_link_24
    SmartChipKind.PHONE -> R.drawable.rounded_call_24
    SmartChipKind.EMAIL -> R.drawable.rounded_mail_24
    SmartChipKind.ADDRESS -> R.drawable.rounded_location_on_24
    SmartChipKind.DATE_TIME -> R.drawable.rounded_calendar_clock_24
    SmartChipKind.TRACKING_OR_FLIGHT -> R.drawable.rounded_local_shipping_24
}

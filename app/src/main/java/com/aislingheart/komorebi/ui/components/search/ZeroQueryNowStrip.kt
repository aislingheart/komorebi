/*
 * Copyright (c) 2026 sameerasw.com
 * License: MIT License
 *
 * Feature Module: UI - Search Components
 * File: ZeroQueryNowStrip.kt
 * Description: Material 3 Expressive zero-query contextual "Now" strip displaying on-screen smart chips,
 *              a compact Now Playing media bar, and a time-aware frequent apps dock.
 */

package com.aislingheart.komorebi.ui.components.search

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aislingheart.komorebi.R
import com.aislingheart.komorebi.search.ActiveMediaSnapshot
import com.aislingheart.komorebi.search.FrequentAppTile
import com.aislingheart.komorebi.search.ScreenSmartChip
import com.aislingheart.komorebi.search.SmartChipKind
import com.aislingheart.komorebi.search.ZeroQueryNowProvider
import com.aislingheart.komorebi.search.ZeroQueryNowState
import com.aislingheart.komorebi.utils.HapticUtil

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

    val context = LocalContext.current
    val view = LocalView.current

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (state.smartChips.isNotEmpty()) {
            OnScreenSmartChipsRow(
                sourceAppLabel = state.sourceAppLabel,
                chips = state.smartChips,
                onChipClick = { chip ->
                    HapticUtil.performUIHaptic(view)
                    val feedback = ZeroQueryNowProvider.executeSmartChip(context, chip)
                    onChipFeedback(feedback)
                },
            )
        }

        state.activeMedia?.let { media ->
            NowPlayingMiniBar(
                media = media,
                containerColor = containerColor,
                onOpenApp = {
                    if (media.packageName.isNotBlank()) {
                        HapticUtil.performUIHaptic(view)
                        onLaunchApp(media.packageName)
                    }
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

        if (state.frequentApps.isNotEmpty()) {
            FrequentAppsDockCard(
                hourBucketLabel = state.hourBucketLabel,
                apps = state.frequentApps,
                containerColor = containerColor,
                onLaunchApp = { packageName ->
                    HapticUtil.performUIHaptic(view)
                    onLaunchApp(packageName)
                },
            )
        }
    }
}

@Composable
private fun OnScreenSmartChipsRow(
    sourceAppLabel: String?,
    chips: List<ScreenSmartChip>,
    onChipClick: (ScreenSmartChip) -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 6.dp),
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
                    "On screen"
                },
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        LazyRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(horizontal = 2.dp),
        ) {
            items(
                items = chips,
                key = { it.id },
            ) { chip ->
                SmartActionPillChip(
                    chip = chip,
                    onClick = { onChipClick(chip) },
                )
            }
        }
    }
}

@Composable
private fun SmartActionPillChip(
    chip: ScreenSmartChip,
    onClick: () -> Unit,
) {
    val (chipContainer, chipContent) = when (chip.kind) {
        SmartChipKind.OTP_CODE ->
            MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer

        SmartChipKind.URL, SmartChipKind.DATE_TIME ->
            MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer

        SmartChipKind.ADDRESS, SmartChipKind.PHONE ->
            MaterialTheme.colorScheme.tertiaryContainer to MaterialTheme.colorScheme.onTertiaryContainer

        SmartChipKind.EMAIL, SmartChipKind.TRACKING_OR_FLIGHT ->
            MaterialTheme.colorScheme.surfaceContainerHigh to MaterialTheme.colorScheme.onSurface
    }

    Surface(
        modifier = Modifier
            .clip(CircleShape)
            .clickable(onClick = onClick),
        shape = CircleShape,
        color = chipContainer,
        tonalElevation = 1.dp,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                painter = painterResource(id = chipIconRes(chip.kind)),
                contentDescription = null,
                tint = chipContent,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = chip.label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = chipContent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 176.dp),
            )
            Text(
                text = chip.actionLabel,
                style = MaterialTheme.typography.labelSmall,
                color = chipContent.copy(alpha = 0.72f),
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun NowPlayingMiniBar(
    media: ActiveMediaSnapshot,
    containerColor: Color,
    onOpenApp: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSkipNext: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        color = containerColor,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(14.dp))
                    .clickable(enabled = media.packageName.isNotBlank(), onClick = onOpenApp)
                    .padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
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
                        modifier = Modifier.size(20.dp),
                    )
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(1.dp),
                ) {
                    Text(
                        text = media.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = if (media.artist.isNotBlank()) {
                            "${media.artist} • ${media.appLabel}"
                        } else {
                            media.appLabel
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                FilledTonalIconButton(
                    onClick = onTogglePlayPause,
                    modifier = Modifier.size(40.dp),
                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                        containerColor = if (media.isPlaying) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.secondaryContainer
                        },
                        contentColor = if (media.isPlaying) {
                            MaterialTheme.colorScheme.onPrimary
                        } else {
                            MaterialTheme.colorScheme.onSecondaryContainer
                        },
                    ),
                ) {
                    Icon(
                        painter = painterResource(
                            id = if (media.isPlaying) {
                                R.drawable.rounded_pause_24
                            } else {
                                R.drawable.rounded_play_arrow_24
                            },
                        ),
                        contentDescription = if (media.isPlaying) "Pause" else "Play",
                        modifier = Modifier.size(20.dp),
                    )
                }

                FilledTonalIconButton(
                    onClick = onSkipNext,
                    modifier = Modifier.size(36.dp),
                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    ),
                ) {
                    Icon(
                        painter = painterResource(id = R.drawable.rounded_skip_next_24),
                        contentDescription = "Next track",
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun FrequentAppsDockCard(
    hourBucketLabel: String,
    apps: List<FrequentAppTile>,
    containerColor: Color,
    onLaunchApp: (String) -> Unit,
) {
    val visibleApps = apps.take(5)

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        color = containerColor,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    painter = painterResource(id = R.drawable.rounded_schedule_24),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(14.dp),
                )
                Text(
                    text = "$hourBucketLabel apps",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                visibleApps.forEach { app ->
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(16.dp))
                            .clickable { onLaunchApp(app.packageName) }
                            .padding(vertical = 4.dp, horizontal = 2.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        if (app.icon != null) {
                            Image(
                                bitmap = app.icon,
                                contentDescription = app.appName,
                                contentScale = ContentScale.Fit,
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(RoundedCornerShape(12.dp)),
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.secondaryContainer),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    painter = painterResource(id = R.drawable.rounded_apps_24),
                                    contentDescription = app.appName,
                                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.size(20.dp),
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

                repeat((5 - visibleApps.size).coerceAtLeast(0)) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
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

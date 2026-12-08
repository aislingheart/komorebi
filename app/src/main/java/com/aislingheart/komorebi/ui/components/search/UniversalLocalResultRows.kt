/*
 * Copyright (c) 2026 sameerasw.com
 * License: MIT License
 *
 * Feature Module: UI - Search Components
 * File: UniversalLocalResultRows.kt
 * Description: Material 3 Expressive inline result sections for local tasks, clipboard history,
 *              and assistant memories inside Komorebi Search.
 */

package com.aislingheart.komorebi.ui.components.search

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aislingheart.komorebi.R
import com.aislingheart.komorebi.assistant.AssistantTask
import com.aislingheart.komorebi.assistant.MemoryEntry
import com.aislingheart.komorebi.launcher.ClipboardEntry
import com.aislingheart.komorebi.search.UniversalLocalSearch
import com.aislingheart.komorebi.ui.core.containers.RoundedCardContainer
import com.aislingheart.komorebi.utils.HapticUtil

@Composable
fun UniversalLocalTasksSection(
    tasks: List<AssistantTask>,
    containerColor: Color,
    onToggleTask: (AssistantTask) -> Unit,
    onDeleteTask: (AssistantTask) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (tasks.isEmpty()) return
    val view = LocalView.current
    val nowMs = remember(tasks) { System.currentTimeMillis() }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        UniversalLocalSectionHeader(title = "Tasks")
        RoundedCardContainer {
            tasks.forEach { task ->
                val dueLabel = remember(task.id, task.dueAt, nowMs) {
                    UniversalLocalSearch.formatDueLabel(task.dueAt, nowMs)
                }
                val isOverdue = !task.done && task.dueAt != null && task.dueAt > 0L && task.dueAt < nowMs
                val subtitleText = when {
                    dueLabel != null -> dueLabel
                    task.done -> "Completed"
                    else -> ""
                }

                Surface(
                    onClick = {
                        HapticUtil.performConfirmHaptic(view)
                        onToggleTask(task)
                    },
                    color = containerColor,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 6.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Checkbox(
                            checked = task.done,
                            onCheckedChange = {
                                HapticUtil.performConfirmHaptic(view)
                                onToggleTask(task)
                            },
                            colors = CheckboxDefaults.colors(
                                checkedColor = MaterialTheme.colorScheme.primary,
                                uncheckedColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                checkmarkColor = MaterialTheme.colorScheme.onPrimary,
                            ),
                        )

                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = task.title,
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Medium,
                                color = if (task.done) {
                                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f)
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
                                textDecoration = if (task.done) {
                                    TextDecoration.LineThrough
                                } else {
                                    TextDecoration.None
                                },
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (subtitleText.isNotBlank()) {
                                Text(
                                    text = subtitleText,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = if (isOverdue) FontWeight.Medium else FontWeight.Normal,
                                    color = if (isOverdue) {
                                        MaterialTheme.colorScheme.error
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }

                        UniversalPillBadge(
                            text = "Task",
                            containerColor = MaterialTheme.colorScheme.secondaryContainer,
                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        )

                        IconButton(
                            onClick = {
                                HapticUtil.performVirtualKeyHaptic(view)
                                onDeleteTask(task)
                            },
                            modifier = Modifier.size(36.dp),
                        ) {
                            Icon(
                                painter = painterResource(id = R.drawable.rounded_delete_24),
                                contentDescription = "Delete task",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun UniversalLocalClipboardSection(
    entries: List<ClipboardEntry>,
    containerColor: Color,
    onCopyEntry: (ClipboardEntry) -> Unit,
    onTogglePin: (ClipboardEntry) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (entries.isEmpty()) return
    val view = LocalView.current

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        UniversalLocalSectionHeader(title = "Clipboard")
        RoundedCardContainer {
            entries.forEach { entry ->
                val preview = remember(entry.id, entry.text) {
                    entry.text.replace("\r\n", " ").replace('\n', ' ').trim()
                }
                val iconRes = remember(entry.contentType) {
                    clipboardContentIconRes(entry.contentType)
                }
                val isMonospace = entry.contentType == "code" || entry.contentType == "color"

                Surface(
                    onClick = {
                        HapticUtil.performConfirmHaptic(view)
                        onCopyEntry(entry)
                    },
                    color = containerColor,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 14.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(
                                    if (entry.pinned) {
                                        MaterialTheme.colorScheme.primaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.secondaryContainer
                                    },
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                painter = painterResource(id = iconRes),
                                contentDescription = null,
                                tint = if (entry.pinned) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSecondaryContainer
                                },
                                modifier = Modifier.size(20.dp),
                            )
                        }

                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Text(
                                text = preview,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                fontFamily = if (isMonospace) FontFamily.Monospace else FontFamily.Default,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                if (entry.pinned) {
                                    UniversalPillBadge(
                                        text = "Pinned",
                                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                    )
                                }
                                UniversalPillBadge(
                                    text = clipboardTypeLabel(entry.contentType),
                                    containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Text(
                                    text = "Tap to copy",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }

                        IconButton(
                            onClick = {
                                HapticUtil.performVirtualKeyHaptic(view)
                                onTogglePin(entry)
                            },
                            modifier = Modifier.size(36.dp),
                        ) {
                            Icon(
                                painter = painterResource(id = R.drawable.rounded_push_pin_24),
                                contentDescription = if (entry.pinned) "Unpin clip" else "Pin clip",
                                tint = if (entry.pinned) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier.size(18.dp),
                            )
                        }

                        IconButton(
                            onClick = {
                                HapticUtil.performConfirmHaptic(view)
                                onCopyEntry(entry)
                            },
                            modifier = Modifier.size(36.dp),
                        ) {
                            Icon(
                                painter = painterResource(id = R.drawable.rounded_content_copy_24),
                                contentDescription = "Copy clip",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun UniversalLocalMemoriesSection(
    memories: List<MemoryEntry>,
    containerColor: Color,
    onCopyMemory: (MemoryEntry) -> Unit,
    onForgetMemory: (MemoryEntry) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (memories.isEmpty()) return
    val view = LocalView.current

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        UniversalLocalSectionHeader(title = "Memories")
        RoundedCardContainer {
            memories.forEach { memory ->
                val isSensitive = remember(memory.key) {
                    UniversalLocalSearch.isSensitiveMemoryKey(memory.key)
                }
                var revealed by remember(memory.key, memory.updatedAt) {
                    mutableStateOf(false)
                }
                val preview = remember(memory.key, memory.value, revealed) {
                    UniversalLocalSearch.formatMemoryPreview(
                        key = memory.key,
                        value = memory.value,
                        revealed = revealed,
                    )
                }

                Surface(
                    onClick = {
                        HapticUtil.performConfirmHaptic(view)
                        onCopyMemory(memory)
                    },
                    color = containerColor,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 14.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(
                                    if (isSensitive) {
                                        MaterialTheme.colorScheme.tertiaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.secondaryContainer
                                    },
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                painter = painterResource(
                                    id = if (isSensitive) {
                                        R.drawable.rounded_lock_24
                                    } else {
                                        R.drawable.rounded_psychology_24
                                    },
                                ),
                                contentDescription = null,
                                tint = if (isSensitive) {
                                    MaterialTheme.colorScheme.onTertiaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSecondaryContainer
                                },
                                modifier = Modifier.size(20.dp),
                            )
                        }

                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = memory.key,
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = preview,
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = if (isSensitive) FontFamily.Monospace else FontFamily.Default,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }

                        UniversalPillBadge(
                            text = "Memory",
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        )

                        if (isSensitive) {
                            IconButton(
                                onClick = {
                                    HapticUtil.performUIHaptic(view)
                                    revealed = !revealed
                                },
                                modifier = Modifier.size(36.dp),
                            ) {
                                Icon(
                                    painter = painterResource(
                                        id = if (revealed) {
                                            R.drawable.rounded_visibility_off_24
                                        } else {
                                            R.drawable.rounded_visibility_24
                                        },
                                    ),
                                    contentDescription = if (revealed) "Hide value" else "Reveal value",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }

                        IconButton(
                            onClick = {
                                HapticUtil.performVirtualKeyHaptic(view)
                                onForgetMemory(memory)
                            },
                            modifier = Modifier.size(36.dp),
                        ) {
                            Icon(
                                painter = painterResource(id = R.drawable.rounded_delete_24),
                                contentDescription = "Forget memory",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun UniversalLocalSectionHeader(
    title: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        fontWeight = FontWeight.SemiBold,
        modifier = modifier.padding(start = 16.dp, top = 8.dp, bottom = 4.dp),
    )
}

@Composable
private fun UniversalPillBadge(
    text: String,
    containerColor: Color,
    contentColor: Color,
) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = containerColor,
        contentColor = contentColor,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
        )
    }
}

private fun clipboardContentIconRes(contentType: String): Int = when (contentType.lowercase()) {
    "url" -> R.drawable.rounded_link_24
    "code" -> R.drawable.rounded_code_24
    "color" -> R.drawable.rounded_palette_24
    else -> R.drawable.rounded_content_paste_24
}

private fun clipboardTypeLabel(contentType: String): String = when (contentType.lowercase()) {
    "url" -> "Link"
    "code" -> "Code"
    "color" -> "Color"
    else -> "Clip"
}

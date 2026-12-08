/*
 * Copyright (c) 2026 sameerasw.com
 * License: MIT License
 *
 * Feature Module: UI - Search Components
 * File: RoutineAndAliasComponents.kt
 * Description: Material 3 Expressive inline routine runner card, visual routine builder dialog,
 *              custom alias assignment dialog, and aliases/hidden items manager dialog.
 */

package com.aislingheart.komorebi.ui.components.search

import android.os.Handler
import android.os.Looper
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.aislingheart.komorebi.R
import com.aislingheart.komorebi.assistant.AssistantRoutine
import com.aislingheart.komorebi.assistant.RoutineRepository
import com.aislingheart.komorebi.assistant.RoutineStepProgress
import com.aislingheart.komorebi.assistant.RoutinesEngine
import com.aislingheart.komorebi.assistant.StepStatus
import com.aislingheart.komorebi.search.AliasTargetKind
import com.aislingheart.komorebi.search.CustomAlias
import com.aislingheart.komorebi.search.CustomAliasRepository
import com.aislingheart.komorebi.utils.HapticUtil
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val RoutineSuccessGreen = Color(0xFF2E7D32)

@Composable
fun InlineRoutineRunnerCard(
    routine: AssistantRoutine,
    alias: String?,
    containerColor: Color,
    onEdit: () -> Unit,
    onCompleted: (Boolean, String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val mainHandler = remember { Handler(Looper.getMainLooper()) }

    var isRunning by remember(routine.id, routine.steps) { mutableStateOf(false) }
    var hasRun by remember(routine.id, routine.steps) { mutableStateOf(false) }
    var lastSummary by remember(routine.id, routine.steps) { mutableStateOf<String?>(null) }
    var stepProgress by remember(routine.id, routine.steps) {
        mutableStateOf(
            routine.steps.mapIndexed { idx, step ->
                RoutineStepProgress(index = idx, step = step, status = StepStatus.PENDING)
            },
        )
    }

    val displayName = remember(routine.name) {
        routine.name.trim().replaceFirstChar { ch ->
            if (ch.isLowerCase()) ch.titlecase(Locale.getDefault()) else ch.toString()
        }
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        color = containerColor,
        tonalElevation = 2.dp,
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
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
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

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = displayName,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (!alias.isNullOrBlank()) {
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.secondaryContainer,
                            ) {
                                Text(
                                    text = alias,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    maxLines = 1,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                )
                            }
                        }
                    }

                    val subtitle = when {
                        isRunning -> {
                            val runningIdx = stepProgress.indexOfFirst { it.status == StepStatus.RUNNING }
                            val current = if (runningIdx >= 0) runningIdx + 1 else stepProgress.count { it.status == StepStatus.SUCCESS || it.status == StepStatus.FAILED }
                            "Running step $current/${stepProgress.size}..."
                        }
                        !lastSummary.isNullOrBlank() -> lastSummary!!
                        else -> "${routine.steps.size} ${if (routine.steps.size == 1) "step" else "steps"}"
                    }
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                IconButton(
                    onClick = {
                        HapticUtil.performUIHaptic(view)
                        onEdit()
                    },
                    enabled = !isRunning,
                    modifier = Modifier.size(34.dp),
                ) {
                    Icon(
                        painter = painterResource(id = R.drawable.rounded_edit_24),
                        contentDescription = "Edit routine",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }

                FilledTonalButton(
                    onClick = {
                        if (isRunning || routine.steps.isEmpty()) return@FilledTonalButton
                        HapticUtil.performUIHaptic(view)
                        isRunning = true
                        hasRun = true
                        lastSummary = null
                        scope.launch {
                            val results = withContext(Dispatchers.IO) {
                                RoutinesEngine.runWithProgress(
                                    context = context.applicationContext,
                                    routine = routine,
                                    onStepUpdate = { updated ->
                                        mainHandler.post {
                                            stepProgress = updated
                                        }
                                    },
                                )
                            }
                            isRunning = false
                            val succeeded = results.count { it.success }
                            val allOk = results.isNotEmpty() && succeeded == results.size
                            val summary = if (allOk) {
                                "$succeeded/${results.size} steps completed"
                            } else {
                                "$succeeded/${results.size} steps succeeded"
                            }
                            lastSummary = summary
                            onCompleted(allOk, summary)
                        }
                    },
                    enabled = !isRunning && routine.steps.isNotEmpty(),
                    shape = CircleShape,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                    ),
                ) {
                    if (isRunning) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Running",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                        )
                    } else {
                        Icon(
                            painter = painterResource(id = R.drawable.rounded_play_arrow_24),
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = if (hasRun) "Again" else "Run",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                        )
                    }
                }
            }

            if (stepProgress.isNotEmpty()) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    stepProgress.forEach { item ->
                        RoutineStepStatusRow(item = item)
                    }
                }
            }
        }
    }
}

@Composable
private fun RoutineStepStatusRow(item: RoutineStepProgress) {
    val badgeBg by animateColorAsState(
        targetValue = when (item.status) {
            StepStatus.PENDING -> MaterialTheme.colorScheme.surfaceContainerHighest
            StepStatus.RUNNING -> MaterialTheme.colorScheme.primaryContainer
            StepStatus.SUCCESS -> RoutineSuccessGreen
            StepStatus.FAILED -> MaterialTheme.colorScheme.errorContainer
        },
        label = "routine_step_badge_bg",
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.65f))
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .size(22.dp)
                .clip(CircleShape)
                .background(badgeBg),
            contentAlignment = Alignment.Center,
        ) {
            AnimatedContent(
                targetState = item.status,
                transitionSpec = { (fadeIn() + scaleIn(initialScale = 0.7f)) togetherWith (fadeOut() + scaleOut(targetScale = 0.7f)) },
                label = "routine_step_status_icon",
            ) { status ->
                when (status) {
                    StepStatus.PENDING -> {
                        Text(
                            text = (item.index + 1).toString(),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    StepStatus.RUNNING -> {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    StepStatus.SUCCESS -> {
                        Icon(
                            painter = painterResource(id = R.drawable.rounded_check_24),
                            contentDescription = "Succeeded",
                            tint = Color.White,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                    StepStatus.FAILED -> {
                        Icon(
                            painter = painterResource(id = R.drawable.rounded_close_24),
                            contentDescription = "Failed",
                            tint = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }
            }
        }

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = item.step,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (item.status == StepStatus.RUNNING) FontWeight.SemiBold else FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (item.message.isNotBlank() && (item.status == StepStatus.FAILED || item.status == StepStatus.SUCCESS)) {
                Text(
                    text = item.message,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (item.status == StepStatus.FAILED) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RoutineBuilderDialog(
    initialRoutine: AssistantRoutine?,
    onDismiss: () -> Unit,
    onSaved: (AssistantRoutine, String?) -> Unit,
    onDelete: ((AssistantRoutine) -> Unit)? = null,
) {
    val context = LocalContext.current
    val view = LocalView.current

    var routineName by remember(initialRoutine?.id) {
        mutableStateOf(initialRoutine?.name.orEmpty())
    }
    var aliasInput by remember(initialRoutine?.id) {
        mutableStateOf(
            initialRoutine?.id?.takeIf { it.isNotBlank() }?.let { id ->
                CustomAliasRepository.getAliasForTarget(context, id)
            }.orEmpty(),
        )
    }
    val steps = remember(initialRoutine?.id) {
        mutableStateListOf<String>().apply {
            initialRoutine?.steps?.forEach { step ->
                val cleaned = step.trim()
                if (cleaned.isNotEmpty()) add(cleaned)
            }
        }
    }
    var customStepInput by remember { mutableStateOf("") }
    val templates = remember { RoutinesEngine.suggestedStepTemplates() }

    val normalizedAlias = CustomAliasRepository.normalizeAlias(aliasInput)
    val canSave = routineName.trim().isNotEmpty() && steps.isNotEmpty()

    fun addCustomStep() {
        val cleaned = customStepInput.trim()
        if (cleaned.isNotEmpty()) {
            HapticUtil.performUIHaptic(view)
            steps.add(cleaned)
            customStepInput = ""
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .heightIn(max = 680.dp),
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 6.dp,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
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
                    Text(
                        text = if (initialRoutine == null) "New Routine" else "Edit Routine",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(
                        onClick = {
                            HapticUtil.performUIHaptic(view)
                            onDismiss()
                        },
                    ) {
                        Icon(
                            painter = painterResource(id = R.drawable.rounded_close_24),
                            contentDescription = "Close",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    OutlinedTextField(
                        value = routineName,
                        onValueChange = { routineName = it },
                        label = { Text("Routine name") },
                        placeholder = { Text("e.g. Bedtime, Focus, Workout") },
                        singleLine = true,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )

                    OutlinedTextField(
                        value = aliasInput,
                        onValueChange = { raw ->
                            aliasInput = raw.filter { it.isLetterOrDigit() }.take(12)
                        },
                        label = { Text("Short alias (optional)") },
                        placeholder = { Text("e.g. bd") },
                        supportingText = {
                            Text(
                                text = if (normalizedAlias.isNotEmpty()) {
                                    "Type \"$normalizedAlias\" in search to jump here (${normalizedAlias.length}/12)"
                                } else {
                                    "1–12 letters or numbers"
                                },
                            )
                        },
                        singleLine = true,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )

                    Text(
                        text = "Steps (${steps.size})",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                    )

                    if (steps.isEmpty()) {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                        ) {
                            Text(
                                text = "Tap a quick-add template below or enter a custom tool command.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(14.dp),
                            )
                        }
                    } else {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            steps.forEachIndexed { index, step ->
                                Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(14.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainer,
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(22.dp)
                                                .clip(CircleShape)
                                                .background(MaterialTheme.colorScheme.primaryContainer),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(
                                                text = (index + 1).toString(),
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                            )
                                        }

                                        Text(
                                            text = step,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
                                        )

                                        IconButton(
                                            onClick = {
                                                if (index > 0) {
                                                    HapticUtil.performUIHaptic(view)
                                                    val moved = steps.removeAt(index)
                                                    steps.add(index - 1, moved)
                                                }
                                            },
                                            enabled = index > 0,
                                            modifier = Modifier.size(30.dp),
                                        ) {
                                            Icon(
                                                painter = painterResource(id = R.drawable.rounded_keyboard_arrow_up_24),
                                                contentDescription = "Move step up",
                                                modifier = Modifier.size(18.dp),
                                            )
                                        }

                                        IconButton(
                                            onClick = {
                                                if (index < steps.lastIndex) {
                                                    HapticUtil.performUIHaptic(view)
                                                    val moved = steps.removeAt(index)
                                                    steps.add(index + 1, moved)
                                                }
                                            },
                                            enabled = index < steps.lastIndex,
                                            modifier = Modifier.size(30.dp),
                                        ) {
                                            Icon(
                                                painter = painterResource(id = R.drawable.rounded_keyboard_arrow_down_24),
                                                contentDescription = "Move step down",
                                                modifier = Modifier.size(18.dp),
                                            )
                                        }

                                        IconButton(
                                            onClick = {
                                                HapticUtil.performUIHaptic(view)
                                                steps.removeAt(index)
                                            },
                                            modifier = Modifier.size(30.dp),
                                        ) {
                                            Icon(
                                                painter = painterResource(id = R.drawable.rounded_close_24),
                                                contentDescription = "Remove step",
                                                tint = MaterialTheme.colorScheme.error,
                                                modifier = Modifier.size(16.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedTextField(
                            value = customStepInput,
                            onValueChange = { customStepInput = it },
                            label = { Text("Custom step") },
                            placeholder = { Text("e.g. volume set 30") },
                            singleLine = true,
                            shape = RoundedCornerShape(16.dp),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(onDone = { addCustomStep() }),
                            modifier = Modifier.weight(1f),
                        )
                        FilledTonalIconButton(
                            onClick = { addCustomStep() },
                            enabled = customStepInput.trim().isNotEmpty(),
                        ) {
                            Icon(
                                painter = painterResource(id = R.drawable.rounded_add_24),
                                contentDescription = "Add step",
                            )
                        }
                    }

                    Text(
                        text = "Quick-add actions",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                    )

                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        templates.forEach { (label, command) ->
                            AssistChip(
                                onClick = {
                                    HapticUtil.performUIHaptic(view)
                                    steps.add(command)
                                },
                                label = {
                                    Text(
                                        text = label,
                                        style = MaterialTheme.typography.labelMedium,
                                        maxLines = 1,
                                    )
                                },
                                leadingIcon = {
                                    Icon(
                                        painter = painterResource(id = R.drawable.rounded_add_24),
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                },
                            )
                        }
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (initialRoutine != null && onDelete != null) {
                        TextButton(
                            onClick = {
                                HapticUtil.performUIHaptic(view)
                                onDelete(initialRoutine)
                            },
                            colors = ButtonDefaults.textButtonColors(
                                contentColor = MaterialTheme.colorScheme.error,
                            ),
                        ) {
                            Icon(
                                painter = painterResource(id = R.drawable.rounded_delete_24),
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Delete")
                        }
                    }

                    Spacer(modifier = Modifier.weight(1f))

                    TextButton(
                        onClick = {
                            HapticUtil.performUIHaptic(view)
                            onDismiss()
                        },
                    ) {
                        Text("Cancel")
                    }

                    Button(
                        onClick = {
                            if (!canSave) return@Button
                            HapticUtil.performUIHaptic(view)
                            val saved = RoutineRepository.save(
                                context = context,
                                routine = AssistantRoutine(
                                    id = initialRoutine?.id.orEmpty(),
                                    name = routineName.trim(),
                                    steps = steps.toList(),
                                ),
                            )
                            val finalAlias = normalizedAlias.ifEmpty { null }
                            if (finalAlias != null) {
                                CustomAliasRepository.setAlias(
                                    context = context,
                                    alias = finalAlias,
                                    targetId = saved.id,
                                    targetTitle = saved.name,
                                    kind = AliasTargetKind.ROUTINE,
                                )
                            } else {
                                CustomAliasRepository.removeAliasForTarget(context, saved.id)
                            }
                            onSaved(saved, finalAlias)
                        },
                        enabled = canSave,
                        shape = CircleShape,
                    ) {
                        Text("Save")
                    }
                }
            }
        }
    }
}

@Composable
fun AssignAliasDialog(
    targetTitle: String,
    currentAlias: String?,
    onDismiss: () -> Unit,
    onSave: (String?) -> Unit,
) {
    val view = LocalView.current
    var aliasInput by remember(targetTitle, currentAlias) {
        mutableStateOf(currentAlias.orEmpty())
    }
    val normalized = CustomAliasRepository.normalizeAlias(aliasInput)
    val isValid = aliasInput.isBlank() || normalized.isNotEmpty()

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(28.dp),
        icon = {
            Icon(
                painter = painterResource(id = R.drawable.rounded_label_24),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
            )
        },
        title = {
            Text(
                text = "Assign Alias",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "Set a short trigger to jump straight to $targetTitle in search.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = aliasInput,
                    onValueChange = { raw ->
                        aliasInput = raw.filter { it.isLetterOrDigit() }.take(12)
                    },
                    label = { Text("Alias") },
                    placeholder = { Text("e.g. bd, ig, cal") },
                    supportingText = {
                        Text(
                            text = if (normalized.isNotEmpty()) {
                                "Normalized: \"$normalized\" (${normalized.length}/12)"
                            } else {
                                "1–12 letters or numbers. Leave empty to clear."
                            },
                        )
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(
                        onDone = {
                            if (isValid) {
                                HapticUtil.performUIHaptic(view)
                                onSave(normalized.ifEmpty { null })
                            }
                        },
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    HapticUtil.performUIHaptic(view)
                    onSave(normalized.ifEmpty { null })
                },
                enabled = isValid,
                shape = CircleShape,
            ) {
                Text(if (normalized.isEmpty()) "Clear" else "Save")
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (!currentAlias.isNullOrBlank()) {
                    TextButton(
                        onClick = {
                            HapticUtil.performUIHaptic(view)
                            onSave(null)
                        },
                        colors = ButtonDefaults.textButtonColors(
                            contentColor = MaterialTheme.colorScheme.error,
                        ),
                    ) {
                        Text("Remove")
                    }
                }
                TextButton(
                    onClick = {
                        HapticUtil.performUIHaptic(view)
                        onDismiss()
                    },
                ) {
                    Text("Cancel")
                }
            }
        },
    )
}

@Composable
fun AliasesAndHiddenManagerDialog(
    onDismiss: () -> Unit,
    onChanged: () -> Unit,
) {
    val context = LocalContext.current
    val view = LocalView.current

    var selectedTab by remember { mutableIntStateOf(0) }
    var aliases by remember { mutableStateOf(CustomAliasRepository.listAliases(context)) }
    var hiddenIds by remember { mutableStateOf(CustomAliasRepository.listHiddenIds(context).sorted()) }

    fun refresh() {
        aliases = CustomAliasRepository.listAliases(context)
        hiddenIds = CustomAliasRepository.listHiddenIds(context).sorted()
        onChanged()
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .heightIn(max = 620.dp),
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 6.dp,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.secondaryContainer),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painter = painterResource(
                                id = if (selectedTab == 0) {
                                    R.drawable.rounded_label_24
                                } else {
                                    R.drawable.rounded_visibility_off_24
                                },
                            ),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    Text(
                        text = "Aliases & Hidden Results",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(
                        onClick = {
                            HapticUtil.performUIHaptic(view)
                            onDismiss()
                        },
                    ) {
                        Icon(
                            painter = painterResource(id = R.drawable.rounded_close_24),
                            contentDescription = "Close",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                // Segmented pill switcher
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceContainer)
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    ManagerTabPill(
                        label = "Aliases (${aliases.size})",
                        selected = selectedTab == 0,
                        onClick = {
                            HapticUtil.performUIHaptic(view)
                            selectedTab = 0
                        },
                        modifier = Modifier.weight(1f),
                    )
                    ManagerTabPill(
                        label = "Hidden (${hiddenIds.size})",
                        selected = selectedTab == 1,
                        onClick = {
                            HapticUtil.performUIHaptic(view)
                            selectedTab = 1
                        },
                        modifier = Modifier.weight(1f),
                    )
                }

                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .heightIn(min = 160.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (selectedTab == 0) {
                        if (aliases.isEmpty()) {
                            EmptyManagerState(
                                title = "No custom aliases yet",
                                subtitle = "Long-press a search result or edit a routine to assign a short trigger.",
                            )
                        } else {
                            aliases.forEach { entry ->
                                AliasEntryRow(
                                    entry = entry,
                                    onDelete = {
                                        HapticUtil.performUIHaptic(view)
                                        CustomAliasRepository.removeAlias(context, entry.alias)
                                        refresh()
                                    },
                                )
                            }
                        }
                    } else {
                        if (hiddenIds.isEmpty()) {
                            EmptyManagerState(
                                title = "No hidden results",
                                subtitle = "Items you hide from search will appear here so you can restore them anytime.",
                            )
                        } else {
                            hiddenIds.forEach { targetId ->
                                val resolvedLabel = remember(targetId) {
                                    runCatching {
                                        val appInfo = context.packageManager.getApplicationInfo(targetId, 0)
                                        context.packageManager.getApplicationLabel(appInfo).toString()
                                    }.getOrNull()
                                }
                                HiddenTargetRow(
                                    targetId = targetId,
                                    displayLabel = resolvedLabel,
                                    onUnhide = {
                                        HapticUtil.performUIHaptic(view)
                                        CustomAliasRepository.unhideTarget(context, targetId)
                                        refresh()
                                    },
                                )
                            }
                        }
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (selectedTab == 1 && hiddenIds.isNotEmpty()) {
                        OutlinedButton(
                            onClick = {
                                HapticUtil.performUIHaptic(view)
                                CustomAliasRepository.clearHidden(context)
                                refresh()
                            },
                            shape = CircleShape,
                        ) {
                            Text("Unhide All")
                        }
                    }
                    Spacer(modifier = Modifier.weight(1f))
                    Button(
                        onClick = {
                            HapticUtil.performUIHaptic(view)
                            onDismiss()
                        },
                        shape = CircleShape,
                    ) {
                        Text("Done")
                    }
                }
            }
        }
    }
}

@Composable
private fun ManagerTabPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val bg by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
        label = "manager_tab_bg",
    )
    val fg by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
        label = "manager_tab_fg",
    )
    Box(
        modifier = modifier
            .clip(CircleShape)
            .background(bg)
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = fg,
            maxLines = 1,
        )
    }
}

@Composable
private fun AliasEntryRow(
    entry: CustomAlias,
    onDelete: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer,
            ) {
                Text(
                    text = entry.alias,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                )
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = entry.targetTitle,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = entry.kind.displayLabel(),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            IconButton(
                onClick = onDelete,
                modifier = Modifier.size(34.dp),
            ) {
                Icon(
                    painter = painterResource(id = R.drawable.rounded_delete_24),
                    contentDescription = "Delete alias",
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
private fun HiddenTargetRow(
    targetId: String,
    displayLabel: String?,
    onUnhide: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = displayLabel ?: targetId,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (displayLabel != null && displayLabel != targetId) {
                    Text(
                        text = targetId,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            FilledTonalButton(
                onClick = onUnhide,
                shape = CircleShape,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
            ) {
                Icon(
                    painter = painterResource(id = R.drawable.rounded_visibility_24),
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "Unhide",
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
    }
}

@Composable
private fun EmptyManagerState(
    title: String,
    subtitle: String,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 28.dp, horizontal = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private fun AliasTargetKind.displayLabel(): String = when (this) {
    AliasTargetKind.APP -> "App"
    AliasTargetKind.ROUTINE -> "Routine"
    AliasTargetKind.EXTENSION_COMMAND -> "Extension"
    AliasTargetKind.SETTING -> "Setting"
    AliasTargetKind.COMMAND -> "Command"
}

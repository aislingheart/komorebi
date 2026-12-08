/*
 * Copyright (c) 2026 sameerasw.com
 * License: MIT License
 *
 * Feature Module: UI Sheets
 * File: UnifiedResultActionSheet.kt
 * Description: Unified Raycast-style Material 3 Expressive result action sheet for apps, contacts, notifications, and commands.
 */

package com.aislingheart.komorebi.ui.core.sheets

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import coil.compose.AsyncImage
import com.aislingheart.komorebi.R
import com.aislingheart.komorebi.launcher.ActiveNotificationStore
import com.aislingheart.komorebi.search.ActionQuickId
import com.aislingheart.komorebi.search.ActionSheetTarget
import com.aislingheart.komorebi.search.DiscoveredShortcut
import com.aislingheart.komorebi.search.ResultActionEntry
import com.aislingheart.komorebi.search.SearchProviderDiscovery
import com.aislingheart.komorebi.search.SearchResultActions
import com.aislingheart.komorebi.ui.core.containers.RoundedCardContainer
import com.aislingheart.komorebi.ui.core.komorebi.pixelSettingsCardColor
import com.aislingheart.komorebi.utils.AppLaunchUtil
import com.aislingheart.komorebi.utils.ColorUtil
import com.aislingheart.komorebi.utils.FreezeManager
import com.aislingheart.komorebi.utils.HapticUtil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UnifiedResultActionSheet(
    target: ActionSheetTarget,
    onDismiss: () -> Unit,
    onCloseSearch: () -> Unit,
    onTogglePin: (targetId: String, title: String) -> Unit,
    onRequestAlias: (targetId: String, title: String, currentAlias: String?) -> Unit,
    onHideFromSearch: (targetId: String, title: String) -> Unit,
    onFeedback: (Boolean, String) -> Unit,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()

    val hasPrivilegedAccess = remember(context) {
        SearchResultActions.hasPrivilegedAccess(context)
    }
    val allActions = remember(target, hasPrivilegedAccess) {
        SearchResultActions.buildActionsFor(target, hasPrivilegedAccess)
    }
    val quickTiles = remember(allActions) { allActions.filter { it.isQuickTile } }
    val listActions = remember(allActions) { allActions.filterNot { it.isQuickTile } }

    val currentAlias: String? =
        when (target) {
            is ActionSheetTarget.AppTarget -> target.currentAlias?.trim()?.takeIf { it.isNotEmpty() }
            is ActionSheetTarget.CommandTarget -> target.currentAlias?.trim()?.takeIf { it.isNotEmpty() }
            else -> null
        }

    val notificationReplySupported =
        target is ActionSheetTarget.NotificationTarget &&
            SearchResultActions.canQuickReply(target.notification)
    var replyText by remember(target.id) { mutableStateOf("") }
    var isSendingReply by remember(target.id) { mutableStateOf(false) }
    var isBusy by remember(target.id) { mutableStateOf(false) }
    var showAllShortcuts by remember(target.id) { mutableStateOf(false) }
    val replyFocusRequester = remember(target.id) { FocusRequester() }

    fun sendNotificationReply() {
        val notifTarget = target as? ActionSheetTarget.NotificationTarget ?: return
        val trimmed = replyText.trim()
        if (trimmed.isEmpty() || isSendingReply) return
        HapticUtil.performVirtualKeyHaptic(view)
        isSendingReply = true
        val ok = ActiveNotificationStore.reply(context, notifTarget.notification.key, trimmed)
        isSendingReply = false
        if (ok) {
            replyText = ""
            onFeedback(true, "Reply sent to ${notifTarget.title}")
            onDismiss()
        } else {
            onFeedback(false, "Couldn't send reply")
        }
    }

    fun executeAction(entry: ResultActionEntry) {
        if (isBusy) return
        HapticUtil.performVirtualKeyHaptic(view)

        when (entry.id) {
            ActionQuickId.LAUNCH -> {
                when (target) {
                    is ActionSheetTarget.AppTarget -> {
                        if (target.isFrozen) {
                            isBusy = true
                            scope.launch {
                                val unfrozen =
                                    withContext(Dispatchers.IO) {
                                        FreezeManager.unfreezeApp(context, target.app.packageName)
                                    }
                                val launched =
                                    if (unfrozen) {
                                        AppLaunchUtil.launchApp(context, target.app.packageName)
                                    } else {
                                        false
                                    }
                                isBusy = false
                                if (launched) {
                                    onCloseSearch()
                                } else {
                                    onFeedback(false, "Couldn't unfreeze ${target.title}")
                                    onDismiss()
                                }
                            }
                        } else {
                            if (AppLaunchUtil.launchApp(context, target.app.packageName)) {
                                onCloseSearch()
                            } else {
                                onFeedback(false, "Couldn't open ${target.title}")
                            }
                        }
                    }

                    is ActionSheetTarget.NotificationTarget -> {
                        if (AppLaunchUtil.launchApp(context, target.notification.packageName)) {
                            onCloseSearch()
                        } else {
                            onFeedback(false, "Couldn't open ${target.notification.appLabel}")
                        }
                    }

                    is ActionSheetTarget.CommandTarget -> {
                        val ran = runCatching { target.onExecute(context) }.isSuccess
                        if (ran) {
                            onCloseSearch()
                        } else {
                            onFeedback(false, "Couldn't run ${target.title}")
                        }
                    }

                    is ActionSheetTarget.ContactTarget -> Unit
                }
            }

            ActionQuickId.SPLIT_SCREEN -> {
                val pkg = (target as? ActionSheetTarget.AppTarget)?.app?.packageName ?: return
                if (SearchResultActions.launchSplitScreen(context, pkg)) {
                    onCloseSearch()
                } else {
                    onFeedback(false, "Couldn't open in split screen")
                }
            }

            ActionQuickId.FREEFORM -> {
                val pkg = (target as? ActionSheetTarget.AppTarget)?.app?.packageName ?: return
                if (SearchResultActions.launchInFreeformOrMultiWindow(context, pkg)) {
                    onCloseSearch()
                } else {
                    onFeedback(false, "Couldn't open in freeform window")
                }
            }

            ActionQuickId.FREEZE_TOGGLE -> {
                val appTarget = target as? ActionSheetTarget.AppTarget ?: return
                isBusy = true
                scope.launch {
                    val ok =
                        withContext(Dispatchers.IO) {
                            if (appTarget.isFrozen) {
                                FreezeManager.unfreezeApp(context, appTarget.app.packageName)
                            } else {
                                FreezeManager.freezeApp(context, appTarget.app.packageName)
                            }
                        }
                    isBusy = false
                    val message =
                        if (appTarget.isFrozen) {
                            if (ok) "Unfroze ${appTarget.title}" else "Couldn't unfreeze ${appTarget.title}"
                        } else {
                            if (ok) "Froze ${appTarget.title}" else "Couldn't freeze ${appTarget.title}"
                        }
                    onFeedback(ok, message)
                    onDismiss()
                }
            }

            ActionQuickId.APP_INFO -> {
                val pkg =
                    when (target) {
                        is ActionSheetTarget.AppTarget -> target.app.packageName
                        is ActionSheetTarget.NotificationTarget -> target.notification.packageName
                        else -> null
                    } ?: return
                if (SearchResultActions.openAppInfo(context, pkg)) {
                    onCloseSearch()
                } else {
                    onFeedback(false, "Couldn't open App Info")
                }
            }

            ActionQuickId.COPY_PRIMARY -> {
                val (label, value, toastMessage) =
                    when (target) {
                        is ActionSheetTarget.AppTarget ->
                            Triple(
                                "Package Name",
                                target.app.packageName,
                                "Copied ${target.app.packageName}",
                            )

                        is ActionSheetTarget.ContactTarget -> {
                            val phone = target.contact.phoneNumber?.trim()?.takeIf { it.isNotEmpty() }
                            if (phone != null) {
                                Triple("Phone Number", phone, "Copied $phone")
                            } else {
                                Triple("Contact Name", target.contact.name, "Copied ${target.contact.name}")
                            }
                        }

                        is ActionSheetTarget.NotificationTarget -> {
                            val text =
                                listOf(target.notification.title, target.notification.text)
                                    .filter { it.isNotBlank() }
                                    .joinToString(": ")
                                    .ifBlank { target.notification.appLabel }
                            Triple("Notification", text, "Copied notification text")
                        }

                        is ActionSheetTarget.CommandTarget ->
                            Triple(target.kindLabel, target.title, "Copied ${target.title}")
                    }
                SearchResultActions.copyText(context, label, value)
                onFeedback(true, toastMessage)
                onDismiss()
            }

            ActionQuickId.CALL -> {
                val phone = (target as? ActionSheetTarget.ContactTarget)?.contact?.phoneNumber ?: return
                if (SearchResultActions.dialContact(context, phone)) {
                    onCloseSearch()
                } else {
                    onFeedback(false, "Couldn't open dialer")
                }
            }

            ActionQuickId.SMS -> {
                val phone = (target as? ActionSheetTarget.ContactTarget)?.contact?.phoneNumber ?: return
                if (SearchResultActions.sendSms(context, phone)) {
                    onCloseSearch()
                } else {
                    onFeedback(false, "Couldn't open messages")
                }
            }

            ActionQuickId.WHATSAPP -> {
                val phone = (target as? ActionSheetTarget.ContactTarget)?.contact?.phoneNumber ?: return
                if (SearchResultActions.openWhatsAppForNumber(context, phone)) {
                    onCloseSearch()
                } else {
                    onFeedback(false, "Couldn't open WhatsApp")
                }
            }

            ActionQuickId.OPEN_NOTIFICATION -> {
                val notif = (target as? ActionSheetTarget.NotificationTarget)?.notification ?: return
                if (ActiveNotificationStore.open(context, notif)) {
                    onCloseSearch()
                } else {
                    onFeedback(false, "Couldn't open notification")
                }
            }

            ActionQuickId.QUICK_REPLY -> {
                runCatching { replyFocusRequester.requestFocus() }
            }

            ActionQuickId.PIN_TOGGLE -> {
                onTogglePin(target.id, target.title)
                onDismiss()
            }

            ActionQuickId.ASSIGN_ALIAS -> {
                onRequestAlias(target.id, target.title, currentAlias)
                onDismiss()
            }

            ActionQuickId.HIDE_FROM_SEARCH -> {
                onHideFromSearch(target.id, target.title)
                onDismiss()
            }
        }
    }

    KomorebiBottomSheet(
        onDismissRequest = onDismiss,
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            TargetHeader(
                target = target,
                currentAlias = currentAlias,
            )

            if (quickTiles.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    quickTiles.forEach { tile ->
                        val isAccented =
                            (tile.id == ActionQuickId.FREEZE_TOGGLE && (target as? ActionSheetTarget.AppTarget)?.isFrozen == true) ||
                                tile.id == ActionQuickId.QUICK_REPLY
                        QuickActionTile(
                            entry = tile,
                            accented = isAccented,
                            enabled = !isBusy,
                            onClick = { executeAction(tile) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }

            if (notificationReplySupported) {
                InlineQuickReplyCard(
                    recipientTitle = target.title,
                    replyText = replyText,
                    onReplyTextChange = { replyText = it },
                    isSending = isSendingReply,
                    focusRequester = replyFocusRequester,
                    onSend = { sendNotificationReply() },
                )
            }

            if (target is ActionSheetTarget.AppTarget && target.shortcuts.isNotEmpty()) {
                val visibleShortcuts =
                    if (showAllShortcuts) {
                        target.shortcuts
                    } else {
                        target.shortcuts.take(3)
                    }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "App Shortcuts",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (target.shortcuts.size > 3) {
                            TextButton(
                                onClick = {
                                    HapticUtil.performVirtualKeyHaptic(view)
                                    showAllShortcuts = !showAllShortcuts
                                },
                            ) {
                                Text(
                                    text =
                                        if (showAllShortcuts) {
                                            "Show less"
                                        } else {
                                            "Show all (${target.shortcuts.size})"
                                        },
                                    style = MaterialTheme.typography.labelMedium,
                                )
                            }
                        }
                    }

                    RoundedCardContainer(modifier = Modifier.fillMaxWidth()) {
                        visibleShortcuts.forEach { shortcut ->
                            ShortcutActionRow(
                                shortcut = shortcut,
                                onClick = {
                                    HapticUtil.performVirtualKeyHaptic(view)
                                    if (SearchProviderDiscovery.launchShortcut(context, shortcut)) {
                                        onCloseSearch()
                                    } else {
                                        onFeedback(false, "Couldn't open ${shortcut.shortLabel}")
                                    }
                                },
                            )
                        }
                    }
                }
            }

            if (listActions.isNotEmpty()) {
                RoundedCardContainer(modifier = Modifier.fillMaxWidth()) {
                    listActions.forEach { entry ->
                        ActionListRow(
                            entry = entry,
                            badgeText =
                                if (entry.id == ActionQuickId.ASSIGN_ALIAS) {
                                    currentAlias
                                } else {
                                    null
                                },
                            enabled = !isBusy,
                            onClick = { executeAction(entry) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TargetHeader(
    target: ActionSheetTarget,
    currentAlias: String?,
) {
    val context = LocalContext.current

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 4.dp),
    ) {
        when (target) {
            is ActionSheetTarget.AppTarget -> {
                val bitmap = target.app.icon
                if (bitmap != null) {
                    Image(
                        bitmap = bitmap,
                        contentDescription = target.title,
                        contentScale = ContentScale.Crop,
                        modifier =
                            Modifier
                                .size(52.dp)
                                .clip(RoundedCornerShape(14.dp)),
                    )
                } else {
                    HeaderIconBadge(
                        iconRes = R.drawable.rounded_apps_24,
                        backgroundColor = MaterialTheme.colorScheme.secondaryContainer,
                        iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                }
            }

            is ActionSheetTarget.ContactTarget -> {
                val photoUri = target.contact.photoUri
                if (!photoUri.isNullOrBlank()) {
                    AsyncImage(
                        model = photoUri,
                        contentDescription = target.title,
                        contentScale = ContentScale.Crop,
                        modifier =
                            Modifier
                                .size(52.dp)
                                .clip(CircleShape),
                    )
                } else {
                    val initial = target.contact.name.trim().firstOrNull()?.uppercaseChar()?.toString()
                    Box(
                        modifier =
                            Modifier
                                .size(52.dp)
                                .background(
                                    color = ColorUtil.getPastelColorFor(target.contact.name),
                                    shape = CircleShape,
                                ),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (initial != null) {
                            Text(
                                text = initial,
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                            )
                        } else {
                            Icon(
                                painter = painterResource(R.drawable.rounded_person_24),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.size(26.dp),
                            )
                        }
                    }
                }
            }

            is ActionSheetTarget.NotificationTarget -> {
                val appIcon: ImageBitmap? =
                    remember(target.notification.packageName) {
                        runCatching {
                            context.packageManager
                                .getApplicationIcon(target.notification.packageName)
                                .toBitmap()
                                .asImageBitmap()
                        }.getOrNull()
                    }
                if (appIcon != null) {
                    Image(
                        bitmap = appIcon,
                        contentDescription = target.notification.appLabel,
                        contentScale = ContentScale.Crop,
                        modifier =
                            Modifier
                                .size(52.dp)
                                .clip(RoundedCornerShape(14.dp)),
                    )
                } else {
                    HeaderIconBadge(
                        iconRes = R.drawable.rounded_notifications_24,
                        backgroundColor = MaterialTheme.colorScheme.primaryContainer,
                        iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
            }

            is ActionSheetTarget.CommandTarget -> {
                HeaderIconBadge(
                    iconRes = R.drawable.rounded_bolt_24,
                    backgroundColor = MaterialTheme.colorScheme.primaryContainer,
                    iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = target.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                val pillLabel =
                    when {
                        target is ActionSheetTarget.AppTarget && target.isFrozen -> "Frozen"
                        target is ActionSheetTarget.CommandTarget && target.kindLabel.isNotBlank() ->
                            target.kindLabel
                        currentAlias != null -> "/$currentAlias"
                        else -> null
                    }
                if (pillLabel != null) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer,
                    ) {
                        Text(
                            text = pillLabel,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                }
            }

            if (target.subtitle.isNotBlank()) {
                Text(
                    text = target.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun HeaderIconBadge(
    iconRes: Int,
    backgroundColor: Color,
    iconTint: Color,
) {
    Box(
        modifier =
            Modifier
                .size(52.dp)
                .background(
                    color = backgroundColor,
                    shape = RoundedCornerShape(14.dp),
                ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier.size(26.dp),
        )
    }
}

@Composable
private fun QuickActionTile(
    entry: ResultActionEntry,
    accented: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val containerColor =
        when {
            entry.isDestructive -> MaterialTheme.colorScheme.errorContainer
            accented -> MaterialTheme.colorScheme.primaryContainer
            else -> pixelSettingsCardColor()
        }
    val contentColor =
        when {
            entry.isDestructive -> MaterialTheme.colorScheme.onErrorContainer
            accented -> MaterialTheme.colorScheme.onPrimaryContainer
            else -> MaterialTheme.colorScheme.onSurface
        }
    val iconBadgeColor =
        when {
            entry.isDestructive -> MaterialTheme.colorScheme.error.copy(alpha = 0.14f)
            accented -> MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
            else -> MaterialTheme.colorScheme.secondaryContainer
        }
    val iconTint =
        when {
            entry.isDestructive -> MaterialTheme.colorScheme.error
            accented -> MaterialTheme.colorScheme.primary
            else -> MaterialTheme.colorScheme.onSecondaryContainer
        }

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = containerColor,
        modifier =
            modifier
                .clip(RoundedCornerShape(20.dp))
                .clickable(enabled = enabled, onClick = onClick),
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier =
                    Modifier
                        .size(38.dp)
                        .background(color = iconBadgeColor, shape = CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(entry.iconRes),
                    contentDescription = entry.label,
                    tint = iconTint,
                    modifier = Modifier.size(20.dp),
                )
            }
            Text(
                text = entry.label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun InlineQuickReplyCard(
    recipientTitle: String,
    replyText: String,
    onReplyTextChange: (String) -> Unit,
    isSending: Boolean,
    focusRequester: FocusRequester,
    onSend: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = pixelSettingsCardColor(),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = replyText,
                onValueChange = onReplyTextChange,
                placeholder = {
                    Text(
                        text = "Reply to $recipientTitle…",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                singleLine = false,
                maxLines = 3,
                shape = RoundedCornerShape(16.dp),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { onSend() }),
                modifier =
                    Modifier
                        .weight(1f)
                        .focusRequester(focusRequester),
            )
            FilledIconButton(
                onClick = onSend,
                enabled = replyText.isNotBlank() && !isSending,
                colors =
                    IconButtonDefaults.filledIconButtonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                    ),
            ) {
                Icon(
                    painter = painterResource(R.drawable.rounded_send_24),
                    contentDescription = "Send reply",
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

@Composable
private fun ShortcutActionRow(
    shortcut: DiscoveredShortcut,
    onClick: () -> Unit,
) {
    Surface(
        color = pixelSettingsCardColor(),
        modifier =
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick),
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (shortcut.icon != null) {
                Image(
                    bitmap = shortcut.icon,
                    contentDescription = shortcut.shortLabel,
                    contentScale = ContentScale.Crop,
                    modifier =
                        Modifier
                            .size(34.dp)
                            .clip(RoundedCornerShape(10.dp)),
                )
            } else {
                Box(
                    modifier =
                        Modifier
                            .size(34.dp)
                            .background(
                                color = MaterialTheme.colorScheme.secondaryContainer,
                                shape = RoundedCornerShape(10.dp),
                            ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(shortcut.fallbackIconRes),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = shortcut.shortLabel,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (shortcut.longLabel.isNotBlank() && shortcut.longLabel != shortcut.shortLabel) {
                    Text(
                        text = shortcut.longLabel,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Icon(
                painter = painterResource(R.drawable.rounded_open_in_new_24),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun ActionListRow(
    entry: ResultActionEntry,
    badgeText: String?,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val iconContainerColor =
        if (entry.isDestructive) {
            MaterialTheme.colorScheme.errorContainer
        } else {
            MaterialTheme.colorScheme.secondaryContainer
        }
    val iconTint =
        if (entry.isDestructive) {
            MaterialTheme.colorScheme.onErrorContainer
        } else {
            MaterialTheme.colorScheme.onSecondaryContainer
        }
    val titleColor =
        if (entry.isDestructive) {
            MaterialTheme.colorScheme.error
        } else {
            MaterialTheme.colorScheme.onSurface
        }

    Surface(
        color = pixelSettingsCardColor(),
        modifier =
            Modifier
                .fillMaxWidth()
                .clickable(enabled = enabled, onClick = onClick),
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(
                modifier =
                    Modifier
                        .size(38.dp)
                        .background(
                            color = iconContainerColor,
                            shape = RoundedCornerShape(12.dp),
                        ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(entry.iconRes),
                    contentDescription = entry.label,
                    tint = iconTint,
                    modifier = Modifier.size(20.dp),
                )
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = entry.label,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    color = titleColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                entry.subtitle?.takeIf { it.isNotBlank() }?.let { sub ->
                    Text(
                        text = sub,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            if (!badgeText.isNullOrBlank()) {
                Spacer(modifier = Modifier.width(4.dp))
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                ) {
                    Text(
                        text = badgeText,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
            }
        }
    }
}

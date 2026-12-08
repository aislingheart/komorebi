/*
 * Copyright (c) 2026 sameerasw.com
 * License: MIT License
 *
 * Feature Module: Search Engine
 * File: SearchResultActions.kt
 * Description: Unified action sheet target model, pure action builder, and system action executors for search results.
 */

package com.aislingheart.komorebi.search

import android.app.ActivityOptions
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.annotation.DrawableRes
import com.aislingheart.komorebi.R
import com.aislingheart.komorebi.domain.model.PixelSearchResultItem
import com.aislingheart.komorebi.launcher.ActiveNotificationItem
import com.aislingheart.komorebi.utils.AppLaunchUtil
import com.aislingheart.komorebi.utils.ShellUtils
import com.aislingheart.komorebi.utils.ShizukuUtils
import com.aislingheart.komorebi.utils.SplitScreenUtil
import java.util.Locale

sealed interface ActionSheetTarget {
    val id: String
    val title: String
    val subtitle: String

    data class AppTarget(
        val app: PixelSearchResultItem.AppItem,
        val shortcuts: List<DiscoveredShortcut> = emptyList(),
        val isFrozen: Boolean = false,
        val isPinned: Boolean = false,
        val currentAlias: String? = null,
    ) : ActionSheetTarget {
        override val id: String
            get() = "app:${app.packageName}"

        override val title: String
            get() = app.appName

        override val subtitle: String
            get() = if (isFrozen) "Frozen • ${app.packageName}" else app.packageName
    }

    data class ContactTarget(
        val contact: PixelSearchResultItem.ContactItem,
        val isPinned: Boolean = false,
    ) : ActionSheetTarget {
        override val id: String
            get() = "contact:${contact.id}"

        override val title: String
            get() = contact.name

        override val subtitle: String
            get() = contact.phoneNumber?.takeIf { it.isNotBlank() } ?: "Contact"
    }

    data class NotificationTarget(
        val notification: ActiveNotificationItem,
    ) : ActionSheetTarget {
        override val id: String
            get() = "notification:${notification.key}"

        override val title: String
            get() = notification.title.ifBlank { notification.appLabel }

        override val subtitle: String
            get() =
                listOf(notification.appLabel, notification.text)
                    .filter { it.isNotBlank() }
                    .joinToString(" • ")
    }

    data class CommandTarget(
        override val id: String,
        override val title: String,
        override val subtitle: String,
        val kindLabel: String,
        val isPinned: Boolean = false,
        val currentAlias: String? = null,
        val onExecute: (Context) -> Unit,
    ) : ActionSheetTarget
}

enum class ActionQuickId {
    LAUNCH,
    SPLIT_SCREEN,
    FREEFORM,
    FREEZE_TOGGLE,
    APP_INFO,
    COPY_PRIMARY,
    CALL,
    SMS,
    WHATSAPP,
    OPEN_NOTIFICATION,
    QUICK_REPLY,
    PIN_TOGGLE,
    ASSIGN_ALIAS,
    HIDE_FROM_SEARCH,
}

data class ResultActionEntry(
    val id: ActionQuickId,
    val label: String,
    val subtitle: String? = null,
    @DrawableRes val iconRes: Int,
    val isDestructive: Boolean = false,
    val isQuickTile: Boolean = false,
)

object SearchResultActions {

    private const val SPLIT_SCREEN_DELAY_MS = 280L
    private const val WHATSAPP_PACKAGE = "com.whatsapp"
    private const val WHATSAPP_BUSINESS_PACKAGE = "com.whatsapp.w4b"

    fun buildActionsFor(
        target: ActionSheetTarget,
        hasPrivilegedAccess: Boolean = false,
    ): List<ResultActionEntry> =
        when (target) {
            is ActionSheetTarget.AppTarget -> buildAppActions(target, hasPrivilegedAccess)
            is ActionSheetTarget.ContactTarget -> buildContactActions(target)
            is ActionSheetTarget.NotificationTarget -> buildNotificationActions(target)
            is ActionSheetTarget.CommandTarget -> buildCommandActions(target)
        }

    private fun buildAppActions(
        target: ActionSheetTarget.AppTarget,
        hasPrivilegedAccess: Boolean,
    ): List<ResultActionEntry> {
        val alias = target.currentAlias?.trim()?.takeIf { it.isNotEmpty() }
        return buildList {
            // Top 3-column quick tiles
            add(
                ResultActionEntry(
                    id = ActionQuickId.SPLIT_SCREEN,
                    label = "Split Screen",
                    iconRes = R.drawable.rounded_splitscreen_24,
                    isQuickTile = true,
                ),
            )
            add(
                ResultActionEntry(
                    id = ActionQuickId.FREEFORM,
                    label = "Freeform",
                    iconRes = R.drawable.rounded_window_open_24,
                    isQuickTile = true,
                ),
            )
            if (hasPrivilegedAccess) {
                add(
                    ResultActionEntry(
                        id = ActionQuickId.FREEZE_TOGGLE,
                        label = if (target.isFrozen) "Unfreeze" else "Freeze",
                        iconRes =
                            if (target.isFrozen) {
                                R.drawable.rounded_play_arrow_24
                            } else {
                                R.drawable.rounded_ac_unit_24
                            },
                        isQuickTile = true,
                    ),
                )
            } else {
                add(
                    ResultActionEntry(
                        id = ActionQuickId.APP_INFO,
                        label = "App Info",
                        iconRes = R.drawable.rounded_info_24,
                        isQuickTile = true,
                    ),
                )
            }

            // Grouped action rows
            add(
                ResultActionEntry(
                    id = ActionQuickId.LAUNCH,
                    label = if (target.isFrozen) "Unfreeze & Open" else "Open App",
                    subtitle = target.app.appName,
                    iconRes = R.drawable.rounded_open_in_new_24,
                ),
            )
            add(
                ResultActionEntry(
                    id = ActionQuickId.ASSIGN_ALIAS,
                    label = if (alias != null) "Edit Custom Alias" else "Assign Custom Alias",
                    subtitle = alias?.let { "Current: $it" } ?: "Launch with a short keyword",
                    iconRes = R.drawable.rounded_label_24,
                ),
            )
            add(
                ResultActionEntry(
                    id = ActionQuickId.PIN_TOGGLE,
                    label = if (target.isPinned) "Unpin from Home" else "Pin to Zero-Query Home",
                    subtitle =
                        if (target.isPinned) {
                            "Remove from quick-access strip"
                        } else {
                            "Show when search is empty"
                        },
                    iconRes =
                        if (target.isPinned) {
                            R.drawable.rounded_bookmark_remove_24
                        } else {
                            R.drawable.rounded_push_pin_24
                        },
                ),
            )
            if (hasPrivilegedAccess) {
                add(
                    ResultActionEntry(
                        id = ActionQuickId.APP_INFO,
                        label = "App Info",
                        subtitle = "Permissions, storage & force stop",
                        iconRes = R.drawable.rounded_info_24,
                    ),
                )
            }
            add(
                ResultActionEntry(
                    id = ActionQuickId.COPY_PRIMARY,
                    label = "Copy Package Name",
                    subtitle = target.app.packageName,
                    iconRes = R.drawable.rounded_content_copy_24,
                ),
            )
            add(
                ResultActionEntry(
                    id = ActionQuickId.HIDE_FROM_SEARCH,
                    label = "Hide from Search",
                    subtitle = "Exclude this app from search results",
                    iconRes = R.drawable.rounded_visibility_off_24,
                    isDestructive = true,
                ),
            )
        }
    }

    private fun buildContactActions(target: ActionSheetTarget.ContactTarget): List<ResultActionEntry> {
        val phone = target.contact.phoneNumber?.trim()?.takeIf { it.isNotEmpty() }
        return buildList {
            if (phone != null) {
                add(
                    ResultActionEntry(
                        id = ActionQuickId.CALL,
                        label = "Call",
                        iconRes = R.drawable.rounded_call_24,
                        isQuickTile = true,
                    ),
                )
                add(
                    ResultActionEntry(
                        id = ActionQuickId.SMS,
                        label = "Message",
                        iconRes = R.drawable.rounded_chat_bubble_24,
                        isQuickTile = true,
                    ),
                )
                add(
                    ResultActionEntry(
                        id = ActionQuickId.WHATSAPP,
                        label = "WhatsApp",
                        iconRes = R.drawable.rounded_forum_24,
                        isQuickTile = true,
                    ),
                )
                add(
                    ResultActionEntry(
                        id = ActionQuickId.COPY_PRIMARY,
                        label = "Copy Phone Number",
                        subtitle = phone,
                        iconRes = R.drawable.rounded_content_copy_24,
                    ),
                )
                add(
                    ResultActionEntry(
                        id = ActionQuickId.PIN_TOGGLE,
                        label = if (target.isPinned) "Unpin from Home" else "Pin to Zero-Query Home",
                        subtitle =
                            if (target.isPinned) {
                                "Remove from quick-access strip"
                            } else {
                                "Show when search is empty"
                            },
                        iconRes =
                            if (target.isPinned) {
                                R.drawable.rounded_bookmark_remove_24
                            } else {
                                R.drawable.rounded_push_pin_24
                            },
                    ),
                )
            } else {
                add(
                    ResultActionEntry(
                        id = ActionQuickId.COPY_PRIMARY,
                        label = "Copy Name",
                        subtitle = target.contact.name,
                        iconRes = R.drawable.rounded_content_copy_24,
                        isQuickTile = true,
                    ),
                )
                add(
                    ResultActionEntry(
                        id = ActionQuickId.PIN_TOGGLE,
                        label = if (target.isPinned) "Unpin" else "Pin",
                        iconRes =
                            if (target.isPinned) {
                                R.drawable.rounded_bookmark_remove_24
                            } else {
                                R.drawable.rounded_push_pin_24
                            },
                        isQuickTile = true,
                    ),
                )
            }
            add(
                ResultActionEntry(
                    id = ActionQuickId.HIDE_FROM_SEARCH,
                    label = "Hide from Search",
                    subtitle = "Exclude this contact from search results",
                    iconRes = R.drawable.rounded_visibility_off_24,
                    isDestructive = true,
                ),
            )
        }
    }

    private fun buildNotificationActions(
        target: ActionSheetTarget.NotificationTarget,
    ): List<ResultActionEntry> {
        val replySupported = canQuickReply(target.notification)
        return buildList {
            add(
                ResultActionEntry(
                    id = ActionQuickId.OPEN_NOTIFICATION,
                    label = "Open",
                    iconRes = R.drawable.rounded_open_in_new_24,
                    isQuickTile = true,
                ),
            )
            if (replySupported) {
                add(
                    ResultActionEntry(
                        id = ActionQuickId.QUICK_REPLY,
                        label = "Quick Reply",
                        iconRes = R.drawable.rounded_reply_24,
                        isQuickTile = true,
                    ),
                )
            }
            add(
                ResultActionEntry(
                    id = ActionQuickId.COPY_PRIMARY,
                    label = "Copy Text",
                    iconRes = R.drawable.rounded_content_copy_24,
                    isQuickTile = true,
                ),
            )
            if (!replySupported) {
                add(
                    ResultActionEntry(
                        id = ActionQuickId.APP_INFO,
                        label = "App Info",
                        iconRes = R.drawable.rounded_info_24,
                        isQuickTile = true,
                    ),
                )
            }

            add(
                ResultActionEntry(
                    id = ActionQuickId.LAUNCH,
                    label = "Open ${target.notification.appLabel}",
                    subtitle = target.notification.packageName,
                    iconRes = R.drawable.rounded_apps_24,
                ),
            )
            if (replySupported) {
                add(
                    ResultActionEntry(
                        id = ActionQuickId.APP_INFO,
                        label = "App Info",
                        subtitle = target.notification.appLabel,
                        iconRes = R.drawable.rounded_info_24,
                    ),
                )
            }
        }
    }

    private fun buildCommandActions(target: ActionSheetTarget.CommandTarget): List<ResultActionEntry> {
        val alias = target.currentAlias?.trim()?.takeIf { it.isNotEmpty() }
        val kindLower = target.kindLabel.lowercase(Locale.getDefault()).ifBlank { "item" }
        return buildList {
            add(
                ResultActionEntry(
                    id = ActionQuickId.LAUNCH,
                    label = "Run",
                    iconRes = R.drawable.rounded_bolt_24,
                    isQuickTile = true,
                ),
            )
            add(
                ResultActionEntry(
                    id = ActionQuickId.PIN_TOGGLE,
                    label = if (target.isPinned) "Unpin" else "Pin",
                    iconRes =
                        if (target.isPinned) {
                            R.drawable.rounded_bookmark_remove_24
                        } else {
                            R.drawable.rounded_push_pin_24
                        },
                    isQuickTile = true,
                ),
            )
            add(
                ResultActionEntry(
                    id = ActionQuickId.COPY_PRIMARY,
                    label = "Copy",
                    iconRes = R.drawable.rounded_content_copy_24,
                    isQuickTile = true,
                ),
            )
            add(
                ResultActionEntry(
                    id = ActionQuickId.ASSIGN_ALIAS,
                    label = if (alias != null) "Edit Custom Alias" else "Assign Custom Alias",
                    subtitle = alias?.let { "Current: $it" } ?: "Trigger with a short keyword",
                    iconRes = R.drawable.rounded_label_24,
                ),
            )
            add(
                ResultActionEntry(
                    id = ActionQuickId.HIDE_FROM_SEARCH,
                    label = "Hide from Search",
                    subtitle = "Exclude this $kindLower from search results",
                    iconRes = R.drawable.rounded_visibility_off_24,
                    isDestructive = true,
                ),
            )
        }
    }

    fun hasPrivilegedAccess(context: Context): Boolean =
        runCatching {
            (ShizukuUtils.isShizukuAvailable() && ShizukuUtils.hasPermission()) ||
                ShellUtils.hasPermission(context)
        }.getOrDefault(false)

    @Suppress("DEPRECATION")
    fun launchInFreeformOrMultiWindow(
        context: Context,
        packageName: String,
    ): Boolean {
        if (packageName.isBlank()) return false

        val launchIntent =
            runCatching { context.packageManager.getLaunchIntentForPackage(packageName) }
                .getOrNull()
        if (launchIntent == null) {
            return AppLaunchUtil.launchApp(context, packageName)
        }

        val multiWindowIntent =
            Intent(launchIntent).apply {
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT or
                        Intent.FLAG_ACTIVITY_MULTIPLE_TASK,
                )
            }

        val freeformOptions =
            runCatching {
                val opts = ActivityOptions.makeBasic()
                val metrics = context.resources.displayMetrics
                val width = (metrics.widthPixels * 0.78f).toInt().coerceAtLeast(320)
                val height = (metrics.heightPixels * 0.62f).toInt().coerceAtLeast(420)
                val left = ((metrics.widthPixels - width) / 2).coerceAtLeast(0)
                val top = ((metrics.heightPixels - height) / 2).coerceAtLeast(0)
                opts.setLaunchBounds(Rect(left, top, left + width, top + height))
                if (Build.VERSION.SDK_INT >= 36) {
                    opts.setPendingIntentBackgroundActivityStartMode(
                        ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_ALWAYS,
                    )
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    opts.setPendingIntentBackgroundActivityStartMode(
                        ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED,
                    )
                }
                opts.toBundle()
            }.getOrNull()

        if (AppLaunchUtil.startActivityReliably(context, multiWindowIntent, freeformOptions)) {
            return true
        }

        val adjacentIntent =
            Intent(launchIntent).apply {
                addFlags(Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        if (AppLaunchUtil.startActivityReliably(context, adjacentIntent)) {
            return true
        }

        return AppLaunchUtil.launchApp(context, packageName)
    }

    fun launchSplitScreen(
        context: Context,
        packageName: String,
    ): Boolean {
        if (packageName.isBlank()) return false

        val privileged = hasPrivilegedAccess(context)
        if (privileged) {
            val launched = AppLaunchUtil.launchApp(context, packageName)
            if (launched) {
                val appContext = context.applicationContext ?: context
                runCatching {
                    Handler(Looper.getMainLooper()).postDelayed(
                        { SplitScreenUtil.toggle(appContext) },
                        SPLIT_SCREEN_DELAY_MS,
                    )
                }.onFailure {
                    SplitScreenUtil.toggle(appContext)
                }
                return true
            }
        }

        val launchIntent =
            runCatching { context.packageManager.getLaunchIntentForPackage(packageName) }
                .getOrNull()
                ?.apply {
                    addFlags(
                        Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT or
                            Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_MULTIPLE_TASK,
                    )
                }
        if (launchIntent != null && AppLaunchUtil.startActivityReliably(context, launchIntent)) {
            return true
        }

        return AppLaunchUtil.launchApp(context, packageName)
    }

    fun openAppInfo(
        context: Context,
        packageName: String,
    ): Boolean {
        if (packageName.isBlank()) return false
        val intent =
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.fromParts("package", packageName, null)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        return AppLaunchUtil.startActivityReliably(context, intent)
    }

    fun copyText(
        context: Context,
        label: String,
        value: String,
    ) {
        val clipboard =
            context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        clipboard.setPrimaryClip(ClipData.newPlainText(label, value))
    }

    fun dialContact(
        context: Context,
        phoneNumber: String,
    ): Boolean {
        val trimmed = phoneNumber.trim()
        if (trimmed.isEmpty()) return false
        val intent =
            Intent(Intent.ACTION_DIAL, Uri.parse("tel:${Uri.encode(trimmed)}")).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        return AppLaunchUtil.startActivityReliably(context, intent)
    }

    fun sendSms(
        context: Context,
        phoneNumber: String,
    ): Boolean {
        val trimmed = phoneNumber.trim()
        if (trimmed.isEmpty()) return false
        val intent =
            Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:${Uri.encode(trimmed)}")).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        return AppLaunchUtil.startActivityReliably(context, intent)
    }

    fun openWhatsAppForNumber(
        context: Context,
        phoneNumber: String,
    ): Boolean {
        val digits = phoneNumber.filter { it.isDigit() }
        if (digits.isEmpty()) return false
        val uri = Uri.parse("https://wa.me/$digits")

        val installedWhatsApp =
            listOf(WHATSAPP_PACKAGE, WHATSAPP_BUSINESS_PACKAGE).firstOrNull { pkg ->
                runCatching {
                    context.packageManager.getPackageInfo(pkg, 0)
                    true
                }.getOrDefault(false)
            }

        if (installedWhatsApp != null) {
            val directIntent =
                Intent(Intent.ACTION_VIEW, uri).apply {
                    setPackage(installedWhatsApp)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            if (AppLaunchUtil.startActivityReliably(context, directIntent)) {
                return true
            }
        }

        val fallbackIntent =
            Intent(Intent.ACTION_VIEW, uri).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        return AppLaunchUtil.startActivityReliably(context, fallbackIntent)
    }

    fun canQuickReply(notification: ActiveNotificationItem): Boolean =
        runCatching {
            notification.actions.any { !it.remoteInputs.isNullOrEmpty() }
        }.getOrDefault(false)
}

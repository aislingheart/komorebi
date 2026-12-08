/*
 * Copyright (c) 2026 sameerasw.com
 * License: MIT License
 *
 * Feature Module: Search Engine Tests
 * File: SearchResultActionsTest.kt
 * Description: Unit tests for SearchResultActions.buildActionsFor across app, contact, notification, and command targets.
 */

package com.aislingheart.komorebi.search

import com.aislingheart.komorebi.domain.model.PixelSearchResultItem
import com.aislingheart.komorebi.launcher.ActiveNotificationItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchResultActionsTest {

    private fun sampleApp(
        name: String = "YouTube",
        pkg: String = "com.google.android.youtube",
        isFrozen: Boolean = false,
    ): PixelSearchResultItem.AppItem =
        PixelSearchResultItem.AppItem(
            appName = name,
            packageName = pkg,
            icon = null,
            isSystemApp = false,
            isFrozen = isFrozen,
        )

    private fun sampleContact(
        id: String = "42",
        name: String = "Aisling Creed",
        phoneNumber: String? = "+1 555 0199",
    ): PixelSearchResultItem.ContactItem =
        PixelSearchResultItem.ContactItem(
            id = id,
            name = name,
            phoneNumber = phoneNumber,
            photoUri = null,
        )

    private fun sampleNotification(
        key: String = "0|com.whatsapp|1|null|1000",
        pkg: String = "com.whatsapp",
        appLabel: String = "WhatsApp",
        title: String = "Alex",
        text: String = "See you at 7!",
    ): ActiveNotificationItem =
        ActiveNotificationItem(
            key = key,
            packageName = pkg,
            appLabel = appLabel,
            title = title,
            text = text,
            postedAt = 1_700_000_000_000L,
            contentIntent = null,
            actions = emptyList(),
        )

    private fun assertValidActionEntries(actions: List<ResultActionEntry>) {
        assertTrue("Actions should not be empty", actions.isNotEmpty())
        val uniqueIds = actions.map { it.id }.toSet()
        assertEquals("Action IDs should be unique", actions.size, uniqueIds.size)
        actions.forEach { entry ->
            assertTrue("Label should not be blank for ${entry.id}", entry.label.isNotBlank())
            assertTrue("Icon resource should be non-zero for ${entry.id}", entry.iconRes != 0)
        }
    }

    @Test
    fun appTargetWithoutPrivilegedAccessShowsAppInfoTileAndOmitsFreeze() {
        val target = ActionSheetTarget.AppTarget(app = sampleApp())

        val actions = SearchResultActions.buildActionsFor(target, hasPrivilegedAccess = false)
        assertValidActionEntries(actions)

        val quickTiles = actions.filter { it.isQuickTile }
        val listRows = actions.filterNot { it.isQuickTile }

        assertEquals(
            listOf(ActionQuickId.SPLIT_SCREEN, ActionQuickId.FREEFORM, ActionQuickId.APP_INFO),
            quickTiles.map { it.id },
        )
        assertFalse(actions.any { it.id == ActionQuickId.FREEZE_TOGGLE })
        assertEquals(
            listOf(
                ActionQuickId.LAUNCH,
                ActionQuickId.ASSIGN_ALIAS,
                ActionQuickId.PIN_TOGGLE,
                ActionQuickId.COPY_PRIMARY,
                ActionQuickId.HIDE_FROM_SEARCH,
            ),
            listRows.map { it.id },
        )
        assertTrue(listRows.first { it.id == ActionQuickId.HIDE_FROM_SEARCH }.isDestructive)
        assertEquals("app:com.google.android.youtube", target.id)
        assertEquals("com.google.android.youtube", target.subtitle)
    }

    @Test
    fun appTargetWithPrivilegedAccessActiveShowsFreezeTileAndAppInfoRow() {
        val target = ActionSheetTarget.AppTarget(
            app = sampleApp(isFrozen = false),
            isFrozen = false,
            isPinned = false,
            currentAlias = null,
        )

        val actions = SearchResultActions.buildActionsFor(target, hasPrivilegedAccess = true)
        assertValidActionEntries(actions)

        val quickTiles = actions.filter { it.isQuickTile }
        val listRows = actions.filterNot { it.isQuickTile }

        assertEquals(
            listOf(ActionQuickId.SPLIT_SCREEN, ActionQuickId.FREEFORM, ActionQuickId.FREEZE_TOGGLE),
            quickTiles.map { it.id },
        )
        assertEquals("Freeze", quickTiles.first { it.id == ActionQuickId.FREEZE_TOGGLE }.label)
        assertTrue(listRows.any { it.id == ActionQuickId.APP_INFO })
        assertEquals("Open App", listRows.first { it.id == ActionQuickId.LAUNCH }.label)
        assertEquals("Pin to Zero-Query Home", listRows.first { it.id == ActionQuickId.PIN_TOGGLE }.label)
        assertEquals("Assign Custom Alias", listRows.first { it.id == ActionQuickId.ASSIGN_ALIAS }.label)
    }

    @Test
    fun appTargetWithPrivilegedAccessFrozenAndPinnedReflectsCurrentState() {
        val target = ActionSheetTarget.AppTarget(
            app = sampleApp(isFrozen = true),
            isFrozen = true,
            isPinned = true,
            currentAlias = "yt",
        )

        val actions = SearchResultActions.buildActionsFor(target, hasPrivilegedAccess = true)
        assertValidActionEntries(actions)

        val freezeEntry = actions.first { it.id == ActionQuickId.FREEZE_TOGGLE }
        val launchEntry = actions.first { it.id == ActionQuickId.LAUNCH }
        val pinEntry = actions.first { it.id == ActionQuickId.PIN_TOGGLE }
        val aliasEntry = actions.first { it.id == ActionQuickId.ASSIGN_ALIAS }

        assertEquals("Unfreeze", freezeEntry.label)
        assertTrue(freezeEntry.isQuickTile)
        assertEquals("Unfreeze & Open", launchEntry.label)
        assertEquals("Unpin from Home", pinEntry.label)
        assertEquals("Edit Custom Alias", aliasEntry.label)
        assertEquals("Current: yt", aliasEntry.subtitle)
        assertTrue(target.subtitle.contains("Frozen"))
    }

    @Test
    fun contactTargetWithPhoneNumberShowsCallSmsWhatsappQuickTiles() {
        val target = ActionSheetTarget.ContactTarget(
            contact = sampleContact(phoneNumber = "+1 555 0199"),
            isPinned = false,
        )

        val actions = SearchResultActions.buildActionsFor(target)
        assertValidActionEntries(actions)

        val quickTiles = actions.filter { it.isQuickTile }
        val listRows = actions.filterNot { it.isQuickTile }

        assertEquals(
            listOf(ActionQuickId.CALL, ActionQuickId.SMS, ActionQuickId.WHATSAPP),
            quickTiles.map { it.id },
        )
        assertEquals(
            listOf(
                ActionQuickId.COPY_PRIMARY,
                ActionQuickId.PIN_TOGGLE,
                ActionQuickId.HIDE_FROM_SEARCH,
            ),
            listRows.map { it.id },
        )
        assertEquals("+1 555 0199", listRows.first { it.id == ActionQuickId.COPY_PRIMARY }.subtitle)
        assertEquals("contact:42", target.id)
        assertEquals("+1 555 0199", target.subtitle)
    }

    @Test
    fun contactTargetWithoutPhoneNumberOmitsTelephonyActions() {
        val nullPhoneTarget = ActionSheetTarget.ContactTarget(
            contact = sampleContact(phoneNumber = null),
            isPinned = true,
        )
        val blankPhoneTarget = ActionSheetTarget.ContactTarget(
            contact = sampleContact(phoneNumber = "   "),
            isPinned = false,
        )

        for (target in listOf(nullPhoneTarget, blankPhoneTarget)) {
            val actions = SearchResultActions.buildActionsFor(target)
            assertValidActionEntries(actions)

            assertFalse(actions.any { it.id == ActionQuickId.CALL })
            assertFalse(actions.any { it.id == ActionQuickId.SMS })
            assertFalse(actions.any { it.id == ActionQuickId.WHATSAPP })
            assertTrue(actions.any { it.id == ActionQuickId.COPY_PRIMARY })
            assertTrue(actions.any { it.id == ActionQuickId.PIN_TOGGLE })
            assertTrue(actions.any { it.id == ActionQuickId.HIDE_FROM_SEARCH && it.isDestructive })
            assertEquals("Contact", target.subtitle)
        }

        val pinnedActions = SearchResultActions.buildActionsFor(nullPhoneTarget)
        assertEquals("Unpin", pinnedActions.first { it.id == ActionQuickId.PIN_TOGGLE }.label)
    }

    @Test
    fun notificationTargetWithoutRemoteInputShowsOpenCopyAppInfoAndLaunch() {
        val notification = sampleNotification()
        val target = ActionSheetTarget.NotificationTarget(notification = notification)

        assertFalse(SearchResultActions.canQuickReply(notification))

        val actions = SearchResultActions.buildActionsFor(target)
        assertValidActionEntries(actions)

        val quickTiles = actions.filter { it.isQuickTile }
        val listRows = actions.filterNot { it.isQuickTile }

        assertEquals(
            listOf(ActionQuickId.OPEN_NOTIFICATION, ActionQuickId.COPY_PRIMARY, ActionQuickId.APP_INFO),
            quickTiles.map { it.id },
        )
        assertFalse(actions.any { it.id == ActionQuickId.QUICK_REPLY })
        assertEquals(listOf(ActionQuickId.LAUNCH), listRows.map { it.id })
        assertEquals("Open WhatsApp", listRows.first().label)
        assertEquals("notification:${notification.key}", target.id)
        assertEquals("Alex", target.title)
        assertEquals("WhatsApp • See you at 7!", target.subtitle)
    }

    @Test
    fun commandTargetBuildsQuickTilesAndAliasPinHideActions() {
        val defaultCommand = ActionSheetTarget.CommandTarget(
            id = "cmd:settings",
            title = "App Settings",
            subtitle = "Open Komorebi settings",
            kindLabel = "Command",
            isPinned = false,
            currentAlias = null,
            onExecute = {},
        )

        val actions = SearchResultActions.buildActionsFor(defaultCommand)
        assertValidActionEntries(actions)

        val quickTiles = actions.filter { it.isQuickTile }
        val listRows = actions.filterNot { it.isQuickTile }

        assertEquals(
            listOf(ActionQuickId.LAUNCH, ActionQuickId.PIN_TOGGLE, ActionQuickId.COPY_PRIMARY),
            quickTiles.map { it.id },
        )
        assertEquals("Pin", quickTiles.first { it.id == ActionQuickId.PIN_TOGGLE }.label)
        assertEquals(
            listOf(ActionQuickId.ASSIGN_ALIAS, ActionQuickId.HIDE_FROM_SEARCH),
            listRows.map { it.id },
        )
        assertEquals("Assign Custom Alias", listRows.first { it.id == ActionQuickId.ASSIGN_ALIAS }.label)
        assertTrue(listRows.first { it.id == ActionQuickId.HIDE_FROM_SEARCH }.isDestructive)

        val pinnedAliasedCommand = defaultCommand.copy(isPinned = true, currentAlias = "cfg")
        val updatedActions = SearchResultActions.buildActionsFor(pinnedAliasedCommand)
        assertValidActionEntries(updatedActions)
        assertEquals("Unpin", updatedActions.first { it.id == ActionQuickId.PIN_TOGGLE }.label)
        assertEquals("Edit Custom Alias", updatedActions.first { it.id == ActionQuickId.ASSIGN_ALIAS }.label)
        assertEquals("Current: cfg", updatedActions.first { it.id == ActionQuickId.ASSIGN_ALIAS }.subtitle)
    }
}

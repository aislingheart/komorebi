/*
 * Copyright (c) 2026 sameerasw.com
 * License: MIT License
 */

package com.aislingheart.komorebi

import com.aislingheart.komorebi.search.SearchProviderKind
import com.aislingheart.komorebi.search.SearchSectionKind
import com.aislingheart.komorebi.search.SearchSectionOrderResolver
import com.aislingheart.komorebi.search.SearchTopTargetInput
import com.aislingheart.komorebi.search.SearchTopTargetResolver
import com.aislingheart.komorebi.search.TopSearchTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchOrderingAndModesTest {

    private fun baseInput(
        trimmedQuery: String = "query",
        activeScopeKind: SearchProviderKind? = null,
        hasMediaPermission: Boolean = true,
        hasScopedPhotos: Boolean = false,
        hasCalc: Boolean = false,
        hasCommands: Boolean = false,
        hasTools: Boolean = false,
        hasSnippets: Boolean = false,
        hasExactQuicklink: Boolean = false,
        hasQuicklinks: Boolean = false,
        hasRoutes: Boolean = false,
        hasApps: Boolean = false,
        hasPrefixSuggestion: Boolean = false,
        hasExactPrefixSuggestion: Boolean = false,
        hasContacts: Boolean = false,
        hasNotifications: Boolean = false,
        hasMedia: Boolean = false,
        hasFiles: Boolean = false,
        hasSystemSettings: Boolean = false,
        hasKomorebiSettings: Boolean = false,
        hasShortcuts: Boolean = false,
        hasAppFunctions: Boolean = false,
        hasMatchingProviders: Boolean = false,
        isWebEnabled: Boolean = true,
        hasCustomAliases: Boolean = false,
        hasRoutines: Boolean = false,
        hasLocalTasks: Boolean = false,
        hasLocalMemories: Boolean = false,
        hasLocalClipboard: Boolean = false,
    ) = SearchTopTargetInput(
        trimmedQuery = trimmedQuery,
        activeScopeKind = activeScopeKind,
        hasMediaPermission = hasMediaPermission,
        hasScopedPhotos = hasScopedPhotos,
        hasCalc = hasCalc,
        hasCommands = hasCommands,
        hasTools = hasTools,
        hasSnippets = hasSnippets,
        hasExactQuicklink = hasExactQuicklink,
        hasQuicklinks = hasQuicklinks,
        hasRoutes = hasRoutes,
        hasApps = hasApps,
        hasPrefixSuggestion = hasPrefixSuggestion,
        hasExactPrefixSuggestion = hasExactPrefixSuggestion,
        hasContacts = hasContacts,
        hasNotifications = hasNotifications,
        hasMedia = hasMedia,
        hasFiles = hasFiles,
        hasSystemSettings = hasSystemSettings,
        hasKomorebiSettings = hasKomorebiSettings,
        hasShortcuts = hasShortcuts,
        hasAppFunctions = hasAppFunctions,
        hasMatchingProviders = hasMatchingProviders,
        isWebEnabled = isWebEnabled,
        hasCustomAliases = hasCustomAliases,
        hasRoutines = hasRoutines,
        hasLocalTasks = hasLocalTasks,
        hasLocalMemories = hasLocalMemories,
        hasLocalClipboard = hasLocalClipboard,
    )

    @Test
    fun `every global TopSearchTarget places its owning section strictly at index 0`() {
        val scopedOrNoneTargets = setOf(
            TopSearchTarget.NONE,
            TopSearchTarget.SCOPED_PHOTOS_PERMISSION,
            TopSearchTarget.SCOPED_PHOTO,
            TopSearchTarget.SCOPED_APP_INTENT,
        )

        for (target in TopSearchTarget.entries) {
            val ordered = SearchSectionOrderResolver.orderedSections(target)
            assertEquals(
                "All sections must be present for $target",
                SearchSectionKind.entries.size,
                ordered.size,
            )
            assertEquals(
                "Sections must be unique for $target",
                ordered.size,
                ordered.toSet().size,
            )

            if (target in scopedOrNoneTargets) {
                assertNull("Expected no global section mapping for $target", SearchSectionOrderResolver.sectionFor(target))
                assertEquals(SearchSectionOrderResolver.DEFAULT_ORDER, ordered)
            } else {
                val expectedSection = SearchSectionOrderResolver.sectionFor(target)
                assertNotNull("Expected global section mapping for $target", expectedSection)
                assertEquals(
                    "Owning section for $target MUST be strictly at index 0 (always on top)",
                    expectedSection,
                    ordered.first(),
                )
            }
        }
    }

    @Test
    fun `default section order covers every SearchSectionKind exactly once`() {
        val defaultOrder = SearchSectionOrderResolver.DEFAULT_ORDER
        assertEquals(SearchSectionKind.entries.size, defaultOrder.size)
        assertEquals(SearchSectionKind.entries.toSet(), defaultOrder.toSet())
    }

    @Test
    fun `highlighted APP is moved to index 0 even when lower sections exist`() {
        val topTarget = SearchTopTargetResolver.resolve(
            baseInput(
                trimmedQuery = "cal",
                hasApps = true,
                hasLocalTasks = true,
                hasLocalMemories = true,
                hasLocalClipboard = true,
                hasFiles = true,
                hasContacts = true,
            ),
        )
        assertEquals(TopSearchTarget.APP, topTarget)
        val ordered = SearchSectionOrderResolver.orderedSections(topTarget)
        assertEquals(SearchSectionKind.APPS, ordered[0])
        assertTrue(ordered.indexOf(SearchSectionKind.LOCAL_TASKS) > 0)
        assertTrue(ordered.indexOf(SearchSectionKind.LOCAL_CLIPBOARD) > 0)
    }

    @Test
    fun `extended priority chain resolves CUSTOM_ALIAS ROUTINE and local FTS targets deterministically`() {
        assertEquals(
            TopSearchTarget.CALCULATOR,
            SearchTopTargetResolver.resolve(
                baseInput(hasCalc = true, hasCustomAliases = true, hasCommands = true, hasRoutines = true),
            ),
        )
        assertEquals(
            TopSearchTarget.CUSTOM_ALIAS,
            SearchTopTargetResolver.resolve(
                baseInput(hasCustomAliases = true, hasCommands = true, hasRoutines = true, hasApps = true),
            ),
        )
        assertEquals(
            TopSearchTarget.INTERNAL_COMMAND,
            SearchTopTargetResolver.resolve(
                baseInput(hasCommands = true, hasRoutines = true, hasTools = true, hasApps = true),
            ),
        )
        assertEquals(
            TopSearchTarget.ROUTINE,
            SearchTopTargetResolver.resolve(
                baseInput(hasRoutines = true, hasTools = true, hasSnippets = true, hasApps = true),
            ),
        )
        assertEquals(
            TopSearchTarget.FILE,
            SearchTopTargetResolver.resolve(
                baseInput(hasFiles = true, hasLocalTasks = true, hasLocalMemories = true, hasLocalClipboard = true),
            ),
        )
        assertEquals(
            TopSearchTarget.LOCAL_TASK,
            SearchTopTargetResolver.resolve(
                baseInput(hasLocalTasks = true, hasLocalMemories = true, hasLocalClipboard = true, hasSystemSettings = true),
            ),
        )
        assertEquals(
            TopSearchTarget.LOCAL_MEMORY,
            SearchTopTargetResolver.resolve(
                baseInput(hasLocalMemories = true, hasLocalClipboard = true, hasSystemSettings = true),
            ),
        )
        assertEquals(
            TopSearchTarget.LOCAL_CLIPBOARD,
            SearchTopTargetResolver.resolve(
                baseInput(hasLocalClipboard = true, hasSystemSettings = true, hasKomorebiSettings = true),
            ),
        )
        assertEquals(
            TopSearchTarget.SYSTEM_SETTING,
            SearchTopTargetResolver.resolve(
                baseInput(hasSystemSettings = true, hasKomorebiSettings = true),
            ),
        )
    }

    @Test
    fun `legacy SearchTopTargetInput constructor call without new optional parameters stays compatible`() {
        val legacyInput = SearchTopTargetInput(
            trimmedQuery = "notes",
            activeScopeKind = null,
            hasMediaPermission = true,
            hasScopedPhotos = false,
            hasCalc = false,
            hasCommands = false,
            hasTools = false,
            hasSnippets = false,
            hasExactQuicklink = false,
            hasQuicklinks = false,
            hasRoutes = false,
            hasApps = false,
            hasPrefixSuggestion = false,
            hasExactPrefixSuggestion = false,
            hasContacts = false,
            hasNotifications = false,
            hasMedia = false,
            hasFiles = true,
            hasSystemSettings = false,
            hasKomorebiSettings = false,
            hasShortcuts = false,
            hasAppFunctions = false,
            hasMatchingProviders = false,
            isWebEnabled = true,
        )
        val topTarget = SearchTopTargetResolver.resolve(legacyInput)
        assertEquals(TopSearchTarget.FILE, topTarget)
        assertEquals(SearchSectionKind.FILES, SearchSectionOrderResolver.orderedSections(topTarget)[0])
    }
}

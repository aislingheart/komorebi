/*
 * Copyright (c) 2026 sameerasw.com
 * License: MIT License
 *
 * Feature Module: Search
 * File: SearchTopTargetResolver.kt
 * Description: Single source of truth for resolving the ONE highlighted most-likely search result
 *              and ordering search sections so the highlighted result is ALWAYS on top and in sync
 *              with Enter/Search key execution.
 */

package com.aislingheart.komorebi.search

enum class TopSearchTarget {
    NONE,
    SCOPED_PHOTOS_PERMISSION,
    SCOPED_PHOTO,
    SCOPED_APP_INTENT,
    CALCULATOR,
    CUSTOM_ALIAS,
    INTERNAL_COMMAND,
    ROUTINE,
    TOOL_ACTION,
    SNIPPET,
    QUICKLINK,
    ENTITY_ROUTE,
    APP,
    PREFIX_SCOPE,
    CONTACT,
    NOTIFICATION,
    MEDIA,
    FILE,
    LOCAL_TASK,
    LOCAL_MEMORY,
    LOCAL_CLIPBOARD,
    SYSTEM_SETTING,
    KOMOREBI_SETTING,
    SHORTCUT,
    APP_FUNCTION,
    MATCHING_PROVIDER,
    WEB_SEARCH,
}

enum class SearchSectionKind {
    CALCULATOR,
    CUSTOM_ALIASES,
    COMMANDS,
    ROUTINES,
    TOOLS,
    SNIPPETS,
    QUICKLINKS,
    ROUTES,
    APPS,
    PREFIX_SCOPE,
    CONTACTS,
    NOTIFICATIONS,
    MEDIA,
    FILES,
    LOCAL_TASKS,
    LOCAL_MEMORIES,
    LOCAL_CLIPBOARD,
    SYSTEM_SETTINGS,
    KOMOREBI_SETTINGS,
    SHORTCUTS,
    APP_FUNCTIONS,
    MATCHING_PROVIDERS,
    WEB_SEARCH,
}

data class SearchTopTargetInput(
    val trimmedQuery: String,
    val activeScopeKind: SearchProviderKind?,
    val hasMediaPermission: Boolean,
    val hasScopedPhotos: Boolean,
    val hasCalc: Boolean,
    val hasCommands: Boolean,
    val hasTools: Boolean,
    val hasSnippets: Boolean,
    val hasExactQuicklink: Boolean,
    val hasQuicklinks: Boolean,
    val hasRoutes: Boolean,
    val hasApps: Boolean,
    val hasPrefixSuggestion: Boolean,
    val hasExactPrefixSuggestion: Boolean,
    val hasContacts: Boolean,
    val hasNotifications: Boolean,
    val hasMedia: Boolean,
    val hasFiles: Boolean,
    val hasSystemSettings: Boolean,
    val hasKomorebiSettings: Boolean,
    val hasShortcuts: Boolean,
    val hasAppFunctions: Boolean,
    val hasMatchingProviders: Boolean,
    val isWebEnabled: Boolean,
    val hasCustomAliases: Boolean = false,
    val hasRoutines: Boolean = false,
    val hasLocalTasks: Boolean = false,
    val hasLocalMemories: Boolean = false,
    val hasLocalClipboard: Boolean = false,
)

object SearchTopTargetResolver {
    fun resolve(input: SearchTopTargetInput): TopSearchTarget {
        val scopeKind = input.activeScopeKind
        if (scopeKind != null) {
            return when (scopeKind) {
                SearchProviderKind.PHOTOS -> when {
                    !input.hasMediaPermission -> TopSearchTarget.SCOPED_PHOTOS_PERMISSION
                    input.hasScopedPhotos -> TopSearchTarget.SCOPED_PHOTO
                    else -> TopSearchTarget.NONE
                }
                SearchProviderKind.APP_INTENT -> TopSearchTarget.SCOPED_APP_INTENT
                SearchProviderKind.APPS -> if (input.hasApps) TopSearchTarget.APP else TopSearchTarget.NONE
                SearchProviderKind.CONTACTS -> if (input.hasContacts) TopSearchTarget.CONTACT else TopSearchTarget.NONE
                SearchProviderKind.FILES -> if (input.hasFiles) TopSearchTarget.FILE else TopSearchTarget.NONE
                SearchProviderKind.SETTINGS -> when {
                    input.hasCommands -> TopSearchTarget.INTERNAL_COMMAND
                    input.hasSystemSettings -> TopSearchTarget.SYSTEM_SETTING
                    input.hasKomorebiSettings -> TopSearchTarget.KOMOREBI_SETTING
                    else -> TopSearchTarget.NONE
                }
                SearchProviderKind.WEB -> {
                    if (input.trimmedQuery.isNotEmpty() && input.isWebEnabled) {
                        TopSearchTarget.WEB_SEARCH
                    } else {
                        TopSearchTarget.NONE
                    }
                }
                SearchProviderKind.EXTENSION -> TopSearchTarget.NONE
            }
        }

        if (input.trimmedQuery.isEmpty()) {
            return TopSearchTarget.NONE
        }

        return when {
            input.hasCalc -> TopSearchTarget.CALCULATOR
            input.hasCustomAliases -> TopSearchTarget.CUSTOM_ALIAS
            input.hasCommands -> TopSearchTarget.INTERNAL_COMMAND
            input.hasRoutines -> TopSearchTarget.ROUTINE
            input.hasTools -> TopSearchTarget.TOOL_ACTION
            input.hasSnippets -> TopSearchTarget.SNIPPET
            input.hasExactQuicklink -> TopSearchTarget.QUICKLINK
            input.hasRoutes -> TopSearchTarget.ENTITY_ROUTE
            input.hasApps -> TopSearchTarget.APP
            input.hasExactPrefixSuggestion -> TopSearchTarget.PREFIX_SCOPE
            input.hasQuicklinks -> TopSearchTarget.QUICKLINK
            input.hasContacts -> TopSearchTarget.CONTACT
            input.hasNotifications -> TopSearchTarget.NOTIFICATION
            input.hasMedia -> TopSearchTarget.MEDIA
            input.hasFiles -> TopSearchTarget.FILE
            input.hasLocalTasks -> TopSearchTarget.LOCAL_TASK
            input.hasLocalMemories -> TopSearchTarget.LOCAL_MEMORY
            input.hasLocalClipboard -> TopSearchTarget.LOCAL_CLIPBOARD
            input.hasSystemSettings -> TopSearchTarget.SYSTEM_SETTING
            input.hasKomorebiSettings -> TopSearchTarget.KOMOREBI_SETTING
            input.hasShortcuts -> TopSearchTarget.SHORTCUT
            input.hasAppFunctions -> TopSearchTarget.APP_FUNCTION
            input.hasPrefixSuggestion -> TopSearchTarget.PREFIX_SCOPE
            input.hasMatchingProviders -> TopSearchTarget.MATCHING_PROVIDER
            input.isWebEnabled -> TopSearchTarget.WEB_SEARCH
            else -> TopSearchTarget.NONE
        }
    }
}

object SearchSectionOrderResolver {
    val DEFAULT_ORDER: List<SearchSectionKind> = listOf(
        SearchSectionKind.CALCULATOR,
        SearchSectionKind.CUSTOM_ALIASES,
        SearchSectionKind.COMMANDS,
        SearchSectionKind.ROUTINES,
        SearchSectionKind.TOOLS,
        SearchSectionKind.SNIPPETS,
        SearchSectionKind.QUICKLINKS,
        SearchSectionKind.ROUTES,
        SearchSectionKind.APPS,
        SearchSectionKind.PREFIX_SCOPE,
        SearchSectionKind.CONTACTS,
        SearchSectionKind.NOTIFICATIONS,
        SearchSectionKind.MEDIA,
        SearchSectionKind.FILES,
        SearchSectionKind.LOCAL_TASKS,
        SearchSectionKind.LOCAL_MEMORIES,
        SearchSectionKind.LOCAL_CLIPBOARD,
        SearchSectionKind.SYSTEM_SETTINGS,
        SearchSectionKind.KOMOREBI_SETTINGS,
        SearchSectionKind.SHORTCUTS,
        SearchSectionKind.APP_FUNCTIONS,
        SearchSectionKind.MATCHING_PROVIDERS,
        SearchSectionKind.WEB_SEARCH,
    )

    fun sectionFor(topTarget: TopSearchTarget): SearchSectionKind? = when (topTarget) {
        TopSearchTarget.CALCULATOR -> SearchSectionKind.CALCULATOR
        TopSearchTarget.CUSTOM_ALIAS -> SearchSectionKind.CUSTOM_ALIASES
        TopSearchTarget.INTERNAL_COMMAND -> SearchSectionKind.COMMANDS
        TopSearchTarget.ROUTINE -> SearchSectionKind.ROUTINES
        TopSearchTarget.TOOL_ACTION -> SearchSectionKind.TOOLS
        TopSearchTarget.SNIPPET -> SearchSectionKind.SNIPPETS
        TopSearchTarget.QUICKLINK -> SearchSectionKind.QUICKLINKS
        TopSearchTarget.ENTITY_ROUTE -> SearchSectionKind.ROUTES
        TopSearchTarget.APP -> SearchSectionKind.APPS
        TopSearchTarget.PREFIX_SCOPE -> SearchSectionKind.PREFIX_SCOPE
        TopSearchTarget.CONTACT -> SearchSectionKind.CONTACTS
        TopSearchTarget.NOTIFICATION -> SearchSectionKind.NOTIFICATIONS
        TopSearchTarget.MEDIA -> SearchSectionKind.MEDIA
        TopSearchTarget.FILE -> SearchSectionKind.FILES
        TopSearchTarget.LOCAL_TASK -> SearchSectionKind.LOCAL_TASKS
        TopSearchTarget.LOCAL_MEMORY -> SearchSectionKind.LOCAL_MEMORIES
        TopSearchTarget.LOCAL_CLIPBOARD -> SearchSectionKind.LOCAL_CLIPBOARD
        TopSearchTarget.SYSTEM_SETTING -> SearchSectionKind.SYSTEM_SETTINGS
        TopSearchTarget.KOMOREBI_SETTING -> SearchSectionKind.KOMOREBI_SETTINGS
        TopSearchTarget.SHORTCUT -> SearchSectionKind.SHORTCUTS
        TopSearchTarget.APP_FUNCTION -> SearchSectionKind.APP_FUNCTIONS
        TopSearchTarget.MATCHING_PROVIDER -> SearchSectionKind.MATCHING_PROVIDERS
        TopSearchTarget.WEB_SEARCH -> SearchSectionKind.WEB_SEARCH
        TopSearchTarget.NONE,
        TopSearchTarget.SCOPED_PHOTOS_PERMISSION,
        TopSearchTarget.SCOPED_PHOTO,
        TopSearchTarget.SCOPED_APP_INTENT,
        -> null
    }

    /**
     * Returns all global search sections with the section owning [topTarget] guaranteed at index 0,
     * followed by the remaining sections in deterministic priority order.
     */
    fun orderedSections(topTarget: TopSearchTarget): List<SearchSectionKind> {
        val primary = sectionFor(topTarget) ?: return DEFAULT_ORDER
        return buildList(DEFAULT_ORDER.size) {
            add(primary)
            for (section in DEFAULT_ORDER) {
                if (section != primary) add(section)
            }
        }
    }
}

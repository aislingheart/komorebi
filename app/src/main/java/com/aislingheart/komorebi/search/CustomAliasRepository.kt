/*
 * Copyright (c) 2026 sameerasw.com
 * License: MIT License
 *
 * Feature Module: Search
 * File: CustomAliasRepository.kt
 * Description: Persistent, in-memory cached repository for custom search aliases,
 *              hidden search targets, and pinned search items.
 */

package com.aislingheart.komorebi.search

import android.content.Context
import android.content.SharedPreferences
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import java.util.Locale

enum class AliasTargetKind {
    APP,
    ROUTINE,
    EXTENSION_COMMAND,
    SETTING,
    COMMAND,
}

data class CustomAlias(
    val alias: String,
    val targetId: String,
    val targetTitle: String,
    val kind: AliasTargetKind,
)

data class PinnedSearchItem(
    val targetId: String,
    val title: String,
    val kind: AliasTargetKind,
    val pinnedAtMs: Long,
)

object CustomAliasRepository {
    private const val PREFS_NAME = "komorebi_custom_aliases"
    private const val KEY_ALIASES = "aliases_v1"
    private const val KEY_HIDDEN_IDS = "hidden_ids_v1"
    private const val KEY_PINNED = "pinned_items_v1"
    private const val MAX_ALIAS_LENGTH = 12

    private val gson = Gson()
    private val aliasesType = object : TypeToken<MutableList<CustomAlias>>() {}.type
    private val hiddenType = object : TypeToken<MutableSet<String>>() {}.type
    private val pinnedType = object : TypeToken<MutableList<PinnedSearchItem>>() {}.type
    private val lock = Any()

    @Volatile
    private var cachedAliases: List<CustomAlias>? = null

    @Volatile
    private var cachedHiddenIds: Set<String>? = null

    @Volatile
    private var cachedPinned: List<PinnedSearchItem>? = null

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    internal fun normalizeAlias(raw: String): String =
        raw.trim()
            .lowercase(Locale.ROOT)
            .filter { it.isLetterOrDigit() }
            .take(MAX_ALIAS_LENGTH)

    fun listAliases(context: Context): List<CustomAlias> {
        cachedAliases?.let { return it }
        return synchronized(lock) {
            cachedAliases ?: loadAliasesLocked(context)
                .sortedBy { it.alias }
                .also { cachedAliases = it }
        }
    }

    fun setAlias(
        context: Context,
        alias: String,
        targetId: String,
        targetTitle: String,
        kind: AliasTargetKind,
    ): CustomAlias? = synchronized(lock) {
        val normalizedAlias = normalizeAlias(alias)
        val normalizedTargetId = targetId.trim()
        if (normalizedAlias.isEmpty() || normalizedTargetId.isEmpty()) {
            return@synchronized null
        }
        val normalizedTitle = targetTitle.trim().ifEmpty { normalizedTargetId }
        val aliases = loadAliasesLocked(context)
        aliases.removeAll { existing ->
            existing.targetId == normalizedTargetId || existing.alias == normalizedAlias
        }
        val created = CustomAlias(
            alias = normalizedAlias,
            targetId = normalizedTargetId,
            targetTitle = normalizedTitle,
            kind = kind,
        )
        aliases += created
        saveAliasesLocked(context, aliases)
        created
    }

    fun removeAliasForTarget(
        context: Context,
        targetId: String,
    ) = synchronized(lock) {
        val normalizedTargetId = targetId.trim()
        if (normalizedTargetId.isEmpty()) return@synchronized
        val aliases = loadAliasesLocked(context)
        if (aliases.removeAll { it.targetId == normalizedTargetId }) {
            saveAliasesLocked(context, aliases)
        }
    }

    fun removeAlias(
        context: Context,
        alias: String,
    ) = synchronized(lock) {
        val normalizedAlias = normalizeAlias(alias)
        if (normalizedAlias.isEmpty()) return@synchronized
        val aliases = loadAliasesLocked(context)
        if (aliases.removeAll { it.alias == normalizedAlias }) {
            saveAliasesLocked(context, aliases)
        }
    }

    fun getAliasForTarget(
        context: Context,
        targetId: String,
    ): String? {
        val normalizedTargetId = targetId.trim()
        if (normalizedTargetId.isEmpty()) return null
        return listAliases(context).firstOrNull { it.targetId == normalizedTargetId }?.alias
    }

    fun matchAliases(
        context: Context,
        query: String,
    ): List<CustomAlias> {
        val q = query.trim().lowercase(Locale.ROOT)
        if (q.isEmpty()) return emptyList()
        val all = listAliases(context)
        val exact = all.filter { it.alias == q }
        val prefix = if (q.length >= 2) {
            all.filter { it.alias != q && it.alias.startsWith(q) }
                .sortedWith(compareBy<CustomAlias> { it.alias.length }.thenBy { it.alias })
        } else {
            emptyList()
        }
        return exact + prefix
    }

    fun listHiddenIds(context: Context): Set<String> {
        cachedHiddenIds?.let { return it }
        return synchronized(lock) {
            cachedHiddenIds ?: loadHiddenLocked(context)
                .toSet()
                .also { cachedHiddenIds = it }
        }
    }

    fun hideTarget(
        context: Context,
        targetId: String,
    ) = synchronized(lock) {
        val normalized = targetId.trim()
        if (normalized.isEmpty()) return@synchronized
        val hidden = loadHiddenLocked(context)
        if (hidden.add(normalized)) {
            saveHiddenLocked(context, hidden)
        }
    }

    fun unhideTarget(
        context: Context,
        targetId: String,
    ) = synchronized(lock) {
        val normalized = targetId.trim()
        if (normalized.isEmpty()) return@synchronized
        val hidden = loadHiddenLocked(context)
        if (hidden.remove(normalized)) {
            saveHiddenLocked(context, hidden)
        }
    }

    fun isHidden(
        context: Context,
        targetId: String,
    ): Boolean {
        val normalized = targetId.trim()
        if (normalized.isEmpty()) return false
        return normalized in listHiddenIds(context)
    }

    fun clearHidden(context: Context) = synchronized(lock) {
        saveHiddenLocked(context, emptySet())
    }

    fun listPinned(context: Context): List<PinnedSearchItem> {
        cachedPinned?.let { return it }
        return synchronized(lock) {
            cachedPinned ?: loadPinnedLocked(context)
                .sortedBy { it.pinnedAtMs }
                .also { cachedPinned = it }
        }
    }

    fun togglePin(
        context: Context,
        targetId: String,
        title: String,
        kind: AliasTargetKind,
    ): Boolean = synchronized(lock) {
        val normalizedTargetId = targetId.trim()
        if (normalizedTargetId.isEmpty()) return@synchronized false
        val pinned = loadPinnedLocked(context)
        val removed = pinned.removeAll { it.targetId == normalizedTargetId }
        val nowPinned = if (removed) {
            false
        } else {
            pinned += PinnedSearchItem(
                targetId = normalizedTargetId,
                title = title.trim().ifEmpty { normalizedTargetId },
                kind = kind,
                pinnedAtMs = System.currentTimeMillis(),
            )
            true
        }
        savePinnedLocked(context, pinned)
        nowPinned
    }

    fun isPinned(
        context: Context,
        targetId: String,
    ): Boolean {
        val normalized = targetId.trim()
        if (normalized.isEmpty()) return false
        return listPinned(context).any { it.targetId == normalized }
    }

    private fun loadAliasesLocked(context: Context): MutableList<CustomAlias> {
        cachedAliases?.let { return it.toMutableList() }
        val raw = prefs(context).getString(KEY_ALIASES, null) ?: return mutableListOf()
        val parsed = runCatching {
            gson.fromJson<MutableList<CustomAlias>>(raw, aliasesType) ?: mutableListOf()
        }.getOrDefault(mutableListOf())
        return parsed.mapNotNull { entry ->
            @Suppress("USELESS_ELVIS")
            val alias = normalizeAlias(entry.alias ?: "")
            @Suppress("USELESS_ELVIS")
            val targetId = (entry.targetId ?: "").trim()
            @Suppress("USELESS_ELVIS")
            val kind = entry.kind ?: return@mapNotNull null
            if (alias.isEmpty() || targetId.isEmpty()) {
                null
            } else {
                @Suppress("USELESS_ELVIS")
                val title = (entry.targetTitle ?: "").trim().ifEmpty { targetId }
                CustomAlias(alias = alias, targetId = targetId, targetTitle = title, kind = kind)
            }
        }.toMutableList()
    }

    private fun saveAliasesLocked(
        context: Context,
        aliases: List<CustomAlias>,
    ) {
        val sorted = aliases.sortedBy { it.alias }
        prefs(context).edit().putString(KEY_ALIASES, gson.toJson(sorted, aliasesType)).apply()
        cachedAliases = sorted
    }

    private fun loadHiddenLocked(context: Context): MutableSet<String> {
        cachedHiddenIds?.let { return it.toMutableSet() }
        val raw = prefs(context).getString(KEY_HIDDEN_IDS, null) ?: return mutableSetOf()
        val parsed = runCatching {
            gson.fromJson<MutableSet<String>>(raw, hiddenType) ?: mutableSetOf()
        }.getOrDefault(mutableSetOf())
        return parsed.mapNotNull { id ->
            @Suppress("USELESS_ELVIS")
            (id ?: "").trim().takeIf { it.isNotEmpty() }
        }.toMutableSet()
    }

    private fun saveHiddenLocked(
        context: Context,
        hiddenIds: Set<String>,
    ) {
        val snapshot = hiddenIds.toSet()
        prefs(context).edit().putString(KEY_HIDDEN_IDS, gson.toJson(snapshot, hiddenType)).apply()
        cachedHiddenIds = snapshot
    }

    private fun loadPinnedLocked(context: Context): MutableList<PinnedSearchItem> {
        cachedPinned?.let { return it.toMutableList() }
        val raw = prefs(context).getString(KEY_PINNED, null) ?: return mutableListOf()
        val parsed = runCatching {
            gson.fromJson<MutableList<PinnedSearchItem>>(raw, pinnedType) ?: mutableListOf()
        }.getOrDefault(mutableListOf())
        return parsed.mapNotNull { item ->
            @Suppress("USELESS_ELVIS")
            val targetId = (item.targetId ?: "").trim()
            @Suppress("USELESS_ELVIS")
            val kind = item.kind ?: return@mapNotNull null
            if (targetId.isEmpty()) {
                null
            } else {
                @Suppress("USELESS_ELVIS")
                val title = (item.title ?: "").trim().ifEmpty { targetId }
                PinnedSearchItem(
                    targetId = targetId,
                    title = title,
                    kind = kind,
                    pinnedAtMs = item.pinnedAtMs,
                )
            }
        }.toMutableList()
    }

    private fun savePinnedLocked(
        context: Context,
        pinned: List<PinnedSearchItem>,
    ) {
        val sorted = pinned.sortedBy { it.pinnedAtMs }
        prefs(context).edit().putString(KEY_PINNED, gson.toJson(sorted, pinnedType)).apply()
        cachedPinned = sorted
    }
}

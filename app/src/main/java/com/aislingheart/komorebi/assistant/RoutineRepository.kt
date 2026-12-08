/*
 * Copyright (c) 2026 sameerasw.com
 * License: MIT License
 *
 * Feature Module: Launcher Assistant
 * File: RoutineRepository.kt
 * Description: Persistent routine storage with default morning and commute routines.
 */

package com.aislingheart.komorebi.assistant

import android.content.Context
import android.content.SharedPreferences
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.aislingheart.komorebi.utils.FuzzySearchUtil
import java.util.Locale
import java.util.UUID

data class AssistantRoutine(
    val id: String,
    val name: String,
    val steps: List<String> = emptyList(),
)

object RoutineRepository {
    private const val PREFS_NAME = "komorebi_assistant_routines"
    private const val KEY_ROUTINES = "routines"
    private const val KEY_SEEDED = "seeded"
    private const val KEY_SEEDED_V2 = "seeded_v2"

    private val gson = Gson()
    private val routinesType = object : TypeToken<MutableList<AssistantRoutine>>() {}.type
    private val lock = Any()

    @Volatile
    private var cachedRoutines: List<AssistantRoutine>? = null

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun save(
        context: Context,
        routine: AssistantRoutine,
    ): AssistantRoutine = synchronized(lock) {
        val name = routine.name.trim()
        val steps = routine.steps.map { it.trim() }.filter { it.isNotEmpty() }
        val routines = load(context)
        val existingIndex = routines.indexOfFirst { existing ->
            (routine.id.isNotBlank() && existing.id == routine.id) ||
                (routine.id.isBlank() && existing.name.equals(name, ignoreCase = true))
        }
        val saved = AssistantRoutine(
            id = when {
                routine.id.isNotBlank() -> routine.id
                existingIndex >= 0 -> routines[existingIndex].id
                else -> UUID.randomUUID().toString()
            },
            name = name,
            steps = steps,
        )
        if (existingIndex >= 0) {
            routines[existingIndex] = saved
        } else {
            routines += saved
        }
        saveAll(context, routines)
        saved
    }

    fun delete(context: Context, id: String): Boolean = synchronized(lock) {
        val normalized = id.trim()
        if (normalized.isEmpty()) return@synchronized false
        val routines = load(context)
        val index = routines.indexOfFirst { it.id == normalized }
        if (index == -1) {
            false
        } else {
            routines.removeAt(index)
            saveAll(context, routines)
            true
        }
    }

    fun list(context: Context): List<AssistantRoutine> {
        cachedRoutines?.let { return it }
        return synchronized(lock) {
            cachedRoutines ?: load(context)
                .sortedBy { it.name.lowercase(Locale.ROOT) }
                .also { cachedRoutines = it }
        }
    }

    fun search(context: Context, query: String): List<AssistantRoutine> {
        val all = list(context)
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return all
        return all
            .mapNotNull { routine ->
                val score = FuzzySearchUtil.scoreFields(
                    query = trimmed,
                    primary = routine.name,
                    secondary = routine.steps,
                )
                if (score > 0) routine to score else null
            }
            .sortedWith(
                compareByDescending<Pair<AssistantRoutine, Int>> { it.second }
                    .thenBy { it.first.name.lowercase(Locale.ROOT) },
            )
            .map { it.first }
    }

    fun find(context: Context, nameOrAlias: String): AssistantRoutine? {
        val query = nameOrAlias.trim().lowercase(Locale.ROOT)
        if (query.isEmpty()) return null
        val routines = list(context)
        return routines.firstOrNull { routine ->
            routine.id.lowercase(Locale.ROOT) == query ||
                routine.name.lowercase(Locale.ROOT) == query
        } ?: routines.firstOrNull { routine ->
            val name = routine.name.lowercase(Locale.ROOT)
            name.contains(query) || query.contains(name)
        }
    }

    private fun load(context: Context): MutableList<AssistantRoutine> {
        cachedRoutines?.let { return it.toMutableList() }
        val prefs = prefs(context)
        val raw = prefs.getString(KEY_ROUTINES, null)
        val routines = if (raw == null) {
            mutableListOf()
        } else {
            runCatching {
                gson.fromJson<MutableList<AssistantRoutine>>(raw, routinesType) ?: mutableListOf()
            }.getOrDefault(mutableListOf())
        }
        if (!prefs.getBoolean(KEY_SEEDED_V2, false)) {
            var addedMissing = false
            for (defaultRoutine in defaultRoutines()) {
                val alreadyPresent = routines.any {
                    it.name.equals(defaultRoutine.name, ignoreCase = true)
                }
                if (!alreadyPresent) {
                    routines += defaultRoutine
                    addedMissing = true
                }
            }
            prefs.edit()
                .putBoolean(KEY_SEEDED, true)
                .putBoolean(KEY_SEEDED_V2, true)
                .apply()
            if (addedMissing || raw == null) {
                saveAll(context, routines)
            } else {
                cachedRoutines = routines.sortedBy { it.name.lowercase(Locale.ROOT) }
            }
        } else {
            cachedRoutines = routines.sortedBy { it.name.lowercase(Locale.ROOT) }
        }
        return routines
    }

    private fun saveAll(
        context: Context,
        routines: List<AssistantRoutine>,
    ) {
        val sorted = routines.sortedBy { it.name.lowercase(Locale.ROOT) }
        prefs(context).edit().putString(KEY_ROUTINES, gson.toJson(sorted, routinesType)).apply()
        cachedRoutines = sorted
    }

    private fun defaultRoutines(): List<AssistantRoutine> = listOf(
        AssistantRoutine(
            id = UUID.randomUUID().toString(),
            name = "morning",
            steps = listOf("wifi on", "volume set 40", "notification_digest"),
        ),
        AssistantRoutine(
            id = UUID.randomUUID().toString(),
            name = "commute",
            steps = listOf("wifi on", "volume set 60"),
        ),
        AssistantRoutine(
            id = UUID.randomUUID().toString(),
            name = "bedtime",
            steps = listOf("dnd on", "dark_mode on", "brightness set 15", "media_pause"),
        ),
        AssistantRoutine(
            id = UUID.randomUUID().toString(),
            name = "focus",
            steps = listOf("dnd on", "timer 25m"),
        ),
    )
}

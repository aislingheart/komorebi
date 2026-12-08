/*
 * Copyright (c) 2026 sameerasw.com
 * License: MIT License
 *
 * Feature Module: Search Engine
 * File: UniversalLocalSearch.kt
 * Description: Parallel Room FTS4 search across clipboard history, local tasks, and assistant memories,
 *              plus pure formatting and sensitive-memory masking helpers.
 */

package com.aislingheart.komorebi.search

import android.content.Context
import com.aislingheart.komorebi.assistant.AssistantMemoryRepository
import com.aislingheart.komorebi.assistant.AssistantTask
import com.aislingheart.komorebi.assistant.MemoryEntry
import com.aislingheart.komorebi.assistant.TasksRepository
import com.aislingheart.komorebi.launcher.ClipboardEntry
import com.aislingheart.komorebi.launcher.ClipboardHistoryManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

data class UniversalLocalResults(
    val clipboardHits: List<ClipboardEntry> = emptyList(),
    val taskHits: List<AssistantTask> = emptyList(),
    val memoryHits: List<MemoryEntry> = emptyList(),
) {
    val isEmpty: Boolean
        get() = clipboardHits.isEmpty() && taskHits.isEmpty() && memoryHits.isEmpty()

    val totalCount: Int
        get() = clipboardHits.size + taskHits.size + memoryHits.size
}

object UniversalLocalSearch {
    const val MASKED_MEMORY_VALUE = "\u2022\u2022\u2022\u2022\u2022\u2022\u2022\u2022"

    private const val MIN_QUERY_LENGTH = 2
    private const val MILLIS_PER_DAY = 86_400_000.0

    private val CAMEL_CASE_BOUNDARY = Regex("([a-z0-9])([A-Z])")
    private val NON_ALNUM_REGEX = Regex("[^a-z0-9]+")

    private val SENSITIVE_EXACT_TOKENS = setOf(
        "password",
        "passwd",
        "passcode",
        "passphrase",
        "pwd",
        "pin",
        "pincode",
        "code",
        "codes",
        "secret",
        "secrets",
        "token",
        "tokens",
        "apikey",
        "otp",
        "2fa",
        "cvv",
        "cvc",
        "ssn",
    )

    private val SENSITIVE_PHRASES = listOf(
        "api key",
        "private key",
        "access key",
        "recovery key",
        "seed phrase",
        "credit card",
        "card number",
        "lock combo",
        "combination",
    )

    /**
     * Triggers a one-time parallel background migration of SharedPreferences data into Room FTS4
     * tables for clipboard history, tasks, and memories.
     */
    suspend fun warmUp(context: Context) {
        val appContext = context.applicationContext
        withContext(Dispatchers.IO) {
            coroutineScope {
                launch { runCatching { ClipboardHistoryManager.ensureFtsSynced(appContext) } }
                launch { runCatching { TasksRepository.ensureFtsSynced(appContext) } }
                launch { runCatching { AssistantMemoryRepository.ensureFtsSynced(appContext) } }
            }
        }
    }

    /**
     * Runs parallel FTS4 searches across clipboard history, local tasks, and assistant memories.
     * Queries shorter than 2 characters or lacking alphanumeric content return empty results.
     */
    suspend fun search(
        context: Context,
        query: String,
        maxPerSection: Int = 3,
    ): UniversalLocalResults {
        val limit = maxPerSection.coerceAtLeast(0)
        if (limit == 0) return UniversalLocalResults()

        val trimmed = query.trim()
        if (trimmed.length < MIN_QUERY_LENGTH || !trimmed.any { it.isLetterOrDigit() }) {
            return UniversalLocalResults()
        }

        val appContext = context.applicationContext
        val fetchLimit = (limit * 2).coerceAtLeast(limit)
        val needleLower = trimmed.lowercase(Locale.US)

        return withContext(Dispatchers.IO) {
            coroutineScope {
                val clipboardDeferred = async {
                    runCatching {
                        ClipboardHistoryManager.searchFts(appContext, trimmed, fetchLimit)
                            .asSequence()
                            .filter { it.text.isNotBlank() }
                            .distinctBy { it.id }
                            .sortedWith(
                                compareByDescending<ClipboardEntry> {
                                    matchTier(it.text.lowercase(Locale.US), needleLower)
                                }
                                    .thenByDescending { it.pinned }
                                    .thenByDescending { it.timestamp },
                            )
                            .take(limit)
                            .toList()
                    }.getOrDefault(emptyList())
                }

                val taskDeferred = async {
                    runCatching {
                        TasksRepository.searchFts(appContext, trimmed, fetchLimit)
                            .asSequence()
                            .filter { it.title.isNotBlank() }
                            .distinctBy { it.id }
                            .sortedWith(
                                compareBy<AssistantTask> { it.done }
                                    .thenByDescending {
                                        matchTier(it.title.lowercase(Locale.US), needleLower)
                                    }
                                    .thenBy { it.dueAt == null }
                                    .thenBy { it.dueAt ?: Long.MAX_VALUE }
                                    .thenByDescending { it.createdAt },
                            )
                            .take(limit)
                            .toList()
                    }.getOrDefault(emptyList())
                }

                val memoryDeferred = async {
                    runCatching {
                        AssistantMemoryRepository.searchFts(appContext, trimmed, fetchLimit)
                            .asSequence()
                            .filter { it.key.isNotBlank() && it.value.isNotBlank() }
                            .distinctBy { it.key.lowercase(Locale.ROOT) }
                            .sortedWith(
                                compareByDescending<MemoryEntry> {
                                    matchTier(it.key.lowercase(Locale.US), needleLower) * 2 +
                                        matchTier(it.value.lowercase(Locale.US), needleLower)
                                }.thenByDescending { it.updatedAt },
                            )
                            .take(limit)
                            .toList()
                    }.getOrDefault(emptyList())
                }

                UniversalLocalResults(
                    clipboardHits = clipboardDeferred.await(),
                    taskHits = taskDeferred.await(),
                    memoryHits = memoryDeferred.await(),
                )
            }
        }
    }

    /**
     * Pure, timezone-aware due-date formatter suitable for JVM unit testing.
     * Examples: "Overdue", "Due today 6:00 PM", "Due tomorrow", "Due tomorrow 9:30 AM",
     * "Due Thu 3:00 PM", "Due May 28", "Due Jan 10, 2027".
     */
    fun formatDueLabel(
        dueAt: Long?,
        nowMs: Long = System.currentTimeMillis(),
    ): String? {
        if (dueAt == null || dueAt <= 0L) return null
        if (dueAt < nowMs) return "Overdue"

        val nowCal = Calendar.getInstance().apply { timeInMillis = nowMs }
        val dueCal = Calendar.getInstance().apply { timeInMillis = dueAt }

        val nowDayStart = Calendar.getInstance().apply {
            timeInMillis = nowMs
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        val dueDayStart = Calendar.getInstance().apply {
            timeInMillis = dueAt
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        val dayDiff = ((dueDayStart - nowDayStart) / MILLIS_PER_DAY).roundToInt()
        val dueDate = Date(dueAt)
        val isMidnight =
            dueCal.get(Calendar.HOUR_OF_DAY) == 0 && dueCal.get(Calendar.MINUTE) == 0
        val timeText = SimpleDateFormat("h:mm a", Locale.US).format(dueDate)

        return when {
            dayDiff <= 0 -> "Due today $timeText"
            dayDiff == 1 -> if (isMidnight) "Due tomorrow" else "Due tomorrow $timeText"
            dayDiff in 2..6 -> {
                val dayName = SimpleDateFormat("EEE", Locale.US).format(dueDate)
                if (isMidnight) "Due $dayName" else "Due $dayName $timeText"
            }
            dueCal.get(Calendar.YEAR) == nowCal.get(Calendar.YEAR) -> {
                "Due ${SimpleDateFormat("MMM d", Locale.US).format(dueDate)}"
            }
            else -> {
                "Due ${SimpleDateFormat("MMM d, yyyy", Locale.US).format(dueDate)}"
            }
        }
    }

    /**
     * Detects whether a memory key likely stores a secret (password, PIN, door/gate code, API key, etc.).
     */
    fun isSensitiveMemoryKey(key: String): Boolean {
        val trimmed = key.trim()
        if (trimmed.isEmpty()) return false
        val normalized = trimmed
            .replace(CAMEL_CASE_BOUNDARY, "$1 $2")
            .lowercase(Locale.US)
        val tokens = normalized.split(NON_ALNUM_REGEX).filter { it.isNotEmpty() }
        if (tokens.any { it in SENSITIVE_EXACT_TOKENS }) return true
        val joined = tokens.joinToString(" ")
        return SENSITIVE_PHRASES.any { joined.contains(it) }
    }

    /**
     * Returns a fixed-width bullet mask for non-blank values so length is not leaked.
     */
    fun maskMemoryValue(value: String): String =
        if (value.isBlank()) "" else MASKED_MEMORY_VALUE

    /**
     * Returns either the masked placeholder or a clean single-line value preview for a memory entry.
     */
    fun formatMemoryPreview(
        key: String,
        value: String,
        revealed: Boolean = false,
    ): String {
        if (!revealed && isSensitiveMemoryKey(key)) {
            return maskMemoryValue(value)
        }
        return value.replace("\r\n", " ").replace('\n', ' ').trim()
    }

    private fun matchTier(haystackLower: String, needleLower: String): Int = when {
        haystackLower == needleLower -> 3
        haystackLower.startsWith(needleLower) -> 2
        haystackLower.contains(needleLower) -> 1
        else -> 0
    }
}

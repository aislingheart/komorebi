package com.aislingheart.komorebi.assistant

import android.content.Context
import android.content.SharedPreferences
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.aislingheart.komorebi.data.local.KomorebiDatabase
import com.aislingheart.komorebi.data.local.MemoryEntryDao
import com.aislingheart.komorebi.data.local.MemoryEntryEntity
import com.aislingheart.komorebi.utils.FuzzySearchUtil
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.Locale

data class MemoryEntry(
    val key: String,
    val value: String,
    val kind: String,
    val updatedAt: Long,
)

object AssistantMemoryRepository {
    private const val PREFS_NAME = "komorebi_assistant_memory"
    private const val KEY_ENTRIES = "entries"

    private val gson = Gson()
    private val entriesType = object : TypeToken<MutableMap<String, MemoryEntry>>() {}.type
    private val lock = Any()
    private val dbScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val dbMutex = Mutex()

    @Volatile
    private var cachedEntries: Map<String, MemoryEntry>? = null

    @Volatile
    private var ftsSynced = false

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun remember(
        context: Context,
        key: String,
        value: String,
        kind: String = "fact",
    ): MemoryEntry {
        val appContext = context.applicationContext
        val entry = MemoryEntry(
            key = key.trim(),
            value = value.trim(),
            kind = kind.trim().ifEmpty { "fact" },
            updatedAt = System.currentTimeMillis(),
        )
        val snapshot: Map<String, MemoryEntry>
        synchronized(lock) {
            val entries = load(appContext)
            entries[entry.key.lowercase(Locale.ROOT)] = entry
            save(appContext, entries)
            snapshot = entries.toMap()
        }
        mirrorToRoom(appContext, snapshot) { dao ->
            dao.upsert(entry.toEntity())
        }
        return entry
    }

    fun recall(
        context: Context,
        query: String,
        limit: Int = 5,
    ): List<MemoryEntry> {
        val max = limit.coerceAtLeast(0)
        val entries = all(context)
        if (query.isBlank()) return entries.take(max)
        return entries
            .map { entry ->
                entry to FuzzySearchUtil.scoreFields(
                    query = query,
                    primary = entry.key,
                    secondary = listOf(entry.value),
                    tertiary = listOf(entry.kind),
                )
            }
            .filter { (_, score) -> score > 0 }
            .sortedWith(
                compareByDescending<Pair<MemoryEntry, Int>> { it.second }
                    .thenByDescending { it.first.updatedAt },
            )
            .take(max)
            .map { (entry, _) -> entry }
    }

    suspend fun ensureFtsSynced(context: Context) {
        if (ftsSynced) return
        val appContext = context.applicationContext
        withContext(Dispatchers.IO) {
            dbMutex.withLock {
                if (ftsSynced) return@withLock
                runCatching {
                    val dao = KomorebiDatabase.getInstance(appContext).memoryDao()
                    if (dao.count() == 0) {
                        val existing = synchronized(lock) { load(appContext).values.toList() }
                        if (existing.isNotEmpty()) {
                            dao.upsertAll(existing.map { it.toEntity() })
                        }
                    }
                    ftsSynced = true
                }
            }
        }
    }

    suspend fun searchFts(
        context: Context,
        query: String,
        limit: Int = 4,
    ): List<MemoryEntry> {
        val max = limit.coerceAtLeast(0)
        if (max == 0) return emptyList()
        val appContext = context.applicationContext
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return all(appContext).take(max)

        return withContext(Dispatchers.IO) {
            ensureFtsSynced(appContext)
            runCatching {
                val dao = KomorebiDatabase.getInstance(appContext).memoryDao()
                val ftsQuery = KomorebiDatabase.toFtsPrefixQuery(trimmed)
                val rows = if (ftsQuery.isNotEmpty()) {
                    val ftsRows = dao.searchFts(ftsQuery, max)
                    if (ftsRows.isNotEmpty()) ftsRows else dao.searchLike(trimmed, max)
                } else {
                    dao.searchLike(trimmed, max)
                }
                rows.distinctBy { it.normalizedKey }.map { it.toDomain() }
            }.getOrElse {
                recall(appContext, trimmed, max)
            }
        }
    }

    fun forget(context: Context, key: String): Boolean {
        val normalized = key.trim().lowercase(Locale.ROOT)
        if (normalized.isEmpty()) return false
        val appContext = context.applicationContext
        val snapshot: Map<String, MemoryEntry>
        synchronized(lock) {
            val entries = load(appContext)
            if (!entries.containsKey(normalized)) return false
            entries.remove(normalized)
            save(appContext, entries)
            snapshot = entries.toMap()
        }
        mirrorToRoom(appContext, snapshot) { dao ->
            dao.deleteByNormalizedKey(normalized)
        }
        return true
    }

    fun all(context: Context): List<MemoryEntry> {
        val entries = cachedEntries ?: synchronized(lock) { load(context.applicationContext).toMap() }
        return entries.values.sortedByDescending { it.updatedAt }
    }

    private fun load(context: Context): MutableMap<String, MemoryEntry> {
        cachedEntries?.let { return LinkedHashMap(it) }
        val raw = prefs(context).getString(KEY_ENTRIES, null)
        val loaded = if (raw == null) {
            emptyMap()
        } else {
            runCatching {
                gson.fromJson<MutableMap<String, MemoryEntry>>(raw, entriesType)?.toMap() ?: emptyMap()
            }.getOrDefault(emptyMap())
        }
        cachedEntries = loaded
        return LinkedHashMap(loaded)
    }

    private fun save(
        context: Context,
        entries: Map<String, MemoryEntry>,
    ) {
        val immutable = entries.toMap()
        cachedEntries = immutable
        prefs(context).edit().putString(KEY_ENTRIES, gson.toJson(immutable, entriesType)).apply()
    }

    private fun mirrorToRoom(
        appContext: Context,
        snapshot: Map<String, MemoryEntry>,
        mutation: suspend (MemoryEntryDao) -> Unit,
    ) {
        dbScope.launch {
            dbMutex.withLock {
                runCatching {
                    val dao = KomorebiDatabase.getInstance(appContext).memoryDao()
                    if (!ftsSynced && dao.count() == 0) {
                        if (snapshot.isNotEmpty()) {
                            dao.upsertAll(snapshot.values.map { it.toEntity() })
                        }
                        ftsSynced = true
                    } else {
                        ftsSynced = true
                        mutation(dao)
                    }
                }
            }
        }
    }

    private fun MemoryEntry.toEntity(): MemoryEntryEntity = MemoryEntryEntity(
        normalizedKey = key.lowercase(Locale.ROOT),
        entryKey = key,
        value = value,
        kind = kind,
        updatedAtMs = updatedAt,
    )

    private fun MemoryEntryEntity.toDomain(): MemoryEntry = MemoryEntry(
        key = entryKey,
        value = value,
        kind = kind,
        updatedAt = updatedAtMs,
    )
}

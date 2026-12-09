/*
 * Copyright (c) 2026 sameerasw.com
 * License: MIT License
 *
 * Feature Module: Utilities
 * File: FileSearchUtil.kt
 * Description: Fast indexed universal file and media search utility utilizing MediaStore & Room FTS4.
 */

package com.aislingheart.komorebi.utils

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import com.aislingheart.komorebi.R
import com.aislingheart.komorebi.data.local.IndexedFileEntity
import com.aislingheart.komorebi.data.local.KomorebiDatabase
import com.aislingheart.komorebi.data.repository.SettingsRepository
import com.aislingheart.komorebi.domain.model.PixelSearchResultItem
import com.aislingheart.komorebi.search.DocumentContentIndexer
import com.aislingheart.komorebi.search.IndexProgressBus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.coroutines.coroutineContext

object FileSearchUtil {

    private val NOISY_PATH_MARKERS = listOf(
        "/android/data/",
        "/android/obb/",
        "/.thumbnails/",
        "/.git/",
        "/node_modules/",
        "/whatsapp/media/.statuses/",
        "/whatsapp/media/whatsapp stickers/",
        "/whatsapp/databases/",
        "/whatsapp/backups/",
        "/cache/",
        "/.cache/",
        "/temp/",
        "/tmp/",
        "/.trash/",
        "/lost.dir/",
        "/.nomedia",
    )

    private val PRUNED_DIR_NAMES = setOf(
        ".thumbnails",
        ".git",
        "node_modules",
        ".cache",
        ".trash",
        "cache",
        "tmp",
        "temp",
        "lost.dir",
    )

    private const val MAX_DISK_WALK_DEPTH = 16

    /**
     * Generates a stable, deterministic negative ID for files discovered directly via
     * whole-device filesystem traversal so they never collide with positive MediaStore IDs.
     */
    fun syntheticMediaIdForPath(path: String): Long =
        -(path.lowercase(Locale.ROOT).hashCode().toLong() and 0x7FFFFFFFL) - 1000L

    /**
     * Fast pre-descent directory pruning check used during whole-device BFS traversal.
     * Intentionally does NOT filter on [includedFolders] so ancestor directories can be
     * traversed to reach nested included subdirectories.
     */
    fun shouldPruneDirectory(
        dir: File,
        skipNoisyFolders: Boolean = true,
        excludedFolders: Set<String> = emptySet(),
    ): Boolean {
        val name = dir.name
        if (name.startsWith(".")) return true

        val lowerName = name.lowercase(Locale.ROOT)
        if (skipNoisyFolders && lowerName in PRUNED_DIR_NAMES) return true

        val normalized = "/" + dir.absolutePath.replace('\\', '/').trim('/').lowercase(Locale.ROOT) + "/"
        for (rawRule in excludedFolders) {
            val rule = rawRule.replace('\\', '/').trim().trim('/').lowercase(Locale.ROOT)
            if (rule.isNotEmpty() && normalized.contains("/$rule/")) return true
        }
        if (skipNoisyFolders) {
            for (marker in NOISY_PATH_MARKERS) {
                if (normalized.contains(marker)) return true
            }
        }
        return false
    }

    internal fun buildEntityFromDiskFile(file: File): IndexedFileEntity {
        val path = file.absolutePath
        val name = file.name
        val resolvedMime = getMimeTypeFromExtension(name)
        val isImage = resolvedMime.startsWith("image/", ignoreCase = true)
        val isVideo = resolvedMime.startsWith("video/", ignoreCase = true)
        val isAudio = resolvedMime.startsWith("audio/", ignoreCase = true)
        val isGif = resolvedMime.equals("image/gif", ignoreCase = true) ||
            name.endsWith(".gif", ignoreCase = true)
        val isMedia = isImage || isVideo || isGif
        val stem = name.substringBeforeLast(".").ifBlank { name }
        val parentFolder = extractParentFolder(path)
        return IndexedFileEntity(
            mediaId = syntheticMediaIdForPath(path),
            uriString = Uri.fromFile(file).toString(),
            displayName = name,
            stem = stem,
            parentFolder = parentFolder,
            mimeType = resolvedMime,
            sizeBytes = file.length(),
            dateModified = (file.lastModified() / 1000L).coerceAtLeast(0L),
            isMedia = isMedia,
            isImage = isImage,
            isGif = isGif,
            isVideo = isVideo,
            isAudio = isAudio,
            path = path,
            iconRes = getIconForMimeType(resolvedMime, name),
        )
    }

    data class FileSearchResults(
        val mediaItems: List<PixelSearchResultItem.FileItem> = emptyList(),
        val documentItems: List<PixelSearchResultItem.FileItem> = emptyList(),
        val topMediaScore: Int = 0,
        val topDocScore: Int = 0,
        val documentSnippets: Map<Long, String> = emptyMap(),
    )

    data class FileIndex(
        val mediaItems: List<PixelSearchResultItem.FileItem> = emptyList(),
        val documentItems: List<PixelSearchResultItem.FileItem> = emptyList(),
    )

    data class DeltaSyncStats(
        val scannedRows: Int = 0,
        val upsertedRows: Int = 0,
        val prunedRows: Int = 0,
        val totalIndexed: Int = 0,
        val durationMs: Long = 0L,
        val fullRebuild: Boolean = false,
    )

    fun parseFolderList(raw: String?): Set<String> =
        raw.orEmpty()
            .split('\n', ',', ';')
            .map { it.trim().trim('/') }
            .filter { it.isNotEmpty() }
            .toCollection(LinkedHashSet())

    fun serializeFolderList(folders: Collection<String>): String =
        folders.map { it.trim().trim('/') }
            .filter { it.isNotEmpty() }
            .distinct()
            .joinToString("\n")

    /**
     * Evaluates whether a MediaStore file [path] should be excluded based on noisy folder rules,
     * explicit excluded folders, and optional included-only folder allowlist.
     */
    fun isPathExcluded(
        path: String?,
        skipNoisyFolders: Boolean = true,
        excludedFolders: Set<String> = emptySet(),
        includedFolders: Set<String> = emptySet(),
    ): Boolean {
        val cleanIncluded = includedFolders
            .map { it.replace('\\', '/').trim().trim('/').lowercase(Locale.ROOT) }
            .filter { it.isNotEmpty() }

        if (path.isNullOrBlank()) {
            return cleanIncluded.isNotEmpty()
        }

        val normalized = "/" + path.replace('\\', '/').trim('/').lowercase(Locale.ROOT) + "/"

        // 1. Explicit user exclusions always win
        for (rawRule in excludedFolders) {
            val rule = rawRule.replace('\\', '/').trim().trim('/').lowercase(Locale.ROOT)
            if (rule.isEmpty()) continue
            if (normalized.contains("/$rule/")) return true
        }

        // 2. Built-in noisy directory filter (Android/data, .thumbnails, WhatsApp/.Statuses, cache, temp, etc.)
        if (skipNoisyFolders) {
            for (marker in NOISY_PATH_MARKERS) {
                if (normalized.contains(marker)) return true
            }
        }

        // 3. Optional allowlist: when non-empty, path must match at least one included folder
        if (cleanIncluded.isNotEmpty()) {
            val matchesIncluded = cleanIncluded.any { rule -> normalized.contains("/$rule/") }
            if (!matchesIncluded) return true
        }

        return false
    }

    internal fun extractParentFolder(path: String?): String {
        if (path.isNullOrBlank()) return ""
        val trimmed = path.trimEnd('/', '\\')
        val lastSep = trimmed.lastIndexOf('/').coerceAtLeast(trimmed.lastIndexOf('\\'))
        if (lastSep <= 0) return ""
        val parentPath = trimmed.substring(0, lastSep)
        val prevSep = parentPath.lastIndexOf('/').coerceAtLeast(parentPath.lastIndexOf('\\'))
        return if (prevSep >= 0) parentPath.substring(prevSep + 1) else parentPath
    }

    /**
     * Incrementally synchronizes MediaStore.Files AND (when All Files Access is granted)
     * whole-device external storage into Room FTS4 (`indexed_files` + `indexed_files_fts`),
     * respecting noisy-folder & user include/exclude folder preferences while emitting live
     * progress updates to [IndexProgressBus].
     */
    suspend fun syncMediaStoreDelta(
        context: Context,
        forceFullRebuild: Boolean = false,
        maxRows: Int = 25_000,
    ): DeltaSyncStats = withContext(Dispatchers.IO) {
        val startMs = System.currentTimeMillis()
        val appContext = context.applicationContext
        val repo = SettingsRepository(appContext)
        val skipNoisy = repo.getBoolean(SettingsRepository.KEY_INDEX_SKIP_NOISY_FOLDERS, true)
        val excludedFolders = parseFolderList(repo.getString(SettingsRepository.KEY_INDEX_EXCLUDED_FOLDERS, ""))
        val includedFolders = parseFolderList(repo.getString(SettingsRepository.KEY_INDEX_INCLUDED_FOLDERS, ""))

        val dao = KomorebiDatabase.getInstance(appContext).fileDao()
        IndexProgressBus.start(IndexProgressBus.DOMAIN_FILES, 0, "Scanning storage…")

        var scannedRows = 0
        var upsertedRows = 0
        var prunedRows = 0
        var isIncremental = false
        var finalStatus = "Sync complete"

        try {
            if (forceFullRebuild) {
                dao.clearAll()
            }

            val lastMaxDate = if (forceFullRebuild) null else dao.maxDateModified()
            isIncremental = lastMaxDate != null && lastMaxDate > 0L

            val resolver = appContext.contentResolver
            val projection = arrayOf(
                MediaStore.Files.FileColumns._ID,
                MediaStore.Files.FileColumns.DISPLAY_NAME,
                MediaStore.Files.FileColumns.MIME_TYPE,
                MediaStore.Files.FileColumns.SIZE,
                MediaStore.Files.FileColumns.DATE_MODIFIED,
                MediaStore.Files.FileColumns.MEDIA_TYPE,
                MediaStore.MediaColumns.DATA,
            )
            val baseSelection =
                "${MediaStore.Files.FileColumns.SIZE} > 0 AND " +
                    "${MediaStore.Files.FileColumns.DISPLAY_NAME} NOT LIKE '.%'"
            val selection = if (isIncremental) {
                "$baseSelection AND ${MediaStore.Files.FileColumns.DATE_MODIFIED} >= ?"
            } else {
                baseSelection
            }
            val selectionArgs = if (isIncremental) {
                arrayOf((lastMaxDate!! - 2L).coerceAtLeast(0L).toString())
            } else {
                null
            }
            val sortOrder = "${MediaStore.Files.FileColumns.DATE_MODIFIED} DESC"
            val queryUri = MediaStore.Files.getContentUri("external")

            val batch = ArrayList<IndexedFileEntity>(500)
            val seenIds = if (!isIncremental) HashSet<Long>(4096) else null
            val seenPaths = HashSet<String>(4096)

            try {
                resolver.query(
                    queryUri,
                    projection,
                    selection,
                    selectionArgs,
                    sortOrder,
                )?.use { cursor ->
                    val idCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID)
                    val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DISPLAY_NAME)
                    val mimeCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MIME_TYPE)
                    val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.SIZE)
                    val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DATE_MODIFIED)
                    val mediaTypeCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MEDIA_TYPE)
                    val dataCol = cursor.getColumnIndex(MediaStore.MediaColumns.DATA)
                    val mediaStoreTotal = cursor.count.coerceAtMost(maxRows)

                    if (mediaStoreTotal > 0) {
                        IndexProgressBus.update(
                            IndexProgressBus.DOMAIN_FILES,
                            0,
                            mediaStoreTotal,
                            "Indexing MediaStore…",
                        )
                    }

                    while (cursor.moveToNext() && scannedRows < maxRows) {
                        if ((scannedRows and 0xFF) == 0) {
                            coroutineContext.ensureActive()
                        }
                        scannedRows++
                        val name = cursor.getString(nameCol) ?: continue
                        if (name.startsWith(".") || name.contains(".thumbnails", ignoreCase = true)) continue
                        val path = if (dataCol != -1) cursor.getString(dataCol) else null
                        if (isPathExcluded(path, skipNoisy, excludedFolders, includedFolders)) continue

                        val id = cursor.getLong(idCol)
                        seenIds?.add(id)
                        if (!path.isNullOrBlank()) {
                            seenPaths.add(path.lowercase(Locale.ROOT))
                        }

                        val resolvedMime = cursor.getString(mimeCol) ?: getMimeTypeFromExtension(name)
                        val size = cursor.getLong(sizeCol)
                        val date = cursor.getLong(dateCol)
                        val mediaType = cursor.getInt(mediaTypeCol)

                        val isImage = mediaType == MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE ||
                            resolvedMime.startsWith("image/", ignoreCase = true)
                        val isVideo = mediaType == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO ||
                            resolvedMime.startsWith("video/", ignoreCase = true)
                        val isAudio = mediaType == MediaStore.Files.FileColumns.MEDIA_TYPE_AUDIO ||
                            resolvedMime.startsWith("audio/", ignoreCase = true)
                        val isGif = resolvedMime.equals("image/gif", ignoreCase = true) ||
                            name.endsWith(".gif", ignoreCase = true)
                        val isMedia = isImage || isVideo || isGif

                        val contentUri = when {
                            isImage -> ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)
                            isVideo -> ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id)
                            isAudio -> ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id)
                            else -> ContentUris.withAppendedId(queryUri, id)
                        }
                        val stem = name.substringBeforeLast(".").ifBlank { name }
                        val parentFolder = extractParentFolder(path)

                        batch.add(
                            IndexedFileEntity(
                                mediaId = id,
                                uriString = contentUri.toString(),
                                displayName = name,
                                stem = stem,
                                parentFolder = parentFolder,
                                mimeType = resolvedMime,
                                sizeBytes = size,
                                dateModified = date,
                                isMedia = isMedia,
                                isImage = isImage,
                                isGif = isGif,
                                isVideo = isVideo,
                                isAudio = isAudio,
                                path = path,
                                iconRes = getIconForMimeType(resolvedMime, name),
                            ),
                        )
                        if (batch.size >= 500) {
                            dao.upsertAll(batch)
                            upsertedRows += batch.size
                            batch.clear()
                        }
                        if (scannedRows % 100 == 0 || scannedRows == mediaStoreTotal) {
                            IndexProgressBus.update(
                                IndexProgressBus.DOMAIN_FILES,
                                scannedRows,
                                mediaStoreTotal,
                                name,
                            )
                        }
                    }
                }
            } catch (e: SecurityException) {
                android.util.Log.w("FileSearchUtil", "MediaStore permission missing during delta sync: ${e.message}")
            } catch (e: Exception) {
                android.util.Log.e("FileSearchUtil", "Error during MediaStore FTS4 delta sync", e)
            }

            // Whole-device external storage walk when All Files Access is granted so
            // non-media documents (.pdf, .md, .txt, .docx, .json, etc.) skipped by Android 11+
            // MediaStore are still discovered and indexed into Room FTS4.
            if (PermissionUtils.hasManageExternalStoragePermission(appContext) && scannedRows < maxRows) {
                val rootDir = runCatching { Environment.getExternalStorageDirectory() }.getOrNull()
                if (rootDir != null && rootDir.exists() && rootDir.isDirectory && rootDir.canRead()) {
                    val existingDocPaths = if (isIncremental) {
                        runCatching {
                            dao.recent(includeMedia = 0, includeDocs = 1, limit = 20_000)
                                .mapNotNull { it.path?.lowercase(Locale.ROOT) }
                                .toHashSet()
                        }.getOrDefault(HashSet())
                    } else {
                        emptySet()
                    }
                    val incrementalCutoffSec = (lastMaxDate ?: 0L) - 2L

                    IndexProgressBus.update(
                        IndexProgressBus.DOMAIN_FILES,
                        0,
                        0,
                        "Scanning device storage folders…",
                    )

                    val queue = ArrayDeque<Pair<File, Int>>()
                    queue.addLast(rootDir to 0)
                    var diskScanned = 0

                    while (queue.isNotEmpty() && scannedRows < maxRows) {
                        val (dir, depth) = queue.removeFirst()
                        if ((diskScanned and 0x7F) == 0) {
                            coroutineContext.ensureActive()
                        }
                        val children = runCatching { dir.listFiles() }.getOrNull() ?: continue
                        for (child in children) {
                            if (scannedRows >= maxRows) break
                            val childName = child.name
                            if (childName.startsWith(".")) continue
                            if (child.isDirectory) {
                                if (depth < MAX_DISK_WALK_DEPTH &&
                                    !shouldPruneDirectory(child, skipNoisy, excludedFolders)
                                ) {
                                    queue.addLast(child to (depth + 1))
                                }
                                continue
                            }
                            if (!child.isFile) continue
                            val size = child.length()
                            if (size <= 0L) continue

                            val childPath = child.absolutePath
                            val normalizedPath = childPath.lowercase(Locale.ROOT)
                            if (normalizedPath in seenPaths) continue
                            if (isPathExcluded(childPath, skipNoisy, excludedFolders, includedFolders)) continue

                            diskScanned++
                            scannedRows++

                            val entity = buildEntityFromDiskFile(child)
                            val shouldUpsert = if (!isIncremental) {
                                true
                            } else if (!entity.isMedia) {
                                normalizedPath !in existingDocPaths || entity.dateModified >= incrementalCutoffSec
                            } else {
                                entity.dateModified >= incrementalCutoffSec
                            }

                            seenIds?.add(entity.mediaId)
                            seenPaths.add(normalizedPath)

                            if (shouldUpsert) {
                                batch.add(entity)
                                if (batch.size >= 500) {
                                    dao.upsertAll(batch)
                                    upsertedRows += batch.size
                                    batch.clear()
                                }
                            }

                            if (diskScanned % 100 == 0) {
                                IndexProgressBus.update(
                                    IndexProgressBus.DOMAIN_FILES,
                                    diskScanned,
                                    0,
                                    "Scanning storage · ${entity.parentFolder.ifBlank { childName }}",
                                )
                            }
                        }
                    }
                }
            }

            if (batch.isNotEmpty()) {
                dao.upsertAll(batch)
                upsertedRows += batch.size
                batch.clear()
            }
            if (seenIds != null && !forceFullRebuild) {
                val existingIds = dao.allMediaIds()
                val staleIds = existingIds.filter { it !in seenIds }
                if (staleIds.isNotEmpty()) {
                    for (chunk in staleIds.chunked(450)) {
                        dao.deleteByMediaIds(chunk)
                        prunedRows += chunk.size
                    }
                }
            }
            finalStatus = "Indexed $upsertedRows files"
        } finally {
            val doneCount = upsertedRows.coerceAtLeast(scannedRows)
            IndexProgressBus.finish(
                domainId = IndexProgressBus.DOMAIN_FILES,
                processed = doneCount,
                total = doneCount,
                statusText = finalStatus,
            )
        }

        val total = runCatching { dao.countAll() }.getOrDefault(0)
        DeltaSyncStats(
            scannedRows = scannedRows,
            upsertedRows = upsertedRows,
            prunedRows = prunedRows,
            totalIndexed = total,
            durationMs = System.currentTimeMillis() - startMs,
            fullRebuild = !isIncremental,
        )
    }

    /**
     * Fast Room FTS4-backed file and document content search.
     * Queries SQLite FTS4 for <= 80 candidates, then runs fuzzy + usage + context ranking
     * ONLY on those candidates, optionally merging opt-in document content hits.
     */
    suspend fun searchFtsFiles(
        context: Context,
        query: String,
        limit: Int = 6,
        searchMedia: Boolean = true,
        searchDocs: Boolean = true,
    ): FileSearchResults = withContext(Dispatchers.IO) {
        if (!searchMedia && !searchDocs) return@withContext FileSearchResults()

        val appContext = context.applicationContext
        val db = KomorebiDatabase.getInstance(appContext)
        val fileDao = db.fileDao()
        if (runCatching { fileDao.countAll() }.getOrDefault(0) == 0) {
            runCatching { syncMediaStoreDelta(appContext, forceFullRebuild = false) }
        }

        val trimmed = query.trim()
        val includeMediaInt = if (searchMedia) 1 else 0
        val includeDocsInt = if (searchDocs) 1 else 0

        val candidates: List<IndexedFileEntity> = if (trimmed.isEmpty()) {
            runCatching {
                fileDao.recent(
                    includeMedia = includeMediaInt,
                    includeDocs = includeDocsInt,
                    limit = (limit * 4).coerceAtLeast(24),
                )
            }.getOrDefault(emptyList())
        } else {
            val ftsQuery = KomorebiDatabase.toFtsPrefixQuery(trimmed)
            val ftsHits = if (ftsQuery.isNotBlank()) {
                runCatching {
                    fileDao.searchFts(
                        ftsQuery = ftsQuery,
                        includeMedia = includeMediaInt,
                        includeDocs = includeDocsInt,
                        limit = 80,
                    )
                }.getOrDefault(emptyList())
            } else {
                emptyList()
            }

            if (ftsQuery.isBlank() || ftsHits.size < limit * 2) {
                val likeHits = runCatching {
                    fileDao.searchLike(
                        needle = trimmed,
                        includeMedia = includeMediaInt,
                        includeDocs = includeDocsInt,
                        limit = 80,
                    )
                }.getOrDefault(emptyList())
                if (ftsHits.isEmpty()) {
                    likeHits
                } else if (likeHits.isEmpty()) {
                    ftsHits
                } else {
                    val merged = LinkedHashMap<Long, IndexedFileEntity>(80)
                    for (h in ftsHits) {
                        merged[h.mediaId] = h
                        if (merged.size >= 80) break
                    }
                    if (merged.size < 80) {
                        for (h in likeHits) {
                            merged.putIfAbsent(h.mediaId, h)
                            if (merged.size >= 80) break
                        }
                    }
                    merged.values.toList()
                }
            } else {
                ftsHits
            }
        }

        val now = System.currentTimeMillis()
        val hourBucket = SearchUsageTracker.currentHourBucket(now)
        val snapshot = SearchContextRanker.snapshot(appContext)

        val scoredMedia = ArrayList<Pair<PixelSearchResultItem.FileItem, Int>>(candidates.size)
        val scoredDocsById = LinkedHashMap<Long, Pair<PixelSearchResultItem.FileItem, Int>>(candidates.size)
        val snippets = LinkedHashMap<Long, String>()

        for (entity in candidates) {
            coroutineContext.ensureActive()
            val fuzzyScore = if (trimmed.isEmpty()) {
                1
            } else {
                FuzzySearchUtil.scoreFields(
                    query = trimmed,
                    primary = entity.stem.ifBlank { entity.displayName },
                    secondary = listOf(entity.displayName),
                    tertiary = if (entity.parentFolder.isNotEmpty()) listOf(entity.parentFolder) else emptyList(),
                )
            }
            if (fuzzyScore <= 0) continue

            val item = entityToFileItem(entity)
            val totalScore = fuzzyScore +
                SearchUsageTracker.boostWithNow(appContext, SearchUsageTracker.fileKey(entity.uriString), now, hourBucket) +
                SearchContextRanker.boostForFile(snapshot, entity.isMedia)

            if (entity.isMedia) {
                scoredMedia.add(item to totalScore)
            } else {
                scoredDocsById[entity.mediaId] = item to totalScore
            }
        }

        if (searchDocs && trimmed.length >= 2 &&
            SettingsRepository(appContext).getBoolean(SettingsRepository.KEY_INDEX_DOC_CONTENT_ENABLED, false)
        ) {
            val contentHits = runCatching {
                DocumentContentIndexer.searchDocumentContents(appContext, trimmed, limit = limit)
            }.getOrDefault(emptyList())

            for (hit in contentHits) {
                if (hit.snippet.isNotBlank()) {
                    snippets[hit.fileItem.id] = hit.snippet
                }
                val usageBoost = SearchUsageTracker.boostWithNow(
                    appContext,
                    SearchUsageTracker.fileKey(hit.fileItem.uri.toString()),
                    now,
                    hourBucket,
                )
                val rankedDocScore = hit.score + usageBoost
                val existing = scoredDocsById[hit.fileItem.id]
                if (existing == null || rankedDocScore > existing.second) {
                    scoredDocsById[hit.fileItem.id] = hit.fileItem to rankedDocScore
                }
            }
        }

        val sortedMedia = scoredMedia.sortedWith(
            compareByDescending<Pair<PixelSearchResultItem.FileItem, Int>> { it.second }
                .thenByDescending { it.first.dateModified },
        ).take(limit)

        val sortedDocs = scoredDocsById.values.sortedWith(
            compareByDescending<Pair<PixelSearchResultItem.FileItem, Int>> { it.second }
                .thenByDescending { it.first.dateModified },
        ).take(limit)

        FileSearchResults(
            mediaItems = sortedMedia.map { it.first },
            documentItems = sortedDocs.map { it.first },
            topMediaScore = sortedMedia.firstOrNull()?.second ?: 0,
            topDocScore = sortedDocs.firstOrNull()?.second ?: 0,
            documentSnippets = snippets,
        )
    }

    private fun entityToFileItem(entity: IndexedFileEntity): PixelSearchResultItem.FileItem =
        PixelSearchResultItem.FileItem(
            id = entity.mediaId,
            uri = Uri.parse(entity.uriString),
            displayName = entity.displayName,
            mimeType = entity.mimeType,
            sizeBytes = entity.sizeBytes,
            dateModified = entity.dateModified,
            isMedia = entity.isMedia,
            isImage = entity.isImage,
            isGif = entity.isGif,
            isVideo = entity.isVideo,
            isAudio = entity.isAudio,
            path = entity.path,
            iconRes = getIconForMimeType(entity.mimeType, entity.displayName),
        )

    suspend fun searchFiles(
        context: Context,
        query: String,
        limit: Int = 6,
        searchMedia: Boolean = true,
        searchDocs: Boolean = true,
    ): FileSearchResults = withContext(Dispatchers.IO) {
        val trimmed = query.trim()

        val scoredMedia = mutableListOf<Pair<PixelSearchResultItem.FileItem, Int>>()
        val scoredDocs = mutableListOf<Pair<PixelSearchResultItem.FileItem, Int>>()
        val seenIds = HashSet<Long>(128)
        val resolver = context.contentResolver
        val repo = SettingsRepository(context.applicationContext)
        val skipNoisy = repo.getBoolean(SettingsRepository.KEY_INDEX_SKIP_NOISY_FOLDERS, true)
        val excludedFolders = parseFolderList(repo.getString(SettingsRepository.KEY_INDEX_EXCLUDED_FOLDERS, ""))
        val includedFolders = parseFolderList(repo.getString(SettingsRepository.KEY_INDEX_INCLUDED_FOLDERS, ""))
        val now = System.currentTimeMillis()
        val hourBucket = SearchUsageTracker.currentHourBucket(now)

        val projection = arrayOf(
            MediaStore.Files.FileColumns._ID,
            MediaStore.Files.FileColumns.DISPLAY_NAME,
            MediaStore.Files.FileColumns.MIME_TYPE,
            MediaStore.Files.FileColumns.SIZE,
            MediaStore.Files.FileColumns.DATE_MODIFIED,
            MediaStore.Files.FileColumns.MEDIA_TYPE,
            MediaStore.MediaColumns.DATA,
        )

        val baseSelection =
            "${MediaStore.Files.FileColumns.SIZE} > 0 AND " +
                "${MediaStore.Files.FileColumns.DISPLAY_NAME} NOT LIKE '.%'"
        val sortOrder = "${MediaStore.Files.FileColumns.DATE_MODIFIED} DESC"
        val queryUri = MediaStore.Files.getContentUri("external")

        fun processCursor(selection: String, selectionArgs: Array<String>?, maxRows: Int) {
            try {
                resolver.query(
                    queryUri,
                    projection,
                    selection,
                    selectionArgs,
                    sortOrder,
                )?.use { cursor ->
                    val idCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID)
                    val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DISPLAY_NAME)
                    val mimeCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MIME_TYPE)
                    val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.SIZE)
                    val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DATE_MODIFIED)
                    val mediaTypeCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MEDIA_TYPE)
                    val dataCol = cursor.getColumnIndex(MediaStore.MediaColumns.DATA)

                    var scanned = 0
                    while (cursor.moveToNext() && scanned < maxRows) {
                        scanned++
                        val id = cursor.getLong(idCol)
                        if (!seenIds.add(id)) continue

                        val name = cursor.getString(nameCol) ?: continue
                        if (name.startsWith(".") || name.contains(".thumbnails", ignoreCase = true)) continue

                        val path = if (dataCol != -1) cursor.getString(dataCol) else null
                        if (isPathExcluded(path, skipNoisy, excludedFolders, includedFolders)) continue

                        val mime = cursor.getString(mimeCol) ?: getMimeTypeFromExtension(name)
                        val size = cursor.getLong(sizeCol)
                        val date = cursor.getLong(dateCol)
                        val mediaType = cursor.getInt(mediaTypeCol)

                        val isImage = mediaType == MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE || mime.startsWith("image/", ignoreCase = true)
                        val isVideo = mediaType == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO || mime.startsWith("video/", ignoreCase = true)
                        val isAudio = mediaType == MediaStore.Files.FileColumns.MEDIA_TYPE_AUDIO || mime.startsWith("audio/", ignoreCase = true)
                        val isGif = mime.equals("image/gif", ignoreCase = true) || name.endsWith(".gif", ignoreCase = true)
                        val isMedia = isImage || isVideo || isGif

                        if (isMedia && !searchMedia) continue
                        if (!isMedia && !searchDocs) continue

                        val score = if (trimmed.isEmpty()) {
                            1
                        } else {
                            val stem = name.substringBeforeLast(".")
                            val parentFolder = extractParentFolder(path)
                            FuzzySearchUtil.scoreFields(
                                query = trimmed,
                                primary = stem.ifBlank { name },
                                secondary = listOf(name),
                                tertiary = if (parentFolder.isNotEmpty()) listOf(parentFolder) else emptyList(),
                            )
                        }
                        if (score <= 0) continue

                        val contentUri = if (isImage) {
                            ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)
                        } else if (isVideo) {
                            ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id)
                        } else if (isAudio) {
                            ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id)
                        } else {
                            ContentUris.withAppendedId(queryUri, id)
                        }

                        val iconRes = getIconForMimeType(mime, name)
                        val item = PixelSearchResultItem.FileItem(
                            id = id,
                            uri = contentUri,
                            displayName = name,
                            mimeType = mime,
                            sizeBytes = size,
                            dateModified = date,
                            isMedia = isMedia,
                            isGif = isGif,
                            isVideo = isVideo,
                            isAudio = isAudio,
                            path = path,
                            iconRes = iconRes,
                        )

                        val rankedScore = score + SearchUsageTracker.boostWithNow(
                            context,
                            SearchUsageTracker.fileKey(contentUri.toString()),
                            now,
                            hourBucket,
                        )
                        if (isMedia) {
                            scoredMedia.add(item to rankedScore)
                        } else {
                            scoredDocs.add(item to rankedScore)
                        }
                    }
                }
            } catch (e: Exception) {
                android.util.Log.e("FileSearchUtil", "Error querying MediaStore", e)
            }
        }

        if (trimmed.isNotEmpty()) {
            processCursor(
                selection = "${MediaStore.Files.FileColumns.DISPLAY_NAME} LIKE ? AND $baseSelection",
                selectionArgs = arrayOf("%$trimmed%"),
                maxRows = 200,
            )
            processCursor(
                selection = baseSelection,
                selectionArgs = null,
                maxRows = 1500,
            )
        } else {
            processCursor(
                selection = baseSelection,
                selectionArgs = null,
                maxRows = 100,
            )
        }

        val sortedMedia = scoredMedia.sortedWith(
            compareByDescending<Pair<PixelSearchResultItem.FileItem, Int>> { it.second }
                .thenByDescending { it.first.dateModified },
        ).take(limit)

        val sortedDocs = scoredDocs.sortedWith(
            compareByDescending<Pair<PixelSearchResultItem.FileItem, Int>> { it.second }
                .thenByDescending { it.first.dateModified },
        ).take(limit)

        FileSearchResults(
            mediaItems = sortedMedia.map { it.first },
            documentItems = sortedDocs.map { it.first },
            topMediaScore = sortedMedia.firstOrNull()?.second ?: 0,
            topDocScore = sortedDocs.firstOrNull()?.second ?: 0,
        )
    }

    suspend fun buildFileIndex(
        context: Context,
        maxRows: Int = 12_000,
    ): FileIndex = withContext(Dispatchers.IO) {
        val media = mutableListOf<PixelSearchResultItem.FileItem>()
        val documents = mutableListOf<PixelSearchResultItem.FileItem>()
        val resolver = context.contentResolver
        val repo = SettingsRepository(context.applicationContext)
        val skipNoisy = repo.getBoolean(SettingsRepository.KEY_INDEX_SKIP_NOISY_FOLDERS, true)
        val excludedFolders = parseFolderList(repo.getString(SettingsRepository.KEY_INDEX_EXCLUDED_FOLDERS, ""))
        val includedFolders = parseFolderList(repo.getString(SettingsRepository.KEY_INDEX_INCLUDED_FOLDERS, ""))

        val projection = arrayOf(
            MediaStore.Files.FileColumns._ID,
            MediaStore.Files.FileColumns.DISPLAY_NAME,
            MediaStore.Files.FileColumns.MIME_TYPE,
            MediaStore.Files.FileColumns.SIZE,
            MediaStore.Files.FileColumns.DATE_MODIFIED,
            MediaStore.Files.FileColumns.MEDIA_TYPE,
            MediaStore.MediaColumns.DATA,
        )
        val baseSelection =
            "${MediaStore.Files.FileColumns.SIZE} > 0 AND " +
                "${MediaStore.Files.FileColumns.DISPLAY_NAME} NOT LIKE '.%'"
        val sortOrder = "${MediaStore.Files.FileColumns.DATE_MODIFIED} DESC"
        val queryUri = MediaStore.Files.getContentUri("external")
        try {
            resolver.query(
                queryUri,
                projection,
                baseSelection,
                null,
                sortOrder,
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DISPLAY_NAME)
                val mimeCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MIME_TYPE)
                val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.SIZE)
                val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DATE_MODIFIED)
                val mediaTypeCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MEDIA_TYPE)
                val dataCol = cursor.getColumnIndex(MediaStore.MediaColumns.DATA)
                var scanned = 0
                while (cursor.moveToNext() && scanned < maxRows) {
                    if ((scanned and 0xFF) == 0) {
                        coroutineContext.ensureActive()
                    }
                    scanned++
                    val name = cursor.getString(nameCol) ?: continue
                    if (name.startsWith(".") || name.contains(".thumbnails", ignoreCase = true)) continue
                    val path = if (dataCol != -1) cursor.getString(dataCol) else null
                    if (isPathExcluded(path, skipNoisy, excludedFolders, includedFolders)) continue
                    val item = indexedItemFromCursor(
                        cursor = cursor,
                        queryUri = queryUri,
                        idCol = idCol,
                        name = name,
                        mime = cursor.getString(mimeCol),
                        size = cursor.getLong(sizeCol),
                        date = cursor.getLong(dateCol),
                        mediaType = cursor.getInt(mediaTypeCol),
                        path = path,
                    )
                    if (item.isMedia) media.add(item) else documents.add(item)
                }
            }
        } catch (e: Exception) {
            android.util.Log.e("FileSearchUtil", "Error building file index", e)
        }
        FileIndex(mediaItems = media, documentItems = documents)
    }

    fun searchIndexedFiles(
        context: Context,
        index: FileIndex,
        query: String,
        limit: Int = 6,
        searchMedia: Boolean = true,
        searchDocs: Boolean = true,
    ): FileSearchResults {
        val trimmed = query.trim()
        val now = System.currentTimeMillis()
        val hourBucket = SearchUsageTracker.currentHourBucket(now)
        val snapshot = SearchContextRanker.snapshot(context)

        fun scoreAndRank(
            items: List<PixelSearchResultItem.FileItem>,
            include: Boolean,
        ): List<Pair<PixelSearchResultItem.FileItem, Int>> {
            if (!include || items.isEmpty()) return emptyList()
            val scored = ArrayList<Pair<PixelSearchResultItem.FileItem, Int>>(minOf(items.size, 64))
            for (i in items.indices) {
                if ((i and 0xFF) == 0 && Thread.currentThread().isInterrupted) break
                val item = items[i]
                val score = if (trimmed.isEmpty()) {
                    1
                } else {
                    val stem = item.displayName.substringBeforeLast(".")
                    val parentFolder = extractParentFolder(item.path)
                    FuzzySearchUtil.scoreFields(
                        query = trimmed,
                        primary = stem.ifBlank { item.displayName },
                        secondary = listOf(item.displayName),
                        tertiary = if (parentFolder.isNotEmpty()) listOf(parentFolder) else emptyList(),
                    )
                }
                if (score > 0) {
                    val rankedScore = score +
                        SearchUsageTracker.boostWithNow(
                            context,
                            SearchUsageTracker.fileKey(item.uri.toString()),
                            now,
                            hourBucket,
                        ) +
                        SearchContextRanker.boostForFile(snapshot, item.isMedia)
                    scored.add(item to rankedScore)
                }
            }
            scored.sortWith(
                compareByDescending<Pair<PixelSearchResultItem.FileItem, Int>> { it.second }
                    .thenByDescending { it.first.dateModified },
            )
            return scored
        }

        val sortedMedia = scoreAndRank(index.mediaItems, searchMedia).take(limit)
        val sortedDocs = scoreAndRank(index.documentItems, searchDocs).take(limit)
        return FileSearchResults(
            mediaItems = sortedMedia.map { it.first },
            documentItems = sortedDocs.map { it.first },
            topMediaScore = sortedMedia.firstOrNull()?.second ?: 0,
            topDocScore = sortedDocs.firstOrNull()?.second ?: 0,
        )
    }

    private fun indexedItemFromCursor(
        cursor: android.database.Cursor,
        queryUri: android.net.Uri,
        idCol: Int,
        name: String,
        mime: String?,
        size: Long,
        date: Long,
        mediaType: Int,
        path: String?,
    ): PixelSearchResultItem.FileItem {
        val id = cursor.getLong(idCol)
        val resolvedMime = mime ?: getMimeTypeFromExtension(name)
        val isImage = mediaType == MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE ||
            resolvedMime.startsWith("image/", ignoreCase = true)
        val isVideo = mediaType == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO ||
            resolvedMime.startsWith("video/", ignoreCase = true)
        val isAudio = mediaType == MediaStore.Files.FileColumns.MEDIA_TYPE_AUDIO ||
            resolvedMime.startsWith("audio/", ignoreCase = true)
        val isGif = resolvedMime.equals("image/gif", ignoreCase = true) ||
            name.endsWith(".gif", ignoreCase = true)
        val isMedia = isImage || isVideo || isGif
        val contentUri = when {
            isImage -> ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)
            isVideo -> ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id)
            isAudio -> ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id)
            else -> ContentUris.withAppendedId(queryUri, id)
        }
        return PixelSearchResultItem.FileItem(
            id = id,
            uri = contentUri,
            displayName = name,
            mimeType = resolvedMime,
            sizeBytes = size,
            dateModified = date,
            isMedia = isMedia,
            isGif = isGif,
            isVideo = isVideo,
            isAudio = isAudio,
            path = path,
            iconRes = getIconForMimeType(resolvedMime, name),
        )
    }

    fun formatFileSize(bytes: Long): String {
        if (bytes <= 0) return "0 B"
        val units = arrayOf("B", "KB", "MB", "GB", "TB")
        val digitGroups = (Math.log10(bytes.toDouble()) / Math.log10(1024.0)).toInt()
        val index = digitGroups.coerceIn(0, units.size - 1)
        val formatted = bytes / Math.pow(1024.0, index.toDouble())
        return if (index == 0) "$bytes B" else java.text.DecimalFormat("#,##0.0").format(formatted) + " " + units[index]
    }

    fun getMimeTypeFromExtension(name: String): String {
        val ext = name.substringAfterLast(".", "").lowercase(Locale.ROOT)
        return runCatching {
            android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
        }.getOrNull()
            ?: when (ext) {
                "apk" -> "application/vnd.android.package-archive"
                "pdf" -> "application/pdf"
                "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
                "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
                "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
                "odt" -> "application/vnd.oasis.opendocument.text"
                "zip" -> "application/zip"
                "rar" -> "application/x-rar-compressed"
                "7z" -> "application/x-7z-compressed"
                "json" -> "application/json"
                "xml" -> "application/xml"
                "yaml", "yml" -> "text/yaml"
                "html", "htm" -> "text/html"
                "rtf" -> "application/rtf"
                "txt", "log", "ini", "toml", "conf", "cfg", "org", "rst", "tex",
                "kt", "java", "py", "js", "ts", "sh", "sql",
                -> "text/plain"
                "md", "markdown" -> "text/markdown"
                "csv" -> "text/csv"
                else -> "application/octet-stream"
            }
    }

    fun getIconForMimeType(mime: String, name: String): Int {
        val ext = name.substringAfterLast(".", "").lowercase()
        return when {
            ext == "apk" || mime == "application/vnd.android.package-archive" -> R.drawable.rounded_android_24
            mime.startsWith("audio/") -> R.drawable.rounded_music_note_24
            mime.startsWith("image/") -> R.drawable.rounded_image_24
            mime.startsWith("video/") -> R.drawable.rounded_music_video_24
            else -> R.drawable.rounded_description_24
        }
    }
}

/*
 * Copyright (c) 2026 sameerasw.com
 * License: MIT License
 *
 * Feature Module: Search Engine
 * File: DocumentContentIndexer.kt
 * Description: Opt-in local document content indexer (.txt, .md, .json, .csv, .log, and .pdf OCR)
 *              backed by Room FTS4 (indexed_documents_fts) with WorkManager delta synchronization.
 */

package com.aislingheart.komorebi.search

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.aislingheart.komorebi.data.local.IndexedDocumentEntity
import com.aislingheart.komorebi.data.local.IndexedFileEntity
import com.aislingheart.komorebi.data.local.KomorebiDatabase
import com.aislingheart.komorebi.data.repository.SettingsRepository
import com.aislingheart.komorebi.domain.model.PixelSearchResultItem
import com.aislingheart.komorebi.utils.FileSearchUtil
import com.aislingheart.komorebi.utils.FuzzySearchUtil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext
import kotlin.coroutines.resume

data class DocumentContentHit(
    val fileItem: PixelSearchResultItem.FileItem,
    val snippet: String,
    val score: Int = 700,
)

data class DocumentSyncStats(
    val scannedCandidates: Int = 0,
    val indexedCount: Int = 0,
    val removedCount: Int = 0,
    val totalIndexed: Int = 0,
    val durationMs: Long = 0L,
)

class DocumentContentIndexWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val repo = SettingsRepository(applicationContext)
        if (!repo.getBoolean(SettingsRepository.KEY_INDEX_DOC_CONTENT_ENABLED, false)) {
            return Result.success()
        }
        val forceFull = inputData.getBoolean(KEY_FORCE_FULL, false)
        return runCatching {
            DocumentContentIndexer.syncDocuments(
                context = applicationContext,
                forceFullRebuild = forceFull,
            )
            Result.success()
        }.getOrElse { e ->
            Log.w(TAG, "Document content indexing failed, retrying: ${e.message}")
            Result.retry()
        }
    }

    companion object {
        private const val TAG = "DocumentContentWorker"
        private const val WORK_NAME_ONCE = "komorebi_doc_content_index_once"
        private const val WORK_NAME_PERIODIC = "komorebi_doc_content_index_periodic"
        private const val KEY_FORCE_FULL = "force_full_rebuild"

        fun enqueueNow(context: Context, forceFullRebuild: Boolean = false) {
            val data = Data.Builder()
                .putBoolean(KEY_FORCE_FULL, forceFullRebuild)
                .build()
            val request = OneTimeWorkRequestBuilder<DocumentContentIndexWorker>()
                .setInputData(data)
                .build()
            WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                WORK_NAME_ONCE,
                if (forceFullRebuild) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP,
                request,
            )
        }

        fun schedulePeriodic(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiresBatteryNotLow(true)
                .build()
            val request = PeriodicWorkRequestBuilder<DocumentContentIndexWorker>(12, TimeUnit.HOURS)
                .setConstraints(constraints)
                .build()
            WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
                WORK_NAME_PERIODIC,
                ExistingPeriodicWorkPolicy.KEEP,
                request,
            )
        }

        fun cancel(context: Context) {
            val wm = WorkManager.getInstance(context.applicationContext)
            wm.cancelUniqueWork(WORK_NAME_ONCE)
            wm.cancelUniqueWork(WORK_NAME_PERIODIC)
        }
    }
}

object DocumentContentIndexer {

    private const val TAG = "DocumentContentIndexer"
    private const val MAX_TEXT_FILE_BYTES = 5L * 1024L * 1024L
    private const val MAX_PDF_FILE_BYTES = 12L * 1024L * 1024L
    private const val MAX_EXTRACTED_CHARS = 12_000
    private const val MAX_PDF_PAGES = 2
    private const val MAX_PDF_RENDER_WIDTH = 1200

    private val PLAIN_TEXT_EXTENSIONS = setOf("txt", "md", "markdown", "json", "csv", "log")
    private const val PDF_EXTENSION = "pdf"

    fun isSupportedDocument(displayName: String, sizeBytes: Long): Boolean {
        if (sizeBytes <= 0L) return false
        val ext = displayName.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return when {
            ext in PLAIN_TEXT_EXTENSIONS -> sizeBytes <= MAX_TEXT_FILE_BYTES
            ext == PDF_EXTENSION -> sizeBytes <= MAX_PDF_FILE_BYTES
            else -> false
        }
    }

    suspend fun getIndexedCount(context: Context): Int = withContext(Dispatchers.IO) {
        runCatching { KomorebiDatabase.getInstance(context).documentDao().count() }.getOrDefault(0)
    }

    suspend fun clearIndex(context: Context) = withContext(Dispatchers.IO) {
        runCatching { KomorebiDatabase.getInstance(context).documentDao().clearAll() }
    }

    suspend fun syncDocuments(
        context: Context,
        forceFullRebuild: Boolean = false,
        maxPerRun: Int = 120,
    ): DocumentSyncStats = withContext(Dispatchers.IO) {
        val startMs = System.currentTimeMillis()
        val appContext = context.applicationContext
        val repo = SettingsRepository(appContext)
        if (!repo.getBoolean(SettingsRepository.KEY_INDEX_DOC_CONTENT_ENABLED, false)) {
            return@withContext DocumentSyncStats(
                totalIndexed = getIndexedCount(appContext),
                durationMs = System.currentTimeMillis() - startMs,
            )
        }

        val skipNoisy = repo.getBoolean(SettingsRepository.KEY_INDEX_SKIP_NOISY_FOLDERS, true)
        val excludedFolders = FileSearchUtil.parseFolderList(repo.getString(SettingsRepository.KEY_INDEX_EXCLUDED_FOLDERS, ""))
        val includedFolders = FileSearchUtil.parseFolderList(repo.getString(SettingsRepository.KEY_INDEX_INCLUDED_FOLDERS, ""))

        val db = KomorebiDatabase.getInstance(appContext)
        val fileDao = db.fileDao()
        val docDao = db.documentDao()

        if (fileDao.countAll() == 0) {
            runCatching { FileSearchUtil.syncMediaStoreDelta(appContext, forceFullRebuild = false) }
        }

        if (forceFullRebuild) {
            docDao.clearAll()
        }

        val existingStamps = docDao.allStamps().associate { it.mediaId to it.dateModified }
        val rawDocs = fileDao.recent(includeMedia = 0, includeDocs = 1, limit = 1500)

        val eligible = rawDocs.filter { file ->
            isSupportedDocument(file.displayName, file.sizeBytes) &&
                !FileSearchUtil.isPathExcluded(
                    path = file.path,
                    skipNoisyFolders = skipNoisy,
                    excludedFolders = excludedFolders,
                    includedFolders = includedFolders,
                )
        }

        val eligibleIds = eligible.mapTo(HashSet(eligible.size)) { it.mediaId }
        val staleIds = existingStamps.keys.filter { it !in eligibleIds }
        var removedCount = 0
        if (staleIds.isNotEmpty()) {
            for (chunk in staleIds.chunked(450)) {
                docDao.deleteByMediaIds(chunk)
                removedCount += chunk.size
            }
        }

        val toIndex = eligible
            .filter { file -> existingStamps[file.mediaId] != file.dateModified }
            .take(maxPerRun)

        if (toIndex.isEmpty()) {
            return@withContext DocumentSyncStats(
                scannedCandidates = eligible.size,
                indexedCount = 0,
                removedCount = removedCount,
                totalIndexed = docDao.count(),
                durationMs = System.currentTimeMillis() - startMs,
            )
        }

        var pdfRecognizer: TextRecognizer? = null
        val batch = ArrayList<IndexedDocumentEntity>(32)
        var indexedCount = 0

        try {
            for (file in toIndex) {
                coroutineContext.ensureActive()
                val ext = file.displayName.substringAfterLast('.', "").lowercase(Locale.ROOT)
                val extracted = if (ext == PDF_EXTENSION) {
                    val recognizer = pdfRecognizer ?: TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
                        .also { pdfRecognizer = it }
                    extractPdfText(appContext, file, recognizer)
                } else {
                    extractPlainText(appContext, file)
                }

                val cleaned = extracted
                    .replace(Regex("[\\u0000-\\u0008\\u000B\\u000C\\u000E-\\u001F]"), " ")
                    .trim()
                    .take(MAX_EXTRACTED_CHARS)

                if (cleaned.isNotBlank()) {
                    batch.add(
                        IndexedDocumentEntity(
                            mediaId = file.mediaId,
                            uriString = file.uriString,
                            displayName = file.displayName,
                            mimeType = file.mimeType,
                            sizeBytes = file.sizeBytes,
                            dateModified = file.dateModified,
                            path = file.path,
                            extractedText = cleaned,
                            indexedAtMs = System.currentTimeMillis(),
                        ),
                    )
                    indexedCount++
                    if (batch.size >= 25) {
                        docDao.upsertAll(batch)
                        batch.clear()
                    }
                }
            }
            if (batch.isNotEmpty()) {
                docDao.upsertAll(batch)
                batch.clear()
            }
        } finally {
            pdfRecognizer?.let { runCatching { it.close() } }
        }

        DocumentSyncStats(
            scannedCandidates = eligible.size,
            indexedCount = indexedCount,
            removedCount = removedCount,
            totalIndexed = docDao.count(),
            durationMs = System.currentTimeMillis() - startMs,
        )
    }

    suspend fun searchDocumentContents(
        context: Context,
        query: String,
        limit: Int = 6,
    ): List<DocumentContentHit> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.length < 2) return@withContext emptyList()
        val ftsQuery = KomorebiDatabase.toFtsPrefixQuery(trimmed)
        if (ftsQuery.isBlank()) return@withContext emptyList()

        val rows = runCatching {
            KomorebiDatabase.getInstance(context).documentDao().searchFts(
                ftsQuery = ftsQuery,
                limit = (limit * 3).coerceAtLeast(15),
            )
        }.getOrDefault(emptyList())

        if (rows.isEmpty()) return@withContext emptyList()

        rows.map { row ->
            val snippet = extractSnippet(row.extractedText, trimmed)
            val nameScore = FuzzySearchUtil.score(trimmed, row.displayName.substringBeforeLast('.').ifBlank { row.displayName })
            val snippetScore = FuzzySearchUtil.score(trimmed, snippet)
            val combinedScore = maxOf(nameScore, (snippetScore * 0.90f).toInt().coerceAtLeast(620))
            val item = PixelSearchResultItem.FileItem(
                id = row.mediaId,
                uri = Uri.parse(row.uriString),
                displayName = row.displayName,
                mimeType = row.mimeType,
                sizeBytes = row.sizeBytes,
                dateModified = row.dateModified,
                isMedia = false,
                isImage = false,
                isGif = false,
                isVideo = false,
                isAudio = false,
                path = row.path,
                iconRes = FileSearchUtil.getIconForMimeType(row.mimeType, row.displayName),
            )
            DocumentContentHit(
                fileItem = item,
                snippet = snippet,
                score = combinedScore,
            )
        }
            .sortedWith(
                compareByDescending<DocumentContentHit> { it.score }
                    .thenByDescending { it.fileItem.dateModified },
            )
            .take(limit)
    }

    fun extractSnippet(
        text: String,
        query: String,
        maxChars: Int = 140,
    ): String {
        val normalized = text.replace(Regex("\\s+"), " ").trim()
        if (normalized.isEmpty()) return ""
        if (normalized.length <= maxChars) return normalized

        val lower = normalized.lowercase(Locale.ROOT)
        val tokens = query.lowercase(Locale.ROOT)
            .split(Regex("[^a-z0-9]+"))
            .filter { it.length >= 2 }

        var matchIdx = -1
        for (tok in tokens) {
            val idx = lower.indexOf(tok)
            if (idx >= 0) {
                matchIdx = idx
                break
            }
        }
        if (matchIdx < 0) {
            return normalized.take(maxChars - 1).trimEnd() + "…"
        }

        val halfWindow = maxChars / 3
        val start = (matchIdx - halfWindow).coerceAtLeast(0)
        val end = (start + maxChars).coerceAtMost(normalized.length)
        val slice = normalized.substring(start, end).trim()
        val prefix = if (start > 0) "…" else ""
        val suffix = if (end < normalized.length) "…" else ""
        return "$prefix$slice$suffix"
    }

    private fun extractPlainText(context: Context, file: IndexedFileEntity): String {
        val stream = runCatching {
            context.contentResolver.openInputStream(Uri.parse(file.uriString))
        }.getOrNull() ?: file.path?.let { p ->
            runCatching {
                val f = File(p)
                if (f.isFile && f.canRead()) f.inputStream() else null
            }.getOrNull()
        } ?: return ""

        return runCatching {
            stream.use { input ->
                BufferedReader(InputStreamReader(input, StandardCharsets.UTF_8)).use { reader ->
                    val sb = StringBuilder(minOf(file.sizeBytes.toInt().coerceAtLeast(256), MAX_EXTRACTED_CHARS))
                    val buf = CharArray(2048)
                    while (sb.length < MAX_EXTRACTED_CHARS) {
                        val remaining = MAX_EXTRACTED_CHARS - sb.length
                        val read = reader.read(buf, 0, minOf(buf.size, remaining))
                        if (read <= 0) break
                        sb.append(buf, 0, read)
                    }
                    sb.toString()
                }
            }
        }.getOrDefault("")
    }

    private suspend fun extractPdfText(
        context: Context,
        file: IndexedFileEntity,
        recognizer: TextRecognizer,
    ): String {
        val pfd: ParcelFileDescriptor = runCatching {
            context.contentResolver.openFileDescriptor(Uri.parse(file.uriString), "r")
        }.getOrNull() ?: file.path?.let { p ->
            runCatching {
                val f = File(p)
                if (f.isFile && f.canRead()) {
                    ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
                } else {
                    null
                }
            }.getOrNull()
        } ?: return ""

        val sb = StringBuilder(2048)
        try {
            PdfRenderer(pfd).use { renderer ->
                val pagesToRead = renderer.pageCount.coerceAtMost(MAX_PDF_PAGES)
                for (pageIndex in 0 until pagesToRead) {
                    coroutineContext.ensureActive()
                    var bitmap: Bitmap? = null
                    try {
                        renderer.openPage(pageIndex).use { page ->
                            val rawW = page.width.coerceAtLeast(1)
                            val rawH = page.height.coerceAtLeast(1)
                            val scale = if (rawW > MAX_PDF_RENDER_WIDTH) {
                                MAX_PDF_RENDER_WIDTH.toFloat() / rawW.toFloat()
                            } else {
                                1.5f.coerceAtMost(MAX_PDF_RENDER_WIDTH.toFloat() / rawW.toFloat())
                            }
                            val targetW = (rawW * scale).toInt().coerceIn(64, MAX_PDF_RENDER_WIDTH)
                            val targetH = (rawH * scale).toInt().coerceIn(64, MAX_PDF_RENDER_WIDTH * 2)
                            bitmap = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888).also { bmp ->
                                Canvas(bmp).drawColor(Color.WHITE)
                                page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            }
                        }
                        val rendered = bitmap
                        if (rendered != null) {
                            val pageText = runOcr(recognizer, rendered)
                            if (pageText.isNotBlank()) {
                                if (sb.isNotEmpty()) sb.append('\n')
                                sb.append(pageText)
                            }
                        }
                    } catch (e: Throwable) {
                        Log.w(TAG, "Failed rendering PDF page $pageIndex of ${file.displayName}: ${e.message}")
                    } finally {
                        bitmap?.recycle()
                    }
                    if (sb.length >= MAX_EXTRACTED_CHARS) break
                }
            }
        } catch (e: Throwable) {
            Log.w(TAG, "Failed reading PDF ${file.displayName}: ${e.message}")
        } finally {
            runCatching { pfd.close() }
        }
        return sb.toString().take(MAX_EXTRACTED_CHARS)
    }

    private suspend fun runOcr(
        recognizer: TextRecognizer,
        bitmap: Bitmap,
    ): String = suspendCancellableCoroutine { cont ->
        val image = InputImage.fromBitmap(bitmap, 0)
        recognizer.process(image)
            .addOnSuccessListener { visionText ->
                if (cont.isActive) cont.resume(visionText.text.take(MAX_EXTRACTED_CHARS))
            }
            .addOnFailureListener {
                if (cont.isActive) cont.resume("")
            }
            .addOnCanceledListener {
                if (cont.isActive) cont.resume("")
            }
    }
}

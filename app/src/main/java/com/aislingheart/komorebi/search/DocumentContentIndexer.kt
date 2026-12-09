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
import android.os.Environment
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
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream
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
    private const val MAX_OFFICE_FILE_BYTES = 15L * 1024L * 1024L
    private const val MAX_PDF_FILE_BYTES = 15L * 1024L * 1024L
    private const val MAX_ZIP_ENTRY_BYTES = 2 * 1024 * 1024
    private const val MAX_EXTRACTED_CHARS = 12_000
    private const val MAX_PDF_PAGES = 3
    private const val MAX_PDF_RENDER_WIDTH = 1200
    private const val MAX_WALK_DEPTH = 16

    private val PLAIN_TEXT_EXTENSIONS = setOf(
        "txt", "md", "markdown", "json", "csv", "log",
        "xml", "yaml", "yml", "ini", "toml", "conf", "cfg",
        "org", "rst", "tex", "html", "htm", "rtf",
        "kt", "java", "py", "js", "ts", "sh", "sql",
    )
    private val OFFICE_XML_EXTENSIONS = setOf("docx", "odt", "pptx", "xlsx")
    private const val PDF_EXTENSION = "pdf"

    private val SCRIPT_STYLE_REGEX = Regex("<(script|style)[^>]*>[\\s\\S]*?</\\1>", RegexOption.IGNORE_CASE)
    private val BLOCK_BREAK_REGEX = Regex(
        "</(?:w:p|text:p|a:p|si|p|div|tr|li|h[1-6])>|<w:br\\s*/?>|<br\\s*/?>",
        RegexOption.IGNORE_CASE,
    )
    private val XML_TAG_REGEX = Regex("<[^>]+>")
    private val NUMERIC_ENTITY_REGEX = Regex("&#(x?[0-9a-fA-F]+);")

    fun isSupportedDocument(displayName: String, sizeBytes: Long): Boolean {
        if (sizeBytes <= 0L) return false
        val dotIndex = displayName.lastIndexOf('.')
        if (dotIndex <= 0 || dotIndex >= displayName.length - 1) return false
        val ext = displayName.substring(dotIndex + 1).lowercase(Locale.ROOT)
        return when {
            ext in PLAIN_TEXT_EXTENSIONS -> sizeBytes <= MAX_TEXT_FILE_BYTES
            ext in OFFICE_XML_EXTENSIONS -> sizeBytes <= MAX_OFFICE_FILE_BYTES
            ext == PDF_EXTENSION -> sizeBytes <= MAX_PDF_FILE_BYTES
            else -> false
        }
    }

    /**
     * Pure helper that extracts readable text from Office Open XML / OpenDocument ZIP archives
     * (`.docx`, `.odt`, `.pptx`, `.xlsx`) using standard [ZipInputStream] with zero external deps.
     */
    fun extractXmlTextFromZip(
        inputStream: InputStream,
        extension: String,
        maxChars: Int = MAX_EXTRACTED_CHARS,
    ): String {
        val ext = extension.lowercase(Locale.ROOT)
        if (ext !in OFFICE_XML_EXTENSIONS || maxChars <= 0) return ""
        val sb = StringBuilder(minOf(4096, maxChars))
        return runCatching {
            ZipInputStream(inputStream).use { zis ->
                val buf = ByteArray(8192)
                while (sb.length < maxChars) {
                    val entry = zis.nextEntry ?: break
                    val entryName = entry.name.lowercase(Locale.ROOT)
                    val matches = !entry.isDirectory && when (ext) {
                        "docx" -> entryName == "word/document.xml" ||
                            (entryName.startsWith("word/header") && entryName.endsWith(".xml")) ||
                            (entryName.startsWith("word/footer") && entryName.endsWith(".xml"))
                        "odt" -> entryName == "content.xml"
                        "pptx" -> entryName.startsWith("ppt/slides/slide") && entryName.endsWith(".xml")
                        "xlsx" -> entryName == "xl/sharedstrings.xml"
                        else -> false
                    }
                    if (matches) {
                        val out = ByteArrayOutputStream()
                        var totalRead = 0
                        while (totalRead < MAX_ZIP_ENTRY_BYTES) {
                            val n = zis.read(buf, 0, minOf(buf.size, MAX_ZIP_ENTRY_BYTES - totalRead))
                            if (n <= 0) break
                            out.write(buf, 0, n)
                            totalRead += n
                        }
                        val rawXml = out.toString(StandardCharsets.UTF_8.name())
                        val cleaned = stripXmlTags(rawXml)
                        if (cleaned.isNotBlank()) {
                            if (sb.isNotEmpty()) sb.append('\n')
                            val remaining = maxChars - sb.length
                            sb.append(cleaned.take(remaining))
                        }
                    }
                    zis.closeEntry()
                }
            }
            sb.toString().trim().take(maxChars)
        }.getOrDefault("")
    }

    /**
     * Strips XML/HTML markup while preserving word boundaries across paragraph/line-break tags
     * and decoding standard XML entities.
     */
    fun stripXmlTags(xml: String): String {
        if (xml.isBlank()) return ""
        val withoutScripts = SCRIPT_STYLE_REGEX.replace(xml, " ")
        val withBreaks = BLOCK_BREAK_REGEX.replace(withoutScripts, "\n")
        val stripped = XML_TAG_REGEX.replace(withBreaks, " ")
        val decoded = decodeXmlEntities(stripped)
        return decoded
            .replace(Regex("[ \\t\\x0B\\f\\r]+"), " ")
            .replace(Regex("\\n\\s*\\n+"), "\n")
            .trim()
    }

    private fun decodeXmlEntities(text: String): String {
        if (!text.contains('&')) return text
        var result = text
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&nbsp;", " ")
        if (result.contains("&#")) {
            result = NUMERIC_ENTITY_REGEX.replace(result) { match ->
                val raw = match.groupValues[1]
                val codePoint = if (raw.startsWith("x", ignoreCase = true)) {
                    raw.substring(1).toIntOrNull(16)
                } else {
                    raw.toIntOrNull(10)
                }
                if (codePoint != null && codePoint in 32..0x10FFFF) {
                    String(Character.toChars(codePoint))
                } else {
                    " "
                }
            }
        }
        return result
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
        maxPerRun: Int = Int.MAX_VALUE,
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

        IndexProgressBus.start(
            domainId = IndexProgressBus.DOMAIN_DOCUMENTS,
            total = 0,
            statusText = "Scanning device for documents…",
        )

        var pdfRecognizer: TextRecognizer? = null
        var processedCount = 0
        var totalToIndex = 0
        var indexedCount = 0
        var removedCount = 0
        var scannedCandidates = 0
        var finalStatus = "Sync complete"

        try {
            if (forceFullRebuild) {
                docDao.clearAll()
            }

            val existingStamps = docDao.allStamps().associate { it.mediaId to it.dateModified }

            // 1. Collect supported documents already in Room fileDao (up to 10,000)
            val candidatesByPath = LinkedHashMap<String, IndexedFileEntity>(512)
            val fallbackNoPathCandidates = ArrayList<IndexedFileEntity>()
            val dbDocs = runCatching {
                fileDao.recent(includeMedia = 0, includeDocs = 1, limit = 10_000)
            }.getOrDefault(emptyList())

            for (file in dbDocs) {
                if (!isSupportedDocument(file.displayName, file.sizeBytes)) continue
                if (FileSearchUtil.isPathExcluded(file.path, skipNoisy, excludedFolders, includedFolders)) continue
                val normPath = file.path?.lowercase(Locale.ROOT)
                if (!normPath.isNullOrBlank()) {
                    candidatesByPath.putIfAbsent(normPath, file)
                } else {
                    fallbackNoPathCandidates.add(file)
                }
            }

            // 2. Also walk whole external storage directly so non-media documents skipped by
            //    Android 11+ MediaStore are ALWAYS discovered and added to both fileDao & docDao.
            val newlyDiscoveredFiles = ArrayList<IndexedFileEntity>(128)
            val rootDir = runCatching { Environment.getExternalStorageDirectory() }.getOrNull()
            if (rootDir != null && rootDir.exists() && rootDir.isDirectory && rootDir.canRead()) {
                val queue = ArrayDeque<Pair<File, Int>>()
                queue.addLast(rootDir to 0)
                var walkedCount = 0
                while (queue.isNotEmpty()) {
                    val (dir, depth) = queue.removeFirst()
                    if ((walkedCount and 0x7F) == 0) {
                        coroutineContext.ensureActive()
                    }
                    val children = runCatching { dir.listFiles() }.getOrNull() ?: continue
                    for (child in children) {
                        val name = child.name
                        if (name.startsWith(".")) continue
                        if (child.isDirectory) {
                            if (depth < MAX_WALK_DEPTH &&
                                !FileSearchUtil.shouldPruneDirectory(child, skipNoisy, excludedFolders)
                            ) {
                                queue.addLast(child to (depth + 1))
                            }
                            continue
                        }
                        if (!child.isFile) continue
                        walkedCount++
                        val size = child.length()
                        if (!isSupportedDocument(name, size)) continue
                        val absPath = child.absolutePath
                        if (FileSearchUtil.isPathExcluded(absPath, skipNoisy, excludedFolders, includedFolders)) continue

                        val normPath = absPath.lowercase(Locale.ROOT)
                        if (normPath !in candidatesByPath) {
                            val entity = FileSearchUtil.buildEntityFromDiskFile(child)
                            candidatesByPath[normPath] = entity
                            newlyDiscoveredFiles.add(entity)
                        }
                    }
                }
            }

            // Upsert newly discovered whole-device documents into fileDao so filename search finds them too
            if (newlyDiscoveredFiles.isNotEmpty()) {
                for (chunk in newlyDiscoveredFiles.chunked(250)) {
                    runCatching { fileDao.upsertAll(chunk) }
                }
            }

            val eligible = ArrayList<IndexedFileEntity>(candidatesByPath.size + fallbackNoPathCandidates.size).apply {
                addAll(candidatesByPath.values)
                addAll(fallbackNoPathCandidates)
                sortByDescending { it.dateModified }
            }
            scannedCandidates = eligible.size

            val eligibleIds = eligible.mapTo(HashSet(eligible.size)) { it.mediaId }
            val staleIds = existingStamps.keys.filter { it !in eligibleIds }
            if (staleIds.isNotEmpty()) {
                for (chunk in staleIds.chunked(450)) {
                    docDao.deleteByMediaIds(chunk)
                    removedCount += chunk.size
                }
            }

            val toIndex = eligible
                .filter { file -> forceFullRebuild || existingStamps[file.mediaId] != file.dateModified }
                .take(maxPerRun)

            totalToIndex = toIndex.size
            if (toIndex.isEmpty()) {
                processedCount = eligible.size
                totalToIndex = eligible.size
                finalStatus = if (eligible.isEmpty()) "No documents found" else "Up to date (${eligible.size} docs)"
                return@withContext DocumentSyncStats(
                    scannedCandidates = scannedCandidates,
                    indexedCount = 0,
                    removedCount = removedCount,
                    totalIndexed = docDao.count(),
                    durationMs = System.currentTimeMillis() - startMs,
                )
            }

            IndexProgressBus.start(
                domainId = IndexProgressBus.DOMAIN_DOCUMENTS,
                total = totalToIndex,
                statusText = "Indexing $totalToIndex documents…",
            )

            val batch = ArrayList<IndexedDocumentEntity>(25)

            for (file in toIndex) {
                coroutineContext.ensureActive()
                IndexProgressBus.update(
                    domainId = IndexProgressBus.DOMAIN_DOCUMENTS,
                    processed = processedCount,
                    total = totalToIndex,
                    statusText = file.displayName,
                )

                val ext = file.displayName.substringAfterLast('.', "").lowercase(Locale.ROOT)
                val extracted = when {
                    ext == PDF_EXTENSION -> {
                        val recognizer = pdfRecognizer ?: TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
                            .also { pdfRecognizer = it }
                        extractPdfText(appContext, file, recognizer)
                    }
                    ext in OFFICE_XML_EXTENSIONS -> extractOfficeXmlText(appContext, file, ext)
                    ext == "html" || ext == "htm" -> stripXmlTags(extractPlainText(appContext, file))
                    else -> extractPlainText(appContext, file)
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
                    if (batch.size >= 20) {
                        docDao.upsertAll(batch)
                        batch.clear()
                    }
                }

                processedCount++
                IndexProgressBus.update(
                    domainId = IndexProgressBus.DOMAIN_DOCUMENTS,
                    processed = processedCount,
                    total = totalToIndex,
                    statusText = file.displayName,
                )
            }
            if (batch.isNotEmpty()) {
                docDao.upsertAll(batch)
                batch.clear()
            }
            finalStatus = "Indexed $indexedCount documents"
        } finally {
            pdfRecognizer?.let { runCatching { it.close() } }
            IndexProgressBus.finish(
                domainId = IndexProgressBus.DOMAIN_DOCUMENTS,
                processed = processedCount,
                total = totalToIndex.coerceAtLeast(processedCount),
                statusText = finalStatus,
            )
        }

        DocumentSyncStats(
            scannedCandidates = scannedCandidates,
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

    private fun openDocumentInputStream(context: Context, file: IndexedFileEntity): InputStream? {
        return runCatching {
            val uri = Uri.parse(file.uriString)
            if (uri.scheme.equals("file", ignoreCase = true)) {
                null
            } else {
                context.contentResolver.openInputStream(uri)
            }
        }.getOrNull() ?: file.path?.let { p ->
            runCatching {
                val f = File(p)
                if (f.isFile && f.canRead()) f.inputStream() else null
            }.getOrNull()
        }
    }

    private fun extractOfficeXmlText(context: Context, file: IndexedFileEntity, extension: String): String {
        val stream = openDocumentInputStream(context, file) ?: return ""
        return stream.use { input ->
            extractXmlTextFromZip(input, extension, MAX_EXTRACTED_CHARS)
        }
    }

    private fun extractPlainText(context: Context, file: IndexedFileEntity): String {
        val stream = openDocumentInputStream(context, file) ?: return ""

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
            val uri = Uri.parse(file.uriString)
            if (uri.scheme.equals("file", ignoreCase = true)) {
                null
            } else {
                context.contentResolver.openFileDescriptor(uri, "r")
            }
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

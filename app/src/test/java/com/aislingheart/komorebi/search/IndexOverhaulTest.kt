package com.aislingheart.komorebi.search

import com.aislingheart.komorebi.data.local.KomorebiDatabase
import com.aislingheart.komorebi.utils.FileSearchUtil
import com.aislingheart.komorebi.utils.FuzzySearchUtil
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IndexOverhaulTest {

    @Test
    fun fuzzyScorePrecomputedMatchesStandardScoreAcrossMatchTypes() {
        FuzzySearchUtil.setTypoToleranceEnabled(true)
        val targets = listOf("YouTube Music", "Google Maps", "Settings", "Spotify", "Calculator")
        val queries = listOf("youtube", "ytm", "mus", "gm", "spotfy", "goolge", "setings", "you mus", "zzzzz")

        for (target in targets) {
            val lower = target.lowercase()
            val words = FuzzySearchUtil.extractWords(target)
            val initials = FuzzySearchUtil.extractInitials(target)
            for (q in queries) {
                val standard = FuzzySearchUtil.score(q, target)
                val precomputed = FuzzySearchUtil.scorePrecomputed(
                    queryLower = q.lowercase(),
                    targetLower = lower,
                    targetRaw = target,
                    words = words,
                    initials = initials,
                )
                assertEquals("Mismatch for query='$q' target='$target'", standard, precomputed)
            }
        }
    }

    @Test
    fun fuzzyTypoAndOverlapPrefilterAcceptsNearTyposAndRejectsUnrelatedStrings() {
        FuzzySearchUtil.setTypoToleranceEnabled(true)
        assertTrue(FuzzySearchUtil.score("goolge", "Google") > 0)
        assertTrue(FuzzySearchUtil.score("setings", "Settings") > 0)
        assertTrue(FuzzySearchUtil.score("calclator", "Calculator") > 0)

        // Character-overlap prefilter should immediately reject unrelated strings
        assertEquals(0, FuzzySearchUtil.score("zzzzz", "Calculator"))
        assertEquals(0, FuzzySearchUtil.score("qxjkw", "YouTube Music"))
        assertEquals(0, FuzzySearchUtil.score("vvv", "Maps"))

        // Repeated calls with varying lengths should not corrupt ThreadLocal DP buffer
        assertTrue(FuzzySearchUtil.score("superlongtypoquery", "superlongtypoqurey") > 0)
        assertTrue(FuzzySearchUtil.score("goolge", "Google") > 0)
        assertEquals(0, FuzzySearchUtil.score("abcde", "vwxyz"))
    }

    @Test
    fun filePathExclusionSkipsNoisyFoldersAndRespectsIncludeExcludeRules() {
        assertTrue(
            FileSearchUtil.isPathExcluded(
                path = "/storage/emulated/0/Android/data/com.example/cache/blob.tmp",
                skipNoisyFolders = true,
            ),
        )
        assertTrue(
            FileSearchUtil.isPathExcluded(
                path = "/storage/emulated/0/DCIM/.thumbnails/12345.jpg",
                skipNoisyFolders = true,
            ),
        )
        assertTrue(
            FileSearchUtil.isPathExcluded(
                path = "/storage/emulated/0/WhatsApp/Media/.Statuses/vid.mp4",
                skipNoisyFolders = true,
            ),
        )
        assertFalse(
            FileSearchUtil.isPathExcluded(
                path = "/storage/emulated/0/Documents/quarterly-report.pdf",
                skipNoisyFolders = true,
            ),
        )
        // Allowing noisy paths when toggle is disabled
        assertFalse(
            FileSearchUtil.isPathExcluded(
                path = "/storage/emulated/0/Android/data/com.example/files/doc.txt",
                skipNoisyFolders = false,
            ),
        )
        // Explicit excluded folder always wins
        assertTrue(
            FileSearchUtil.isPathExcluded(
                path = "/storage/emulated/0/Pictures/Screenshots/screen.png",
                skipNoisyFolders = false,
                excludedFolders = setOf("Screenshots"),
            ),
        )
        // Explicit included folder restricts indexing to matching folders
        assertFalse(
            FileSearchUtil.isPathExcluded(
                path = "/storage/emulated/0/Documents/notes.md",
                skipNoisyFolders = true,
                includedFolders = setOf("Documents", "Download"),
            ),
        )
        assertTrue(
            FileSearchUtil.isPathExcluded(
                path = "/storage/emulated/0/Music/song.mp3",
                skipNoisyFolders = true,
                includedFolders = setOf("Documents", "Download"),
            ),
        )
    }

    @Test
    fun folderListRoundTripSerializationHandlesMixedSeparators() {
        val parsed = FileSearchUtil.parseFolderList(" Documents, /Download/ ; Notes \n  ")
        assertEquals(setOf("Documents", "Download", "Notes"), parsed)
        assertEquals("Documents\nDownload\nNotes", FileSearchUtil.serializeFolderList(parsed))
    }

    @Test
    fun searchIndexLatencyTrackerComputesRollingAverage() {
        SearchIndex.resetLatencySamples()
        assertEquals(0L, SearchIndex.averageQueryLatencyMs())

        SearchIndex.recordQueryLatencyMs(10L)
        SearchIndex.recordQueryLatencyMs(20L)
        SearchIndex.recordQueryLatencyMs(30L)
        assertEquals(20L, SearchIndex.averageQueryLatencyMs())

        // Fill beyond 32-sample window so old values roll off
        repeat(32) { SearchIndex.recordQueryLatencyMs(5L) }
        assertEquals(5L, SearchIndex.averageQueryLatencyMs())

        SearchIndex.resetLatencySamples()
    }

    @Test
    fun ftsPrefixQuerySanitizesTokensAndCapsCount() {
        assertEquals("hello* world*", KomorebiDatabase.toFtsPrefixQuery("Hello, World!"))
        assertEquals("pdf* 2026*", KomorebiDatabase.toFtsPrefixQuery("a pdf / 2026"))
        assertEquals("", KomorebiDatabase.toFtsPrefixQuery("a ! ?"))
        val tenWords = "one two three four five six seven eight nine ten"
        val formatted = KomorebiDatabase.toFtsPrefixQuery(tenWords)
        assertEquals(8, formatted.split(" ").size)
        assertTrue(formatted.endsWith("eight*"))
    }

    @Test
    fun documentSnippetExtractsAroundMatchedTerm() {
        val text = "Introduction to Komorebi architecture. " +
            "This paragraph discusses Room FTS4 delta indexing and zero-latency search across local PDFs and Markdown files. " +
            "Closing notes about battery efficiency."
        val snippet = DocumentContentIndexer.extractSnippet(text, "delta indexing", maxChars = 90)
        assertTrue(snippet.contains("delta indexing", ignoreCase = true))
        assertTrue(snippet.length <= 92) // allows leading/trailing ellipsis
    }
}

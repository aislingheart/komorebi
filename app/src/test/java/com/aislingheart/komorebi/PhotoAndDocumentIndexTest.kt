package com.aislingheart.komorebi

import com.aislingheart.komorebi.search.DocumentContentIndexer
import com.aislingheart.komorebi.search.IndexProgressBus
import com.aislingheart.komorebi.search.semantic.PhotoSemanticEngine
import com.aislingheart.komorebi.utils.FileSearchUtil
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class PhotoAndDocumentIndexTest {

    @Test
    fun supportedDocumentExtensionsAcceptAllDocumentsAndRejectMediaOrEmpty() {
        val accepted = listOf(
            "quarterly_report.pdf",
            "README.md",
            "guide.markdown",
            "notes.txt",
            "proposal.docx",
            "letter.odt",
            "slides.pptx",
            "budget.xlsx",
            "config.json",
            "pipeline.yaml",
            "docker-compose.yml",
            "manifest.xml",
            "expenses.csv",
            "debug.log",
            "MainActivity.kt",
            "script.py",
            "index.html",
            "notes.rtf",
        )
        for (name in accepted) {
            assertTrue("Expected $name to be supported", DocumentContentIndexer.isSupportedDocument(name, 4_096L))
        }

        val rejected = listOf(
            "vacation.mp4",
            "photo.jpg",
            "screenshot.png",
            "installer.apk",
            "noextension",
            ".hidden",
            "",
        )
        for (name in rejected) {
            assertFalse("Expected $name to be rejected", DocumentContentIndexer.isSupportedDocument(name, 4_096L))
        }

        // Zero-byte and oversized files rejected
        assertFalse(DocumentContentIndexer.isSupportedDocument("empty.txt", 0L))
        assertFalse(DocumentContentIndexer.isSupportedDocument("huge.txt", 10L * 1024L * 1024L))
        assertFalse(DocumentContentIndexer.isSupportedDocument("huge.pdf", 20L * 1024L * 1024L))
        assertTrue(DocumentContentIndexer.isSupportedDocument("medium.docx", 8L * 1024L * 1024L))
    }

    @Test
    fun extractXmlTextFromDocxOdtPptxXlsxStripsTagsAndDecodesEntities() {
        val docxBytes = buildZipBytes(
            "_rels/.rels" to "<Relationships><Relationship Id=\"rId1\"/></Relationships>",
            "word/document.xml" to """
                <?xml version="1.0" encoding="UTF-8"?>
                <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
                  <w:body>
                    <w:p><w:r><w:t>Komorebi &amp; Pixel Search</w:t></w:r></w:p>
                    <w:p><w:r><w:t>Offline &quot;Zero-Latency&quot; Indexing</w:t></w:r></w:p>
                  </w:body>
                </w:document>
            """.trimIndent(),
        )
        val docxText = DocumentContentIndexer.extractXmlTextFromZip(ByteArrayInputStream(docxBytes), "docx")
        assertTrue("Expected decoded title in '$docxText'", docxText.contains("Komorebi & Pixel Search"))
        assertTrue("Expected second paragraph in '$docxText'", docxText.contains("Offline \"Zero-Latency\" Indexing"))
        assertFalse("Should not include XML tags", docxText.contains("<w:p>"))
        assertFalse("Should skip unrelated rels entry", docxText.contains("Relationship"))

        val odtBytes = buildZipBytes(
            "content.xml" to "<office:text><text:p>OpenDocument Architecture Notes</text:p></office:text>",
        )
        val odtText = DocumentContentIndexer.extractXmlTextFromZip(ByteArrayInputStream(odtBytes), "odt")
        assertEquals("OpenDocument Architecture Notes", odtText)

        val pptxBytes = buildZipBytes(
            "ppt/slides/slide1.xml" to "<p:sld><a:p><a:r><a:t>Q4 Launch Roadmap</a:t></a:r></a:p></p:sld>",
        )
        val pptxText = DocumentContentIndexer.extractXmlTextFromZip(ByteArrayInputStream(pptxBytes), "pptx")
        assertEquals("Q4 Launch Roadmap", pptxText)

        val xlsxBytes = buildZipBytes(
            "xl/sharedStrings.xml" to "<sst><si><t>Revenue</t></si><si><t>Forecast 2026</t></si></sst>",
        )
        val xlsxText = DocumentContentIndexer.extractXmlTextFromZip(ByteArrayInputStream(xlsxBytes), "xlsx")
        assertTrue(xlsxText.contains("Revenue"))
        assertTrue(xlsxText.contains("Forecast 2026"))
    }

    @Test
    fun photoSemanticSynonymsMatchNaturalQueriesToNeuralVisionLabels() {
        val dogVec = PhotoSemanticEngine.encodeSemanticVector(
            weightedLabels = listOf("Dog" to 0.92f, "Mammal" to 0.78f),
            textContext = "camera 2026 april spring",
        )
        val coffeeVec = PhotoSemanticEngine.encodeSemanticVector(
            weightedLabels = listOf("Coffee" to 0.88f, "Cup" to 0.81f, "Drink" to 0.76f),
            textContext = "cafe morning",
        )
        val receiptVec = PhotoSemanticEngine.encodeSemanticVector(
            weightedLabels = listOf("Receipt" to 0.85f, "Paper" to 0.72f),
            textContext = "total $42.50 tax store",
        )
        val carVec = PhotoSemanticEngine.encodeSemanticVector(
            weightedLabels = listOf("Car" to 0.91f, "Vehicle" to 0.86f),
            textContext = "highway road trip",
        )

        // "puppy" -> "Dog"
        val puppyQuery = PhotoSemanticEngine.encodeTextQuery("puppy")
        val puppyDogSim = PhotoSemanticEngine.cosineSimilarity(puppyQuery, dogVec)
        val puppyCarSim = PhotoSemanticEngine.cosineSimilarity(puppyQuery, carVec)
        assertTrue("Expected 'puppy' to strongly match Dog ($puppyDogSim)", puppyDogSim > 0.55f)
        assertTrue("Expected 'puppy' to match Dog ($puppyDogSim) far better than Car ($puppyCarSim)", puppyDogSim > puppyCarSim + 0.4f)

        // "latte" -> "Coffee"
        val latteQuery = PhotoSemanticEngine.encodeTextQuery("latte")
        val latteCoffeeSim = PhotoSemanticEngine.cosineSimilarity(latteQuery, coffeeVec)
        val latteDogSim = PhotoSemanticEngine.cosineSimilarity(latteQuery, dogVec)
        assertTrue("Expected 'latte' to strongly match Coffee ($latteCoffeeSim)", latteCoffeeSim > 0.55f)
        assertTrue("Expected 'latte' to beat Dog ($latteDogSim)", latteCoffeeSim > latteDogSim + 0.4f)

        // "bill" -> "Receipt"
        val billQuery = PhotoSemanticEngine.encodeTextQuery("bill")
        val billReceiptSim = PhotoSemanticEngine.cosineSimilarity(billQuery, receiptVec)
        val billCarSim = PhotoSemanticEngine.cosineSimilarity(billQuery, carVec)
        assertTrue("Expected 'bill' to strongly match Receipt ($billReceiptSim)", billReceiptSim > 0.50f)
        assertTrue("Expected 'bill' to beat Car ($billCarSim)", billReceiptSim > billCarSim + 0.35f)

        // Open-vocabulary neural label matching via signed feature hashing
        val lighthouseVec = PhotoSemanticEngine.encodeSemanticVector(
            weightedLabels = listOf("Lighthouse" to 0.89f),
        )
        val lighthouseQuery = PhotoSemanticEngine.encodeTextQuery("lighthouse")
        val lighthouseSim = PhotoSemanticEngine.cosineSimilarity(lighthouseQuery, lighthouseVec)
        assertTrue("Expected open-vocabulary label 'Lighthouse' to match ($lighthouseSim)", lighthouseSim > 0.65f)
    }

    @Test
    fun indexProgressBusTracksStartUpdateFinishFractionAndPercent() {
        val domain = IndexProgressBus.DOMAIN_PHOTOS
        try {
            IndexProgressBus.start(domain, total = 0, statusText = "Scanning…")
            val started = IndexProgressBus.progress.value[domain]
            assertNotNull(started)
            assertTrue(started!!.active)
            assertNull(started.fraction)
            assertEquals(0, started.percent)
            assertEquals("Scanning…", started.statusText)

            IndexProgressBus.update(domain, processed = 25, total = 100, statusText = "IMG_0025.jpg")
            val quarter = IndexProgressBus.progress.value[domain]!!
            assertTrue(quarter.active)
            assertEquals(0.25f, quarter.fraction!!, 0.0001f)
            assertEquals(25, quarter.percent)
            assertEquals("IMG_0025.jpg", quarter.statusText)

            IndexProgressBus.update(domain, processed = 3, total = 4, statusText = "IMG_0003.jpg")
            val threeQuarters = IndexProgressBus.progress.value[domain]!!
            assertEquals(0.75f, threeQuarters.fraction!!, 0.0001f)
            assertEquals(75, threeQuarters.percent)

            // Overshoot clamps cleanly to 1.0 / 100%
            IndexProgressBus.update(domain, processed = 120, total = 100, statusText = "Wrapping up")
            val clamped = IndexProgressBus.progress.value[domain]!!
            assertEquals(1.0f, clamped.fraction!!, 0.0001f)
            assertEquals(100, clamped.percent)

            IndexProgressBus.finish(domain, processed = 100, total = 100, statusText = "Indexed 100 photos")
            val finished = IndexProgressBus.progress.value[domain]!!
            assertFalse(finished.active)
            assertEquals(1.0f, finished.fraction!!, 0.0001f)
            assertEquals(100, finished.percent)
            assertEquals("Indexed 100 photos", finished.statusText)
        } finally {
            IndexProgressBus.clear(domain)
            assertNull(IndexProgressBus.progress.value[domain])
        }
    }

    @Test
    fun wholeDeviceSyntheticMediaIdAndDirectoryPruningBehaveDeterministically() {
        val id1 = FileSearchUtil.syntheticMediaIdForPath("/storage/emulated/0/Documents/Spec.pdf")
        val id2 = FileSearchUtil.syntheticMediaIdForPath("/storage/emulated/0/documents/spec.pdf")
        assertEquals(id1, id2)
        assertTrue("Synthetic ID must be strictly negative (<= -1000L)", id1 <= -1000L)

        assertTrue(FileSearchUtil.shouldPruneDirectory(File("/storage/emulated/0/.thumbnails")))
        assertTrue(FileSearchUtil.shouldPruneDirectory(File("/storage/emulated/0/project/.git")))
        assertTrue(FileSearchUtil.shouldPruneDirectory(File("/storage/emulated/0/project/node_modules")))
        assertTrue(FileSearchUtil.shouldPruneDirectory(File("/storage/emulated/0/Android/data")))
        assertTrue(
            FileSearchUtil.shouldPruneDirectory(
                dir = File("/storage/emulated/0/Pictures/Screenshots"),
                skipNoisyFolders = true,
                excludedFolders = setOf("Screenshots"),
            ),
        )
        assertFalse(FileSearchUtil.shouldPruneDirectory(File("/storage/emulated/0/Documents")))
    }

    private fun buildZipBytes(vararg entries: Pair<String, String>): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            for ((name, content) in entries) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(content.toByteArray(StandardCharsets.UTF_8))
                zos.closeEntry()
            }
        }
        return baos.toByteArray()
    }
}

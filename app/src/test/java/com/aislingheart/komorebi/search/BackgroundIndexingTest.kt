package com.aislingheart.komorebi.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackgroundIndexingTest {

    @Test
    fun `AutoIndexInterval maps all supported cadences and falls back safely`() {
        assertEquals(0L, AutoIndexInterval.OFF.hours)
        assertFalse(AutoIndexInterval.OFF.isEnabled)

        assertEquals(1L, AutoIndexInterval.HOURLY.hours)
        assertEquals(6L, AutoIndexInterval.EVERY_6_HOURS.hours)
        assertEquals(12L, AutoIndexInterval.EVERY_12_HOURS.hours)
        assertEquals(24L, AutoIndexInterval.DAILY.hours)
        assertEquals(168L, AutoIndexInterval.WEEKLY.hours)
        assertTrue(AutoIndexInterval.HOURLY.isEnabled)
        assertTrue(AutoIndexInterval.WEEKLY.isEnabled)

        assertEquals(AutoIndexInterval.OFF, AutoIndexInterval.fromKey("off"))
        assertEquals(AutoIndexInterval.HOURLY, AutoIndexInterval.fromKey("HOURLY"))
        assertEquals(AutoIndexInterval.EVERY_6_HOURS, AutoIndexInterval.fromKey(" 6h "))
        assertEquals(AutoIndexInterval.EVERY_12_HOURS, AutoIndexInterval.fromKey("12h"))
        assertEquals(AutoIndexInterval.DAILY, AutoIndexInterval.fromKey("daily"))
        assertEquals(AutoIndexInterval.WEEKLY, AutoIndexInterval.fromKey("weekly"))
        assertEquals(AutoIndexInterval.DEFAULT, AutoIndexInterval.fromKey(null))
        assertEquals(AutoIndexInterval.DEFAULT, AutoIndexInterval.fromKey("unknown"))
    }

    @Test
    fun `IndexNotificationManager formats determinate and indeterminate progress accurately`() {
        val determinate = DomainIndexProgress(
            domainId = IndexProgressBus.DOMAIN_PHOTOS,
            active = true,
            processed = 250,
            total = 1000,
            statusText = "IMG_0250.jpg",
        )
        val detContent = IndexNotificationManager.formatProgressContent(determinate)
        assertEquals("Indexing Photos", detContent.title)
        assertEquals("250 / 1000 (25%) · IMG_0250.jpg", detContent.text)
        assertEquals(100, detContent.max)
        assertEquals(25, detContent.progress)
        assertFalse(detContent.indeterminate)

        val indeterminate = DomainIndexProgress(
            domainId = IndexProgressBus.DOMAIN_DOCUMENTS,
            active = true,
            processed = 0,
            total = 0,
            statusText = "",
        )
        val indetContent = IndexNotificationManager.formatProgressContent(indeterminate)
        assertEquals("Indexing Documents", indetContent.title)
        assertEquals("Scanning device…", indetContent.text)
        assertEquals(0, indetContent.max)
        assertTrue(indetContent.indeterminate)

        assertEquals("Indexing Files & Media", IndexNotificationManager.formatDomainTitle(IndexProgressBus.DOMAIN_FILES))
    }

    @Test
    fun `IndexNotificationManager throttles rapid updates while flushing domain switches and completion`() {
        val files50 = DomainIndexProgress(
            domainId = IndexProgressBus.DOMAIN_FILES,
            active = true,
            processed = 50,
            total = 100,
        )
        val files55 = files50.copy(processed = 55)
        val files100 = files50.copy(processed = 100)
        val docs10 = DomainIndexProgress(
            domainId = IndexProgressBus.DOMAIN_DOCUMENTS,
            active = true,
            processed = 10,
            total = 100,
        )

        // First update always dispatches (lastDomainId is null)
        assertTrue(
            IndexNotificationManager.shouldDispatchUpdate(
                lastDomainId = null,
                lastPercent = -1,
                lastPostedAtMs = 0L,
                current = files50,
                nowMs = 1_000L,
            ),
        )

        // Rapid update within 400ms on same domain is throttled
        assertFalse(
            IndexNotificationManager.shouldDispatchUpdate(
                lastDomainId = IndexProgressBus.DOMAIN_FILES,
                lastPercent = 50,
                lastPostedAtMs = 1_000L,
                current = files55,
                nowMs = 1_200L,
            ),
        )

        // After throttle window passes, update dispatches
        assertTrue(
            IndexNotificationManager.shouldDispatchUpdate(
                lastDomainId = IndexProgressBus.DOMAIN_FILES,
                lastPercent = 50,
                lastPostedAtMs = 1_000L,
                current = files55,
                nowMs = 1_450L,
            ),
        )

        // Domain switch bypasses throttle
        assertTrue(
            IndexNotificationManager.shouldDispatchUpdate(
                lastDomainId = IndexProgressBus.DOMAIN_FILES,
                lastPercent = 50,
                lastPostedAtMs = 1_000L,
                current = docs10,
                nowMs = 1_050L,
            ),
        )

        // Reaching 100% bypasses throttle
        assertTrue(
            IndexNotificationManager.shouldDispatchUpdate(
                lastDomainId = IndexProgressBus.DOMAIN_FILES,
                lastPercent = 55,
                lastPostedAtMs = 1_000L,
                current = files100,
                nowMs = 1_050L,
            ),
        )
    }
}

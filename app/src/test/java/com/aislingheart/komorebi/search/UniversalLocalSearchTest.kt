/*
 * Copyright (c) 2026 sameerasw.com
 * License: MIT License
 */

package com.aislingheart.komorebi.search

import com.aislingheart.komorebi.assistant.AssistantTask
import com.aislingheart.komorebi.assistant.MemoryEntry
import com.aislingheart.komorebi.launcher.ClipboardEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class UniversalLocalSearchTest {

    private fun localTimestamp(
        year: Int,
        month: Int,
        day: Int,
        hourOfDay: Int,
        minute: Int,
    ): Long = Calendar.getInstance().apply {
        set(Calendar.YEAR, year)
        set(Calendar.MONTH, month)
        set(Calendar.DAY_OF_MONTH, day)
        set(Calendar.HOUR_OF_DAY, hourOfDay)
        set(Calendar.MINUTE, minute)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    @Test
    fun `formatDueLabel returns null for missing or non-positive due dates`() {
        val now = localTimestamp(2026, Calendar.MAY, 13, 10, 0)
        assertNull(UniversalLocalSearch.formatDueLabel(null, now))
        assertNull(UniversalLocalSearch.formatDueLabel(0L, now))
        assertNull(UniversalLocalSearch.formatDueLabel(-5000L, now))
    }

    @Test
    fun `formatDueLabel returns Overdue for past timestamps`() {
        val now = localTimestamp(2026, Calendar.MAY, 13, 10, 0)
        val oneMinuteAgo = now - 60_000L
        val yesterday = localTimestamp(2026, Calendar.MAY, 12, 18, 0)

        assertEquals("Overdue", UniversalLocalSearch.formatDueLabel(oneMinuteAgo, now))
        assertEquals("Overdue", UniversalLocalSearch.formatDueLabel(yesterday, now))
    }

    @Test
    fun `formatDueLabel formats same-day and next-day due timestamps`() {
        val now = localTimestamp(2026, Calendar.MAY, 13, 10, 0)
        val todaySixPm = localTimestamp(2026, Calendar.MAY, 13, 18, 0)
        val tomorrowMidnight = localTimestamp(2026, Calendar.MAY, 14, 0, 0)
        val tomorrowMorning = localTimestamp(2026, Calendar.MAY, 14, 9, 30)

        assertEquals("Due today 6:00 PM", UniversalLocalSearch.formatDueLabel(todaySixPm, now))
        assertEquals("Due tomorrow", UniversalLocalSearch.formatDueLabel(tomorrowMidnight, now))
        assertEquals("Due tomorrow 9:30 AM", UniversalLocalSearch.formatDueLabel(tomorrowMorning, now))
    }

    @Test
    fun `formatDueLabel formats upcoming week and distant dates`() {
        val now = localTimestamp(2026, Calendar.MAY, 13, 10, 0) // Wednesday
        val saturdayAfternoon = localTimestamp(2026, Calendar.MAY, 16, 15, 0)
        val nextMonth = localTimestamp(2026, Calendar.JUNE, 4, 12, 0)
        val nextYear = localTimestamp(2027, Calendar.JANUARY, 10, 12, 0)

        assertEquals("Due Sat 3:00 PM", UniversalLocalSearch.formatDueLabel(saturdayAfternoon, now))
        assertEquals("Due Jun 4", UniversalLocalSearch.formatDueLabel(nextMonth, now))
        assertEquals("Due Jan 10, 2027", UniversalLocalSearch.formatDueLabel(nextYear, now))
    }

    @Test
    fun `UniversalLocalResults isEmpty and totalCount reflect populated sections`() {
        val empty = UniversalLocalResults()
        assertTrue(empty.isEmpty)
        assertEquals(0, empty.totalCount)

        val clipOnly = UniversalLocalResults(
            clipboardHits = listOf(ClipboardEntry(id = "c1", text = "hello", timestamp = 1L)),
        )
        assertFalse(clipOnly.isEmpty)
        assertEquals(1, clipOnly.totalCount)

        val taskOnly = UniversalLocalResults(
            taskHits = listOf(AssistantTask(id = "t1", title = "Buy milk")),
        )
        assertFalse(taskOnly.isEmpty)
        assertEquals(1, taskOnly.totalCount)

        val memoryOnly = UniversalLocalResults(
            memoryHits = listOf(MemoryEntry(key = "coffee", value = "oat latte", kind = "fact", updatedAt = 1L)),
        )
        assertFalse(memoryOnly.isEmpty)
        assertEquals(1, memoryOnly.totalCount)

        val combined = UniversalLocalResults(
            clipboardHits = clipOnly.clipboardHits,
            taskHits = taskOnly.taskHits,
            memoryHits = memoryOnly.memoryHits,
        )
        assertFalse(combined.isEmpty)
        assertEquals(3, combined.totalCount)
    }

    @Test
    fun `isSensitiveMemoryKey detects passwords pins codes and tokens without false positives`() {
        assertTrue(UniversalLocalSearch.isSensitiveMemoryKey("wifi password"))
        assertTrue(UniversalLocalSearch.isSensitiveMemoryKey("wifiPassword"))
        assertTrue(UniversalLocalSearch.isSensitiveMemoryKey("ATM PIN"))
        assertTrue(UniversalLocalSearch.isSensitiveMemoryKey("bank_pin"))
        assertTrue(UniversalLocalSearch.isSensitiveMemoryKey("door code"))
        assertTrue(UniversalLocalSearch.isSensitiveMemoryKey("gateCode"))
        assertTrue(UniversalLocalSearch.isSensitiveMemoryKey("github token"))
        assertTrue(UniversalLocalSearch.isSensitiveMemoryKey("openai_api_key"))
        assertTrue(UniversalLocalSearch.isSensitiveMemoryKey("2FA secret"))

        assertFalse(UniversalLocalSearch.isSensitiveMemoryKey(""))
        assertFalse(UniversalLocalSearch.isSensitiveMemoryKey("favorite coffee"))
        assertFalse(UniversalLocalSearch.isSensitiveMemoryKey("shopping list"))
        assertFalse(UniversalLocalSearch.isSensitiveMemoryKey("opinion on movie"))
        assertFalse(UniversalLocalSearch.isSensitiveMemoryKey("home address"))
        assertFalse(UniversalLocalSearch.isSensitiveMemoryKey("mom birthday"))
    }

    @Test
    fun `maskMemoryValue and formatMemoryPreview hide sensitive values until revealed`() {
        assertEquals("", UniversalLocalSearch.maskMemoryValue("   "))
        assertEquals(UniversalLocalSearch.MASKED_MEMORY_VALUE, UniversalLocalSearch.maskMemoryValue("1234"))
        assertFalse(UniversalLocalSearch.maskMemoryValue("s3cr3t!").contains("s3cr3t"))

        assertEquals(
            UniversalLocalSearch.MASKED_MEMORY_VALUE,
            UniversalLocalSearch.formatMemoryPreview("door code", "4829", revealed = false),
        )
        assertEquals(
            "4829",
            UniversalLocalSearch.formatMemoryPreview("door code", "4829", revealed = true),
        )
        assertEquals(
            "oat milk latte",
            UniversalLocalSearch.formatMemoryPreview("favorite coffee", "oat milk\nlatte", revealed = false),
        )
    }
}

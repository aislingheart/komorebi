/*
 * Copyright (c) 2026 sameerasw.com
 * License: MIT License
 */

package com.aislingheart.komorebi.search

import com.aislingheart.komorebi.assistant.RoutinesEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CustomAliasAndRoutineTest {

    @Test
    fun `normalizeAlias trims lowercases strips punctuation and caps at 12 chars`() {
        assertEquals("bd", CustomAliasRepository.normalizeAlias("  BD  "))
        assertEquals("bedtime1", CustomAliasRepository.normalizeAlias("Bed-Time_1!"))
        assertEquals("abcdefghijkl", CustomAliasRepository.normalizeAlias("ABCDEFGHIJKLMNOP"))
        assertEquals("", CustomAliasRepository.normalizeAlias("   "))
        assertEquals("", CustomAliasRepository.normalizeAlias("!@#\$%^&*()"))
        assertEquals("g", CustomAliasRepository.normalizeAlias("G"))
        assertEquals("ytm2", CustomAliasRepository.normalizeAlias("  y.t.m 2 "))
    }

    @Test
    fun `parseArgs handles bedtime and focus routine steps`() {
        assertEquals(
            mapOf("state" to "on"),
            RoutinesEngine.parseArgs("dnd", "dnd on"),
        )
        assertEquals(
            mapOf("state" to "on"),
            RoutinesEngine.parseArgs("dark_mode", "dark_mode on"),
        )
        assertEquals(
            mapOf("action" to "set", "value" to "15"),
            RoutinesEngine.parseArgs("brightness", "brightness set 15"),
        )
        assertEquals(
            emptyMap<String, String>(),
            RoutinesEngine.parseArgs("media_pause", "media_pause"),
        )
        assertEquals(
            mapOf("duration" to "25m"),
            RoutinesEngine.parseArgs("timer", "timer 25m"),
        )
    }

    @Test
    fun `parseArgs handles toggle volume and digest steps`() {
        assertEquals(
            mapOf("state" to "on"),
            RoutinesEngine.parseArgs("wifi", "wifi on"),
        )
        assertEquals(
            mapOf("state" to "off"),
            RoutinesEngine.parseArgs("bluetooth", "bluetooth off"),
        )
        assertEquals(
            mapOf("state" to "on"),
            RoutinesEngine.parseArgs("battery_saver", "battery_saver on"),
        )
        assertEquals(
            mapOf("action" to "set", "value" to "40"),
            RoutinesEngine.parseArgs("volume", "volume set 40"),
        )
        assertEquals(
            mapOf("action" to "set", "value" to "70", "stream" to "ring"),
            RoutinesEngine.parseArgs("volume", "volume ring set 70"),
        )
        assertEquals(
            emptyMap<String, String>(),
            RoutinesEngine.parseArgs("notification_digest", "notification_digest"),
        )
    }

    @Test
    fun `suggestedStepTemplates provides valid unique curated commands`() {
        val templates = RoutinesEngine.suggestedStepTemplates()
        assertTrue(templates.size >= 10)

        val labels = templates.map { it.first }
        val commands = templates.map { it.second }
        assertTrue(labels.all { it.isNotBlank() })
        assertTrue(commands.all { it.isNotBlank() })
        assertEquals(labels.size, labels.toSet().size)
        assertEquals(commands.size, commands.toSet().size)

        val expectedCommands = setOf(
            "dnd on",
            "dark_mode on",
            "brightness set 15",
            "media_pause",
            "wifi on",
            "bluetooth on",
            "timer 25m",
            "volume set 40",
            "notification_digest",
            "battery_saver on",
        )
        assertTrue(commands.toSet().containsAll(expectedCommands))
    }
}

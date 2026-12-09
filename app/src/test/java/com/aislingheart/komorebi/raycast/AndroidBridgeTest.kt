package com.aislingheart.komorebi.raycast

import android.content.ContentResolver
import android.database.CharArrayBuffer
import android.database.ContentObserver
import android.database.Cursor
import android.database.DataSetObserver
import android.net.Uri
import android.os.Bundle
import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.Base64

class AndroidBridgeTest {

    // -------------------------------------------------------------------------
    // 1. Per-extension & per-authority permission gating
    // -------------------------------------------------------------------------

    @Test
    fun `ANDROID_APP_DATA capability is denied by default and respects overrides`() {
        assertFalse(ExtensionPermissionManager.evaluatePolicy(emptyMap(), ExtensionCapability.ANDROID_APP_DATA))
        assertTrue(
            ExtensionPermissionManager.evaluatePolicy(
                mapOf(ExtensionCapability.ANDROID_APP_DATA to true),
                ExtensionCapability.ANDROID_APP_DATA,
            ),
        )
    }

    @Test
    fun `per-extension and per-authority read-write policy isolates extensions, authorities, and modes`() {
        val appId = "com.aislingheart.komorebi"
        val allowlist = setOf(
            AndroidAuthorityGrant(extensionId = "ext-beeper", authority = "com.beeper.api", write = false),
            AndroidAuthorityGrant(extensionId = "ext-tasker", authority = "net.dinglisch.android.tasker", write = true),
        )
        val capEnabled = mapOf(ExtensionCapability.ANDROID_APP_DATA to true)
        val capDisabled = mapOf(ExtensionCapability.ANDROID_APP_DATA to false)

        // Exact read grant matches (case-insensitive authority normalization)
        assertTrue(
            ExtensionPermissionManager.evaluateAuthorityPolicy(
                extensionId = "ext-beeper",
                capabilityOverrides = capEnabled,
                authorityAllowlist = allowlist,
                authority = "com.beeper.api",
                write = false,
                applicationId = appId,
            ),
        )
        assertTrue(
            ExtensionPermissionManager.evaluateAuthorityPolicy(
                extensionId = "ext-beeper",
                capabilityOverrides = capEnabled,
                authorityAllowlist = allowlist,
                authority = "  COM.BEEPER.API ",
                write = false,
                applicationId = appId,
            ),
        )

        // Read grant does NOT grant write access
        assertFalse(
            ExtensionPermissionManager.evaluateAuthorityPolicy(
                extensionId = "ext-beeper",
                capabilityOverrides = capEnabled,
                authorityAllowlist = allowlist,
                authority = "com.beeper.api",
                write = true,
                applicationId = appId,
            ),
        )

        // Write grant does NOT grant read access
        assertTrue(
            ExtensionPermissionManager.evaluateAuthorityPolicy(
                extensionId = "ext-tasker",
                capabilityOverrides = capEnabled,
                authorityAllowlist = allowlist,
                authority = "net.dinglisch.android.tasker",
                write = true,
                applicationId = appId,
            ),
        )
        assertFalse(
            ExtensionPermissionManager.evaluateAuthorityPolicy(
                extensionId = "ext-tasker",
                capabilityOverrides = capEnabled,
                authorityAllowlist = allowlist,
                authority = "net.dinglisch.android.tasker",
                write = false,
                applicationId = appId,
            ),
        )

        // Different extension is not covered by ext-beeper's grant
        assertFalse(
            ExtensionPermissionManager.evaluateAuthorityPolicy(
                extensionId = "ext-other",
                capabilityOverrides = capEnabled,
                authorityAllowlist = allowlist,
                authority = "com.beeper.api",
                write = false,
                applicationId = appId,
            ),
        )

        // Different authority is not covered by com.beeper.api grant
        assertFalse(
            ExtensionPermissionManager.evaluateAuthorityPolicy(
                extensionId = "ext-beeper",
                capabilityOverrides = capEnabled,
                authorityAllowlist = allowlist,
                authority = "com.android.contacts",
                write = false,
                applicationId = appId,
            ),
        )

        // Disabling the master ANDROID_APP_DATA capability revokes access even when allowlisted
        assertFalse(
            ExtensionPermissionManager.evaluateAuthorityPolicy(
                extensionId = "ext-beeper",
                capabilityOverrides = capDisabled,
                authorityAllowlist = allowlist,
                authority = "com.beeper.api",
                write = false,
                applicationId = appId,
            ),
        )
        assertFalse(
            ExtensionPermissionManager.evaluateAuthorityPolicy(
                extensionId = "ext-beeper",
                capabilityOverrides = emptyMap(),
                authorityAllowlist = allowlist,
                authority = "com.beeper.api",
                write = false,
                applicationId = appId,
            ),
        )
    }

    @Test
    fun `blocks Komorebi internal authorities regardless of allowlist`() {
        val appId = "com.aislingheart.komorebi"
        val internalTargets = listOf(
            "com.aislingheart.komorebi",
            "com.aislingheart.komorebi.fileprovider",
            "com.aislingheart.komorebi.external",
            "com.aislingheart.komorebi.shizuku",
            "  COM.AISLINGHEART.KOMOREBI.EXTERNAL  ",
            "",
            "   ",
        )
        for (target in internalTargets) {
            assertTrue("Expected blocked: '$target'", ExtensionPermissionManager.isBlockedAuthority(target, appId))
            assertFalse(
                "Expected policy denial for blocked target '$target'",
                ExtensionPermissionManager.evaluateAuthorityPolicy(
                    extensionId = "ext-1",
                    capabilityOverrides = mapOf(ExtensionCapability.ANDROID_APP_DATA to true),
                    authorityAllowlist = setOf(AndroidAuthorityGrant("ext-1", target, write = false)),
                    authority = target,
                    write = false,
                    applicationId = appId,
                ),
            )
        }

        // External authorities (including prefix-similar package names without dot) are not blocked
        assertFalse(ExtensionPermissionManager.isBlockedAuthority("com.beeper.api", appId))
        assertFalse(ExtensionPermissionManager.isBlockedAuthority("com.aislingheart.komorebihelper", appId))
    }

    @Test
    fun `authorityPrefKey scopes keys cleanly under extension prefix`() {
        val readKey = ExtensionPermissionManager.authorityPrefKey("beeper-ext", "Com.Beeper.Api", write = false)
        val writeKey = ExtensionPermissionManager.authorityPrefKey("beeper-ext", "com.beeper.api", write = true)
        assertTrue(readKey.startsWith("beeper-ext::"))
        assertTrue(writeKey.startsWith("beeper-ext::"))
        assertTrue(readKey != writeKey)
        assertTrue(readKey.endsWith("::com.beeper.api::read"))
        assertTrue(writeKey.endsWith("::com.beeper.api::write"))
    }

    // -------------------------------------------------------------------------
    // 2. Content URI validation
    // -------------------------------------------------------------------------

    @Test
    fun `extractContentAuthority validates scheme, authority, and rejects userinfo tricks`() {
        assertEquals("com.beeper.api", AndroidBridgeHelper.extractContentAuthority("content://com.beeper.api/chats"))
        assertEquals(
            "com.beeper.api",
            AndroidBridgeHelper.extractContentAuthority("content://com.beeper.api/messages?roomId=!abc:beeper.com&text=hello world"),
        )
        assertEquals("com.beeper.api", AndroidBridgeHelper.extractContentAuthority("CONTENT://com.beeper.api"))
        assertNull(AndroidBridgeHelper.extractContentAuthority(""))
        assertNull(AndroidBridgeHelper.extractContentAuthority("content:///only/path"))
        assertNull(AndroidBridgeHelper.extractContentAuthority("https://com.beeper.api/chats"))
        assertNull(AndroidBridgeHelper.extractContentAuthority("file:///etc/passwd"))
        assertNull(AndroidBridgeHelper.extractContentAuthority("content://0@com.aislingheart.komorebi.external/cmd"))
        assertNull(AndroidBridgeHelper.extractContentAuthority("content://com.beeper api/chats"))
    }

    // -------------------------------------------------------------------------
    // 3. Cursor reading helper edge cases
    // -------------------------------------------------------------------------

    @Test
    fun `readCursor converts null, integer, float, string, and blob columns and always closes cursor`() {
        val blobBytes = byteArrayOf(0x00, 0x01, 0x7F, (-1).toByte(), 0x42)
        val cursor = FakeCursor(
            columns = arrayOf("id", "big_id", "score", "title", "empty_col", "avatar"),
            rows = listOf(
                listOf(
                    Cell.IntVal(7L),
                    Cell.IntVal(9_000_000_000_123L),
                    Cell.FloatVal(3.14159),
                    Cell.StrVal("Alice"),
                    Cell.NullVal,
                    Cell.BlobVal(blobBytes),
                ),
            ),
        )

        val result = AndroidBridgeHelper.readCursor(cursor)
        assertTrue("Cursor must be closed after readCursor", cursor.isClosed)
        assertEquals(listOf("id", "big_id", "score", "title", "empty_col", "avatar"), result.columns)
        assertEquals(1, result.rows.size)

        val row = result.rows[0]
        assertEquals(7L, row["id"])
        assertEquals(9_000_000_000_123L, row["big_id"])
        assertEquals(3.14159, row["score"] as Double, 1e-9)
        assertEquals("Alice", row["title"])
        assertTrue("Row map must contain explicit null key", row.containsKey("empty_col"))
        assertNull(row["empty_col"])
        assertEquals(Base64.getEncoder().encodeToString(blobBytes), row["avatar"])

        // Verify JSON serialization keeps explicit null field and omits error
        val json = JsonParser.parseString(AndroidBridgeHelper.toJsonQueryResponse(result)).asJsonObject
        assertFalse(json.has("error"))
        val jsonRow = json.getAsJsonArray("rows")[0].asJsonObject
        assertTrue(jsonRow.has("empty_col"))
        assertTrue(jsonRow.get("empty_col").isJsonNull)
        assertEquals("Alice", jsonRow.get("title").asString)
    }

    @Test
    fun `readCursor enforces maxRows limits, default cap, and null cursor safety`() {
        val nullResult = AndroidBridgeHelper.readCursor(null)
        assertTrue(nullResult.rows.isEmpty())
        assertTrue(nullResult.columns.isEmpty())

        // Explicit maxRows cap
        val fiveRowCursor = FakeCursor(
            columns = arrayOf("idx"),
            rows = (1..5).map { listOf(Cell.IntVal(it.toLong())) },
        )
        val limited = AndroidBridgeHelper.readCursor(fiveRowCursor, maxRows = 2)
        assertTrue(fiveRowCursor.isClosed)
        assertEquals(2, limited.rows.size)
        assertEquals(1L, limited.rows[0]["idx"])
        assertEquals(2L, limited.rows[1]["idx"])

        // Zero or negative maxRows yields 0 rows while still returning columns & closing cursor
        val zeroCursor = FakeCursor(
            columns = arrayOf("idx"),
            rows = listOf(listOf(Cell.IntVal(1L))),
        )
        val zeroResult = AndroidBridgeHelper.readCursor(zeroCursor, maxRows = 0)
        assertTrue(zeroCursor.isClosed)
        assertEquals(listOf("idx"), zeroResult.columns)
        assertTrue(zeroResult.rows.isEmpty())

        // Default cap (500 rows) prevents unbounded reads
        val largeCursor = FakeCursor(
            columns = arrayOf("idx"),
            rows = (1..600).map { listOf(Cell.IntVal(it.toLong())) },
        )
        val defaultCapped = AndroidBridgeHelper.readCursor(largeCursor)
        assertTrue(largeCursor.isClosed)
        assertEquals(AndroidBridgeHelper.DEFAULT_MAX_ROWS, defaultCapped.rows.size)
    }

    @Test
    fun `readCursor still closes cursor if reading a column throws`() {
        val throwingCursor = FakeCursor(
            columns = arrayOf("boom"),
            rows = listOf(listOf(Cell.ThrowingVal)),
        )
        try {
            AndroidBridgeHelper.readCursor(throwingCursor)
            fail("Expected exception from throwing column")
        } catch (expected: IllegalStateException) {
            assertEquals("Simulated cursor failure", expected.message)
        }
        assertTrue("Cursor must still be closed on exception", throwingCursor.isClosed)
    }

    // -------------------------------------------------------------------------
    // 4. ContentValues & Intent extras helper conversion edge cases
    // -------------------------------------------------------------------------

    @Test
    fun `parseContentValuesMap handles null input, primitives, nulls, and nested json`() {
        // null input stays null (required by Beeper's insert(uri, null))
        assertNull(AndroidBridgeHelper.parseContentValuesMap(null))

        val obj = JsonParser.parseString(
            """
            {
              "text": "Hello Beeper",
              "count": 42,
              "timestamp": 1733749200123,
              "ratio": 0.75,
              "archived": true,
              "optional": null,
              "meta": {"nested": 1}
            }
            """.trimIndent(),
        ).asJsonObject

        val parsed = AndroidBridgeHelper.parseContentValuesMap(obj)
        assertNotNull(parsed)
        assertEquals(TypedContentValue.StringValue("Hello Beeper"), parsed!!["text"])
        assertEquals(TypedContentValue.IntValue(42), parsed["count"])
        assertEquals(TypedContentValue.LongValue(1733749200123L), parsed["timestamp"])
        assertEquals(TypedContentValue.DoubleValue(0.75), parsed["ratio"])
        assertEquals(TypedContentValue.BoolValue(true), parsed["archived"])
        assertEquals(TypedContentValue.NullValue, parsed["optional"])
        assertEquals(TypedContentValue.StringValue("""{"nested":1}"""), parsed["meta"])
    }

    @Test
    fun `parseIntentExtras converts typed extras and skips null values`() {
        val obj = JsonParser.parseString(
            """
            {
              "flag": false,
              "small": 7,
              "big": 5000000000,
              "pi": 3.14,
              "msg": "ping",
              "tags": ["a", "b"],
              "ignored": null
            }
            """.trimIndent(),
        ).asJsonObject

        val extras = AndroidBridgeHelper.parseIntentExtras(obj)
        assertEquals(TypedIntentExtra.BoolExtra(false), extras["flag"])
        assertEquals(TypedIntentExtra.IntExtra(7), extras["small"])
        assertEquals(TypedIntentExtra.LongExtra(5_000_000_000L), extras["big"])
        assertEquals(TypedIntentExtra.DoubleExtra(3.14), extras["pi"])
        assertEquals(TypedIntentExtra.StringExtra("ping"), extras["msg"])
        assertEquals(TypedIntentExtra.StringArrayExtra(listOf("a", "b")), extras["tags"])
        assertFalse(extras.containsKey("ignored"))
    }

    @Test
    fun `response json helpers serialize nullable uri cleanly`() {
        val nullInsert = JsonParser.parseString(AndroidBridgeHelper.toJsonInsertResponse(uri = null)).asJsonObject
        assertTrue(nullInsert.has("uri"))
        assertTrue(nullInsert.get("uri").isJsonNull)
        assertFalse(nullInsert.has("error"))

        val errInsert = JsonParser.parseString(
            AndroidBridgeHelper.toJsonInsertResponse(uri = null, error = "Denied"),
        ).asJsonObject
        assertTrue(errInsert.get("uri").isJsonNull)
        assertEquals("Denied", errInsert.get("error").asString)
    }

    // -------------------------------------------------------------------------
    // Minimal fake Cursor for pure-JVM unit testing
    // -------------------------------------------------------------------------

    private sealed class Cell {
        data object NullVal : Cell()
        data class IntVal(val v: Long) : Cell()
        data class FloatVal(val v: Double) : Cell()
        data class StrVal(val v: String) : Cell()
        data class BlobVal(val v: ByteArray) : Cell()
        data object ThrowingVal : Cell()
    }

    private class FakeCursor(
        private val columns: Array<String>,
        private val rows: List<List<Cell>>,
    ) : Cursor {
        private var pos = -1
        private var closed = false

        override fun getCount(): Int = rows.size
        override fun getPosition(): Int = pos
        override fun move(offset: Int): Boolean = moveToPosition(pos + offset)
        override fun moveToPosition(position: Int): Boolean {
            if (position < -1 || position > rows.size) return false
            pos = position
            return pos in rows.indices
        }

        override fun moveToFirst(): Boolean = moveToPosition(0)
        override fun moveToLast(): Boolean = moveToPosition(rows.size - 1)
        override fun moveToNext(): Boolean = moveToPosition(pos + 1)
        override fun moveToPrevious(): Boolean = moveToPosition(pos - 1)
        override fun isFirst(): Boolean = pos == 0 && rows.isNotEmpty()
        override fun isLast(): Boolean = pos == rows.size - 1 && rows.isNotEmpty()
        override fun isBeforeFirst(): Boolean = pos < 0
        override fun isAfterLast(): Boolean = pos >= rows.size
        override fun getColumnIndex(columnName: String?): Int = columns.indexOf(columnName)
        override fun getColumnIndexOrThrow(columnName: String?): Int =
            getColumnIndex(columnName).also { if (it < 0) throw IllegalArgumentException("No column $columnName") }

        override fun getColumnName(columnIndex: Int): String = columns[columnIndex]
        override fun getColumnNames(): Array<String> = columns
        override fun getColumnCount(): Int = columns.size

        private fun cell(columnIndex: Int): Cell = rows[pos][columnIndex]

        override fun getType(columnIndex: Int): Int = when (cell(columnIndex)) {
            Cell.NullVal -> Cursor.FIELD_TYPE_NULL
            is Cell.IntVal -> Cursor.FIELD_TYPE_INTEGER
            is Cell.FloatVal -> Cursor.FIELD_TYPE_FLOAT
            is Cell.StrVal -> Cursor.FIELD_TYPE_STRING
            is Cell.BlobVal -> Cursor.FIELD_TYPE_BLOB
            Cell.ThrowingVal -> Cursor.FIELD_TYPE_STRING
        }

        override fun getBlob(columnIndex: Int): ByteArray = (cell(columnIndex) as Cell.BlobVal).v
        override fun getString(columnIndex: Int): String = when (val c = cell(columnIndex)) {
            is Cell.StrVal -> c.v
            Cell.ThrowingVal -> throw IllegalStateException("Simulated cursor failure")
            else -> c.toString()
        }

        override fun getShort(columnIndex: Int): Short = (cell(columnIndex) as Cell.IntVal).v.toShort()
        override fun getInt(columnIndex: Int): Int = (cell(columnIndex) as Cell.IntVal).v.toInt()
        override fun getLong(columnIndex: Int): Long = (cell(columnIndex) as Cell.IntVal).v
        override fun getFloat(columnIndex: Int): Float = (cell(columnIndex) as Cell.FloatVal).v.toFloat()
        override fun getDouble(columnIndex: Int): Double = (cell(columnIndex) as Cell.FloatVal).v
        override fun isNull(columnIndex: Int): Boolean = cell(columnIndex) === Cell.NullVal
        override fun copyStringToBuffer(columnIndex: Int, buffer: CharArrayBuffer?) = Unit
        @Deprecated("Deprecated in Cursor")
        override fun deactivate() = Unit
        @Deprecated("Deprecated in Cursor")
        override fun requery(): Boolean = false
        override fun close() { closed = true }
        override fun isClosed(): Boolean = closed
        override fun registerContentObserver(observer: ContentObserver?) = Unit
        override fun unregisterContentObserver(observer: ContentObserver?) = Unit
        override fun registerDataSetObserver(observer: DataSetObserver?) = Unit
        override fun unregisterDataSetObserver(observer: DataSetObserver?) = Unit
        override fun setNotificationUri(cr: ContentResolver?, uri: Uri?) = Unit
        override fun getNotificationUri(): Uri? = null
        override fun getWantsAllOnMoveCalls(): Boolean = false
        override fun setExtras(extras: Bundle?) = Unit
        override fun getExtras(): Bundle = Bundle.EMPTY
        override fun respond(extras: Bundle?): Bundle = Bundle.EMPTY
    }
}

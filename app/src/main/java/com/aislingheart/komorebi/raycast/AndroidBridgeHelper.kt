package com.aislingheart.komorebi.raycast

import android.content.ContentValues
import android.content.Intent
import android.database.Cursor
import com.google.gson.GsonBuilder
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import java.util.Base64

internal data class CursorQueryResult(
    val rows: List<Map<String, Any?>>,
    val columns: List<String>,
)

internal sealed class TypedContentValue {
    data object NullValue : TypedContentValue()
    data class BoolValue(val value: Boolean) : TypedContentValue()
    data class IntValue(val value: Int) : TypedContentValue()
    data class LongValue(val value: Long) : TypedContentValue()
    data class DoubleValue(val value: Double) : TypedContentValue()
    data class StringValue(val value: String) : TypedContentValue()
}

internal sealed class TypedIntentExtra {
    data class BoolExtra(val value: Boolean) : TypedIntentExtra()
    data class IntExtra(val value: Int) : TypedIntentExtra()
    data class LongExtra(val value: Long) : TypedIntentExtra()
    data class DoubleExtra(val value: Double) : TypedIntentExtra()
    data class StringExtra(val value: String) : TypedIntentExtra()
    data class StringArrayExtra(val value: List<String>) : TypedIntentExtra()
}

internal object AndroidBridgeHelper {
    const val DEFAULT_MAX_ROWS = 500
    const val MAX_ALLOWED_ROWS = 5_000

    private val nullSerializingGson = GsonBuilder().serializeNulls().create()

    /**
     * Validates a `content://` URI and extracts its authority.
     * Rejects non-content schemes, empty authorities, whitespace, and userinfo (`@`) segments.
     */
    fun extractContentAuthority(rawUri: String): String? {
        val trimmed = rawUri.trim()
        if (!trimmed.startsWith("content://", ignoreCase = true)) return null
        val rest = trimmed.substring("content://".length)
        val endIdx = rest.indexOfAny(charArrayOf('/', '?', '#'))
        val authority = (if (endIdx >= 0) rest.substring(0, endIdx) else rest).trim()
        if (authority.isEmpty()) return null
        if (authority.any { it.isWhitespace() } || authority.contains('@')) return null
        return authority
    }

    /**
     * Dynamically reads rows and column names from an Android [Cursor], capping at [maxRows]
     * and always closing the cursor via `.use {}`.
     */
    fun readCursor(
        cursor: Cursor?,
        maxRows: Int = DEFAULT_MAX_ROWS,
    ): CursorQueryResult {
        if (cursor == null) {
            return CursorQueryResult(rows = emptyList(), columns = emptyList())
        }
        val effectiveLimit = maxRows.coerceIn(0, MAX_ALLOWED_ROWS)
        return cursor.use { c ->
            val columns = c.columnNames?.toList().orEmpty()
            val rows = ArrayList<Map<String, Any?>>()
            while (rows.size < effectiveLimit && c.moveToNext()) {
                val row = LinkedHashMap<String, Any?>(columns.size)
                for (i in columns.indices) {
                    val colName = columns[i]
                    val value: Any? = when (c.getType(i)) {
                        Cursor.FIELD_TYPE_NULL -> null
                        Cursor.FIELD_TYPE_INTEGER -> c.getLong(i)
                        Cursor.FIELD_TYPE_FLOAT -> c.getDouble(i)
                        Cursor.FIELD_TYPE_STRING -> c.getString(i)
                        Cursor.FIELD_TYPE_BLOB -> c.getBlob(i)?.let { bytes ->
                            Base64.getEncoder().encodeToString(bytes)
                        }
                        else -> runCatching { c.getString(i) }.getOrNull()
                    }
                    row[colName] = value
                }
                rows.add(row)
            }
            CursorQueryResult(rows = rows, columns = columns)
        }
    }

    fun toJsonQueryResponse(result: CursorQueryResult): String {
        val root = JsonObject()
        val rowsArr = JsonArray()
        for (row in result.rows) {
            val rowObj = JsonObject()
            for ((k, v) in row) {
                when (v) {
                    null -> rowObj.add(k, JsonNull.INSTANCE)
                    is Boolean -> rowObj.addProperty(k, v)
                    is Number -> rowObj.addProperty(k, v)
                    is String -> rowObj.addProperty(k, v)
                    else -> rowObj.addProperty(k, v.toString())
                }
            }
            rowsArr.add(rowObj)
        }
        val colsArr = JsonArray()
        for (col in result.columns) {
            colsArr.add(col)
        }
        root.add("rows", rowsArr)
        root.add("columns", colsArr)
        return nullSerializingGson.toJson(root)
    }

    fun toJsonQueryErrorResponse(error: String): String {
        val root = JsonObject()
        root.add("rows", JsonArray())
        root.add("columns", JsonArray())
        root.addProperty("error", error)
        return nullSerializingGson.toJson(root)
    }

    fun toJsonInsertResponse(uri: String?, error: String? = null): String {
        val root = JsonObject()
        if (uri != null) {
            root.addProperty("uri", uri)
        } else {
            root.add("uri", JsonNull.INSTANCE)
        }
        if (error != null) {
            root.addProperty("error", error)
        }
        return nullSerializingGson.toJson(root)
    }

    fun toJsonCountResponse(count: Int, error: String? = null): String {
        val root = JsonObject()
        root.addProperty("count", count)
        if (error != null) {
            root.addProperty("error", error)
        }
        return nullSerializingGson.toJson(root)
    }

    fun toJsonOkResponse(ok: Boolean, error: String? = null): String {
        val root = JsonObject()
        root.addProperty("ok", ok)
        if (error != null) {
            root.addProperty("error", error)
        }
        return nullSerializingGson.toJson(root)
    }

    /**
     * Converts a plain JS JSON object into typed entries suitable for [ContentValues].
     * Returns `null` when [valuesObj] is `null` (required for providers like Beeper that expect
     * `insert(uri, null)` with query parameters).
     */
    fun parseContentValuesMap(valuesObj: JsonObject?): Map<String, TypedContentValue>? {
        if (valuesObj == null) return null
        val out = LinkedHashMap<String, TypedContentValue>()
        for ((key, element) in valuesObj.entrySet()) {
            out[key] = parseTypedContentValue(element)
        }
        return out
    }

    private fun parseTypedContentValue(element: JsonElement?): TypedContentValue {
        if (element == null || element.isJsonNull) return TypedContentValue.NullValue
        if (element.isJsonPrimitive) {
            val prim = element.asJsonPrimitive
            return when {
                prim.isBoolean -> TypedContentValue.BoolValue(prim.asBoolean)
                prim.isNumber -> parseNumberContentValue(prim)
                else -> TypedContentValue.StringValue(prim.asString)
            }
        }
        return TypedContentValue.StringValue(element.toString())
    }

    private fun parseNumberContentValue(prim: JsonPrimitive): TypedContentValue {
        val raw = prim.asString
        if (!raw.contains('.') && !raw.contains('e', ignoreCase = true)) {
            val asLong = raw.toLongOrNull()
            if (asLong != null) {
                return if (asLong in Int.MIN_VALUE..Int.MAX_VALUE) {
                    TypedContentValue.IntValue(asLong.toInt())
                } else {
                    TypedContentValue.LongValue(asLong)
                }
            }
        }
        return TypedContentValue.DoubleValue(prim.asDouble)
    }

    fun toContentValues(valuesObj: JsonObject?): ContentValues? {
        val entries = parseContentValuesMap(valuesObj) ?: return null
        return ContentValues(entries.size).apply {
            for ((key, typed) in entries) {
                when (typed) {
                    TypedContentValue.NullValue -> putNull(key)
                    is TypedContentValue.BoolValue -> put(key, typed.value)
                    is TypedContentValue.IntValue -> put(key, typed.value)
                    is TypedContentValue.LongValue -> put(key, typed.value)
                    is TypedContentValue.DoubleValue -> put(key, typed.value)
                    is TypedContentValue.StringValue -> put(key, typed.value)
                }
            }
        }
    }

    /**
     * Converts a plain JS JSON object into typed [Intent] extra values (Boolean, Int, Long,
     * Double, String, or String array). Null entries are ignored.
     */
    fun parseIntentExtras(extrasObj: JsonObject?): Map<String, TypedIntentExtra> {
        if (extrasObj == null) return emptyMap()
        val out = LinkedHashMap<String, TypedIntentExtra>()
        for ((key, element) in extrasObj.entrySet()) {
            if (element == null || element.isJsonNull) continue
            when {
                element.isJsonPrimitive -> {
                    val prim = element.asJsonPrimitive
                    out[key] = when {
                        prim.isBoolean -> TypedIntentExtra.BoolExtra(prim.asBoolean)
                        prim.isNumber -> parseNumberExtra(prim)
                        else -> TypedIntentExtra.StringExtra(prim.asString)
                    }
                }
                element.isJsonArray -> {
                    val arr = element.asJsonArray
                    val allStrings = arr.all { it.isJsonPrimitive && it.asJsonPrimitive.isString }
                    if (allStrings) {
                        out[key] = TypedIntentExtra.StringArrayExtra(arr.map { it.asString })
                    } else {
                        out[key] = TypedIntentExtra.StringExtra(arr.toString())
                    }
                }
                else -> out[key] = TypedIntentExtra.StringExtra(element.toString())
            }
        }
        return out
    }

    private fun parseNumberExtra(prim: JsonPrimitive): TypedIntentExtra {
        val raw = prim.asString
        if (!raw.contains('.') && !raw.contains('e', ignoreCase = true)) {
            val asLong = raw.toLongOrNull()
            if (asLong != null) {
                return if (asLong in Int.MIN_VALUE..Int.MAX_VALUE) {
                    TypedIntentExtra.IntExtra(asLong.toInt())
                } else {
                    TypedIntentExtra.LongExtra(asLong)
                }
            }
        }
        return TypedIntentExtra.DoubleExtra(prim.asDouble)
    }

    fun applyIntentExtras(intent: Intent, extrasObj: JsonObject?) {
        for ((key, extra) in parseIntentExtras(extrasObj)) {
            when (extra) {
                is TypedIntentExtra.BoolExtra -> intent.putExtra(key, extra.value)
                is TypedIntentExtra.IntExtra -> intent.putExtra(key, extra.value)
                is TypedIntentExtra.LongExtra -> intent.putExtra(key, extra.value)
                is TypedIntentExtra.DoubleExtra -> intent.putExtra(key, extra.value)
                is TypedIntentExtra.StringExtra -> intent.putExtra(key, extra.value)
                is TypedIntentExtra.StringArrayExtra -> intent.putExtra(key, extra.value.toTypedArray())
            }
        }
    }

    fun parseStringList(arr: JsonArray?): List<String>? {
        if (arr == null) return null
        return arr.mapNotNull { el ->
            if (el == null || el.isJsonNull) null else el.asString
        }
    }
}

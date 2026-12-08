/*
 * Copyright (c) 2026 sameerasw.com
 * License: MIT License
 *
 * Feature Module: Search Utilities
 * File: FuzzySearchUtil.kt
 * Description: Unified fuzzy, acronym, subsequence, and typo-tolerant matching & scoring utility.
 */

package com.aislingheart.komorebi.utils

import java.util.Locale
import kotlin.math.abs
import kotlin.math.min

object FuzzySearchUtil {

    private const val MAX_CACHED_DP_SIZE = 4096

    private val dpBufferLocal = object : ThreadLocal<IntArray>() {
        override fun initialValue(): IntArray = IntArray(256)
    }

    @Volatile
    private var typoToleranceEnabled = true

    fun setTypoToleranceEnabled(enabled: Boolean) {
        typoToleranceEnabled = enabled
    }

    /**
     * Returns a relevance score > 0 if [query] matches [target], or 0 if it does not match.
     * Higher scores represent stronger matches (max 1000 for exact match).
     */
    fun score(query: String, target: String): Int {
        val rawQ = query.trim()
        val rawT = target.trim()
        if (rawQ.isEmpty() || rawT.isEmpty()) return 0

        val q = rawQ.lowercase(Locale.ROOT)
        val t = rawT.lowercase(Locale.ROOT)

        if (t == q) return 1000
        if (t.startsWith(q)) {
            return (920 - (t.length - q.length).coerceAtMost(40)).coerceAtLeast(880)
        }

        if (hasWhitespace(q)) {
            val tokens = splitWhitespace(q)
            if (tokens.size > 1) {
                val words = extractWords(rawT)
                val initials = extractInitials(rawT)
                return scoreMultiTokenPrecomputed(q, tokens, t, rawT, words, initials)
            }
        }

        return scoreSingle(q, t, rawT)
    }

    /**
     * Fast-path scoring against pre-normalized target metadata (lowercase name, extracted words, initials).
     * Avoids repeated lowercasing, word tokenization, and initials extraction in hot search loops.
     */
    fun scorePrecomputed(
        queryLower: String,
        targetLower: String,
        targetRaw: String,
        words: List<String>,
        initials: String,
    ): Int {
        val q = queryLower.trim()
        if (q.isEmpty() || targetLower.isEmpty()) return 0

        if (targetLower == q) return 1000
        if (targetLower.startsWith(q)) {
            return (920 - (targetLower.length - q.length).coerceAtMost(40)).coerceAtLeast(880)
        }

        if (hasWhitespace(q)) {
            val tokens = splitWhitespace(q)
            if (tokens.size > 1) {
                return scoreMultiTokenPrecomputed(q, tokens, targetLower, targetRaw, words, initials)
            }
        }

        return scoreSinglePrecomputed(q, targetLower, targetRaw, words, initials)
    }

    /**
     * Scores [query] across primary, secondary (aliases/keywords), and tertiary (description/category/path) fields.
     */
    fun scoreFields(
        query: String,
        primary: String,
        secondary: List<String> = emptyList(),
        tertiary: List<String> = emptyList(),
    ): Int {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return 0

        val primaryScore = score(trimmed, primary)
        var bestSecondary = 0
        for (i in secondary.indices) {
            val field = secondary[i]
            if (field.isBlank()) continue
            val s = (score(trimmed, field) * 0.88f).toInt()
            if (s > bestSecondary) bestSecondary = s
        }
        var bestTertiary = 0
        for (i in tertiary.indices) {
            val field = tertiary[i]
            if (field.isBlank()) continue
            val s = (score(trimmed, field) * 0.65f).toInt()
            if (s > bestTertiary) bestTertiary = s
        }

        val best = maxOf(primaryScore, bestSecondary, bestTertiary)
        if (best <= 0) return 0

        val bonus = if (primaryScore > 0 && (bestSecondary > 0 || bestTertiary > 0)) 15 else 0
        return (best + bonus).coerceAtMost(1000)
    }

    private fun scoreMultiTokenPrecomputed(
        q: String,
        tokens: List<String>,
        t: String,
        rawT: String,
        words: List<String>,
        initials: String,
    ): Int {
        val wholeScore = scoreSinglePrecomputed(q, t, rawT, words, initials)
        var totalTokenScore = 0
        var allMatched = true
        for (i in tokens.indices) {
            val s = scoreSinglePrecomputed(tokens[i], t, rawT, words, initials)
            if (s <= 0) {
                allMatched = false
                break
            }
            totalTokenScore += s
        }
        if (allMatched) {
            val avg = (totalTokenScore / tokens.size) + 30
            return maxOf(wholeScore, avg.coerceAtMost(875))
        }
        return wholeScore
    }

    private fun scoreSingle(q: String, t: String, rawT: String): Int {
        if (t == q) return 1000
        if (t.startsWith(q)) {
            return (920 - (t.length - q.length).coerceAtMost(40)).coerceAtLeast(880)
        }

        val words = extractWords(rawT)
        val initials = if (q.length >= 2) extractInitials(rawT) else ""
        return scoreSinglePrecomputed(q, t, rawT, words, initials)
    }

    private fun scoreSinglePrecomputed(
        q: String,
        t: String,
        rawT: String,
        words: List<String>,
        initials: String,
    ): Int {
        if (t == q) return 1000
        if (t.startsWith(q)) {
            return (920 - (t.length - q.length).coerceAtMost(40)).coerceAtLeast(880)
        }

        // 1. Word-start match (e.g. "mus" in "YouTube Music", "set" in "App Settings")
        var bestWordPrefix = 0
        for (idx in words.indices) {
            val word = words[idx]
            if (word.startsWith(q)) {
                val candidate = (850 - (idx * 12).coerceAtMost(60) - (word.length - q.length).coerceAtMost(30))
                    .coerceAtLeast(760)
                if (candidate > bestWordPrefix) bestWordPrefix = candidate
            }
        }
        if (bestWordPrefix > 0) return bestWordPrefix

        // 2. Acronym / camelCase initials match (e.g. "ytm" -> "YouTube Music", "gm" -> "Google Maps")
        if (q.length >= 2 && initials.isNotEmpty()) {
            if (initials == q) return 835
            if (initials.startsWith(q)) return 810
            if (isSubsequence(q, initials)) return 755
        }

        // 3. Contiguous substring match
        val subIdx = t.indexOf(q)
        if (subIdx >= 0) {
            return (720 - subIdx.coerceAtMost(90)).coerceAtLeast(630)
        }

        // 4. Ordered character subsequence (fzf-style, e.g. "spotfy" -> "Spotify", "clpb" -> "Clipboard")
        if (q.length >= 2) {
            val subseqScore = scoreSubsequence(q, t, rawT)
            if (subseqScore > 0) return subseqScore
        }

        // 5. Typo-tolerant Damerau-Levenshtein edit distance (e.g. "goolge" -> "google", "setings" -> "settings")
        if (typoToleranceEnabled && q.length >= 3) {
            val typoScore = scoreTypoTolerance(q, t, words)
            if (typoScore > 0) return typoScore
        }

        return 0
    }

    fun extractWords(raw: String): List<String> {
        val len = raw.length
        if (len == 0) return emptyList()
        val result = ArrayList<String>(6)
        var i = 0
        while (i < len) {
            while (i < len && isWordSeparator(raw[i])) i++
            if (i >= len) break
            val tokenStart = i
            while (i < len && !isWordSeparator(raw[i])) i++
            val tokenEnd = i

            val lower = raw.substring(tokenStart, tokenEnd).lowercase(Locale.ROOT)
            result.add(lower)

            // Also split camelCase sub-words if present (e.g. "YouTube" -> "you", "tube")
            var subStart = tokenStart
            for (k in (tokenStart + 1) until tokenEnd) {
                if (raw[k].isUpperCase() && raw[k - 1].isLowerCase()) {
                    if (k > subStart) {
                        val sub = raw.substring(subStart, k).lowercase(Locale.ROOT)
                        if (sub != lower) result.add(sub)
                    }
                    subStart = k
                }
            }
            if (subStart > tokenStart && subStart < tokenEnd) {
                val tail = raw.substring(subStart, tokenEnd).lowercase(Locale.ROOT)
                if (tail != lower) result.add(tail)
            }
        }
        return result
    }

    fun extractInitials(raw: String): String {
        val sb = StringBuilder(8)
        var prevWasSep = true
        var prevChar = '\u0000'
        for (i in raw.indices) {
            val ch = raw[i]
            if (!ch.isLetterOrDigit()) {
                prevWasSep = true
                prevChar = ch
                continue
            }
            val isWordStart = prevWasSep || (ch.isUpperCase() && prevChar.isLowerCase())
            if (isWordStart) {
                sb.append(ch.lowercaseChar())
            }
            prevWasSep = false
            prevChar = ch
        }
        return sb.toString()
    }

    private fun isWordSeparator(ch: Char): Boolean =
        ch.isWhitespace() ||
            ch == '-' || ch == '_' || ch == '.' || ch == '/' ||
            ch == ':' || ch == '(' || ch == ')' || ch == '[' || ch == ']' || ch == ','

    private fun hasWhitespace(s: String): Boolean {
        for (i in s.indices) {
            if (s[i].isWhitespace()) return true
        }
        return false
    }

    private fun splitWhitespace(s: String): List<String> {
        val result = ArrayList<String>(4)
        var i = 0
        val len = s.length
        while (i < len) {
            while (i < len && s[i].isWhitespace()) i++
            if (i >= len) break
            val start = i
            while (i < len && !s[i].isWhitespace()) i++
            result.add(s.substring(start, i))
        }
        return result
    }

    private fun isSubsequence(needle: String, haystack: String): Boolean {
        if (needle.length > haystack.length) return false
        var ni = 0
        var hi = 0
        while (ni < needle.length && hi < haystack.length) {
            if (needle[ni] == haystack[hi]) ni++
            hi++
        }
        return ni == needle.length
    }

    private fun scoreSubsequence(q: String, t: String, rawT: String): Int {
        // Greedy forward pass preferring word-start matches when ambiguous
        var qi = 0
        var firstMatch = -1
        var lastMatch = -1
        var prevMatch = -2
        var consecutive = 0
        var wordBoundaryHits = 0
        val rawLen = rawT.length

        for (ti in t.indices) {
            if (qi >= q.length) break
            if (t[ti] == q[qi]) {
                val isBoundary = ti == 0 ||
                    (ti < rawLen && !rawT[ti - 1].isLetterOrDigit()) ||
                    (ti < rawLen && rawT[ti].isUpperCase() && rawT[ti - 1].isLowerCase())
                if (firstMatch == -1) firstMatch = ti
                if (ti == prevMatch + 1) consecutive++
                if (isBoundary) wordBoundaryHits++
                prevMatch = ti
                lastMatch = ti
                qi++
            }
        }

        if (qi < q.length) return 0

        val span = (lastMatch - firstMatch) + 1
        // Reject overly sparse noise unless nearly every matched character lands on a word boundary
        val maxAllowedSpan = q.length * 3 + 3
        if (span > maxAllowedSpan && wordBoundaryHits < q.length - 1) {
            return 0
        }

        // For 2-char queries, require either adjacent chars or both on word boundaries or starting at 0
        if (q.length == 2 && consecutive == 0 && wordBoundaryHits < 2 && firstMatch > 0) {
            return 0
        }

        val compactnessPenalty = (span - q.length) * 14
        val startPenalty = firstMatch.coerceAtMost(20) * 3
        val score = 460 + (consecutive * 28) + (wordBoundaryHits * 24) - compactnessPenalty - startPenalty
        return score.coerceIn(320, 625)
    }

    private fun scoreTypoTolerance(q: String, t: String, words: List<String>): Int {
        val maxDist = if (q.length <= 4) 1 else 2
        var bestScore = 0

        fun evaluateCandidate(cand: String, wordIdx: Int) {
            if (cand.isEmpty()) return
            if (abs(cand.length - q.length) > maxDist) return

            val allowedForPair = when {
                q.length == 3 -> 1
                q.length <= 5 -> if (q[0] == cand[0] && cand.length >= 5) 2 else 1
                else -> maxDist
            }

            // Fast character-overlap prefilter: if fewer than (q.length - allowedForPair) characters
            // of q even appear in cand, edit distance is strictly > allowedForPair.
            if (!hasSufficientCharOverlap(q, cand, allowedForPair)) return

            val dist = damerauLevenshtein(q, cand, allowedForPair)
            if (dist > allowedForPair) return

            // Guard short 3-char queries against noisy unrelated 1-char swaps
            if (q.length == 3 && q[0] != cand[0] && !isAdjacentTransposition(q, cand)) {
                return
            }

            val firstCharBonus = if (q[0] == cand[0]) 45 else 0
            val wordPosBonus = if (wordIdx == 0) 20 else 0
            val score = (410 - (dist * 100) + firstCharBonus + wordPosBonus).coerceIn(200, 460)
            if (score > bestScore) bestScore = score
        }

        evaluateCandidate(t, 0)

        // Check compact form (ignoring spaces/punctuation like "youtubemusic") only if t has separators
        var hasNonAlnum = false
        for (i in t.indices) {
            if (!t[i].isLetterOrDigit()) {
                hasNonAlnum = true
                break
            }
        }
        if (hasNonAlnum) {
            val sb = StringBuilder(t.length)
            for (i in t.indices) {
                val ch = t[i]
                if (ch.isLetterOrDigit()) sb.append(ch)
            }
            if (sb.isNotEmpty() && sb.length != t.length) {
                evaluateCandidate(sb.toString(), 0)
            }
        }

        for (idx in words.indices) {
            evaluateCandidate(words[idx], idx)
        }

        return bestScore
    }

    private fun hasSufficientCharOverlap(q: String, cand: String, maxDist: Int): Boolean {
        val minHits = q.length - maxDist
        if (minHits <= 0) return true

        // Build 128-bit ASCII bitmask for O(|cand|) membership test with zero allocations
        var maskLow = 0L
        var maskHigh = 0L
        for (i in cand.indices) {
            val code = cand[i].code
            if (code < 64) {
                maskLow = maskLow or (1L shl code)
            } else if (code < 128) {
                maskHigh = maskHigh or (1L shl (code - 64))
            }
        }

        var hits = 0
        for (i in q.indices) {
            val ch = q[i]
            val code = ch.code
            val present = when {
                code < 64 -> (maskLow and (1L shl code)) != 0L
                code < 128 -> (maskHigh and (1L shl (code - 64))) != 0L
                else -> cand.indexOf(ch) >= 0
            }
            if (present) {
                hits++
                if (hits >= minHits) return true
            }
        }
        return false
    }

    private fun isAdjacentTransposition(a: String, b: String): Boolean {
        if (a.length != b.length) return false
        var diffIdx = -1
        for (i in a.indices) {
            if (a[i] != b[i]) {
                if (diffIdx == -1) {
                    diffIdx = i
                } else {
                    return i == diffIdx + 1 && a[diffIdx] == b[i] && a[i] == b[diffIdx] &&
                        a.regionMatches(i + 1, b, i + 1, a.length - (i + 1))
                }
            }
        }
        return false
    }

    private fun damerauLevenshtein(a: String, b: String, maxDist: Int): Int {
        val n = a.length
        val m = b.length
        if (abs(n - m) > maxDist) return maxDist + 1

        val stride = m + 1
        val needed = (n + 1) * stride
        var dp = dpBufferLocal.get() ?: IntArray(256)
        if (dp.size < needed) {
            dp = IntArray(needed)
            if (needed <= MAX_CACHED_DP_SIZE) {
                dpBufferLocal.set(dp)
            }
        }

        for (i in 0..n) dp[i * stride] = i
        for (j in 0..m) dp[j] = j

        for (i in 1..n) {
            var rowMin = Int.MAX_VALUE
            val rowOffset = i * stride
            val prevRowOffset = (i - 1) * stride
            val prev2RowOffset = (i - 2) * stride
            val ai = a[i - 1]
            for (j in 1..m) {
                val bj = b[j - 1]
                val cost = if (ai == bj) 0 else 1
                var v = min(
                    min(dp[prevRowOffset + j] + 1, dp[rowOffset + j - 1] + 1),
                    dp[prevRowOffset + j - 1] + cost,
                )
                if (i > 1 && j > 1 && ai == b[j - 2] && a[i - 2] == bj) {
                    v = min(v, dp[prev2RowOffset + j - 2] + cost)
                }
                dp[rowOffset + j] = v
                if (v < rowMin) rowMin = v
            }
            // Note: do not early-abort rowMin blindly across transpositions without +1 margin,
            // only abort if strictly > maxDist + 1
            if (rowMin > maxDist + 1) return maxDist + 1
        }
        return dp[n * stride + m]
    }
}

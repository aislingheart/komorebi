/*
 * Copyright (c) 2026 sameerasw.com
 * License: MIT License
 *
 * Feature Module: Search Engine
 * File: ScreenEntityExtractor.kt
 * Description: Fast, deterministic extractor of high-signal actionable entities from on-screen context.
 */

package com.aislingheart.komorebi.search

import com.aislingheart.komorebi.assistant.ScreenContext
import java.util.Locale

enum class SmartChipKind {
    OTP_CODE,
    URL,
    PHONE,
    EMAIL,
    ADDRESS,
    DATE_TIME,
    TRACKING_OR_FLIGHT,
}

data class ScreenSmartChip(
    val id: String,
    val kind: SmartChipKind,
    val label: String,
    val value: String,
    val actionLabel: String,
)

object ScreenEntityExtractor {

    private const val MAX_CHIPS = 4
    private const val MAX_INPUT_CHARS = 8_000

    private data class ExtractedCandidate(
        val chip: ScreenSmartChip,
        val normalizedKey: String,
        val priority: Int,
        val order: Int,
    )

    private val EMAIL_REGEX = Regex(
        """\b[A-Za-z0-9._%+-]+@[A-Za-z0-9-]+(?:\.[A-Za-z0-9-]+)+\b""",
    )

    private val FULL_URL_REGEX = Regex(
        """https?://[^\s<>()\[\]{}"']+""",
        RegexOption.IGNORE_CASE,
    )

    private val WWW_URL_REGEX = Regex(
        """(?<![A-Za-z0-9@._/-])\bwww\.[A-Za-z0-9-]+(?:\.[A-Za-z0-9-]+)+(?:/[^\s<>()\[\]{}"']*)?""",
        RegexOption.IGNORE_CASE,
    )

    private val DOMAIN_URL_REGEX = Regex(
        """(?<![A-Za-z0-9@._/-])\b(?:[A-Za-z0-9-]+\.)+(?:com|org|net|io|dev|app|co|ai|edu|gov|me|gg|tv|uk|de|jp|fr|ca|au|in|xyz|tech|so|sh|news|info|cloud|design)\b(?:/[^\s<>()\[\]{}"']*)?""",
        RegexOption.IGNORE_CASE,
    )

    private val ISO_DATE_TIME_REGEX = Regex(
        """\b20\d{2}-(?:0[1-9]|1[0-2])-(?:0[1-9]|[12]\d|3[01])[T\s](?:[01]?\d|2[0-3]):[0-5]\d(?::[0-5]\d)?(?:\s?(?:AM|PM))?\b""",
        RegexOption.IGNORE_CASE,
    )

    private val RELATIVE_DATE_TIME_REGEX = Regex(
        """\b(?:Today|Tomorrow|Tonight)(?:,?\s+(?:at\s+)?|\s+at\s+)(?:\d{1,2}:\d{2}(?:\s?(?:AM|PM))?|\d{1,2}\s?(?:AM|PM))\b""",
        RegexOption.IGNORE_CASE,
    )

    private val WEEKDAY_DATE_TIME_REGEX = Regex(
        """\b(?:Mon(?:day)?|Tue(?:s(?:day)?)?|Wed(?:nesday)?|Thu(?:r(?:s(?:day)?)?)?|Fri(?:day)?|Sat(?:urday)?|Sun(?:day)?)(?:,?\s+(?:at\s+)?|\s+at\s+)(?:\d{1,2}:\d{2}(?:\s?(?:AM|PM))?|\d{1,2}\s?(?:AM|PM))\b""",
        RegexOption.IGNORE_CASE,
    )

    private val MONTH_DATE_TIME_REGEX = Regex(
        """\b(?:Jan(?:uary)?|Feb(?:ruary)?|Mar(?:ch)?|Apr(?:il)?|May|Jun(?:e)?|Jul(?:y)?|Aug(?:ust)?|Sep(?:t(?:ember)?)?|Oct(?:ober)?|Nov(?:ember)?|Dec(?:ember)?)\s+\d{1,2}(?:st|nd|rd|th)?(?:,?\s+20\d{2})?(?:,?\s+(?:at\s+)?|\s+at\s+)(?:\d{1,2}:\d{2}(?:\s?(?:AM|PM))?|\d{1,2}\s?(?:AM|PM))\b""",
        RegexOption.IGNORE_CASE,
    )

    private val SLASH_DATE_TIME_REGEX = Regex(
        """\b(?:0?[1-9]|1[0-2])/(?:0?[1-9]|[12]\d|3[01])/20\d{2}(?:,?\s+(?:at\s+)?)(?:\d{1,2}:\d{2}(?:\s?(?:AM|PM))?|\d{1,2}\s?(?:AM|PM))\b""",
        RegexOption.IGNORE_CASE,
    )

    private val STREET_SUFFIX_GROUP =
        "(?:Street|St|Avenue|Ave|Boulevard|Blvd|Road|Rd|Drive|Dr|Lane|Ln|Court|Ct|Way|Place|Pl|Parkway|Pkwy|Terrace|Ter|Circle|Cir|Trail|Trl|Highway|Hwy|Square|Sq|Plaza|Plz|Alley|Aly|Crescent|Cres)"

    private val ADDRESS_REGEX = Regex(
        """\b(\d{1,5}[A-Za-z]?)\s+((?:[NSEW]\.?\s+)?(?:(?:[A-Z][A-Za-z'.-]*|\d+(?:st|nd|rd|th))\s+){1,4}$STREET_SUFFIX_GROUP\.?)(?:,\s*([A-Z][A-Za-z'-]+(?:\s+[A-Z][A-Za-z'-]+){0,2})(?:,\s*([A-Z]{2})(?:\s+(\d{5}(?:-\d{4})?))?)?)?(?=\s|$|[,;.)\]!?"])""",
    )

    private val NON_CITY_WORDS = setOf(
        "today", "tomorrow", "tonight", "monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday",
        "mon", "tue", "tues", "wed", "thu", "thur", "thurs", "fri", "sat", "sun",
    )

    private val NON_STREET_TOKENS = setOf(
        "min", "mins", "minute", "minutes", "hour", "hours", "hr", "hrs",
        "day", "days", "week", "weeks", "month", "months", "year", "years",
        "mile", "miles", "km", "step", "steps", "gb", "mb", "tb", "kb",
        "usd", "eur", "gbp", "the", "my", "our", "your", "this", "that",
    )

    private val PHONE_FORMATTED_REGEX = Regex(
        """(?<![A-Za-z0-9])(?:\+\d{1,3}[\s.-]?)?(?:\(\d{2,4}\)[\s.-]?|\d{2,4}[\s.-])\d{3,4}[\s.-]\d{3,4}(?![A-Za-z0-9])""",
    )

    private val PHONE_INTL_REGEX = Regex(
        """(?<![A-Za-z0-9])\+\d{1,3}(?:[\s.-]?\(?\d{1,4}\)?){2,5}(?![A-Za-z0-9])""",
    )

    private val ISO_DATE_ONLY_REGEX = Regex("""^\d{4}[-/.]\d{2}[-/.]\d{2}$""")

    private val UPS_TRACKING_REGEX = Regex("""\b1Z[A-Z0-9]{16}\b""")

    private val FLIGHT_CODE_REGEX = Regex("""\b([A-Z]{2}\s?\d{2,4})\b""")

    private val FLIGHT_CONTEXT_REGEX = Regex(
        """\b(?:flight|boarding|gate|departure|departing|arrival|arriving|airline|terminal|itinerary|check[\s-]?in)\b""",
        RegexOption.IGNORE_CASE,
    )

    private val OTP_PLAIN_REGEX = Regex(
        """(?<![A-Za-z0-9$€£¥₹])(?<!\d[.,-])\b(\d{4,8})\b(?!\.\d|,\d|[A-Za-z0-9%])""",
    )

    private val OTP_SPLIT_REGEX = Regex(
        """(?<![A-Za-z0-9$€£¥₹-])\b(\d{3})[\s-](\d{3})\b(?![A-Za-z0-9%-])""",
    )

    private val OTP_KEYWORD_REGEX = Regex(
        """\b(?:otp|one[\s-]?time(?:\s+pass(?:word|code))?|verification(?:\s+code)?|verify|passcode|pass[\s-]?code|security\s+code|login\s+code|sign[\s-]?in\s+code|auth(?:entication)?\s+code|confirmation\s+code|access\s+code|2fa|mfa|pin(?:\s+code)?|code)\b""",
        RegexOption.IGNORE_CASE,
    )

    private val OTP_STRONG_PREFIX_REGEX = Regex(
        """(?:otp|one[\s-]?time(?:\s+pass(?:word|code))?|verification\s+code|passcode|pass[\s-]?code|security\s+code|login\s+code|sign[\s-]?in\s+code|auth(?:entication)?\s+code|confirmation\s+code|access\s+code|2fa|mfa|pin(?:\s+code)?|code)\s*(?:is|:|#|-|–|—)?\s*$""",
        RegexOption.IGNORE_CASE,
    )

    private val PRICE_PREFIX_REGEX = Regex(
        """(?:[$€£¥₹]|(?:\b(?:usd|eur|gbp|cad|aud|jpy|inr|rs|price|total|cost|subtotal|amount|balance|paid|pay)\b))\s*$""",
        RegexOption.IGNORE_CASE,
    )

    private val UNIT_OR_CURRENCY_SUFFIX_REGEX = Regex(
        """^\s*(?:usd|eur|gbp|cad|aud|jpy|inr|dollars?|euros?|pounds?|px|dp|sp|kb|mb|gb|tb|km|mi|kg|lbs?|ms|sec|secs|min|mins|hrs?|hours?|days?|years?|yrs?)\b""",
        RegexOption.IGNORE_CASE,
    )

    private val YEAR_PREFIX_REGEX = Regex(
        """(?:©|copyright|\b(?:year|since|in|from|until|through|thru|jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|jun(?:e)?|jul(?:y)?|aug(?:ust)?|sep(?:t(?:ember)?)?|oct(?:ober)?|nov(?:ember)?|dec(?:ember)?)\b)\s*,?\s*$""",
        RegexOption.IGNORE_CASE,
    )

    private val NON_OTP_PREFIX_REGEX = Regex(
        """\b(?:port|error|err|http|status|ext|extension|apt|suite|unit|zip|postal|order|invoice|ticket|case|ref|receipt|account|acct|card|ending\s+in)\s*(?:#|:|-)?\s*$""",
        RegexOption.IGNORE_CASE,
    )

    fun extract(context: ScreenContext?): List<ScreenSmartChip> {
        if (context == null) return emptyList()
        return extractFromText(
            text = context.text,
            selectedText = context.selectedText,
        )
    }

    fun extractFromText(
        text: String,
        selectedText: String? = null,
    ): List<ScreenSmartChip> {
        val combined = buildString {
            selectedText?.trim()?.takeIf { it.isNotEmpty() }?.let {
                append(it)
                if (text.isNotBlank()) append('\n')
            }
            if (text.isNotBlank()) {
                append(text)
            }
        }.take(MAX_INPUT_CHARS)

        if (combined.isBlank()) return emptyList()

        val candidates = ArrayList<ExtractedCandidate>()
        var orderCounter = 0

        val emailRanges = ArrayList<IntRange>()
        val urlRanges = ArrayList<IntRange>()
        val dateTimeRanges = ArrayList<IntRange>()
        val addressRanges = ArrayList<IntRange>()
        val phoneRanges = ArrayList<IntRange>()
        val trackingRanges = ArrayList<IntRange>()

        // 1. Emails
        for (match in EMAIL_REGEX.findAll(combined)) {
            val email = match.value.trim()
            val tld = email.substringAfterLast('.', "")
            if (tld.length < 2 || !tld.all { it.isLetter() }) continue
            emailRanges += match.range
            val normalized = email.lowercase(Locale.ROOT)
            candidates += ExtractedCandidate(
                chip = ScreenSmartChip(
                    id = chipId(SmartChipKind.EMAIL, normalized),
                    kind = SmartChipKind.EMAIL,
                    label = truncateLabel(email, 28),
                    value = email,
                    actionLabel = "Copy",
                ),
                normalizedKey = "${SmartChipKind.EMAIL.name}:$normalized",
                priority = priorityOf(SmartChipKind.EMAIL),
                order = orderCounter++,
            )
        }

        // 2. URLs (explicit scheme, www., and clean common domains)
        val rawUrlMatches = (
            FULL_URL_REGEX.findAll(combined) +
                WWW_URL_REGEX.findAll(combined) +
                DOMAIN_URL_REGEX.findAll(combined)
            ).sortedBy { it.range.first }

        for (match in rawUrlMatches) {
            if (overlapsAny(match.range, emailRanges) || overlapsAny(match.range, urlRanges)) continue
            if (match.range.first > 0 && combined[match.range.first - 1] == '@') continue

            val cleaned = trimUrlPunctuation(match.value)
            if (cleaned.length < 4 || !cleaned.contains('.')) continue
            val adjustedRange = match.range.first until (match.range.first + cleaned.length)
            urlRanges += adjustedRange

            val normalizedUrl = if (
                cleaned.startsWith("http://", ignoreCase = true) ||
                cleaned.startsWith("https://", ignoreCase = true)
            ) {
                cleaned
            } else {
                "https://$cleaned"
            }
            val displayLabel = formatUrlLabel(normalizedUrl)
            val normalizedKey = normalizedUrl.lowercase(Locale.ROOT).trimEnd('/')

            candidates += ExtractedCandidate(
                chip = ScreenSmartChip(
                    id = chipId(SmartChipKind.URL, normalizedKey),
                    kind = SmartChipKind.URL,
                    label = displayLabel,
                    value = normalizedUrl,
                    actionLabel = "Open",
                ),
                normalizedKey = "${SmartChipKind.URL.name}:$normalizedKey",
                priority = priorityOf(SmartChipKind.URL),
                order = orderCounter++,
            )
        }

        // 3. Dates & Times
        val dateRegexes = listOf(
            ISO_DATE_TIME_REGEX,
            MONTH_DATE_TIME_REGEX,
            SLASH_DATE_TIME_REGEX,
            WEEKDAY_DATE_TIME_REGEX,
            RELATIVE_DATE_TIME_REGEX,
        )
        for (regex in dateRegexes) {
            for (match in regex.findAll(combined)) {
                if (overlapsAny(match.range, urlRanges) || overlapsAny(match.range, dateTimeRanges)) continue
                val raw = match.value.trim().replace(Regex("""\s+"""), " ")
                if (!isPlausibleDateTime(raw)) continue
                dateTimeRanges += match.range
                val normalized = raw.lowercase(Locale.ROOT)
                candidates += ExtractedCandidate(
                    chip = ScreenSmartChip(
                        id = chipId(SmartChipKind.DATE_TIME, normalized),
                        kind = SmartChipKind.DATE_TIME,
                        label = truncateLabel(raw, 28),
                        value = raw,
                        actionLabel = "Add event",
                    ),
                    normalizedKey = "${SmartChipKind.DATE_TIME.name}:$normalized",
                    priority = priorityOf(SmartChipKind.DATE_TIME),
                    order = orderCounter++,
                )
            }
        }

        // 4. Street Addresses
        for (match in ADDRESS_REGEX.findAll(combined)) {
            if (overlapsAny(match.range, urlRanges) || overlapsAny(match.range, emailRanges)) continue
            val streetBody = match.groupValues.getOrNull(2).orEmpty().trim()
            val streetWords = streetBody
                .split(Regex("""\s+"""))
                .map { it.trimEnd('.').lowercase(Locale.ROOT) }
                .filter { it.isNotEmpty() }
            // Must have at least street name + suffix, and street name shouldn't be only a stopword
            if (streetWords.size < 2) continue
            val nameWords = streetWords.dropLast(1)
            if (nameWords.all { it in NON_STREET_TOKENS }) continue

            val cityGroup = match.groupValues.getOrNull(3).orEmpty().trim()
            val stateGroup = match.groupValues.getOrNull(4).orEmpty().trim()
            val rawAddress = if (cityGroup.isNotEmpty() && stateGroup.isEmpty() && cityGroup.lowercase(Locale.ROOT) in NON_CITY_WORDS) {
                "${match.groupValues[1]} ${match.groupValues[2]}".trim()
            } else {
                match.value.trim().trimEnd(',', ';')
            }
            val adjustedRange = match.range.first until (match.range.first + rawAddress.length)
            addressRanges += adjustedRange
            val normalized = rawAddress.lowercase(Locale.ROOT).replace(Regex("""\s+"""), " ")
            candidates += ExtractedCandidate(
                chip = ScreenSmartChip(
                    id = chipId(SmartChipKind.ADDRESS, normalized),
                    kind = SmartChipKind.ADDRESS,
                    label = truncateLabel(rawAddress, 28),
                    value = rawAddress,
                    actionLabel = "Navigate",
                ),
                normalizedKey = "${SmartChipKind.ADDRESS.name}:$normalized",
                priority = priorityOf(SmartChipKind.ADDRESS),
                order = orderCounter++,
            )
        }

        // 5. Phone Numbers
        val rawPhoneMatches = (
            PHONE_INTL_REGEX.findAll(combined) +
                PHONE_FORMATTED_REGEX.findAll(combined)
            ).sortedBy { it.range.first }

        for (match in rawPhoneMatches) {
            if (
                overlapsAny(match.range, emailRanges) ||
                overlapsAny(match.range, urlRanges) ||
                overlapsAny(match.range, dateTimeRanges) ||
                overlapsAny(match.range, phoneRanges)
            ) {
                continue
            }
            val raw = match.value.trim()
            if (ISO_DATE_ONLY_REGEX.matches(raw)) continue

            val digitsOnly = raw.filter { it.isDigit() }
            val hasPlus = raw.startsWith("+")
            val validLength = if (hasPlus) digitsOnly.length in 7..15 else digitsOnly.length in 10..15
            if (!validLength) continue
            if (digitsOnly.toSet().size <= 1) continue

            phoneRanges += match.range
            val dialValue = if (hasPlus) "+$digitsOnly" else digitsOnly
            candidates += ExtractedCandidate(
                chip = ScreenSmartChip(
                    id = chipId(SmartChipKind.PHONE, dialValue),
                    kind = SmartChipKind.PHONE,
                    label = truncateLabel(raw, 24),
                    value = dialValue,
                    actionLabel = "Call",
                ),
                normalizedKey = "${SmartChipKind.PHONE.name}:$digitsOnly",
                priority = priorityOf(SmartChipKind.PHONE),
                order = orderCounter++,
            )
        }

        // 6. Tracking Numbers & Flight Codes
        for (match in UPS_TRACKING_REGEX.findAll(combined)) {
            if (overlapsAny(match.range, urlRanges) || overlapsAny(match.range, emailRanges)) continue
            trackingRanges += match.range
            val code = match.value.uppercase(Locale.ROOT)
            candidates += ExtractedCandidate(
                chip = ScreenSmartChip(
                    id = chipId(SmartChipKind.TRACKING_OR_FLIGHT, code),
                    kind = SmartChipKind.TRACKING_OR_FLIGHT,
                    label = truncateLabel(code, 22),
                    value = code,
                    actionLabel = "Copy",
                ),
                normalizedKey = "${SmartChipKind.TRACKING_OR_FLIGHT.name}:$code",
                priority = priorityOf(SmartChipKind.TRACKING_OR_FLIGHT),
                order = orderCounter++,
            )
        }
        for (match in FLIGHT_CODE_REGEX.findAll(combined)) {
            if (
                overlapsAny(match.range, urlRanges) ||
                overlapsAny(match.range, emailRanges) ||
                overlapsAny(match.range, addressRanges) ||
                overlapsAny(match.range, trackingRanges)
            ) {
                continue
            }
            val contextStart = (match.range.first - 40).coerceAtLeast(0)
            val contextEnd = (match.range.last + 25).coerceAtMost(combined.length)
            val snippet = combined.substring(contextStart, contextEnd)
            if (!FLIGHT_CONTEXT_REGEX.containsMatchIn(snippet)) continue

            trackingRanges += match.range
            val normalizedFlight = match.value.replace(" ", "").uppercase(Locale.ROOT)
            candidates += ExtractedCandidate(
                chip = ScreenSmartChip(
                    id = chipId(SmartChipKind.TRACKING_OR_FLIGHT, normalizedFlight),
                    kind = SmartChipKind.TRACKING_OR_FLIGHT,
                    label = "Flight $normalizedFlight",
                    value = normalizedFlight,
                    actionLabel = "Copy",
                ),
                normalizedKey = "${SmartChipKind.TRACKING_OR_FLIGHT.name}:$normalizedFlight",
                priority = priorityOf(SmartChipKind.TRACKING_OR_FLIGHT),
                order = orderCounter++,
            )
        }

        // 7. 2FA / OTP Codes (highest priority, guarded against false positives)
        val excludedForOtp = emailRanges + urlRanges + dateTimeRanges + addressRanges + phoneRanges + trackingRanges
        val otpRanges = ArrayList<IntRange>()

        fun tryAddOtpCandidate(range: IntRange, digits: String, requireStrongPrefix: Boolean) {
            if (overlapsAny(range, excludedForOtp) || overlapsAny(range, otpRanges)) return

            val prefixStart = (range.first - 36).coerceAtLeast(0)
            val prefix = combined.substring(prefixStart, range.first)
            val suffixEnd = (range.last + 1 + 18).coerceAtMost(combined.length)
            val suffix = combined.substring((range.last + 1).coerceAtMost(combined.length), suffixEnd)

            // Reject prices, currencies, units, ports, order/error numbers
            if (PRICE_PREFIX_REGEX.containsMatchIn(prefix)) return
            if (UNIT_OR_CURRENCY_SUFFIX_REGEX.containsMatchIn(suffix)) return
            if (NON_OTP_PREFIX_REGEX.containsMatchIn(prefix)) return

            // Reject numbers embedded inside date-like slash/dash patterns (e.g., 2026-12-10 or 12/10/2026)
            val charBefore = combined.getOrNull(range.first - 1)
            val charAfter = combined.getOrNull(range.last + 1)
            if (charBefore == '/' || charAfter == '/') return
            if ((charBefore == '-' && combined.getOrNull(range.first - 2)?.isDigit() == true) ||
                (charAfter == '-' && combined.getOrNull(range.last + 2)?.isDigit() == true)
            ) {
                return
            }

            // Require an OTP keyword in the surrounding context
            val windowStart = (range.first - 64).coerceAtLeast(0)
            val windowEnd = (range.last + 1 + 36).coerceAtMost(combined.length)
            val window = combined.substring(windowStart, windowEnd)
            val hasKeyword = OTP_KEYWORD_REGEX.containsMatchIn(window)
            if (!hasKeyword) return

            val hasStrongPrefix = OTP_STRONG_PREFIX_REGEX.containsMatchIn(prefix)
            if (requireStrongPrefix && !hasStrongPrefix) return

            // Guard 4-digit year-like numbers (1900..2099)
            if (digits.length == 4) {
                val numeric = digits.toIntOrNull()
                if (numeric != null && numeric in 1900..2099) {
                    if (YEAR_PREFIX_REGEX.containsMatchIn(prefix) || !hasStrongPrefix) {
                        return
                    }
                }
            }

            otpRanges += range
            candidates += ExtractedCandidate(
                chip = ScreenSmartChip(
                    id = chipId(SmartChipKind.OTP_CODE, digits),
                    kind = SmartChipKind.OTP_CODE,
                    label = "Code $digits",
                    value = digits,
                    actionLabel = "Copy",
                ),
                normalizedKey = "${SmartChipKind.OTP_CODE.name}:$digits",
                priority = priorityOf(SmartChipKind.OTP_CODE),
                order = orderCounter++,
            )
        }

        for (match in OTP_SPLIT_REGEX.findAll(combined)) {
            val digits = match.groupValues[1] + match.groupValues[2]
            tryAddOtpCandidate(match.range, digits, requireStrongPrefix = true)
        }
        for (match in OTP_PLAIN_REGEX.findAll(combined)) {
            val digits = match.groupValues[1]
            tryAddOtpCandidate(match.range, digits, requireStrongPrefix = false)
        }

        val deduplicated = LinkedHashMap<String, ExtractedCandidate>()
        for (candidate in candidates.sortedWith(compareBy<ExtractedCandidate> { it.priority }.thenBy { it.order })) {
            deduplicated.putIfAbsent(candidate.normalizedKey, candidate)
        }

        return deduplicated.values
            .take(MAX_CHIPS)
            .map { it.chip }
    }

    private fun priorityOf(kind: SmartChipKind): Int = when (kind) {
        SmartChipKind.OTP_CODE -> 0
        SmartChipKind.URL -> 1
        SmartChipKind.ADDRESS -> 2
        SmartChipKind.DATE_TIME -> 3
        SmartChipKind.PHONE -> 4
        SmartChipKind.EMAIL -> 5
        SmartChipKind.TRACKING_OR_FLIGHT -> 6
    }

    private fun overlapsAny(range: IntRange, existing: List<IntRange>): Boolean =
        existing.any { other -> range.first <= other.last && other.first <= range.last }

    private fun trimUrlPunctuation(raw: String): String {
        var result = raw.trim()
        while (result.isNotEmpty()) {
            val last = result.last()
            val shouldDrop = when (last) {
                '.', ',', ';', ':', '!', '?', '"', '\'', ']', '}' -> true
                ')' -> result.count { it == ')' } > result.count { it == '(' }
                else -> false
            }
            if (shouldDrop) {
                result = result.dropLast(1)
            } else {
                break
            }
        }
        return result
    }

    private fun formatUrlLabel(url: String): String {
        val stripped = url
            .removePrefix("https://")
            .removePrefix("http://")
            .removePrefix("www.")
            .trimEnd('/')
        return truncateLabel(stripped, 28)
    }

    private val TIME_TOKEN_REGEX = Regex(
        """\b(\d{1,2})(?::(\d{2})(?::(\d{2}))?(?:\s*(AM|PM))?|\s*(AM|PM))\b""",
        RegexOption.IGNORE_CASE,
    )

    private fun isPlausibleDateTime(raw: String): Boolean {
        val timeMatch = TIME_TOKEN_REGEX.findAll(raw).lastOrNull() ?: return false
        val hour = timeMatch.groupValues[1].toIntOrNull() ?: return false
        val minute = timeMatch.groupValues[2].takeIf { it.isNotEmpty() }?.toIntOrNull() ?: 0
        val second = timeMatch.groupValues[3].takeIf { it.isNotEmpty() }?.toIntOrNull() ?: 0
        val amPm = timeMatch.groupValues[4].ifEmpty { timeMatch.groupValues[5] }
        if (minute !in 0..59 || second !in 0..59) return false
        return if (amPm.isNotEmpty()) hour in 1..12 else hour in 0..23
    }

    private fun truncateLabel(value: String, maxChars: Int): String {
        val clean = value.trim()
        return if (clean.length <= maxChars) clean else clean.take(maxChars - 1).trimEnd() + "…"
    }

    private fun chipId(kind: SmartChipKind, normalizedKey: String): String =
        "${kind.name.lowercase(Locale.ROOT)}:$normalizedKey"
}

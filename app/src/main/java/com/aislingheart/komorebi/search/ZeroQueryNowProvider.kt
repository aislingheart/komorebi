/*
 * Copyright (c) 2026 sameerasw.com
 * License: MIT License
 *
 * Feature Module: Search Engine
 * File: ZeroQueryNowProvider.kt
 * Description: Aggregates on-screen smart chips, active media session, and time-aware frequent apps
 *              for the zero-query contextual "Now" strip.
 */

package com.aislingheart.komorebi.search

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.Uri
import android.os.SystemClock
import android.view.KeyEvent
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.aislingheart.komorebi.assistant.ScreenContextExtractor
import com.aislingheart.komorebi.launcher.CalendarIntentLauncher
import com.aislingheart.komorebi.utils.AppUtil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.Month
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters
import java.util.Locale

data class ActiveMediaSnapshot(
    val title: String,
    val artist: String,
    val packageName: String,
    val appLabel: String,
    val isPlaying: Boolean,
)

data class FrequentAppTile(
    val packageName: String,
    val appName: String,
    val icon: ImageBitmap?,
)

data class ZeroQueryNowState(
    val sourceAppLabel: String?,
    val smartChips: List<ScreenSmartChip>,
    val activeMedia: ActiveMediaSnapshot?,
    val frequentApps: List<FrequentAppTile>,
    val hourBucketLabel: String,
) {
    val hasContent: Boolean
        get() = smartChips.isNotEmpty() || activeMedia != null || frequentApps.isNotEmpty()
}

object ZeroQueryNowProvider {

    private const val SCREEN_CONTEXT_FRESHNESS_MS = 120_000L
    private const val USAGE_PREFS_NAME = "komorebi_search_usage"
    private const val APP_PREFIX = "app:"
    private const val HOUR_BUCKET_SUFFIX = "#bucket"
    private const val LAST_USED_SUFFIX = "#last"
    private const val MAX_FREQUENT_APPS = 5
    private const val FREQUENT_ICON_SIZE_PX = 96
    private const val NOTIFICATION_LISTENER_CLASS = "com.aislingheart.komorebi.services.NotificationListener"
    private const val MAX_CACHED_ICONS = 32

    private val tileIconCacheLock = Any()
    private val tileIconCache = object : LinkedHashMap<String, ImageBitmap>(MAX_CACHED_ICONS, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ImageBitmap>?): Boolean =
            size > MAX_CACHED_ICONS
    }

    suspend fun loadState(context: Context): ZeroQueryNowState = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        val now = System.currentTimeMillis()
        val zonedNow = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault())
        val hour = zonedNow.hour

        val (sourceAppLabel, smartChips) = loadOnScreenChips(appContext, now)
        val activeMedia = loadActiveMedia(appContext)
        val frequentApps = loadTimeAwareFrequentApps(appContext, now, hour)

        ZeroQueryNowState(
            sourceAppLabel = sourceAppLabel,
            smartChips = smartChips,
            activeMedia = activeMedia,
            frequentApps = frequentApps,
            hourBucketLabel = hourBucketLabel(hour),
        )
    }

    fun hourBucketLabel(hour: Int): String = when (hour) {
        in 5..10 -> "Morning"
        in 11..13 -> "Midday"
        in 14..17 -> "Afternoon"
        in 18..21 -> "Evening"
        else -> "Late Night"
    }

    fun toggleMediaPlayback(context: Context) {
        val controller = activeController(context)
        if (controller != null) {
            runCatching {
                val state = controller.playbackState?.state
                if (state == PlaybackState.STATE_PLAYING) {
                    controller.transportControls.pause()
                } else {
                    controller.transportControls.play()
                }
            }
            return
        }
        dispatchMediaKey(context, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
    }

    fun skipMediaNext(context: Context) {
        val controller = activeController(context)
        if (controller != null) {
            runCatching { controller.transportControls.skipToNext() }
            return
        }
        dispatchMediaKey(context, KeyEvent.KEYCODE_MEDIA_NEXT)
    }

    fun skipMediaPrevious(context: Context) {
        val controller = activeController(context)
        if (controller != null) {
            runCatching { controller.transportControls.skipToPrevious() }
            return
        }
        dispatchMediaKey(context, KeyEvent.KEYCODE_MEDIA_PREVIOUS)
    }

    fun executeSmartChip(context: Context, chip: ScreenSmartChip): String = when (chip.kind) {
        SmartChipKind.OTP_CODE -> {
            if (copyToClipboard(context, "Verification Code", chip.value)) {
                "Copied code ${chip.value}"
            } else {
                "Could not copy code"
            }
        }

        SmartChipKind.EMAIL -> {
            if (copyToClipboard(context, "Email", chip.value)) {
                "Copied ${chip.value}"
            } else {
                "Could not copy email"
            }
        }

        SmartChipKind.TRACKING_OR_FLIGHT -> {
            if (copyToClipboard(context, chip.label, chip.value)) {
                "Copied ${chip.value}"
            } else {
                "Could not copy ${chip.value}"
            }
        }

        SmartChipKind.URL -> {
            val normalizedUrl = if (
                chip.value.startsWith("http://", ignoreCase = true) ||
                chip.value.startsWith("https://", ignoreCase = true)
            ) {
                chip.value
            } else {
                "https://${chip.value}"
            }
            val opened = runCatching {
                context.startActivity(
                    Intent(Intent.ACTION_VIEW, Uri.parse(normalizedUrl)).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    },
                )
                true
            }.getOrDefault(false)
            if (opened) "Opening ${chip.label}" else "Could not open link"
        }

        SmartChipKind.ADDRESS -> {
            val routeIntent = runCatching {
                NavigationApps.routeOptions(context, chip.value).firstOrNull()?.intent
            }.getOrNull()
            val fallbackIntent = Intent(
                Intent.ACTION_VIEW,
                Uri.parse("geo:0,0?q=${Uri.encode(chip.value)}"),
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val launched = runCatching {
                context.startActivity(routeIntent ?: fallbackIntent)
                true
            }.getOrElse {
                runCatching {
                    context.startActivity(fallbackIntent)
                    true
                }.getOrDefault(false)
            }
            if (launched) "Navigating to ${chip.label}" else "Could not open maps"
        }

        SmartChipKind.PHONE -> {
            val launched = runCatching {
                context.startActivity(
                    Intent(Intent.ACTION_DIAL, Uri.parse("tel:${Uri.encode(chip.value)}")).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    },
                )
                true
            }.getOrDefault(false)
            if (launched) "Dialing ${chip.label}" else "Could not open dialer"
        }

        SmartChipKind.DATE_TIME -> {
            val beginMillis = parseBestEffortDateTimeMillis(chip.value)
            val created = runCatching {
                CalendarIntentLauncher.createEvent(
                    context = context,
                    title = chip.label,
                    beginMillis = beginMillis,
                )
            }.getOrDefault(false)
            if (created) "Adding event for ${chip.label}" else "Could not open calendar"
        }
    }

    private fun loadOnScreenChips(
        context: Context,
        now: Long,
    ): Pair<String?, List<ScreenSmartChip>> {
        val screenContext = ScreenContextExtractor.current() ?: return null to emptyList()
        val age = now - screenContext.capturedAt
        if (age < 0L || age > SCREEN_CONTEXT_FRESHNESS_MS) return null to emptyList()
        if (screenContext.packageName == context.packageName) return null to emptyList()

        val chips = runCatching { ScreenEntityExtractor.extract(screenContext) }
            .getOrDefault(emptyList())
        if (chips.isEmpty()) return null to emptyList()

        val sourceLabel = screenContext.packageName
            .takeIf { it.isNotBlank() }
            ?.let { pkg -> AppUtil.getAppLabel(context, pkg) }
        return sourceLabel to chips
    }

    private fun loadActiveMedia(context: Context): ActiveMediaSnapshot? {
        val controller = activeController(context) ?: return null
        val metadata = runCatching { controller.metadata }.getOrNull() ?: return null
        val title = (
            metadata.getString(MediaMetadata.METADATA_KEY_TITLE)
                ?: metadata.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
            )?.trim().orEmpty()
        if (title.isBlank()) return null

        val artist = (
            metadata.getString(MediaMetadata.METADATA_KEY_ARTIST)
                ?: metadata.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
                ?: metadata.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE)
            )?.trim().orEmpty()

        val playbackState = runCatching { controller.playbackState?.state }.getOrNull()
        val isActiveState = playbackState == PlaybackState.STATE_PLAYING ||
            playbackState == PlaybackState.STATE_PAUSED ||
            playbackState == PlaybackState.STATE_BUFFERING ||
            playbackState == PlaybackState.STATE_CONNECTING ||
            playbackState == PlaybackState.STATE_FAST_FORWARDING ||
            playbackState == PlaybackState.STATE_REWINDING
        if (!isActiveState) return null

        val packageName = controller.packageName.orEmpty()
        val appLabel = if (packageName.isNotBlank()) {
            AppUtil.getAppLabel(context, packageName)
        } else {
            "Media"
        }

        return ActiveMediaSnapshot(
            title = title,
            artist = artist,
            packageName = packageName,
            appLabel = appLabel,
            isPlaying = playbackState == PlaybackState.STATE_PLAYING,
        )
    }

    private fun loadTimeAwareFrequentApps(
        context: Context,
        now: Long,
        hour: Int,
    ): List<FrequentAppTile> {
        val prefs = runCatching {
            context.getSharedPreferences(USAGE_PREFS_NAME, Context.MODE_PRIVATE)
        }.getOrNull() ?: return emptyList()

        val allEntries = runCatching { prefs.all }.getOrNull() ?: return emptyList()
        if (allEntries.isEmpty()) return emptyList()

        val currentBucket = (hour / 3).coerceIn(0, 7)
        val prevBucket = (currentBucket + 7) % 8
        val nextBucket = (currentBucket + 1) % 8

        val totalCounts = HashMap<String, Int>()
        val lastUsedMap = HashMap<String, Long>()
        val currentBucketCounts = HashMap<String, Int>()
        val adjacentBucketCounts = HashMap<String, Int>()

        for ((storedKey, rawValue) in allEntries) {
            if (!storedKey.startsWith(APP_PREFIX)) continue
            when {
                storedKey.endsWith(LAST_USED_SUFFIX) && rawValue is Long -> {
                    val pkg = storedKey.removePrefix(APP_PREFIX).removeSuffix(LAST_USED_SUFFIX)
                    if (pkg.isNotBlank()) lastUsedMap[pkg] = rawValue
                }

                storedKey.contains(HOUR_BUCKET_SUFFIX) && rawValue is Int -> {
                    val idx = storedKey.indexOf(HOUR_BUCKET_SUFFIX)
                    val pkg = storedKey.substring(APP_PREFIX.length, idx)
                    val bucketNum = storedKey.substring(idx + HOUR_BUCKET_SUFFIX.length).toIntOrNull()
                    if (pkg.isNotBlank() && bucketNum != null) {
                        when (bucketNum) {
                            currentBucket -> currentBucketCounts[pkg] = rawValue
                            prevBucket, nextBucket -> {
                                adjacentBucketCounts[pkg] = (adjacentBucketCounts[pkg] ?: 0) + rawValue
                            }
                        }
                    }
                }

                rawValue is Int -> {
                    val pkg = storedKey.removePrefix(APP_PREFIX)
                    if (pkg.isNotBlank()) totalCounts[pkg] = rawValue
                }
            }
        }

        val candidatePackages = (totalCounts.keys + currentBucketCounts.keys)
            .filter { it != context.packageName && it.isNotBlank() }

        if (candidatePackages.isEmpty()) return emptyList()

        data class ScoredPkg(val packageName: String, val score: Int, val lastUsed: Long)

        val scored = candidatePackages.mapNotNull { pkg ->
            val total = totalCounts[pkg] ?: 0
            val bucketCount = currentBucketCounts[pkg] ?: 0
            val adjacentCount = adjacentBucketCounts[pkg] ?: 0
            if (total <= 0 && bucketCount <= 0) return@mapNotNull null

            val lastUsed = lastUsedMap[pkg] ?: 0L
            val ageMs = if (lastUsed > 0L) (now - lastUsed).coerceAtLeast(0L) else Long.MAX_VALUE
            val recencyScore = when {
                ageMs <= 60 * 60_000L -> 18
                ageMs <= 24 * 60 * 60_000L -> 12
                ageMs <= 7 * 24 * 60 * 60_000L -> 6
                else -> 0
            }
            val score = (bucketCount * 24) + (adjacentCount * 6) + (total * 2) + recencyScore
            ScoredPkg(pkg, score, lastUsed)
        }.sortedWith(
            compareByDescending<ScoredPkg> { it.score }
                .thenByDescending { it.lastUsed }
                .thenBy { it.packageName },
        )

        val pm = context.packageManager
        val tiles = ArrayList<FrequentAppTile>(MAX_FREQUENT_APPS)
        for (entry in scored) {
            if (tiles.size >= MAX_FREQUENT_APPS) break
            val launchable = runCatching { pm.getLaunchIntentForPackage(entry.packageName) != null }
                .getOrDefault(false)
            if (!launchable) continue

            val appName = runCatching {
                val info = pm.getApplicationInfo(entry.packageName, 0)
                pm.getApplicationLabel(info).toString()
            }.getOrNull()?.takeIf { it.isNotBlank() } ?: continue

            val icon = loadCachedTileIcon(context, entry.packageName)
            tiles += FrequentAppTile(
                packageName = entry.packageName,
                appName = appName,
                icon = icon,
            )
        }
        return tiles
    }

    private fun loadCachedTileIcon(context: Context, packageName: String): ImageBitmap? {
        synchronized(tileIconCacheLock) {
            tileIconCache[packageName]?.let { return it }
        }
        val loaded = runCatching {
            val drawable = context.packageManager.getApplicationIcon(packageName)
            AppUtil.drawableToBitmap(drawable, FREQUENT_ICON_SIZE_PX).asImageBitmap()
        }.getOrNull()
        if (loaded != null) {
            synchronized(tileIconCacheLock) {
                tileIconCache[packageName] = loaded
            }
        }
        return loaded
    }

    private fun activeController(context: Context): MediaController? {
        val sessions = try {
            val manager = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager
                ?: return null
            val component = ComponentName(context, NOTIFICATION_LISTENER_CLASS)
            manager.getActiveSessions(component)
        } catch (_: SecurityException) {
            return null
        } catch (_: Exception) {
            return null
        }
        if (sessions.isNullOrEmpty()) return null

        return sessions.firstOrNull { controller ->
            controller.playbackState?.state == PlaybackState.STATE_PLAYING &&
                !extractTitle(controller).isNullOrBlank()
        } ?: sessions.firstOrNull { controller ->
            val state = controller.playbackState?.state
            (state == PlaybackState.STATE_PAUSED || state == PlaybackState.STATE_BUFFERING) &&
                !extractTitle(controller).isNullOrBlank()
        } ?: sessions.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
            ?: sessions.firstOrNull()
    }

    private fun extractTitle(controller: MediaController): String? = runCatching {
        val meta = controller.metadata ?: return@runCatching null
        (meta.getString(MediaMetadata.METADATA_KEY_TITLE)
            ?: meta.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE))
            ?.trim()
    }.getOrNull()

    private fun dispatchMediaKey(context: Context, keyCode: Int) {
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        runCatching {
            val now = SystemClock.uptimeMillis()
            audioManager.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0))
            audioManager.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0))
        }
    }

    private fun copyToClipboard(context: Context, label: String, value: String): Boolean = runCatching {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            ?: return false
        clipboard.setPrimaryClip(ClipData.newPlainText(label, value))
        true
    }.getOrDefault(false)

    private fun parseBestEffortDateTimeMillis(raw: String): Long? = runCatching {
        val zone = ZoneId.systemDefault()
        val now = LocalDateTime.now(zone)
        val trimmed = raw.trim()

        // 1. ISO date-time: 2026-12-10 14:00 or 2026-12-10T14:00
        val isoMatch = Regex(
            """^(20\d{2})-(\d{2})-(\d{2})[T\s](\d{1,2}):(\d{2})(?::(\d{2}))?(?:\s?(AM|PM))?$""",
            RegexOption.IGNORE_CASE,
        ).find(trimmed)
        if (isoMatch != null) {
            val date = LocalDate.of(
                isoMatch.groupValues[1].toInt(),
                isoMatch.groupValues[2].toInt(),
                isoMatch.groupValues[3].toInt(),
            )
            val time = buildLocalTime(
                hourRaw = isoMatch.groupValues[4].toInt(),
                minute = isoMatch.groupValues[5].toInt(),
                amPm = isoMatch.groupValues[7],
            ) ?: return@runCatching null
            return@runCatching LocalDateTime.of(date, time).atZone(zone).toInstant().toEpochMilli()
        }

        // Extract time portion for natural date expressions
        val timeMatch = Regex(
            """\b(\d{1,2})(?::(\d{2}))?\s*(AM|PM)?\b""",
            RegexOption.IGNORE_CASE,
        ).findAll(trimmed).lastOrNull { match ->
            match.groupValues[2].isNotEmpty() || match.groupValues[3].isNotEmpty()
        } ?: return@runCatching null

        val time = buildLocalTime(
            hourRaw = timeMatch.groupValues[1].toInt(),
            minute = timeMatch.groupValues[2].takeIf { it.isNotEmpty() }?.toInt() ?: 0,
            amPm = timeMatch.groupValues[3],
        ) ?: return@runCatching null

        val lower = trimmed.lowercase(Locale.ROOT)
        val targetDate: LocalDate? = when {
            lower.startsWith("tomorrow") -> now.toLocalDate().plusDays(1)
            lower.startsWith("today") || lower.startsWith("tonight") -> now.toLocalDate()
            else -> parseWeekdayDate(lower, now, time)
                ?: parseMonthDayDate(lower, now)
                ?: parseSlashDate(lower)
        }

        targetDate?.let { LocalDateTime.of(it, time).atZone(zone).toInstant().toEpochMilli() }
    }.getOrNull()

    private fun buildLocalTime(hourRaw: Int, minute: Int, amPm: String): LocalTime? {
        if (minute !in 0..59) return null
        val hour24 = when (amPm.uppercase(Locale.ROOT)) {
            "AM" -> {
                if (hourRaw !in 1..12) return null
                if (hourRaw == 12) 0 else hourRaw
            }

            "PM" -> {
                if (hourRaw !in 1..12) return null
                if (hourRaw == 12) 12 else hourRaw + 12
            }

            else -> {
                if (hourRaw !in 0..23) return null
                hourRaw
            }
        }
        return LocalTime.of(hour24, minute)
    }

    private fun parseWeekdayDate(lower: String, now: LocalDateTime, time: LocalTime): LocalDate? {
        val dayOfWeek = when {
            lower.startsWith("mon") -> DayOfWeek.MONDAY
            lower.startsWith("tue") -> DayOfWeek.TUESDAY
            lower.startsWith("wed") -> DayOfWeek.WEDNESDAY
            lower.startsWith("thu") -> DayOfWeek.THURSDAY
            lower.startsWith("fri") -> DayOfWeek.FRIDAY
            lower.startsWith("sat") -> DayOfWeek.SATURDAY
            lower.startsWith("sun") -> DayOfWeek.SUNDAY
            else -> return null
        }
        val candidate = now.toLocalDate().with(TemporalAdjusters.nextOrSame(dayOfWeek))
        return if (candidate == now.toLocalDate() && time.isBefore(now.toLocalTime())) {
            candidate.plusWeeks(1)
        } else {
            candidate
        }
    }

    private fun parseMonthDayDate(lower: String, now: LocalDateTime): LocalDate? {
        val match = Regex(
            """^(jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*\s+(\d{1,2})(?:st|nd|rd|th)?(?:,?\s+(20\d{2}))?""",
        ).find(lower) ?: return null
        val month = when (match.groupValues[1]) {
            "jan" -> Month.JANUARY
            "feb" -> Month.FEBRUARY
            "mar" -> Month.MARCH
            "apr" -> Month.APRIL
            "may" -> Month.MAY
            "jun" -> Month.JUNE
            "jul" -> Month.JULY
            "aug" -> Month.AUGUST
            "sep" -> Month.SEPTEMBER
            "oct" -> Month.OCTOBER
            "nov" -> Month.NOVEMBER
            "dec" -> Month.DECEMBER
            else -> return null
        }
        val day = match.groupValues[2].toIntOrNull() ?: return null
        val year = match.groupValues[3].takeIf { it.isNotEmpty() }?.toIntOrNull() ?: now.year
        return runCatching { LocalDate.of(year, month, day) }.getOrNull()
    }

    private fun parseSlashDate(lower: String): LocalDate? {
        val match = Regex("""^(\d{1,2})/(\d{1,2})/(20\d{2})""").find(lower) ?: return null
        return runCatching {
            LocalDate.of(
                match.groupValues[3].toInt(),
                match.groupValues[1].toInt(),
                match.groupValues[2].toInt(),
            )
        }.getOrNull()
    }
}

/*
 * Copyright (c) 2026 sameerasw.com
 * License: MIT License
 *
 * Feature Module: Launcher Assistant
 * File: MediaSessionTool.kt
 * Description: Media session playback tools for the launcher assistant.
 */

package com.aislingheart.komorebi.assistant.tools

import android.app.SearchManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.MediaStore
import android.view.KeyEvent
import com.aislingheart.komorebi.data.repository.SettingsRepository
import com.google.gson.JsonElement
import com.google.gson.JsonParser
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.Locale
import java.util.concurrent.TimeUnit

data class ParsedMediaPlayQuery(
    val rawQuery: String,
    val query: String,
    val title: String,
    val artist: String?,
    val requestedAppPackage: String?,
    val requestedAppLabel: String?,
    val focusMimeType: String,
)

data class MusicAppOption(
    val packageName: String,
    val label: String,
)

internal sealed class YouTubeMusicTarget {
    data class Video(val videoId: String, val playlistId: String? = null) : YouTubeMusicTarget()
    data class Playlist(val playlistId: String) : YouTubeMusicTarget()
}

object MediaSessionTool {
    private const val EMPTY_SCHEMA = """{"type":"object","properties":{}}"""

    private const val PLAY_MEDIA_SCHEMA =
        """{"type":"object","properties":{"query":{"type":"string","description":"Song, album, artist, or playlist to play"}},"required":["query"]}"""

    private const val EXTRA_FOCUS_FALLBACK = "android.intent.extra.focus"

    private const val PKG_SPOTIFY = "com.spotify.music"
    private const val PKG_YOUTUBE_MUSIC = "com.google.android.apps.youtube.music"
    private const val PKG_APPLE_MUSIC = "com.apple.android.music"
    private const val PKG_TIDAL = "com.aspiro.tidal"
    private const val PKG_AMAZON_MUSIC = "com.amazon.mp3"
    private const val PKG_SOUNDCLOUD = "com.soundcloud.android"
    private const val PKG_PLEXAMP = "tv.plex.labs.plexamp"
    private const val PKG_SYMFONIUM = "app.symfonik.music.player"
    private const val PKG_POWERAMP = "com.maxmpz.audioplayer"
    private const val PKG_MUSICOLET = "in.krosbits.musicolet"
    private const val PKG_OTO_MUSIC = "com.piyush.music"
    private const val PKG_GONEMAD = "gonemad.gmmp"
    private const val PKG_METRO = "io.github.muntashirakon.Music"
    private const val PKG_RETRO_MUSIC = "code.name.monkey.retromusic"
    private const val PKG_YOUTUBE = "com.google.android.youtube"

    private val DEDICATED_MUSIC_PLAYER_PACKAGES = listOf(
        PKG_YOUTUBE_MUSIC,
        PKG_SPOTIFY,
        PKG_APPLE_MUSIC,
        PKG_TIDAL,
        PKG_AMAZON_MUSIC,
        PKG_SOUNDCLOUD,
        PKG_PLEXAMP,
        PKG_SYMFONIUM,
        PKG_POWERAMP,
        PKG_MUSICOLET,
        PKG_OTO_MUSIC,
        PKG_GONEMAD,
        PKG_METRO,
        PKG_RETRO_MUSIC,
    )

    private const val YTM_SEARCH_ENDPOINT = "https://music.youtube.com/youtubei/v1/search?prettyPrint=false"
    private const val YTM_PARAMS_SONGS = "EgWKAQIIAWoKEAkQBRAKEAMQBA%3D%3D"
    private const val YTM_PARAMS_ALBUMS = "EgWKAQIYAWoKEAkQBRAKEAMQBA%3D%3D"
    private val YTM_JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    private val YTM_VIDEO_ID_REGEX = Regex("^[A-Za-z0-9_-]{11}$")

    private val ytmHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(4, TimeUnit.SECONDS)
            .writeTimeout(3, TimeUnit.SECONDS)
            .build()
    }

    private val KNOWN_MUSIC_PLAYER_PACKAGES = DEDICATED_MUSIC_PLAYER_PACKAGES + PKG_YOUTUBE

    private val KNOWN_APP_LABELS = mapOf(
        PKG_SPOTIFY to "Spotify",
        PKG_YOUTUBE_MUSIC to "YouTube Music",
        PKG_APPLE_MUSIC to "Apple Music",
        PKG_TIDAL to "Tidal",
        PKG_AMAZON_MUSIC to "Amazon Music",
        PKG_SOUNDCLOUD to "SoundCloud",
        PKG_PLEXAMP to "Plexamp",
        PKG_SYMFONIUM to "Symfonium",
        PKG_POWERAMP to "Poweramp",
        PKG_MUSICOLET to "Musicolet",
        PKG_OTO_MUSIC to "Oto Music",
        PKG_GONEMAD to "GoneMAD",
        PKG_METRO to "Metro",
        PKG_RETRO_MUSIC to "Retro Music",
        PKG_YOUTUBE to "YouTube",
    )

    private val KNOWN_BROWSER_PACKAGES = setOf(
        "com.android.chrome",
        "com.chrome.beta",
        "com.chrome.dev",
        "com.chrome.canary",
        "org.mozilla.firefox",
        "org.mozilla.firefox_beta",
        "org.mozilla.fenix",
        "com.microsoft.emmx",
        "com.opera.browser",
        "com.opera.mini.native",
        "com.brave.browser",
        "com.vivaldi.browser",
        "com.sec.android.app.sbrowser",
        "com.duckduckgo.mobile.android",
        "com.kiwibrowser.browser",
        "com.android.browser",
    )

    private val WHITESPACE_REGEX = Regex("\\s+")
    private val APP_SUFFIX_REGEX = Regex(
        "^(.+?)\\s+(?:on|via)\\s+(youtube\\s+music|yt\\s+music|ytm|apple\\s+music|amazon\\s+music|spotify|tidal|sound\\s*cloud|plexamp|youtube|yt)$",
        RegexOption.IGNORE_CASE,
    )
    private val ALBUM_PREFIX_REGEX = Regex("^(?:the\\s+)?album\\s+(.+)$", RegexOption.IGNORE_CASE)
    private val ARTIST_PREFIX_REGEX = Regex("^(?:artist|songs\\s+by|music\\s+by)\\s+(.+)$", RegexOption.IGNORE_CASE)
    private val PLAYLIST_PREFIX_REGEX = Regex("^(?:the\\s+)?playlist\\s+(.+)$", RegexOption.IGNORE_CASE)
    private val BY_ARTIST_REGEX = Regex("^(.+)\\s+by\\s+(.+)$", RegexOption.IGNORE_CASE)

    private fun stripSurroundingQuotes(value: String): String {
        var s = value.trim()
        while (s.length >= 2) {
            val first = s.first()
            val last = s.last()
            val matching = (first == '"' && last == '"') ||
                (first == '\'' && last == '\'') ||
                (first == '\u201C' && last == '\u201D') ||
                (first == '\u2018' && last == '\u2019')
            if (!matching) break
            val inner = s.substring(1, s.length - 1)
            // Don't strip outer quotes from `"Title" by "Artist"` where quotes belong to separate segments.
            if (inner.contains(first) || inner.contains(last)) break
            s = inner.trim()
        }
        return s
    }

    fun parseMediaPlayQuery(raw: String): ParsedMediaPlayQuery {
        val trimmed = stripSurroundingQuotes(raw)
        if (trimmed.isEmpty()) {
            return ParsedMediaPlayQuery(
                rawQuery = "",
                query = "",
                title = "",
                artist = null,
                requestedAppPackage = null,
                requestedAppLabel = null,
                focusMimeType = MediaStore.Audio.Media.ENTRY_CONTENT_TYPE,
            )
        }

        var working = trimmed.replace(WHITESPACE_REGEX, " ")
        var requestedAppPackage: String? = null
        var requestedAppLabel: String? = null

        APP_SUFFIX_REGEX.matchEntire(working)?.let { match ->
            val beforeApp = stripSurroundingQuotes(match.groupValues[1])
            val appToken = match.groupValues[2].trim().lowercase(Locale.ROOT).replace(WHITESPACE_REGEX, " ")
            val resolved = resolveAppAlias(appToken)
            if (beforeApp.isNotEmpty() && resolved != null) {
                working = beforeApp
                requestedAppPackage = resolved.first
                requestedAppLabel = resolved.second
            }
        }

        working = stripSurroundingQuotes(working)

        var focusMimeType = MediaStore.Audio.Media.ENTRY_CONTENT_TYPE
        var isArtistFocus = false

        when {
            ALBUM_PREFIX_REGEX.matches(working) -> {
                working = stripSurroundingQuotes(ALBUM_PREFIX_REGEX.matchEntire(working)!!.groupValues[1])
                focusMimeType = MediaStore.Audio.Albums.ENTRY_CONTENT_TYPE
            }
            ARTIST_PREFIX_REGEX.matches(working) -> {
                working = stripSurroundingQuotes(ARTIST_PREFIX_REGEX.matchEntire(working)!!.groupValues[1])
                focusMimeType = MediaStore.Audio.Artists.ENTRY_CONTENT_TYPE
                isArtistFocus = true
            }
            PLAYLIST_PREFIX_REGEX.matches(working) -> {
                working = stripSurroundingQuotes(PLAYLIST_PREFIX_REGEX.matchEntire(working)!!.groupValues[1])
                @Suppress("DEPRECATION")
                focusMimeType = MediaStore.Audio.Playlists.ENTRY_CONTENT_TYPE
            }
        }

        val title: String
        val artist: String?
        val query: String

        if (isArtistFocus) {
            title = working
            artist = working.ifBlank { null }
            query = working
        } else {
            val byMatch = BY_ARTIST_REGEX.matchEntire(working)
            if (byMatch != null) {
                title = stripSurroundingQuotes(byMatch.groupValues[1])
                artist = stripSurroundingQuotes(byMatch.groupValues[2]).ifBlank { null }
                query = if (artist != null) "$title $artist" else title
            } else {
                title = working
                artist = null
                query = working
            }
        }

        return ParsedMediaPlayQuery(
            rawQuery = trimmed,
            query = query,
            title = title,
            artist = artist,
            requestedAppPackage = requestedAppPackage,
            requestedAppLabel = requestedAppLabel,
            focusMimeType = focusMimeType,
        )
    }

    private fun resolveAppAlias(normalizedAlias: String): Pair<String, String>? = when (normalizedAlias) {
        "spotify" -> PKG_SPOTIFY to "Spotify"
        "youtube music", "yt music", "ytm" -> PKG_YOUTUBE_MUSIC to "YouTube Music"
        "apple music" -> PKG_APPLE_MUSIC to "Apple Music"
        "tidal" -> PKG_TIDAL to "Tidal"
        "soundcloud", "sound cloud" -> PKG_SOUNDCLOUD to "SoundCloud"
        "amazon music" -> PKG_AMAZON_MUSIC to "Amazon Music"
        "plexamp" -> PKG_PLEXAMP to "Plexamp"
        "youtube", "yt" -> PKG_YOUTUBE to "YouTube"
        else -> null
    }

    fun tools(): List<AssistantTool> = listOf(
        AssistantTool(
            id = "media_play",
            title = "Play Media",
            description = "Resume playback on the active media session",
            keywords = listOf("play", "resume", "media", "music"),
            parametersJson = EMPTY_SCHEMA,
            execute = { context, _ -> play(context) },
        ),
        AssistantTool(
            id = "media_pause",
            title = "Pause Media",
            description = "Pause playback on the active media session",
            keywords = listOf("pause", "stop", "media", "music"),
            parametersJson = EMPTY_SCHEMA,
            execute = { context, _ -> pause(context) },
        ),
        AssistantTool(
            id = "media_toggle",
            title = "Toggle Media Playback",
            description = "Play or pause the active media session",
            keywords = listOf("play pause", "toggle media", "media", "music", "resume"),
            parametersJson = EMPTY_SCHEMA,
            execute = { context, _ -> toggle(context) },
        ),
        AssistantTool(
            id = "media_next",
            title = "Next Track",
            description = "Skip to the next track on the active media session",
            keywords = listOf("next track", "next song", "skip", "media", "music"),
            parametersJson = EMPTY_SCHEMA,
            execute = { context, _ -> skip(context, next = true) },
        ),
        AssistantTool(
            id = "media_previous",
            title = "Previous Track",
            description = "Skip to the previous track on the active media session",
            keywords = listOf("previous track", "previous song", "back", "media", "music"),
            parametersJson = EMPTY_SCHEMA,
            execute = { context, _ -> skip(context, next = false) },
        ),
        AssistantTool(
            id = "play_media",
            title = "Play Media Search",
            description = "Play a searched song, album, artist, or playlist directly in a music app",
            keywords = listOf("play media", "play song", "play album", "play artist", "listen to", "music search"),
            parametersJson = PLAY_MEDIA_SCHEMA,
            execute = { context, args -> playFromSearch(context, args) },
        ),
    )

    fun playQueryDirectly(context: Context, rawQuery: String): ToolResult {
        val parsed = parseMediaPlayQuery(rawQuery)
        if (parsed.query.isBlank()) {
            return ToolResult(false, "A media search query is required.")
        }

        val extras = buildMediaPlayExtras(parsed)
        val preferredAppPackage = SettingsRepository(context.applicationContext)
            .getDefaultMusicAppPackage()
            .takeIf { it.isNotBlank() && isPackageInstalled(context, it) }
        val sessions = activeSessions(context)
        val orderedActivePackages = sessions
            .sortedWith(
                compareByDescending<MediaController> { it.playbackState?.state == PlaybackState.STATE_PLAYING }
                    .thenByDescending { it.playbackState?.state != PlaybackState.STATE_ERROR }
                    .thenByDescending { it.packageName in DEDICATED_MUSIC_PLAYER_PACKAGES },
            )
            .map { it.packageName }
            .distinct()

        val baseIntent = Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            putExtras(extras)
        }
        val resolvedPackages = resolvePlayFromSearchPackages(context, baseIntent)
        val browserPackages = resolvedBrowserPackages(context)
        val targetPackage = selectTargetMediaPackage(
            resolvedPackages = resolvedPackages,
            requestedAppPackage = parsed.requestedAppPackage,
            preferredAppPackage = preferredAppPackage,
            activeControllerPackages = orderedActivePackages,
            selfPackageName = context.packageName,
            browserPackages = browserPackages,
        )

        // Priority 1: Direct track/album deep-link resolution for YouTube Music / YouTube so the
        // matched song immediately starts playing instead of landing on an in-app search page.
        val directYouTubePkg = when {
            parsed.requestedAppPackage == PKG_YOUTUBE_MUSIC || parsed.requestedAppPackage == PKG_YOUTUBE ->
                parsed.requestedAppPackage
            parsed.requestedAppPackage != null -> null
            preferredAppPackage == PKG_YOUTUBE_MUSIC || preferredAppPackage == PKG_YOUTUBE ->
                preferredAppPackage
            preferredAppPackage != null -> null
            targetPackage == PKG_YOUTUBE_MUSIC || targetPackage == PKG_YOUTUBE -> targetPackage
            isPackageInstalled(context, PKG_YOUTUBE_MUSIC) &&
                orderedActivePackages.firstOrNull { it in DEDICATED_MUSIC_PLAYER_PACKAGES } == null ->
                PKG_YOUTUBE_MUSIC
            else -> null
        }
        if (directYouTubePkg != null && isPackageInstalled(context, directYouTubePkg)) {
            val resolvedTarget = resolveYouTubeMusicTarget(parsed)
            if (resolvedTarget != null) {
                val watchUrl = buildYouTubeWatchUrl(
                    target = resolvedTarget,
                    forYouTubeApp = directYouTubePkg == PKG_YOUTUBE,
                )
                val watchIntent = Intent(Intent.ACTION_VIEW, Uri.parse(watchUrl)).apply {
                    setPackage(directYouTubePkg)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                val launched = runCatching {
                    context.startActivity(watchIntent)
                    true
                }.getOrDefault(false)
                if (launched) {
                    val appName = appLabel(
                        context = context,
                        packageName = directYouTubePkg,
                        fallbackLabel = parsed.requestedAppLabel?.takeIf {
                            directYouTubePkg == parsed.requestedAppPackage
                        },
                    )
                    return ToolResult(true, "Playing \"${parsed.title}\" on $appName", directYouTubePkg)
                }
            }
        }

        // Priority 2: Structured MEDIA_PLAY_FROM_SEARCH Activity Intent targeted at a real music player.
        // Using the activity intent before MediaController.playFromSearch avoids silent rejections from
        // streaming apps that restrict third-party MediaSession search calls.

        if (targetPackage != null) {
            val targetedLaunched = runCatching {
                context.startActivity(Intent(baseIntent).setPackage(targetPackage))
                true
            }.getOrDefault(false)
            if (targetedLaunched) {
                val appName = appLabel(
                    context = context,
                    packageName = targetPackage,
                    fallbackLabel = parsed.requestedAppLabel?.takeIf {
                        targetPackage == parsed.requestedAppPackage
                    },
                )
                return ToolResult(true, "Playing \"${parsed.title}\" on $appName", targetPackage)
            }

            val untargetedLaunched = runCatching {
                context.startActivity(Intent(baseIntent))
                true
            }.getOrDefault(false)
            if (untargetedLaunched) {
                return ToolResult(true, "Playing \"${parsed.title}\"")
            }
        } else if (parsed.requestedAppPackage != null) {
            val directRequestedLaunched = runCatching {
                context.startActivity(Intent(baseIntent).setPackage(parsed.requestedAppPackage))
                true
            }.getOrDefault(false)
            if (directRequestedLaunched) {
                val appName = appLabel(
                    context = context,
                    packageName = parsed.requestedAppPackage,
                    fallbackLabel = parsed.requestedAppLabel,
                )
                return ToolResult(true, "Playing \"${parsed.title}\" on $appName", parsed.requestedAppPackage)
            }
        }

        // Priority 2: Local audio file match via MediaStore
        tryPlayLocalAudio(context, parsed)?.let { return it }

        // Priority 3: MediaController.TransportControls.playFromSearch fallback only when no installed
        // app handles MEDIA_PLAY_FROM_SEARCH and an active healthy controller advertises support.
        val controller = selectControllerForPlayFromSearch(sessions, parsed.requestedAppPackage)
        if (controller != null &&
            supportsPlayFromSearch(controller) &&
            controller.playbackState?.state != PlaybackState.STATE_ERROR
        ) {
            val dispatched = runCatching {
                controller.transportControls.playFromSearch(parsed.query, extras)
                true
            }.getOrDefault(false)
            if (dispatched) {
                val appName = appLabel(
                    context = context,
                    packageName = controller.packageName,
                    fallbackLabel = parsed.requestedAppLabel?.takeIf {
                        controller.packageName == parsed.requestedAppPackage
                    },
                )
                return ToolResult(true, "Playing \"${parsed.title}\" on $appName", controller.packageName)
            }
        }

        // Priority 4: Fallback to YouTube Music / YouTube search URL
        val encoded = Uri.encode(parsed.query)
        val fallbackUrl = if (parsed.requestedAppPackage == PKG_YOUTUBE) {
            "https://www.youtube.com/results?search_query=$encoded"
        } else {
            "https://music.youtube.com/search?q=$encoded"
        }
        val fallbackIntent = Intent(Intent.ACTION_VIEW, Uri.parse(fallbackUrl)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(fallbackIntent)
            ToolResult(true, "Opened media search for \"${parsed.title}\"")
        } catch (_: ActivityNotFoundException) {
            ToolResult(false, "No media app can play \"${parsed.title}\" on this device.")
        } catch (e: Exception) {
            ToolResult(false, "Could not start media playback: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    internal fun selectTargetMediaPackage(
        resolvedPackages: List<String>,
        requestedAppPackage: String?,
        activeControllerPackages: List<String>,
        selfPackageName: String,
        browserPackages: Set<String> = KNOWN_BROWSER_PACKAGES,
        preferredAppPackage: String? = null,
    ): String? {
        if (resolvedPackages.isEmpty()) return null
        if (requestedAppPackage != null && requestedAppPackage in resolvedPackages) {
            return requestedAppPackage
        }
        if (!preferredAppPackage.isNullOrBlank() &&
            preferredAppPackage in resolvedPackages &&
            preferredAppPackage != selfPackageName &&
            preferredAppPackage !in browserPackages
        ) {
            return preferredAppPackage
        }
        activeControllerPackages.firstOrNull {
            it in resolvedPackages && it != selfPackageName && it !in browserPackages
        }?.let { return it }
        KNOWN_MUSIC_PLAYER_PACKAGES.firstOrNull { it in resolvedPackages }?.let { return it }
        return resolvedPackages.firstOrNull { it != selfPackageName && it !in browserPackages }
    }

    /**
     * Lists installed music apps on the device (plus an initial "Auto" option) for the
     * Default Music App setting picker.
     */
    fun getInstalledMusicAppOptions(context: Context): List<MusicAppOption> {
        val appContext = context.applicationContext
        val browserPackages = resolvedBrowserPackages(appContext)
        val searchIntent = Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH)
        val resolvedHandlers = resolvePlayFromSearchPackages(appContext, searchIntent)
            .filter { it != appContext.packageName && it !in browserPackages }

        val installedKnown = KNOWN_MUSIC_PLAYER_PACKAGES.filter { isPackageInstalled(appContext, it) }
        val allPackages = (installedKnown + resolvedHandlers).distinct()

        return buildList {
            add(MusicAppOption(packageName = "", label = "Auto"))
            allPackages.forEach { pkg ->
                add(MusicAppOption(packageName = pkg, label = appLabel(appContext, pkg)))
            }
        }
    }

    fun getPreferredMusicAppLabel(context: Context): String? {
        val pkg = SettingsRepository(context.applicationContext).getDefaultMusicAppPackage()
        if (pkg.isBlank() || !isPackageInstalled(context, pkg)) return null
        return appLabel(context, pkg)
    }

    private fun isPackageInstalled(context: Context, packageName: String): Boolean = runCatching {
        val pm = context.packageManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(packageName, 0)
        }
        true
    }.getOrDefault(false)

    private fun resolveYouTubeMusicTarget(parsed: ParsedMediaPlayQuery): YouTubeMusicTarget? {
        val isAlbum = parsed.focusMimeType == MediaStore.Audio.Albums.ENTRY_CONTENT_TYPE
        @Suppress("DEPRECATION")
        val isPlaylist = parsed.focusMimeType == MediaStore.Audio.Playlists.ENTRY_CONTENT_TYPE
        val isArtist = parsed.focusMimeType == MediaStore.Audio.Artists.ENTRY_CONTENT_TYPE

        val primaryParams = when {
            isAlbum -> YTM_PARAMS_ALBUMS
            isPlaylist || isArtist -> null
            else -> YTM_PARAMS_SONGS
        }
        val preferPlaylist = isAlbum || isPlaylist

        queryYouTubeMusicApi(parsed.query, primaryParams)?.let { json ->
            extractYouTubeMusicTarget(json, preferPlaylist = preferPlaylist)?.let { return it }
        }
        // Fallback to unfiltered top result if the filtered tab had no direct playable match.
        if (primaryParams != null) {
            queryYouTubeMusicApi(parsed.query, null)?.let { json ->
                extractYouTubeMusicTarget(json, preferPlaylist = preferPlaylist)?.let { return it }
            }
        }
        return null
    }

    private fun queryYouTubeMusicApi(query: String, params: String?): String? {
        val escapedQuery = com.google.gson.Gson().toJson(query)
        val paramsField = if (params != null) ""","params":"$params"""" else ""
        val bodyJson = """{"context":{"client":{"clientName":"WEB_REMIX","clientVersion":"1.20241120.01.00","hl":"en","gl":"US"}},"query":$escapedQuery$paramsField}"""
        val request = Request.Builder()
            .url(YTM_SEARCH_ENDPOINT)
            .header(
                "User-Agent",
                "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Mobile Safari/537.36",
            )
            .header("Origin", "https://music.youtube.com")
            .header("Referer", "https://music.youtube.com/")
            .post(bodyJson.toRequestBody(YTM_JSON_MEDIA_TYPE))
            .build()
        return runCatching {
            ytmHttpClient.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                resp.body.string()
            }
        }.getOrNull()
    }

    internal fun extractYouTubeMusicTarget(
        jsonResponse: String,
        preferPlaylist: Boolean = false,
    ): YouTubeMusicTarget? {
        if (jsonResponse.isBlank()) return null
        val root = runCatching { JsonParser.parseString(jsonResponse) }.getOrNull() ?: return null
        return findYouTubeMusicTarget(root, preferPlaylist)
    }

    private fun findYouTubeMusicTarget(
        element: JsonElement?,
        preferPlaylist: Boolean,
    ): YouTubeMusicTarget? {
        if (element == null || element.isJsonNull) return null
        if (element.isJsonObject) {
            val obj = element.asJsonObject
            if (preferPlaylist) {
                extractWatchPlaylistTarget(obj)?.let { return it }
            }
            extractWatchVideoTarget(obj)?.let { return it }
            if (!preferPlaylist) {
                extractWatchPlaylistTarget(obj)?.let { return it }
            }
            for ((_, child) in obj.entrySet()) {
                findYouTubeMusicTarget(child, preferPlaylist)?.let { return it }
            }
        } else if (element.isJsonArray) {
            for (item in element.asJsonArray) {
                findYouTubeMusicTarget(item, preferPlaylist)?.let { return it }
            }
        }
        return null
    }

    private fun extractWatchVideoTarget(obj: com.google.gson.JsonObject): YouTubeMusicTarget.Video? {
        val watchEndpoint = obj.get("watchEndpoint")
            ?.takeIf { it.isJsonObject }
            ?.asJsonObject
            ?: return null
        val videoId = watchEndpoint.get("videoId")
            ?.takeIf { it.isJsonPrimitive }
            ?.asString
            ?.trim()
            ?: return null
        if (!YTM_VIDEO_ID_REGEX.matches(videoId)) return null
        val playlistId = watchEndpoint.get("playlistId")
            ?.takeIf { it.isJsonPrimitive }
            ?.asString
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
        return YouTubeMusicTarget.Video(videoId = videoId, playlistId = playlistId)
    }

    private fun extractWatchPlaylistTarget(obj: com.google.gson.JsonObject): YouTubeMusicTarget.Playlist? {
        val watchPlaylistEndpoint = obj.get("watchPlaylistEndpoint")
            ?.takeIf { it.isJsonObject }
            ?.asJsonObject
            ?: return null
        val playlistId = watchPlaylistEndpoint.get("playlistId")
            ?.takeIf { it.isJsonPrimitive }
            ?.asString
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: return null
        return YouTubeMusicTarget.Playlist(playlistId = playlistId)
    }

    internal fun buildYouTubeWatchUrl(
        target: YouTubeMusicTarget,
        forYouTubeApp: Boolean = false,
    ): String {
        val host = if (forYouTubeApp) "https://www.youtube.com" else "https://music.youtube.com"
        return when (target) {
            is YouTubeMusicTarget.Video -> {
                if (!target.playlistId.isNullOrBlank()) {
                    "$host/watch?v=${target.videoId}&list=${target.playlistId}"
                } else {
                    "$host/watch?v=${target.videoId}"
                }
            }
            is YouTubeMusicTarget.Playlist -> "$host/watch?list=${target.playlistId}"
        }
    }

    private fun buildMediaPlayExtras(parsed: ParsedMediaPlayQuery): Bundle = Bundle().apply {
        putString(SearchManager.QUERY, parsed.query)
        putString(MediaStore.EXTRA_MEDIA_FOCUS, parsed.focusMimeType)
        putString(EXTRA_FOCUS_FALLBACK, parsed.focusMimeType)
        putString(MediaStore.EXTRA_MEDIA_TITLE, parsed.title)
        if (!parsed.artist.isNullOrBlank()) {
            putString(MediaStore.EXTRA_MEDIA_ARTIST, parsed.artist)
        }
        if (parsed.focusMimeType == MediaStore.Audio.Albums.ENTRY_CONTENT_TYPE) {
            putString(MediaStore.EXTRA_MEDIA_ALBUM, parsed.title)
        }
        @Suppress("DEPRECATION")
        if (parsed.focusMimeType == MediaStore.Audio.Playlists.ENTRY_CONTENT_TYPE) {
            putString(MediaStore.EXTRA_MEDIA_PLAYLIST, parsed.title)
        }
    }

    private fun selectControllerForPlayFromSearch(
        sessions: List<MediaController>,
        requestedAppPackage: String?,
    ): MediaController? {
        if (sessions.isEmpty()) return null
        if (requestedAppPackage != null) {
            val matching = sessions.filter { it.packageName == requestedAppPackage }
            return matching.firstOrNull { supportsPlayFromSearch(it) }
                ?: matching.firstOrNull { it.packageName in KNOWN_MUSIC_PLAYER_PACKAGES }
        }
        val ordered = sessions.sortedByDescending {
            it.playbackState?.state == PlaybackState.STATE_PLAYING
        }
        return ordered.firstOrNull {
            it.packageName in DEDICATED_MUSIC_PLAYER_PACKAGES && supportsPlayFromSearch(it)
        } ?: ordered.firstOrNull {
            it.packageName in DEDICATED_MUSIC_PLAYER_PACKAGES
        } ?: ordered.firstOrNull {
            supportsPlayFromSearch(it)
        }
    }

    private fun supportsPlayFromSearch(controller: MediaController): Boolean {
        val actions = controller.playbackState?.actions ?: 0L
        return (actions and PlaybackState.ACTION_PLAY_FROM_SEARCH) != 0L
    }

    private fun resolvePlayFromSearchPackages(context: Context, intent: Intent): List<String> = runCatching {
        val pm = context.packageManager
        val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(intent, 0)
        }
        resolved.mapNotNull { it.activityInfo?.packageName }.distinct()
    }.getOrDefault(emptyList())

    private fun resolvedBrowserPackages(context: Context): Set<String> = runCatching {
        val pm = context.packageManager
        val probe = Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
        }
        val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(probe, PackageManager.ResolveInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(probe, 0)
        }
        KNOWN_BROWSER_PACKAGES + resolved.mapNotNull { it.activityInfo?.packageName }
    }.getOrDefault(KNOWN_BROWSER_PACKAGES)

    private fun tryPlayLocalAudio(context: Context, parsed: ParsedMediaPlayQuery): ToolResult? {
        val projection = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
        )
        val isArtistOnly = parsed.focusMimeType == MediaStore.Audio.Artists.ENTRY_CONTENT_TYPE &&
            !parsed.artist.isNullOrBlank()
        val selection = when {
            isArtistOnly -> "${MediaStore.Audio.Media.IS_MUSIC} != 0 AND ${MediaStore.Audio.Media.ARTIST} LIKE ?"
            !parsed.artist.isNullOrBlank() ->
                "${MediaStore.Audio.Media.IS_MUSIC} != 0 AND ${MediaStore.Audio.Media.TITLE} LIKE ? AND ${MediaStore.Audio.Media.ARTIST} LIKE ?"
            else ->
                "${MediaStore.Audio.Media.IS_MUSIC} != 0 AND (${MediaStore.Audio.Media.TITLE} LIKE ? OR ${MediaStore.Audio.Media.DISPLAY_NAME} LIKE ?)"
        }
        val selectionArgs = when {
            isArtistOnly -> arrayOf("%${parsed.artist}%")
            !parsed.artist.isNullOrBlank() -> arrayOf("%${parsed.title}%", "%${parsed.artist}%")
            else -> arrayOf("%${parsed.title}%", "%${parsed.title}%")
        }
        return runCatching {
            context.contentResolver.query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                projection,
                selection,
                selectionArgs,
                "${MediaStore.Audio.Media.TITLE} ASC",
            )?.use { cursor ->
                if (!cursor.moveToFirst()) return@use null
                val idIdx = cursor.getColumnIndex(MediaStore.Audio.Media._ID)
                val titleIdx = cursor.getColumnIndex(MediaStore.Audio.Media.TITLE)
                if (idIdx < 0) return@use null
                val id = cursor.getLong(idIdx)
                val matchedTitle = if (titleIdx >= 0) cursor.getString(titleIdx) else null
                val audioUri = ContentUris.withAppendedId(
                    MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                    id,
                )
                val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(audioUri, "audio/*")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(viewIntent)
                val label = matchedTitle?.takeIf { it.isNotBlank() } ?: parsed.title
                ToolResult(true, "Playing local audio \"$label\"", audioUri.toString())
            }
        }.getOrNull()
    }

    private fun appLabel(
        context: Context,
        packageName: String,
        fallbackLabel: String? = null,
    ): String {
        if (!fallbackLabel.isNullOrBlank()) return fallbackLabel
        return runCatching {
            val pm = context.packageManager
            val appInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getApplicationInfo(packageName, PackageManager.ApplicationInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.getApplicationInfo(packageName, 0)
            }
            pm.getApplicationLabel(appInfo).toString().takeIf { it.isNotBlank() }
        }.getOrNull()
            ?: KNOWN_APP_LABELS[packageName]
            ?: packageName
    }

    private fun play(context: Context): ToolResult = withController(
        context = context,
        fallbackKeyCode = KeyEvent.KEYCODE_MEDIA_PLAY,
        fallbackSuccessMessage = "Sent play media command",
    ) { controller ->
        controller.transportControls.play()
        "Playing ${controller.packageName}"
    }

    private fun pause(context: Context): ToolResult = withController(
        context = context,
        fallbackKeyCode = KeyEvent.KEYCODE_MEDIA_PAUSE,
        fallbackSuccessMessage = "Sent pause media command",
    ) { controller ->
        controller.transportControls.pause()
        "Paused ${controller.packageName}"
    }

    private fun toggle(context: Context): ToolResult = withController(
        context = context,
        fallbackKeyCode = KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
        fallbackSuccessMessage = "Toggled media playback",
    ) { controller ->
        val state = controller.playbackState?.state
        if (state == PlaybackState.STATE_PLAYING) {
            controller.transportControls.pause()
            "Paused ${controller.packageName}"
        } else {
            controller.transportControls.play()
            "Playing ${controller.packageName}"
        }
    }

    private fun skip(
        context: Context,
        next: Boolean,
    ): ToolResult = withController(
        context = context,
        fallbackKeyCode = if (next) KeyEvent.KEYCODE_MEDIA_NEXT else KeyEvent.KEYCODE_MEDIA_PREVIOUS,
        fallbackSuccessMessage = if (next) "Skipped to next track" else "Skipped to previous track",
    ) { controller ->
        if (next) {
            controller.transportControls.skipToNext()
            "Skipped to next track"
        } else {
            controller.transportControls.skipToPrevious()
            "Skipped to previous track"
        }
    }

    private fun playFromSearch(context: Context, args: Map<String, String>): ToolResult {
        val query = (args["query"] ?: args["q"] ?: args["text"])?.trim().orEmpty()
        if (query.isBlank()) {
            return ToolResult(false, "A media search query is required.")
        }
        return playQueryDirectly(context, query)
    }

    private fun withController(
        context: Context,
        fallbackKeyCode: Int,
        fallbackSuccessMessage: String,
        block: (MediaController) -> String,
    ): ToolResult {
        val controller = activeController(context)
        if (controller != null) {
            return try {
                ToolResult(true, block(controller), controller.packageName)
            } catch (e: Exception) {
                ToolResult(false, "Media control failed: ${e.message ?: e.javaClass.simpleName}")
            }
        }
        if (dispatchMediaKey(context, fallbackKeyCode)) {
            return ToolResult(true, fallbackSuccessMessage)
        }
        return ToolResult(
            false,
            "No active media session. Start playback in a media app and grant notification listener access.",
        )
    }

    private fun dispatchMediaKey(context: Context, keyCode: Int): Boolean {
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return false
        return runCatching {
            val now = SystemClock.uptimeMillis()
            audioManager.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0))
            audioManager.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0))
            true
        }.getOrDefault(false)
    }

    private fun activeSessions(context: Context): List<MediaController> {
        return try {
            val manager = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager
                ?: return emptyList()
            val component = ComponentName(
                context,
                "com.aislingheart.komorebi.services.NotificationListener",
            )
            manager.getActiveSessions(component)
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun activeController(context: Context): MediaController? {
        val sessions = activeSessions(context)
        return sessions.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
            ?: sessions.firstOrNull { it.playbackState != null }
            ?: sessions.firstOrNull()
    }
}

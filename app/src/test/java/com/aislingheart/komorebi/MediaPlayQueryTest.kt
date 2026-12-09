package com.aislingheart.komorebi

import android.provider.MediaStore
import com.aislingheart.komorebi.assistant.tools.MediaSessionTool
import com.aislingheart.komorebi.assistant.tools.YouTubeMusicTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MediaPlayQueryTest {

    @Test
    fun plainSongDefaultsToAudioEntryFocus() {
        val parsed = MediaSessionTool.parseMediaPlayQuery("  Bohemian Rhapsody  ")
        assertEquals("Bohemian Rhapsody", parsed.rawQuery)
        assertEquals("Bohemian Rhapsody", parsed.query)
        assertEquals("Bohemian Rhapsody", parsed.title)
        assertNull(parsed.artist)
        assertNull(parsed.requestedAppPackage)
        assertNull(parsed.requestedAppLabel)
        assertEquals(MediaStore.Audio.Media.ENTRY_CONTENT_TYPE, parsed.focusMimeType)
    }

    @Test
    fun songByArtistExtractsTitleAndArtist() {
        val parsed = MediaSessionTool.parseMediaPlayQuery("Blinding Lights by The Weeknd")
        assertEquals("Blinding Lights", parsed.title)
        assertEquals("The Weeknd", parsed.artist)
        assertEquals("Blinding Lights The Weeknd", parsed.query)
        assertNull(parsed.requestedAppPackage)
        assertEquals(MediaStore.Audio.Media.ENTRY_CONTENT_TYPE, parsed.focusMimeType)

        val withByInTitle = MediaSessionTool.parseMediaPlayQuery("Stand By Me by Ben E. King")
        assertEquals("Stand By Me", withByInTitle.title)
        assertEquals("Ben E. King", withByInTitle.artist)
        assertEquals("Stand By Me Ben E. King", withByInTitle.query)
    }

    @Test
    fun parsesAppSuffixesForKnownMusicApps() {
        val spotify = MediaSessionTool.parseMediaPlayQuery("Bohemian Rhapsody by Queen on Spotify")
        assertEquals("Bohemian Rhapsody", spotify.title)
        assertEquals("Queen", spotify.artist)
        assertEquals("Bohemian Rhapsody Queen", spotify.query)
        assertEquals("com.spotify.music", spotify.requestedAppPackage)
        assertEquals("Spotify", spotify.requestedAppLabel)

        val ytMusic = MediaSessionTool.parseMediaPlayQuery("Nights on YouTube Music")
        assertEquals("Nights", ytMusic.title)
        assertEquals("com.google.android.apps.youtube.music", ytMusic.requestedAppPackage)
        assertEquals("YouTube Music", ytMusic.requestedAppLabel)

        val ytMusicShort = MediaSessionTool.parseMediaPlayQuery("Nights on yt music")
        assertEquals("com.google.android.apps.youtube.music", ytMusicShort.requestedAppPackage)

        val ytm = MediaSessionTool.parseMediaPlayQuery("Nights on ytm")
        assertEquals("com.google.android.apps.youtube.music", ytm.requestedAppPackage)

        val appleMusic = MediaSessionTool.parseMediaPlayQuery("Clocks on Apple Music")
        assertEquals("Clocks", appleMusic.title)
        assertEquals("com.apple.android.music", appleMusic.requestedAppPackage)
        assertEquals("Apple Music", appleMusic.requestedAppLabel)

        val tidal = MediaSessionTool.parseMediaPlayQuery("Time on Tidal")
        assertEquals("com.aspiro.tidal", tidal.requestedAppPackage)
        assertEquals("Tidal", tidal.requestedAppLabel)

        val soundcloud = MediaSessionTool.parseMediaPlayQuery("Lofi Mix on SoundCloud")
        assertEquals("com.soundcloud.android", soundcloud.requestedAppPackage)
        assertEquals("SoundCloud", soundcloud.requestedAppLabel)

        val amazonMusic = MediaSessionTool.parseMediaPlayQuery("Yellow on Amazon Music")
        assertEquals("com.amazon.mp3", amazonMusic.requestedAppPackage)
        assertEquals("Amazon Music", amazonMusic.requestedAppLabel)

        val plexamp = MediaSessionTool.parseMediaPlayQuery("Paranoid Android on Plexamp")
        assertEquals("tv.plex.labs.plexamp", plexamp.requestedAppPackage)
        assertEquals("Plexamp", plexamp.requestedAppLabel)

        val youtube = MediaSessionTool.parseMediaPlayQuery("Tiny Desk Concert on YouTube")
        assertEquals("Tiny Desk Concert", youtube.title)
        assertEquals("com.google.android.youtube", youtube.requestedAppPackage)
        assertEquals("YouTube", youtube.requestedAppLabel)
    }

    @Test
    fun parsesAlbumArtistAndPlaylistFocusPrefixes() {
        val album = MediaSessionTool.parseMediaPlayQuery("album Random Access Memories by Daft Punk on Apple Music")
        assertEquals("Random Access Memories", album.title)
        assertEquals("Daft Punk", album.artist)
        assertEquals("Random Access Memories Daft Punk", album.query)
        assertEquals(MediaStore.Audio.Albums.ENTRY_CONTENT_TYPE, album.focusMimeType)
        assertEquals("com.apple.android.music", album.requestedAppPackage)

        val artist = MediaSessionTool.parseMediaPlayQuery("artist Radiohead")
        assertEquals("Radiohead", artist.title)
        assertEquals("Radiohead", artist.artist)
        assertEquals("Radiohead", artist.query)
        assertEquals(MediaStore.Audio.Artists.ENTRY_CONTENT_TYPE, artist.focusMimeType)

        val songsBy = MediaSessionTool.parseMediaPlayQuery("songs by Taylor Swift")
        assertEquals("Taylor Swift", songsBy.title)
        assertEquals("Taylor Swift", songsBy.artist)
        assertEquals(MediaStore.Audio.Artists.ENTRY_CONTENT_TYPE, songsBy.focusMimeType)

        val musicBy = MediaSessionTool.parseMediaPlayQuery("music by Daft Punk on Spotify")
        assertEquals("Daft Punk", musicBy.title)
        assertEquals("Daft Punk", musicBy.artist)
        assertEquals("com.spotify.music", musicBy.requestedAppPackage)
        assertEquals(MediaStore.Audio.Artists.ENTRY_CONTENT_TYPE, musicBy.focusMimeType)

        val playlist = MediaSessionTool.parseMediaPlayQuery("playlist Discover Weekly on Spotify")
        assertEquals("Discover Weekly", playlist.title)
        assertNull(playlist.artist)
        assertEquals("Discover Weekly", playlist.query)
        @Suppress("DEPRECATION")
        assertEquals(MediaStore.Audio.Playlists.ENTRY_CONTENT_TYPE, playlist.focusMimeType)
        assertEquals("com.spotify.music", playlist.requestedAppPackage)
    }

    @Test
    fun stripsSurroundingQuotesFromSongAndArtistQueries() {
        val quotedSong = MediaSessionTool.parseMediaPlayQuery("\"Bohemian Rhapsody\"")
        assertEquals("Bohemian Rhapsody", quotedSong.title)
        assertEquals("Bohemian Rhapsody", quotedSong.query)

        val quotedWithApp = MediaSessionTool.parseMediaPlayQuery("\"Blinding Lights\" by \"The Weeknd\" on Spotify")
        assertEquals("Blinding Lights", quotedWithApp.title)
        assertEquals("The Weeknd", quotedWithApp.artist)
        assertEquals("Blinding Lights The Weeknd", quotedWithApp.query)
        assertEquals("com.spotify.music", quotedWithApp.requestedAppPackage)

        val curlyQuoted = MediaSessionTool.parseMediaPlayQuery("\u201CNights\u201D on YouTube Music")
        assertEquals("Nights", curlyQuoted.title)
        assertEquals("com.google.android.apps.youtube.music", curlyQuoted.requestedAppPackage)
    }

    @Test
    fun handlesBlankAndWhitespaceQueriesSafely() {
        val empty = MediaSessionTool.parseMediaPlayQuery("")
        assertEquals("", empty.rawQuery)
        assertEquals("", empty.query)
        assertEquals("", empty.title)
        assertNull(empty.artist)
        assertNull(empty.requestedAppPackage)
        assertNull(empty.requestedAppLabel)
        assertEquals(MediaStore.Audio.Media.ENTRY_CONTENT_TYPE, empty.focusMimeType)

        val spaces = MediaSessionTool.parseMediaPlayQuery("   \t  ")
        assertEquals("", spaces.query)
        assertEquals("", spaces.title)
    }

    @Test
    fun targetMediaPackageSelectionFollowsPriorityAndSkipsBrowsers() {
        val resolved = listOf(
            "com.android.chrome",
            "com.aislingheart.komorebi",
            "com.google.android.apps.youtube.music",
            "com.spotify.music",
        )

        // 1. Explicit requested app wins
        assertEquals(
            "com.google.android.apps.youtube.music",
            MediaSessionTool.selectTargetMediaPackage(
                resolvedPackages = resolved,
                requestedAppPackage = "com.google.android.apps.youtube.music",
                activeControllerPackages = listOf("com.spotify.music"),
                selfPackageName = "com.aislingheart.komorebi",
            ),
        )

        // 2. User-configured preferred music app wins over active session and default list
        assertEquals(
            "com.spotify.music",
            MediaSessionTool.selectTargetMediaPackage(
                resolvedPackages = resolved,
                requestedAppPackage = null,
                preferredAppPackage = "com.spotify.music",
                activeControllerPackages = listOf("com.google.android.apps.youtube.music"),
                selfPackageName = "com.aislingheart.komorebi",
            ),
        )

        // Explicit 'on <app>' in query still overrides the preferred music app setting
        assertEquals(
            "com.google.android.apps.youtube.music",
            MediaSessionTool.selectTargetMediaPackage(
                resolvedPackages = resolved,
                requestedAppPackage = "com.google.android.apps.youtube.music",
                preferredAppPackage = "com.spotify.music",
                activeControllerPackages = listOf("com.spotify.music"),
                selfPackageName = "com.aislingheart.komorebi",
            ),
        )

        // 3. Active controller wins when no specific or preferred app requested
        assertEquals(
            "com.google.android.apps.youtube.music",
            MediaSessionTool.selectTargetMediaPackage(
                resolvedPackages = resolved,
                requestedAppPackage = null,
                activeControllerPackages = listOf("com.google.android.apps.youtube.music"),
                selfPackageName = "com.aislingheart.komorebi",
            ),
        )

        // 3. Dedicated music player priority order when no active controller (YouTube Music first)
        assertEquals(
            "com.google.android.apps.youtube.music",
            MediaSessionTool.selectTargetMediaPackage(
                resolvedPackages = resolved,
                requestedAppPackage = null,
                activeControllerPackages = emptyList(),
                selfPackageName = "com.aislingheart.komorebi",
            ),
        )

        // 4. Skips browsers and Komorebi itself
        assertNull(
            MediaSessionTool.selectTargetMediaPackage(
                resolvedPackages = listOf("com.android.chrome", "com.aislingheart.komorebi"),
                requestedAppPackage = null,
                activeControllerPackages = listOf("com.android.chrome"),
                selfPackageName = "com.aislingheart.komorebi",
            ),
        )
    }

    @Test
    fun extractsYouTubeMusicVideoAndPlaylistTargetsAndBuildsWatchUrls() {
        val songJson = """
            {
              "contents": {
                "tabbedSearchResultsRenderer": {
                  "tabs": [
                    {
                      "watchEndpoint": {
                        "videoId": "BSTsnWoslP4",
                        "playlistId": "RDAMVMBSTsnWoslP4"
                      }
                    }
                  ]
                }
              }
            }
        """.trimIndent()
        val videoTarget = MediaSessionTool.extractYouTubeMusicTarget(songJson, preferPlaylist = false)
        assertEquals(YouTubeMusicTarget.Video("BSTsnWoslP4", "RDAMVMBSTsnWoslP4"), videoTarget)
        assertEquals(
            "https://music.youtube.com/watch?v=BSTsnWoslP4&list=RDAMVMBSTsnWoslP4",
            MediaSessionTool.buildYouTubeWatchUrl(videoTarget!!, forYouTubeApp = false),
        )
        assertEquals(
            "https://www.youtube.com/watch?v=BSTsnWoslP4&list=RDAMVMBSTsnWoslP4",
            MediaSessionTool.buildYouTubeWatchUrl(videoTarget, forYouTubeApp = true),
        )

        val albumJson = """
            {
              "items": [
                {
                  "watchPlaylistEndpoint": {
                    "playlistId": "OLAK5uy_kNhM2yaBTOVwrcZJepB1C9P3-n5_Sfy5c"
                  }
                }
              ]
            }
        """.trimIndent()
        val albumTarget = MediaSessionTool.extractYouTubeMusicTarget(albumJson, preferPlaylist = true)
        assertEquals(
            YouTubeMusicTarget.Playlist("OLAK5uy_kNhM2yaBTOVwrcZJepB1C9P3-n5_Sfy5c"),
            albumTarget,
        )
        assertEquals(
            "https://music.youtube.com/watch?list=OLAK5uy_kNhM2yaBTOVwrcZJepB1C9P3-n5_Sfy5c",
            MediaSessionTool.buildYouTubeWatchUrl(albumTarget!!),
        )

        assertNull(MediaSessionTool.extractYouTubeMusicTarget("{}"))
        assertNull(MediaSessionTool.extractYouTubeMusicTarget("not json"))
    }
}

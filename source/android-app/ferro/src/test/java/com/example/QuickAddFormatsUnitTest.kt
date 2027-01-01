package com.example

import com.example.core.ParsedYtDlpFormat
import com.example.core.ParsedYtDlpMedia
import com.example.core.QuickAddFormats
import com.example.core.QuickAddSheetState
import com.example.data.model.MediaKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class QuickAddFormatsUnitTest {
    private fun f(id: String, height: Int? = null, tbr: Double = 0.0, audio: Boolean = height == null, note: String = "", protocol: String = "https", fps: Double? = null) =
        ParsedYtDlpFormat(
            formatId = id, ext = "mp4", url = "https://cdn.example/$id", vcodec = "", acodec = "",
            hasVideo = height != null, hasAudio = audio, width = null, height = height, fps = fps, tbr = tbr,
            filesize = null, formatNote = note, protocol = protocol, httpHeaders = emptyMap()
        )

    private val video1080 = f("137", 1080, 2000.0)
    private val sound = f("140", tbr = 129.0, note = "medium")
    private val media = ParsedYtDlpMedia(
        id = "x", title = "t", author = "a", durationMs = 1, thumbnailUrl = "", streamUrl = "https://cdn.example/top",
        webpageUrl = "", ext = "mp4", httpHeaders = emptyMap(), formats = emptyList(),
        requestedFormats = listOf(video1080, sound), isDash = true, chapters = emptyList()
    )

    @Test
    fun `each size is listed once with its highest bitrate and playlists are left out`() {
        val list = QuickAddFormats.pictures(
            listOf(f("a", 720, 900.0), f("b", 1080, 1300.0), video1080, f("hls", 2160, 9000.0, protocol = "m3u8_native"), sound)
        )
        assertEquals(listOf("137", "a"), list.map { it.formatId })
        assertEquals("1080p60", QuickAddFormats.pictureLabel(f("c", 1080, fps = 60.0)))
        assertEquals("1080p", QuickAddFormats.pictureLabel(f("c", 1080, fps = 30.0)))
        assertEquals("1080p", QuickAddFormats.pictureLabel(f("c", 1920).copy(width = 1080)))
    }

    @Test
    fun `the original sound comes first in every grade and each dubbed track once`() {
        val list = QuickAddFormats.sounds(
            listOf(
                f("139-0", tbr = 48.0, note = "Vietnamese, low"), f("140-0", tbr = 129.4, note = "Vietnamese, medium"),
                f("140-5", tbr = 129.5, note = "German, medium"),
                f("139-23", tbr = 48.0, note = "English (US) original (default), low"),
                f("140-23", tbr = 129.3, note = "English (US) original (default), medium"),
                f("140-drc", tbr = 200.0, note = "medium, DRC"), video1080
            )
        )
        assertEquals(listOf("140-23", "139-23", "140-5", "140-0"), list.map { it.formatId })
        assertEquals("Vietnamese • 129 kbps • MP4", QuickAddFormats.soundLabel(list.last()))
        assertEquals("English (US) original • 129 kbps • MP4", QuickAddFormats.soundLabel(list.first()))
        assertEquals("129 kbps • MP4", QuickAddFormats.soundLabel(sound))
    }

    @Test
    fun `the choice reaches yt-dlp and nothing chosen keeps the usual one`() {
        val both = f("22", 720, audio = true)
        assertNull(QuickAddFormats.selector(MediaKind.VIDEO, null, null))
        assertEquals("137+140", QuickAddFormats.selector(MediaKind.VIDEO, video1080, sound))
        assertEquals("22", QuickAddFormats.selector(MediaKind.VIDEO, both, sound))
        assertEquals("140", QuickAddFormats.selector(MediaKind.AUDIO, video1080, sound))
        assertNull(QuickAddFormats.selector(MediaKind.AUDIO, video1080, null))
        // The download reads its choice back from a command split at spaces
        listOf(video1080 to null, null to sound).forEach { (v, a) ->
            assertEquals(false, QuickAddFormats.selector(MediaKind.VIDEO, v, a)!!.contains(" "))
        }
    }

    @Test
    fun `sound alone is taken from a looked-up video when it has its own file`() {
        val soundOnly = QuickAddFormats.soundOnly(media)!!
        assertEquals("https://cdn.example/140", soundOnly.streamUrl)
        assertNull(soundOnly.dashVideoFormat)
        assertNull(QuickAddFormats.soundOnly(media.copy(requestedFormats = emptyList())))
    }

    @Test
    fun `Play is ready only once the link is looked up`() {
        val pasted = QuickAddSheetState(isVisible = true, urlInput = "https://youtu.be/x")
        assertEquals(false, QuickAddSheetState(isVisible = true).readyToPlay)
        assertEquals(false, pasted.readyToPlay)
        assertEquals(false, pasted.copy(isProbing = true).readyToPlay)
        assertEquals(true, pasted.copy(probeSummary = "ok").readyToPlay)
        assertEquals(true, pasted.copy(probeError = "failed").readyToPlay)
        assertEquals(true, pasted.copy(urlInput = "https://cdn.example/a.mp4").readyToPlay)
    }
}

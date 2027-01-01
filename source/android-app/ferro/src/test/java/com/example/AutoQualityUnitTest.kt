package com.example

import com.example.core.AutoQuality
import com.example.core.NetworkStallJudge
import com.example.core.ParsedYtDlpFormat
import com.example.core.ParsedYtDlpMedia
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoQualityUnitTest {
    private fun f(id: String, height: Int?, tbr: Double?, protocol: String = "https", sound: Boolean = false, picture: Boolean = true) =
        ParsedYtDlpFormat(
            formatId = id, ext = "mp4", url = "https://x/$id", vcodec = if (picture) "v" else "none", acodec = if (sound) "a" else "none",
            hasVideo = picture, hasAudio = sound, width = height?.let { it * 16 / 9 }, height = height, fps = 60.0, tbr = tbr,
            filesize = null, formatNote = "", protocol = protocol, httpHeaders = emptyMap()
        )

    // Big Buck Bunny 60fps 4K, as YouTube offers it
    private val bunny = listOf(
        f("2160vp9", 2160, 18517.0), f("2160av1", 2160, 8844.0), f("2160hls", 2160, 27993.0, "m3u8_native"),
        f("1440vp9", 1440, 6579.0), f("1440av1", 1440, 4110.0), f("1440hls", 1440, 13985.0, "m3u8_native"),
        f("1080avc", 1080, 3557.0), f("1080vp9", 1080, 3289.0), f("1080av1", 1080, 1713.0)
    )

    @Test
    fun opensAt1440pAtItsLowestBitrateThenGoesDownRungByRung() {
        val walked = generateSequence(AutoQuality.start(bunny)) { AutoQuality.next(bunny, it.formatId) }.map { it.formatId }.toList()
        assertEquals(listOf("1440av1", "1080avc", "1080vp9", "1080av1"), walked)
        assertEquals("1440vp9", AutoQuality.next(bunny, "2160av1")?.formatId)
        assertEquals("only", AutoQuality.start(listOf(f("only", 2160, 9000.0)))?.formatId)
    }

    @Test
    fun aSmallerSizeThatNeedsMoreDataIsPassedOver() {
        val formats = listOf(f("a", 2160, 5000.0), f("b", 1440, 9000.0), f("c", 1440, 4000.0))
        assertEquals("c", AutoQuality.next(formats, "a")?.formatId)
    }

    @Test
    fun unknownBitratesAndPlaylistOnlySitesStillWork() {
        val unknown = listOf(f("hd", 720, null), f("sd", 360, null))
        assertEquals("hd", AutoQuality.start(unknown)?.formatId)
        assertEquals("sd", AutoQuality.next(unknown, "hd")?.formatId)
        assertNull(AutoQuality.next(unknown, "sd"))
        assertEquals("k", AutoQuality.start(listOf(f("?", 1080, null), f("k", 1080, 900.0)))?.formatId)
        assertEquals("low", AutoQuality.start(listOf(f("low", 1080, 1.0, "m3u8_native"), f("high", 1080, 2.0, "m3u8_native")))?.formatId)
        assertNull(AutoQuality.start(emptyList()))
        assertNull(AutoQuality.next(bunny, null))
    }

    @Test
    fun keepsTheChosenSoundAndDropsItWhenThePictureHasItsOwn() {
        val sound = f("snd", null, 130.0, sound = true, picture = false)
        val media = ParsedYtDlpMedia(
            id = "i", title = "t", author = "", durationMs = 1L, thumbnailUrl = "", streamUrl = "", webpageUrl = "", ext = "mp4",
            httpHeaders = emptyMap(), formats = bunny + sound, requestedFormats = listOf(bunny[0], sound), isDash = true, chapters = emptyList()
        )
        val dash = AutoQuality.playing(media, bunny[1])
        assertEquals("2160av1", dash.dashVideoFormat?.formatId)
        assertEquals("snd", dash.dashAudioFormat?.formatId)
        val whole = AutoQuality.playing(media, f("18", 360, 500.0, sound = true))
        assertEquals("https://x/18", whole.streamUrl)
        assertNull(whole.dashAudioFormat)
        assertEquals(media, AutoQuality.playing(media, null))
    }

    @Test
    fun thePausesOfTheLockedPhoneStepDown() {
        // Seen on 2026-12-25: 3.2 s, then 1.5 s after six seconds of sound, then 4.3 s after two
        val judge = NetworkStallJudge()
        judge.moving(0L)
        assertEquals(2_500L, judge.waiting(20_000L))
        judge.moving(23_200L)
        assertEquals(0L, judge.waiting(29_000L))
    }

    @Test
    fun fillingUpAfterAStartOrSeekIsNotAStutter() {
        val judge = NetworkStallJudge()
        judge.moving(0L)
        assertEquals(8_000L, judge.waiting(1_000L))
        judge.moving(3_000L)
        assertEquals(2_500L, judge.waiting(5_000L))
        judge.moving(6_000L)
        assertEquals(0L, judge.waiting(7_000L))
        judge.reset()
        assertEquals(8_000L, judge.waiting(8_000L))
    }

    @Test
    fun aLonePauseLongAgoDoesNotCount() {
        val judge = NetworkStallJudge()
        judge.moving(0L)
        judge.waiting(10_000L)
        judge.moving(11_000L)
        assertTrue(judge.waiting(90_000L) > 0L)
    }
}

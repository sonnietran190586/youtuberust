package com.example

import com.example.core.SharePolicy
import com.example.core.ShareTarget
import com.example.core.music.CoverMatchPolicy
import com.example.core.music.CoverLetter
import com.example.core.music.MusicQueue
import com.example.core.music.OnlineCoverSearch
import com.example.core.music.RepeatMode
import com.example.core.music.Song
import com.example.core.music.SongFilter
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicPoliciesUnitTest {
    private fun song(n: Int) = Song("k$n", "Song $n", "Artist", 1000L)
    private val songs = (1..5).map(::song)
    private fun queue(start: Int = 0, shuffle: Boolean = false, repeat: RepeatMode = RepeatMode.OFF) =
        MusicQueue.of(songs, songs[start], shuffle, repeat, Random(7))

    @Test fun `plays in order and stops after the last song`() {
        var q: MusicQueue? = queue()
        val played = mutableListOf<String>()
        while (q != null) { played += q.current.key; q = q.next(auto = true) }
        assertEquals(songs.map { it.key }, played)
    }

    @Test fun `repeat all goes round and repeat one only holds when the song ends by itself`() {
        assertEquals("k1", queue(4, repeat = RepeatMode.ALL).next(auto = true)!!.current.key)
        val one = queue(1, repeat = RepeatMode.ONE)
        assertEquals("k2", one.next(auto = true)!!.current.key)
        assertEquals("k3", one.next(auto = false)!!.current.key)
    }

    @Test fun `shuffle starts with the chosen song and plays each song once`() {
        val q = queue(2, shuffle = true)
        assertEquals("k3", q.current.key)
        assertEquals(songs.toSet(), q.order.toSet())
        assertEquals(songs.size, q.order.size)
    }

    @Test fun `turning shuffle off keeps the current song and its real neighbours`() {
        val q = queue(0, shuffle = true).next(false)!!
        val back = q.withShuffle(false, Random(1))
        assertEquals(q.current, back.current)
        assertEquals(songs, back.order)
    }

    @Test fun `previous on the first song stays there`() = assertEquals("k1", queue().previous().current.key)

    @Test fun `recordings and voice messages are not music`() {
        assertFalse(SongFilter.isMusic("/storage/emulated/0/Recordings/Record/Bản ghi âm mới 1.m4a"))
        assertFalse(SongFilter.isMusic("/storage/emulated/0/Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Voice Notes/1.opus"))
        assertTrue(SongFilter.isMusic("/storage/emulated/0/snaptube/download/SnapTube Audio/Golden.mp3"))
        assertTrue(SongFilter.isMusic("/storage/emulated/0/Music/Through Time.flac"))
    }

    @Test fun `a wav is a recording, a ringtone neither that nor music`() {
        assertTrue(SongFilter.isRecording("/storage/emulated/0/Download/thu.WAV"))
        assertFalse(SongFilter.isMusic("/storage/emulated/0/Download/thu.WAV"))
        assertFalse(SongFilter.isRecording("/storage/emulated/0/Ringtones/a.mp3"))
        assertFalse(SongFilter.isMusic("/storage/emulated/0/Ringtones/a.mp3"))
    }

    @Test fun `a cover needs both title and artist to agree`() {
        assertTrue(CoverMatchPolicy.matches("Bohemian Rhapsody (Official Video)", "Queen", "Bohemian Rhapsody", "Queen"))
        assertTrue(CoverMatchPolicy.matches("Thằng Điên", "JustaTee, Phương Ly", "Thang Dien", "Phương Ly & JustaTee"))
        assertFalse(CoverMatchPolicy.matches("Bohemian Rhapsody", "Queen", "Bohemian Rhapsody", "Some Cover Band"))
        assertFalse(CoverMatchPolicy.matches("Hello", "Adele", "Hello Again", "Adele"))
        assertFalse(CoverMatchPolicy.canSearch(Song("k", "segment_1", "", 1L)))
    }

    @Test fun `artwork comes from the matching result in a large size`() {
        val json = """{"results":[{"trackName":"Hello","artistName":"Other","artworkUrl100":"https://a/no/100x100bb.jpg"},
            {"trackName":"Hello","artistName":"Adele","artworkUrl100":"https://a/yes/100x100bb.jpg"}]}"""
        assertEquals("https://a/yes/600x600bb.jpg", OnlineCoverSearch.parse(json, Song("k", "Hello", "Adele", 1L)))
        assertNull(OnlineCoverSearch.parse(json, Song("k", "Hello", "Nobody", 1L)))
    }

    @Test fun `a drawn cover carries the title's first letter, without Vietnamese marks`() {
        assertEquals("U", CoverLetter.of("ưu tư"))
        assertEquals("A", CoverLetter.of(java.text.Normalizer.normalize("ậm ừ", java.text.Normalizer.Form.NFD)))
        assertEquals("D", CoverLetter.of("\"đi về\""))
        assertEquals("소", CoverLetter.of("소향"))
        assertEquals("♪", CoverLetter.of("..."))
    }

    @Test fun `streams share the source link and files share the file`() {
        assertEquals(ShareTarget.Link("https://youtu.be/x"), SharePolicy.targetFor(true, "https://youtu.be/x", "https://cdn/expiring"))
        assertEquals(ShareTarget.LocalFile("/data/a.mp4"), SharePolicy.targetFor(false, "https://youtu.be/x", "/data/a.mp4"))
        assertNull(SharePolicy.targetFor(true, "", "https://cdn/expiring"))
    }
}

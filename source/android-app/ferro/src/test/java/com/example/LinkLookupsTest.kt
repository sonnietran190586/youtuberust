package com.example

import com.example.core.LinkLookups
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LinkLookupsTest {
    private val now = 1_800_000_000_000L
    private val hour = 3_600_000L

    @Test
    fun `a YouTube link is good until shortly before the end written in it`() {
        val link = "https://rr1.googlevideo.com/videoplayback?expire=${now / 1000 + 3600}&id=x"
        assertTrue(LinkLookups.isFresh(link, ageMs = 30 * 60_000L, nowMs = now))
        assertFalse(LinkLookups.isFresh(link, ageMs = 0L, nowMs = now + hour - 60_000L))
    }

    @Test
    fun `an end written into the path counts too`() {
        val link = "https://manifest.googlevideo.com/api/manifest/hls/expire/${now / 1000 + 3600}/ei/x"
        assertTrue(LinkLookups.isFresh(link, ageMs = 30 * 60_000L, nowMs = now))
    }

    @Test
    fun `a link of another site is good for ten minutes`() {
        val link = "https://video.fbcdn.net/v/clip.mp4?oe=6789"
        assertTrue(LinkLookups.isFresh(link, ageMs = 9 * 60_000L, nowMs = now))
        assertFalse(LinkLookups.isFresh(link, ageMs = 11 * 60_000L, nowMs = now))
    }

    @Test
    fun `only a link that names its end can have expired`() {
        val link = "https://rr1.googlevideo.com/videoplayback?expire=${now / 1000 + 6 * 3600}&id=x"
        assertFalse(LinkLookups.hasExpired(link, nowMs = now))
        assertTrue(LinkLookups.hasExpired(link, nowMs = now + 7 * hour))
        assertFalse(LinkLookups.hasExpired("https://video.fbcdn.net/v/clip.mp4?oe=6789", nowMs = now + 7 * hour))
    }
}

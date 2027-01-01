package com.example

import com.example.core.StreamPagePolicy
import com.example.data.local.PlaybackHistoryEntity
import com.example.data.model.MediaKind
import com.example.ui.i18n.ferroStringsFor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamPagePolicyUnitTest {
    private val stream = PlaybackHistoryEntity(
        mediaKey = "facebook:1", title = "Phim", author = "", thumbnailUrl = "",
        uriOrUrl = "https://www.facebook.com/watch?v=1", isStream = true, mediaKind = MediaKind.VIDEO.name,
        lastPositionMs = 60_000L, durationMs = 600_000L
    )

    @Test
    fun `Unfinished lists streams only, never files on the device`() {
        assertTrue(StreamPagePolicy.isUnfinishedStream(stream))
        assertFalse(StreamPagePolicy.isUnfinishedStream(stream.copy(isStream = false, uriOrUrl = "/storage/a.mp4")))
        assertFalse(StreamPagePolicy.isUnfinishedStream(stream.copy(mediaKind = MediaKind.AUDIO.name)))
        assertFalse(StreamPagePolicy.isUnfinishedStream(stream.copy(isCompleted = true)))
        assertFalse(StreamPagePolicy.isUnfinishedStream(stream.copy(lastPositionMs = 599_000L)))
    }

    @Test
    fun `Time left reads as words`() {
        val vi = ferroStringsFor("vi")
        assertEquals("Còn 1 giờ 14 phút", vi.remainingTime(74 * 60_000L))
        assertEquals("Còn 2 giờ", vi.remainingTime(120 * 60_000L))
        assertEquals("Còn 1 phút", vi.remainingTime(20_000L))
        assertEquals("1 hr 14 min left", ferroStringsFor("en").remainingTime(74 * 60_000L))
    }
}

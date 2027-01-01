package com.example

import com.example.core.StreamLog
import com.example.core.StreamStallTracker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StreamLogUnitTest {
    @Test fun `links are cut to their host`() {
        assertEquals("403 https://rr3.googlevideo.com/… audio=https://a.b/…", StreamLog.redact("403 https://rr3.googlevideo.com/videoplayback?sig=SECRET audio=https://a.b?k=1"))
    }

    @Test fun `lines older than 30 days go, also across New Year`() {
        val now = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).parse("2027-01-10")!!.time
        val log = java.io.File.createTempFile("log", ".txt")
        log.writeText("11-30 10:00:00 old\n  more of it\n12-20 10:00:00 kept\n01-09 10:00:00 new\n")
        StreamLog.dropOld(log, now)
        assertEquals("12-20 10:00:00 kept\n01-09 10:00:00 new\n", log.readText())
        log.writeText("10-01 10:00:00 old\n")
        StreamLog.dropOld(log, now)
        assertEquals(false, log.exists())
    }

    @Test fun `a stall is reported once and then its end`() {
        val tracker = StreamStallTracker(stallAfterMs = 8_000L)
        assertNull(tracker.tick(5_000L, 0L))
        assertNull(tracker.tick(5_000L, 6_000L))
        assertEquals("stream stalled at 5s", tracker.tick(5_000L, 8_000L))
        assertNull(tracker.tick(5_000L, 10_000L))
        assertEquals("stream moving again after 12s", tracker.tick(5_200L, 12_000L))
    }
}

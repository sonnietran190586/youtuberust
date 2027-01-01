package com.example

import com.example.core.VideoQueue
import com.example.core.VideoQueue.Step.NEXT
import com.example.core.VideoQueue.Step.STAY
import com.example.core.VideoQueue.Step.STOP
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VideoQueueUnitTest {
    private fun queue(vararg names: String) = VideoQueue(names.toList()) { setOf(it, "content://$it") }
    private fun VideoQueue<String>.sees(key: String, ended: Boolean = false, failed: Boolean = false, loaded: Boolean = true) = onPlayer(loaded, key, ended, failed)

    @Test fun `plays in order and ends after the last one`() {
        val q = queue("a", "b")
        assertEquals(STAY, q.sees("a"))
        assertEquals(NEXT, q.sees("a", ended = true))
        assertEquals("b", q.advance { true })
        assertEquals(STAY, q.sees("content://b"))
        assertEquals(NEXT, q.sees("content://b", ended = true))
        assertNull(q.advance { true })
    }

    @Test fun `the end of the video before does not skip one`() {
        val q = queue("a", "b", "c")
        assertEquals(STAY, q.sees("old", ended = true))
        assertEquals(STAY, q.sees("a"))
        q.advance { true }
        assertEquals(STAY, q.sees("a", ended = true))
        // The same video chosen again, still standing at its end
        assertEquals(STAY, queue("a").sees("a", ended = true))
    }

    @Test fun `missing and failing videos are passed over`() {
        val q = queue("a", "b", "c")
        q.sees("a")
        assertEquals("c", q.advance { it != "b" })
        assertEquals(NEXT, q.sees("a", failed = true, loaded = false))
        assertNull(q.advance { true })
        assertNull(queue("a", "b").advance { false })
    }

    @Test fun `opening something else or closing the player stops it`() {
        val q = queue("a", "b")
        q.sees("a")
        assertEquals(STOP, q.sees("other"))
        assertEquals(STOP, q.sees("", loaded = false))
    }
}

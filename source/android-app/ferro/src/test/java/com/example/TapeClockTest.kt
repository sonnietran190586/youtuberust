package com.example

import com.example.core.music.TapeClock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TapeClockTest {
    private fun ms(n: Long) = n * 1_000_000

    @Test
    fun `goes on by itself between the player's answers and never back`() {
        val clock = TapeClock()
        clock.at(10_000, playing = false, nowNs = ms(5))
        var before = clock.at(10_000, playing = true, nowNs = ms(5))
        for (t in 1..200L) {
            // told every half second, a tenth of a second late
            val now = clock.at(10_000 + t * 16 / 500 * 500 - if (t > 31) 100 else 0, playing = true, nowNs = ms(5 + t * 16))
            assertTrue("$before then $now", now >= before)
            before = now
        }
        assertEquals(13_200.0, before.toDouble(), 250.0)
    }

    @Test
    fun `a seek is shown at once, back or on, and a pause stands still`() {
        val clock = TapeClock()
        clock.at(60_000, playing = true, nowNs = ms(1))
        assertEquals(5_000, clock.at(5_000, playing = true, nowNs = ms(17)))
        assertEquals(5_200, clock.at(5_200, playing = false, nowNs = ms(30)))
        assertEquals(5_200, clock.at(5_200, playing = false, nowNs = ms(900)))
    }
}

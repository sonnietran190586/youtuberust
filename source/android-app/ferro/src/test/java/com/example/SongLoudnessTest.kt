package com.example

import com.example.core.music.SongLoudness
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SongLoudnessTest {
    @Test
    fun `a step keeps its loudest sample of each side and what is not read is silent`() {
        val song = SongLoudness(1_000)
        song.add(0, 0.2f, 0.1f)
        song.add(5, 0.1f, 0.4f)
        song.add(16, 0.9f, 2f)
        song.add(32, 0f, 0f)
        assertArrayEquals(floatArrayOf(0.2f, 0.4f), song.at(10), 0f)
        assertArrayEquals(floatArrayOf(0.9f, 1f), song.at(20), 0f)
        assertArrayEquals(floatArrayOf(0f, 0f), song.at(900), 0f)
        song.add(5_000, 1f, 1f) // beyond the end the file's tags gave
    }

    @Test
    fun `bars span the whole song and the loudest is one`() {
        val song = SongLoudness(1_600)
        assertTrue(song.bars(4).isEmpty())
        for (ms in 0L until 800L step 16) song.add(ms, if (ms < 400) 0.25f else 0.5f, 0f)
        val bars = song.bars(4)
        assertEquals(1f, bars[1], 0f)
        assertEquals(0.5f, bars[0], 0.05f)
        assertEquals(0f, bars[3], 0f)
    }
}

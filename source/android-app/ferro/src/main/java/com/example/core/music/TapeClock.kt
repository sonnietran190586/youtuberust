package com.example.core.music

import kotlin.math.abs

/** Where the song is at every frame: the player only tells now and then, so between two answers this goes on by itself. */
class TapeClock {
    private var told = -1L
    private var toldAt = 0L
    private var shown = 0.0
    private var last = 0L

    /** [positionMs] is the player's latest answer, [nowNs] the time of this frame. */
    fun at(positionMs: Long, playing: Boolean, nowNs: Long): Long {
        if (positionMs != told || !playing) {
            told = positionMs
            toldAt = nowNs
        }
        val goal = told + (nowNs - toldAt) / 1e6
        val next = shown + (nowNs - last) / 1e6
        last = nowNs
        // A seek or another song is a jump; a small difference is made up a little at a time, never backwards
        shown = if (!playing || abs(goal - next) > JUMP_MS) goal else maxOf(shown, next + (goal - next) * 0.1)
        return shown.toLong()
    }

    private companion object {
        const val JUMP_MS = 700.0
    }
}

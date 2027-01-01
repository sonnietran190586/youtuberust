package com.example

import com.example.data.model.VideoEffect
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoEffectUnitTest {
    @Test
    fun `each preset is one mpv shader with its own numbers`() {
        VideoEffect.entries.forEach { assertTrue(it.shader().startsWith("//!HOOK MAIN\n//!BIND HOOKED\n")) }
        val high = VideoEffect.ENHANCE_HIGH.shader()
        assertTrue("4.0 * 0.4" in high && "c, 1.35)" in high && "* 1.12 +" in high)
    }
}

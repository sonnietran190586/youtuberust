package com.example

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.core.MediaEqualizers
import com.example.data.local.FerroDatabase
import com.example.data.model.AudioEffects
import com.example.data.model.EqualizerConfig
import com.example.data.model.EqualizerPreset
import com.example.data.model.ExtraEffect
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class MediaEqualizersUnitTest {
    private val bass = EqualizerConfig(true, EqualizerPreset.BASS.gainsDb)
    private val rock = EqualizerConfig(
        true, EqualizerPreset.ROCK.gainsDb, AudioEffects(bassDb = 6f, extras = mapOf(ExtraEffect.PITCH_DOWN to listOf(1f, 2f)))
    )

    @Test
    fun everyMediaKeepsItsOwnSound() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), FerroDatabase::class.java).build()
        val scope = CoroutineScope(Dispatchers.Default)
        val general = MutableStateFlow(EqualizerConfig())
        val key = MutableStateFlow("")
        val equalizers = MediaEqualizers(db.mediaEqualizerDao(), general, { general.value = it }, { it.startsWith("/vault/") }, key, scope)
        suspend fun expect(config: EqualizerConfig, isOwn: Boolean) {
            withTimeout(5_000) { equalizers.active.first { it.config == config && it.isOwn == isOwn } }
        }

        equalizers.change(bass)
        expect(bass, isOwn = false) // Nothing is playing: this is the general setting

        key.value = "song"
        delay(200) // The new key has to arrive first
        equalizers.change(rock)
        expect(rock, isOwn = true)
        assertEquals(bass, general.value)

        key.value = "" // The next one is opening
        key.value = "video"
        expect(bass, isOwn = false)
        key.value = "song"
        expect(rock, isOwn = true)

        equalizers.forgetOwn()
        expect(bass, isOwn = false)
        equalizers.change(rock)
        expect(rock, isOwn = true)
        equalizers.useForAll()
        expect(rock, isOwn = false)
        key.value = "video"
        expect(rock, isOwn = false)

        key.value = "/vault/a.mp4"
        delay(200)
        equalizers.change(bass)
        expect(bass, isOwn = true)
        assertNull(db.mediaEqualizerDao().observe("/vault/a.mp4").first())
        scope.cancel()
        db.close()
    }
}

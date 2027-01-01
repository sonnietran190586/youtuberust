package com.example

import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.example.core.FerroPlayerEngine
import com.example.core.NativeMediaCutterEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowMediaPlayer
import org.robolectric.shadows.util.DataSource
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
class PlayerWaveformUnitTest {
    /** 16-bit samples that are loud in only one half of the file. */
    private fun wav(name: String, loudFirst: Boolean): File {
        val samples = 64_000
        val bytes = ByteBuffer.allocate(44 + samples * 2).order(ByteOrder.LITTLE_ENDIAN)
        bytes.position(44)
        repeat(samples) { i -> bytes.putShort(if ((i < samples / 2) == loudFirst) 20_000 else 200) }
        val file = File(ApplicationProvider.getApplicationContext<Context>().cacheDir, name).apply { writeBytes(bytes.array()) }
        ShadowMediaPlayer.addMediaInfo(DataSource.toDataSource(file.absolutePath), ShadowMediaPlayer.MediaInfo(30_000, 10))
        return file
    }

    private fun waitUntil(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 30_000
        while (!condition()) {
            assertTrue("timed out", System.currentTimeMillis() < deadline)
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
    }

    @Test
    fun waveformArrivesAfterOpeningAndBelongsToTheCurrentFile() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val engine = FerroPlayerEngine(ApplicationProvider.getApplicationContext(), scope, NativeMediaCutterEngine())
        val first = wav("wave_first.wav", loudFirst = true)
        val second = wav("wave_second.wav", loudFirst = false)
        try {
            scope.launch { engine.loadFile(first, "A", "") }
            waitUntil { engine.state.value.isLoaded && engine.state.value.waveformBars.isNotEmpty() }
            val bars = engine.state.value.waveformBars
            assertEquals(64, bars.size)
            assertTrue(bars.first() > bars.last())

            scope.launch { engine.loadFile(first, "A", "") }
            scope.launch { engine.loadFile(second, "B", "") }
            waitUntil { engine.state.value.mediaKey == second.absolutePath && engine.state.value.waveformBars.isNotEmpty() }
            assertTrue(engine.state.value.waveformBars.first() < engine.state.value.waveformBars.last())
        } finally {
            engine.shutdown()
            scope.cancel()
            first.delete()
            second.delete()
        }
    }

    /** A file that is slow to read: off the main thread its path waits for [ready]. */
    private class SlowFile(file: File, private val ready: CountDownLatch) : File(file.path) {
        override fun getAbsolutePath(): String {
            if (Looper.myLooper() != Looper.getMainLooper()) ready.await(20, TimeUnit.SECONDS)
            return super.getAbsolutePath()
        }
    }

    @Test
    fun aSlowFileDoesNotTakeThePlaceOfTheOneChosenAfterIt() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val engine = FerroPlayerEngine(ApplicationProvider.getApplicationContext(), scope, NativeMediaCutterEngine())
        val ready = CountDownLatch(1)
        val first = wav("slow_first.wav", loudFirst = true)
        val second = wav("quick_second.wav", loudFirst = false)
        try {
            val slow = scope.launch { engine.loadFile(SlowFile(first, ready), "A", "") }
            scope.launch { engine.loadFile(second, "B", "") }
            waitUntil { engine.state.value.isLoaded && engine.state.value.mediaKey == second.absolutePath }
            assertTrue("the first file was not slow", slow.isActive)
            ready.countDown()
            waitUntil { slow.isCompleted }
            assertEquals(second.absolutePath, engine.state.value.mediaKey)
        } finally {
            ready.countDown()
            engine.shutdown()
            scope.cancel()
            first.delete()
            second.delete()
        }
    }

    private fun openStream(engine: FerroPlayerEngine, scope: CoroutineScope, expireSec: Long) {
        val link = "https://rr1.googlevideo.com/videoplayback?expire=$expireSec&id=x"
        val app = ApplicationProvider.getApplicationContext<Context>()
        ShadowMediaPlayer.addMediaInfo(DataSource.toDataSource(app, android.net.Uri.parse(link), emptyMap()), ShadowMediaPlayer.MediaInfo(30_000, 10))
        scope.launch {
            engine.loadStream(streamUrl = link, title = "A", author = "", sourceUrl = "https://youtu.be/x$expireSec", initialSpeed = null, initialRotate = 0)
        }
        waitUntil { engine.state.value.isLoaded && engine.state.value.filePath == link }
    }

    @Test
    fun seekingOrPlayingAStreamPastItsEndAsksForANewLink() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val engine = FerroPlayerEngine(ApplicationProvider.getApplicationContext(), scope, NativeMediaCutterEngine())
        val asked = mutableListOf<Long>()
        engine.onLinkExpired = { asked += it }
        val nowSec = System.currentTimeMillis() / 1000
        try {
            openStream(engine, scope, nowSec + 6 * 3600)
            engine.seekTo(12_000)
            assertEquals(emptyList<Long>(), asked)
            assertEquals(12_000L, engine.state.value.positionMs)

            openStream(engine, scope, nowSec - 3600)
            asked.clear()
            engine.seekTo(20_000)
            assertEquals(listOf(20_000L), asked)
        } finally {
            engine.shutdown()
            scope.cancel()
        }
    }
}

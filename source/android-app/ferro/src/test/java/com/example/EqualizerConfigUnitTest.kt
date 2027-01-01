package com.example

import com.example.data.model.AudioEffects
import com.example.data.model.CompressorSettings
import com.example.data.model.ConvolverSpace
import com.example.data.model.CrossfeedMode
import com.example.data.model.DdcProfile
import com.example.data.model.EqualizerConfig
import com.example.data.model.EqualizerPreset
import com.example.data.model.ExtraEffect
import com.example.data.model.ReverbRoom
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class EqualizerConfigUnitTest {
    @Test
    fun gainsSurviveSaving() {
        val config = EqualizerConfig(true, EqualizerPreset.ROCK.gainsDb).withBand(2, -7.5f)
        assertEquals(config.gainsDb, EqualizerConfig.decodeGains(config.encodeGains()))
    }

    @Test
    fun damagedSettingsGiveAFlatCurve() {
        for (bad in listOf(null, "", "1;2;3", "a;b", EqualizerConfig().encodeGains() + ";NaN;1")) {
            assertEquals(EqualizerConfig.FLAT, EqualizerConfig.decodeGains(bad))
        }
    }

    @Test
    fun bandsStayWithinRange() {
        assertEquals(12f, EqualizerConfig().withBand(0, 40f).gainsDb[0])
        assertEquals(-12f, EqualizerConfig().withBand(14, -40f).gainsDb[14])
    }

    @Test
    fun onlyTheFlatPresetIsFlat() {
        assertEquals(listOf(EqualizerPreset.FLAT), EqualizerPreset.entries.filter { it.gainsDb == EqualizerConfig.FLAT })
    }

    private val everything = AudioEffects(
        compressor = CompressorSettings(0.1f, 3).withAmount(2, -0.7f),
        bassDb = 6.5f, tubeDb = -1f, graphicEq = "GraphicEQ: 20 0; 100 6", convolver = ConvolverSpace.CHURCH,
        ddc = DdcProfile.MH750, crossfeed = CrossfeedMode.SURROUND_1, widening = 0.7f, reverb = ReverbRoom.LARGE_HALL_1,
        extras = mapOf(ExtraEffect.CENTRE_CUT to emptyList(), ExtraEffect.PITCH_DOWN to listOf(0f, 3f))
    )

    @Test
    fun effectsSurviveSaving() {
        assertEquals(everything, AudioEffects.decode(everything.encode()))
        assertEquals(AudioEffects(), AudioEffects.decode(AudioEffects().encode()))
        assertEquals(AudioEffects(), AudioEffects.decode(null))
        assertEquals(AudioEffects(bassDb = 15f), AudioEffects.decode("bass=99\ntube=NaN\nreverb=GONE\njunk"))
    }

    @Test
    fun effectsReachTheCoreUnderItsOwnNames() {
        val json = JSONObject(EqualizerConfig(true, effects = everything).toJson { "/data/$it" })
        assertTrue(json.getBoolean("enabled"))
        assertEquals(15, json.getJSONArray("gainsDb").length())
        assertEquals("/data/impulse/Church.wav", json.getString("convolver"))
        assertEquals("/data/impulse/CorredHRTF_Surround1.wav", json.getJSONObject("crossfeed").getString("head"))
        assertEquals(5, json.getInt("reverbPreset"))
        assertEquals(-0.7, json.getJSONObject("compressor").getJSONArray("amounts").getDouble(2), 1e-6)
        val extras = json.getJSONArray("extras")
        assertEquals(listOf("centreCut", "pitchDown"), List(extras.length()) { extras.getJSONObject(it).getString("name") })
        assertEquals(3.0, extras.getJSONObject(1).getJSONArray("settings").getDouble(1), 0.0)
        val light = JSONObject(EqualizerConfig(effects = AudioEffects(crossfeed = CrossfeedMode.LIGHT)).toJson { it })
        assertEquals("light", light.getString("crossfeed"))
        for (off in listOf("tubeDb", "bassDb", "graphicEq", "convolver", "ddc", "widening", "reverbPreset")) assertFalse(light.has(off))
    }

    @Test
    fun everyEffectFileIsBundled() {
        val files = ConvolverSpace.entries.map { it.file } + DdcProfile.entries.map { it.file } + CrossfeedMode.entries.mapNotNull { it.file }
        for (file in files) assertTrue(file, File("src/main/assets/effects/$file").exists())
    }

    @Test
    fun damagedExtrasAreSkipped() {
        val saved = "GAIN:-3.0,GONE:1.0,PITCH_DOWN:1.0,SWAP:x;1.0,ECHO:99999.0;0.5,MONO:"
        val expected = mapOf(ExtraEffect.GAIN to listOf(-3f), ExtraEffect.ECHO to listOf(1024f, 0.5f), ExtraEffect.MONO to emptyList())
        assertEquals(expected, ExtraEffect.decode(saved))
    }
}

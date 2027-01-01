package com.example.data.model

import org.json.JSONArray
import org.json.JSONObject

/** Settings of the equalizer and effects that run on mpv's audio (`rust_core` `dsp`). */
data class EqualizerConfig(
    val enabled: Boolean = false,
    val gainsDb: List<Float> = FLAT,
    val effects: AudioEffects = AudioEffects()
) {
    fun withBand(index: Int, gainDb: Float): EqualizerConfig =
        copy(gainsDb = gainsDb.mapIndexed { i, g -> if (i == index) gainDb.coerceIn(-MAX_GAIN_DB, MAX_GAIN_DB) else g })

    fun encodeGains(): String = gainsDb.joinToString(";")

    /** The core's `DspConfig`. [filePath] turns the name of a bundled effect file into a path on disk. */
    fun toJson(filePath: (String) -> String): String = JSONObject().apply {
        put("enabled", enabled)
        put("gainsDb", JSONArray(gainsDb.map { it.toDouble() }))
        // Putting null leaves the key out, which means "off".
        put("tubeDb", effects.tubeDb?.toDouble())
        put("compressor", effects.compressor?.let {
            JSONObject().put("time", it.time.toDouble()).put("detail", it.detail)
                .put("amounts", JSONArray(it.amounts.map { amount -> amount.toDouble() }))
        })
        put("bassDb", effects.bassDb?.toDouble())
        put("graphicEq", effects.graphicEq)
        put("convolver", effects.convolver?.let { filePath(it.file) })
        put("ddc", effects.ddc?.let { filePath(it.file) })
        put("crossfeed", effects.crossfeed?.let { mode ->
            mode.file?.let { JSONObject().put("head", filePath(it)) } ?: mode.name.lowercase()
        })
        put("widening", effects.widening?.toDouble())
        put("reverbPreset", effects.reverb?.core)
        put("extras", JSONArray(ExtraEffect.entries.mapNotNull { extra ->
            effects.extras[extra]?.let { values ->
                JSONObject().put("name", extra.core).put("settings", JSONArray(values.map { it.toDouble() }))
            }
        }))
    }.toString()

    companion object {
        const val MAX_GAIN_DB = 12f
        val FREQUENCIES_HZ = listOf(25, 40, 63, 100, 160, 250, 400, 630, 1000, 1600, 2500, 4000, 6300, 10000, 16000)
        val FLAT: List<Float> = List(FREQUENCIES_HZ.size) { 0f }

        /** Reads "a;b;…"; anything but 15 finite numbers gives a flat curve. */
        fun decodeGains(text: String?): List<Float> =
            text?.split(';')
                ?.mapNotNull { it.toFloatOrNull()?.takeIf(Float::isFinite)?.coerceIn(-MAX_GAIN_DB, MAX_GAIN_DB) }
                ?.takeIf { it.size == FREQUENCIES_HZ.size }
                ?: FLAT
    }
}

/** The sound settings in use. [isOwn] is true when they belong to the current media alone. */
data class ActiveEqualizer(val config: EqualizerConfig = EqualizerConfig(), val isOwn: Boolean = false)

/** The presets that ship with RootlessJamesDSP. */
enum class EqualizerPreset(val vi: String, val en: String, gains: String) {
    FLAT("Phẳng", "Flat", "0;0;0;0;0;0;0;0;0;0;0;0;0;0;0"),
    ACOUSTIC("Mộc", "Acoustic", "5;4.5;4;3.5;1.5;1;1.5;1.5;2;3;3.5;4;3.7;3;3"),
    BASS("Tăng bass", "Bass boost", "10;8.8;8.5;6.5;2.5;1.5;0;0;0;0;0;0;0;0;0"),
    BEATS("Giảm bass", "Bass cut", "-5.5;-5;-4.5;-4.2;-3.5;-3;-1.9;0;0;0;0;0;0;0;0"),
    CLASSIC("Cổ điển", "Classic", "-0.3;0.3;-3.5;-9;-1;0;1.8;2.1;0;0;0;4.4;9;9;9"),
    CLEAR("Trong trẻo", "Clear", "3.5;5.5;6.5;9.5;8;6.5;3.5;2.5;1.3;5;7;9;10;11;9"),
    DEEP("Trầm sâu", "Deep", "12;8;0;-6.7;-12;-9;-3.5;-3.5;-6.1;0;-3;-5;0;1.2;3"),
    DUBSTEP("Dubstep", "Dubstep", "12;10;0.5;-1;-3;-5;-5;-4.8;-4.5;-2.5;-1;0;-2.5;-2.5;0"),
    ELECTRONIC("Điện tử", "Electronic", "4;4;3.5;1;0;-0.5;-2;0;2;0;0;1;3;4;4.5"),
    HARDSTYLE("Hardstyle", "Hardstyle", "6.1;7;12;6.1;-5;-12;-2.5;3;6.5;0;-2.2;-4.5;-6.1;-9.2;-10"),
    HIPHOP("Hip-hop", "Hip-hop", "4.5;4.3;4;2.5;1.5;3;-1;-1.5;-1.5;1.5;0;-1;0;1.5;3"),
    JAZZ("Jazz", "Jazz", "0;0;0;2;4;5.9;-5.9;-4.5;-2.5;2.5;1;-0.8;-0.8;-0.8;-0.8"),
    METAL("Metal", "Metal", "10.5;10.5;7.5;0;2;5.5;0;0;0;6.1;0;0;6.1;10;12"),
    MOVIE("Phim", "Movie", "3;3;6.1;8.5;9;7;6.1;6.1;5;8;3.5;3.5;8;10;8"),
    POP("Pop", "Pop", "0;0;0;0;0;1.3;2;2.5;5;-1.5;-2;-3;-3;-3;-3"),
    RNB("R&B", "R&B", "3;3;7;6.1;4.5;1.5;-1.5;-2;-1.5;2;2.5;3;3.5;3.8;4"),
    ROCK("Rock", "Rock", "0;0;0;3;3;-10;-4;-1;0.8;3;3;3;3;3;3"),
    VOCAL("Giọng hát", "Vocal", "-1.5;-2;-3;-3;-0.5;1.5;3.5;3.5;3.5;3;2;1.5;0;0;-1.5");

    val gainsDb: List<Float> = EqualizerConfig.decodeGains(gains)
}

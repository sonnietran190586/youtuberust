package com.example.data.model

/** One setting of an [ExtraEffect]. [choices] replaces the slider by named values 0, 1, 2… */
data class ExtraSetting(
    val vi: String,
    val en: String,
    val range: ClosedFloatingPointRange<Float>,
    val step: Float,
    val default: Float,
    val unit: String = "",
    val choices: List<EffectChoice>? = null
)

private data class Choice(override val vi: String, override val en: String) : EffectChoice

private fun hz(vi: String, en: String, default: Float, min: Float = 20f, max: Float = 20_000f) =
    ExtraSetting(vi, en, min..max, 10f, default, "Hz")

private fun db(vi: String, en: String, default: Float, min: Float = -30f, max: Float = 15f) =
    ExtraSetting(vi, en, min..max, 1f, default, "dB")

private fun percent(vi: String, en: String, default: Float, max: Float = 100f, min: Float = 0f) =
    ExtraSetting(vi, en, min..max, 1f, default, "%")

private fun choice(vi: String, en: String, default: Int, vararg names: Pair<String, String>) =
    ExtraSetting(vi, en, 0f..names.lastIndex.toFloat(), 1f, default.toFloat(), choices = names.map { Choice(it.first, it.second) })

enum class ExtraGroup(val vi: String, val en: String) {
    TONE("Âm trầm và dải tần", "Bass and tone"),
    SPACE("Giọng hát và không gian", "Voice and space"),
    PLAYFUL("Vọng và biến âm", "Echo and mangling"),
    TOOLS("Tiện ích", "Tools")
}

/**
 * The effects that ship with JamesDSP as scripts. [core], the order of [settings] and their ranges
 * must match `RANGES` in `rust_core/crates/ferrodl_runtime/src/dsp/extras.rs`.
 */
enum class ExtraEffect(
    val core: String,
    val group: ExtraGroup,
    override val vi: String,
    override val en: String,
    vararg settings: ExtraSetting
) : EffectChoice {
    VIPER_BASS(
        "viperBass", ExtraGroup.TONE, "Bass kiểu ViPER", "ViPER bass",
        percent("Độ mạnh", "Strength", 60f),
        choice(
            "Kiểu", "Preset", 7,
            "Tai trùm cực mạnh (v2)" to "Extreme headphone (v2)", "Tai trùm cao cấp (v2)" to "High-end headphone (v2)",
            "Tai trùm phổ thông (v2)" to "Common headphone (v2)", "Tai trùm giá rẻ (v2)" to "Low-end headphone (v2)",
            "Tai nhét phổ thông (v2)" to "Common earphone (v2)", "Tai trùm cực mạnh (v1)" to "Extreme headphone (v1)",
            "Tai trùm cao cấp (v1)" to "High-end headphone (v1)", "Tai trùm phổ thông (v1)" to "Common headphone (v1)",
            "Tai nhét phổ thông (v1)" to "Common earphone (v1)", "Apple" to "Apple earphone", "Monster" to "Monster earphone",
            "Moto" to "Moto earphone", "Philips" to "Philips earphone", "SHP2000" to "SHP2000", "SHP9000" to "SHP9000",
            "Khác 1" to "Unknown type I", "Khác 2" to "Unknown type II", "Khác 3" to "Unknown type III", "Khác 4" to "Unknown type IV"
        )
    ),
    PURE_BASS(
        "pureBass", ExtraGroup.TONE, "Bass thuần", "Pure bass",
        hz("Tần số", "Frequency", 55f, min = 10f, max = 10_000f), ExtraSetting("Độ gắt (Q)", "Sharpness (Q)", 0.1f..10f, 0.1f, 0.7f)
    ),
    HIGH_PASS(
        "highPass", ExtraGroup.TONE, "Cắt âm trầm", "High-pass filter",
        hz("Tần số", "Frequency", 250f, min = 10f, max = 10_000f), ExtraSetting("Độ gắt (Q)", "Sharpness (Q)", 0.1f..10f, 0.1f, 0.7f)
    ),
    THREE_BAND(
        "threeBand", ExtraGroup.TONE, "Chia 3 dải", "Three bands",
        hz("Điểm chia 1", "Split 1", 400f, max = 24_000f), hz("Điểm chia 2", "Split 2", 10_000f, max = 24_000f),
        db("Trầm", "Low", -6f), db("Trung", "Mid", 0f), db("Cao", "High", -13f)
    ),
    EIGHT_BAND(
        "eightBand", ExtraGroup.TONE, "Chia 8 dải", "Eight bands",
        hz("Điểm chia 1", "Split 1", 180f, max = 24_000f), hz("Điểm chia 2", "Split 2", 800f, max = 24_000f),
        hz("Điểm chia 3", "Split 3", 1600f, max = 24_000f), hz("Điểm chia 4", "Split 4", 2700f, max = 24_000f),
        hz("Điểm chia 5", "Split 5", 5600f, max = 24_000f), hz("Điểm chia 6", "Split 6", 6500f, max = 24_000f),
        hz("Điểm chia 7", "Split 7", 10_000f, max = 24_000f),
        db("Dải 1", "Band 1", 6f), db("Dải 2", "Band 2", 0f), db("Dải 3", "Band 3", 0f), db("Dải 4", "Band 4", 0f),
        db("Dải 5", "Band 5", 0f), db("Dải 6", "Band 6", 0f), db("Dải 7", "Band 7", 0f), db("Dải 8", "Band 8", 0f)
    ),
    BAND_CUT(
        "bandCut", ExtraGroup.TONE, "Xóa một dải tần", "Remove a band",
        hz("Từ", "From", 100f, min = 0f, max = 24_000f), hz("Đến", "To", 480f, min = 0f, max = 24_000f)
    ),
    PEAK_FOLLOW(
        "peakFollow", ExtraGroup.TONE, "Bám theo âm nổi nhất", "Follow the loudest tone",
        hz("Thấp nhất", "Lowest", 60f, min = 0f, max = 24_000f), hz("Cao nhất", "Highest", 8000f, min = 0f, max = 24_000f),
        ExtraSetting("Bề rộng", "Width", 0f..8f, 0.1f, 2f, "oct"),
        db("Âm nổi", "Peak", 0f, min = -120f, max = 24f), db("Phần còn lại", "The rest", -24f, min = -120f, max = 24f),
        ExtraSetting("Độ trễ bám", "Glide", 0f..1000f, 10f, 120f, "ms"), ExtraSetting("Ưu tiên âm cao", "Treble weight", 0.5f..1.5f, 0.01f, 1.29f)
    ),

    CENTRE_BOOST("centreBoost", ExtraGroup.SPACE, "Nổi giọng hát", "Voice boost", db("Mức", "Amount", 3f, min = -15f)),
    CENTRE_CUT("centreCut", ExtraGroup.SPACE, "Giảm giọng hát (karaoke)", "Voice removal (karaoke)"),
    DENOISE("denoise", ExtraGroup.SPACE, "Lọc tiếng ồn", "Noise reduction"),
    MID_SIDE("midSide", ExtraGroup.SPACE, "Cân giữa và hai bên", "Mid and side", db("Giữa", "Mid", 3f, min = -15f), db("Hai bên", "Side", 0f, min = -15f)),
    STEREO_MATRIX("stereoMatrix", ExtraGroup.SPACE, "Nới rộng stereo", "Stereo spread", ExtraSetting("Độ rộng", "Width", 0f..6f, 0.1f, 2f)),
    STEREO_FIELD(
        "stereoField", ExtraGroup.SPACE, "Xoay và cân âm trường", "Stereo field",
        ExtraSetting("Xoay", "Rotate", -90f..90f, 1f, 0f, "°"), percent("Độ rộng", "Width", 100f, max = 200f),
        percent("Giữa", "Centre", 0f, min = -100f), percent("Trái / phải", "Left / right", 0f, min = -100f)
    ),
    AUTO_WIDTH(
        "autoWidth", ExtraGroup.SPACE, "Tự nới theo độ to", "Width follows loudness",
        db("Hẹp nhất ở", "Narrowest at", -18f, min = -60f, max = 0f), db("Rộng nhất ở", "Widest at", -6f, max = 24f),
        ExtraSetting("Tốc độ nới", "Attack", 0f..50f, 1f, 1f, "ms"), ExtraSetting("Tốc độ thu", "Release", 20f..2000f, 10f, 250f, "ms"),
        percent("Rộng tối thiểu", "Minimum", 0f, max = 50f), percent("Rộng tối đa", "Maximum", 100f, min = 50f, max = 500f),
        choice("Khi hẹp nghe", "When narrow, play", 0, "Cả hai" to "Both", "Trái" to "Left", "Phải" to "Right"),
        choice("Đảo chiều", "Reverse", 0, "Tắt" to "Off", "Bật" to "On"),
        hz("Chỉ nghe trên", "Listen above", 20f), hz("Chỉ nghe dưới", "Listen below", 20_000f)
    ),
    DEPTH_SURROUND("depthSurround", ExtraGroup.SPACE, "Vòm chiều sâu", "Depth surround", ExtraSetting("Độ mạnh", "Strength", 0f..1200f, 10f, 800f)),

    CHORUS(
        "chorus", ExtraGroup.PLAYFUL, "Vọng và chorus", "Delay with chorus",
        ExtraSetting("Độ trễ", "Delay", 20f..4000f, 20f, 300f, "ms"), db("Lặp lại", "Feedback", -6f, min = -120f, max = 6f),
        db("Tiếng chorus", "Chorus", -6f, min = -120f, max = 6f), db("Tiếng vọng", "Echo", -6f, min = -120f, max = 6f),
        db("Tiếng gốc", "Dry", 0f, min = -120f, max = 6f), ExtraSetting("Chu kỳ", "Period", 1f..1000f, 1f, 500f, "ms"),
        ExtraSetting("Độ lay", "Depth", 0f..100f, 1f, 2f, "ms")
    ),
    ECHO("echo", ExtraGroup.PLAYFUL, "Vang kim loại", "Metallic echo", ExtraSetting("Độ trễ", "Delay", 2f..1024f, 2f, 1000f), ExtraSetting("Lặp lại", "Feedback", 0f..0.99f, 0.01f, 0.6f)),
    HADAMARD(
        "hadamard", ExtraGroup.PLAYFUL, "Vang Hadamard", "Hadamard reverb",
        ExtraSetting("Độ trễ", "Delay", 0.01f..1f, 0.01f, 0.2f, "s"), ExtraSetting("Lặp lại 1", "Feedback 1", 0f..5f, 0.1f, 2f),
        ExtraSetting("Lặp lại 2", "Feedback 2", 0f..5f, 0.1f, 2f), ExtraSetting("Chu kỳ A", "Cycle A", 0.1f..60f, 0.1f, 30f, "s"),
        ExtraSetting("Chu kỳ B", "Cycle B", 0.1f..60f, 0.1f, 20f, "s"), ExtraSetting("Tỉ lệ", "Ratio", 1f..20f, 0.5f, 10f),
        ExtraSetting("Độ lay", "Modulation", 0f..0.5f, 0.01f, 0.01f), db("Âm lượng", "Gain", 0f, min = -24f, max = 24f)
    ),
    PHASER(
        "phaser", ExtraGroup.PLAYFUL, "Phaser", "Phaser",
        hz("Thấp nhất", "Lowest", 440f, min = 10f), hz("Cao nhất", "Highest", 1600f, min = 10f),
        ExtraSetting("Tốc độ", "Rate", 0f..10f, 0.1f, 0.5f, "Hz"), ExtraSetting("Độ sâu", "Depth", 0f..1f, 0.05f, 1f),
        ExtraSetting("Lặp lại", "Feedback", 0f..0.95f, 0.05f, 0.7f)
    ),
    PITCH_DOWN(
        "pitchDown", ExtraGroup.PLAYFUL, "Hạ tông", "Pitch down",
        ExtraSetting("Quãng tám", "Octaves", 0f..6f, 1f, 1f), ExtraSetting("Nửa cung", "Semitones", 0f..11f, 1f, 0f)
    ),
    DECIMATE(
        "decimate", ExtraGroup.PLAYFUL, "Âm thanh máy cũ", "Old sampler",
        ExtraSetting("Số bit", "Bits", 2f..16f, 1f, 16f), ExtraSetting("Tốc độ lấy mẫu", "Sampling speed", 0.01f..1f, 0.01f, 0.5f)
    ),
    LOFI(
        "lofi", ExtraGroup.PLAYFUL, "Lo-fi, méo tiếng", "Lo-fi mangler",
        db("Đầu vào", "Input", 0f, min = -24f, max = 12f), db("Tiếng gốc", "Dry", -3f, min = -96f, max = 12f),
        db("Tiếng méo", "Wet", -3f, min = -96f, max = 12f), ExtraSetting("Tần số lấy mẫu", "Resample", 125f..33_150f, 25f, 12_000f, "Hz"),
        choice("Giảm bit", "Bitcrusher", 1, "Tắt" to "Off", "Bật" to "On", "Ồn hơn" to "Noisier"),
        ExtraSetting("Phá bit", "Bit damage", 0f..16f, 0.1f, 0f), ExtraSetting("Số bit", "Bits", 3f..10f, 1f, 8f),
        percent("Cổng chặn", "Gate", 0f), percent("Màu 1", "Love", 75f), percent("Màu 2", "Jive", 15f, max = 150f),
        choice("Bộ lọc", "Attitude", 1, "Không" to "None", "Đục" to "Murky", "Rối" to "Confused", "Chói" to "Unpleasant")
    ),
    GLITCH(
        "glitch", ExtraGroup.PLAYFUL, "Vấp tiếng (glitch)", "Glitch",
        ExtraSetting("Độ dài đoạn", "Length", 5f..4000f, 5f, 50f, "ms"), percent("Mức trộn", "Mix", 90f),
        ExtraSetting("Số đoạn nhớ", "Buffers", 1f..16f, 1f, 8f), percent("Lặp lại", "Repeat", 70f, max = 99f), percent("Đổi cao độ", "Pitch", 5f),
        percent("Phát ngược", "Reverse", 10f, max = 99f), percent("Nhỏ dần", "Fade", 18f, max = 99f), percent("Ngưỡng", "Threshold", 8f, max = 99f),
        percent("Tốc độ vào", "Attack", 15f, max = 99f),
        choice("Hợp âm", "Arpeggio", 0, "Tắt" to "Off", "Trưởng" to "Major", "Thứ" to "Minor", "Quãng năm" to "Fifths", "Quãng tám" to "Octaves")
    ),

    SYNC_DELAY("syncDelay", ExtraGroup.TOOLS, "Làm trễ tiếng", "Delay the sound", ExtraSetting("Độ trễ", "Delay", 0f..1000f, 5f, 100f, "ms")),
    GAIN("gain", ExtraGroup.TOOLS, "Âm lượng", "Volume", db("Mức", "Amount", -8f)),
    SWAP("swap", ExtraGroup.TOOLS, "Đổi trái phải", "Swap left and right", db("Trái", "Left", 0f, max = 10f), db("Phải", "Right", 0f, max = 10f)),
    MONO("mono", ExtraGroup.TOOLS, "Mono", "Mono"),
    POLARITY("polarity", ExtraGroup.TOOLS, "Đảo pha", "Polarity", choice("Kênh", "Channel", 1, "Không" to "None", "Trái" to "Left", "Phải" to "Right", "Cả hai" to "Both")),
    DC_REMOVE("dcRemove", ExtraGroup.TOOLS, "Khử lệch DC", "Remove DC offset");

    val settings: List<ExtraSetting> = settings.toList()
    val defaults: List<Float> = settings.map { it.default }

    companion object {
        /** "NAME:1.0;2.0,NAME:" with unknown or incomplete entries skipped. */
        fun decode(text: String?): Map<ExtraEffect, List<Float>> = text.orEmpty().split(',').mapNotNull { entry ->
            val effect = entries.find { it.name == entry.substringBefore(':') } ?: return@mapNotNull null
            val values = entry.substringAfter(':', "").split(';').filter(String::isNotEmpty).map { it.toFloatOrNull() }
            if (values.size != effect.settings.size || values.any { it == null || !it.isFinite() }) return@mapNotNull null
            effect to values.mapIndexed { i, value -> value!!.coerceIn(effect.settings[i].range) }
        }.toMap()

        fun encode(extras: Map<ExtraEffect, List<Float>>): String =
            extras.entries.joinToString(",") { (effect, values) -> "${effect.name}:${values.joinToString(";")}" }
    }
}

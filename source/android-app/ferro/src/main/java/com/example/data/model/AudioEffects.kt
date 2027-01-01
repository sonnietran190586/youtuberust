package com.example.data.model

/** Effects that run after the equalizer bands. A null effect is off. */
data class AudioEffects(
    val bassDb: Float? = null,
    val tubeDb: Float? = null,
    val compressor: CompressorSettings? = null,
    val graphicEq: String? = null,
    val convolver: ConvolverSpace? = null,
    val ddc: DdcProfile? = null,
    val crossfeed: CrossfeedMode? = null,
    /** 0.5 leaves the sound as it is; more is wider. */
    val widening: Float? = null,
    val reverb: ReverbRoom? = null,
    /** The settings of every extra that is on, in the order of [ExtraEffect.settings]. */
    val extras: Map<ExtraEffect, List<Float>> = emptyMap()
) {
    fun withExtra(effect: ExtraEffect, values: List<Float>?) =
        copy(extras = if (values == null) extras - effect else extras + (effect to values))

    /** One `name=value` per line. */
    fun encode(): String = listOfNotNull(
        bassDb?.let { "bass=$it" },
        tubeDb?.let { "tube=$it" },
        compressor?.let { "compressor=${it.encode()}" },
        graphicEq?.let { "graphicEq=${it.replace('\n', ' ')}" },
        convolver?.let { "convolver=${it.name}" },
        ddc?.let { "ddc=${it.name}" },
        crossfeed?.let { "crossfeed=${it.name}" },
        widening?.let { "widening=$it" },
        reverb?.let { "reverb=${it.name}" },
        extras.takeIf { it.isNotEmpty() }?.let { "extras=${ExtraEffect.encode(it)}" }
    ).joinToString("\n")

    companion object {
        // Ranges and defaults of RootlessJamesDSP.
        val BASS_DB = 3f..15f
        val TUBE_DB = -3f..12f
        val WIDENING = 0.3f..0.75f
        const val DEFAULT_BASS_DB = 5f
        const val DEFAULT_TUBE_DB = 2f
        const val DEFAULT_WIDENING = 0.6f
        const val DEFAULT_GRAPHIC_EQ = "GraphicEQ: 25 0; 100 0; 1000 0; 4000 0; 16000 0"

        /** Unknown names and unreadable values are skipped. */
        fun decode(text: String?): AudioEffects {
            val values = text.orEmpty().lines().filter { '=' in it }.associate { it.substringBefore('=') to it.substringAfter('=') }
            fun number(name: String, range: ClosedFloatingPointRange<Float>) =
                values[name]?.toFloatOrNull()?.takeIf(Float::isFinite)?.coerceIn(range)
            return AudioEffects(
                bassDb = number("bass", BASS_DB),
                tubeDb = number("tube", TUBE_DB),
                compressor = CompressorSettings.decode(values["compressor"]),
                graphicEq = values["graphicEq"],
                convolver = ConvolverSpace.entries.find { it.name == values["convolver"] },
                ddc = DdcProfile.entries.find { it.name == values["ddc"] },
                crossfeed = CrossfeedMode.entries.find { it.name == values["crossfeed"] },
                widening = number("widening", WIDENING),
                reverb = ReverbRoom.entries.find { it.name == values["reverb"] },
                extras = ExtraEffect.decode(values["extras"])
            )
        }
    }
}

/**
 * Dynamics per band: a positive amount makes loud moments stand out, a negative one evens them out.
 * [time] is how many seconds the average level takes to adapt.
 */
data class CompressorSettings(
    val time: Float = 0.22f,
    val detail: Int = 0,
    val amounts: List<Float> = List(FREQUENCIES_HZ.size) { 0f }
) {
    fun withAmount(index: Int, amount: Float) =
        copy(amounts = amounts.mapIndexed { i, a -> if (i == index) amount.coerceIn(AMOUNT) else a })

    fun encode(): String = (listOf(time, detail.toFloat()) + amounts).joinToString(";")

    companion object {
        val FREQUENCIES_HZ = listOf(95, 200, 400, 800, 1600, 3400, 7500)
        val AMOUNT = -1.2f..1.2f
        val TIME = 0.06f..0.3f
        val DETAIL = 0..4

        fun decode(text: String?): CompressorSettings? {
            val numbers = text?.split(';')?.mapNotNull { it.toFloatOrNull()?.takeIf(Float::isFinite) }
            if (numbers?.size != FREQUENCIES_HZ.size + 2) return null
            return CompressorSettings(
                time = numbers[0].coerceIn(TIME),
                detail = numbers[1].toInt().coerceIn(DETAIL),
                amounts = numbers.drop(2).map { it.coerceIn(AMOUNT) }
            )
        }
    }
}

/** A named choice in the effects list. */
interface EffectChoice {
    val vi: String
    val en: String
}

enum class ConvolverSpace(override val vi: String, override val en: String, val file: String) : EffectChoice {
    CHURCH("Nhà thờ", "Church", "impulse/Church.wav"),
    SWAP_CHANNELS("Đổi trái phải", "Swap left and right", "impulse/SwapChannels.wav")
}

enum class DdcProfile(override val vi: String, override val en: String, val file: String) : EffectChoice {
    BUTTERWORTH("Butterworth", "Butterworth", "ddc/Butterworth.vdc"),
    FRONT_REAR_CONTRAST("Tương phản trước sau", "Front-rear contrast", "ddc/FrontRearContrast.vdc"),
    MH750("Sony MH750", "Sony MH750", "ddc/mh750.vdc")
}

/** [file] is null for the two modes that the core computes itself. */
enum class CrossfeedMode(override val vi: String, override val en: String, val file: String?) : EffectChoice {
    LIGHT("Nhẹ", "Light", null),
    STRONG("Mạnh", "Strong", null),
    OUT_OF_HEAD("Âm ngoài đầu", "Out of head", "impulse/CorredHRTF_Crossfeed.wav"),
    SURROUND_1("Vòm 1", "Surround 1", "impulse/CorredHRTF_Surround1.wav"),
    SURROUND_2("Vòm 2", "Surround 2", "impulse/CorredHRTF_Surround2.wav"),
    REALISTIC("Vòm chân thực", "Realistic surround", "impulse/RealisticSurround.wav")
}

/** [core] is the preset's number in the Rust core. */
enum class ReverbRoom(override val vi: String, override val en: String, val core: Int) : EffectChoice {
    SMALL_ROOM_1("Phòng nhỏ 1", "Small room 1", 7),
    SMALL_ROOM_2("Phòng nhỏ 2", "Small room 2", 8),
    MEDIUM_ROOM_1("Phòng vừa 1", "Medium room 1", 9),
    MEDIUM_ROOM_2("Phòng vừa 2", "Medium room 2", 10),
    LARGE_ROOM_1("Phòng lớn 1", "Large room 1", 11),
    LARGE_ROOM_2("Phòng lớn 2", "Large room 2", 12),
    SMALL_HALL_1("Khán phòng nhỏ 1", "Small hall 1", 1),
    SMALL_HALL_2("Khán phòng nhỏ 2", "Small hall 2", 2),
    MEDIUM_HALL_1("Khán phòng vừa 1", "Medium hall 1", 3),
    MEDIUM_HALL_2("Khán phòng vừa 2", "Medium hall 2", 4),
    LARGE_HALL_1("Khán phòng lớn 1", "Large hall 1", 5),
    LARGE_HALL_2("Khán phòng lớn 2", "Large hall 2", 6),
    EARLY_1("Phản xạ sớm 1", "Early reflections 1", 13),
    EARLY_2("Phản xạ sớm 2", "Early reflections 2", 14),
    PLATE_HIGH("Tấm kim loại sáng", "Plate, bright", 15),
    PLATE_LOW("Tấm kim loại trầm", "Plate, dark", 16),
    LONG_1("Vang dài 1", "Long reverb 1", 17),
    LONG_2("Vang dài 2", "Long reverb 2", 18),
    STRONG("Vang mạnh", "Strong", 0)
}

package com.example.data.model

/**
 * Picture presets, with the same numbers as the YoutubeRust app. mpv runs [shader] itself while it
 * draws the picture, so nothing of ours sits on the video surface (ADR-0003).
 */
enum class VideoEffect(private val sharpen: Double, private val saturation: Double, private val contrast: Double) {
    OFF(0.0, 1.0, 1.0),
    ENHANCE_LOW(0.132, 1.115, 1.04),
    ENHANCE_MEDIUM(0.268, 1.234, 1.08),
    ENHANCE_HIGH(0.4, 1.35, 1.12),
    VIVID(0.0, 1.38, 1.0),
    SHARPEN(0.7, 1.0, 1.0);

    /** The order is the original's: sharpen, then saturation, then contrast. */
    fun shader(): String = """
        //!HOOK MAIN
        //!BIND HOOKED
        //!DESC ferro ${name.lowercase()}
        vec4 hook() {
            vec4 px = HOOKED_texOff(vec2(0.0));
            vec3 c = px.rgb;
            vec3 around = HOOKED_texOff(vec2(1.0, 0.0)).rgb + HOOKED_texOff(vec2(-1.0, 0.0)).rgb
                + HOOKED_texOff(vec2(0.0, 1.0)).rgb + HOOKED_texOff(vec2(0.0, -1.0)).rgb;
            c = clamp(c * (1.0 + 4.0 * $sharpen) - around * $sharpen, 0.0, 1.0);
            c = clamp(mix(vec3(dot(c, vec3(0.213, 0.715, 0.072))), c, $saturation), 0.0, 1.0);
            c = clamp((c - 0.5) * $contrast + 0.5, 0.0, 1.0);
            return vec4(c, px.a);
        }
    """.trimIndent() + "\n"
}

package com.example.data.model

/** How much the app spends on how it looks. */
enum class PowerMode {
    /** Everything moves at the screen's own rate, with every effect. */
    FULL,

    /** Less is drawn, for the battery and the heat. */
    SAVE,

    /** [FULL] while the phone is plugged in, [SAVE] on battery. */
    AUTO;

    fun saves(charging: Boolean): Boolean = this == SAVE || this == AUTO && !charging
}

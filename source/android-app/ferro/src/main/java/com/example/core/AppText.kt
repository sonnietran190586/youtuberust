package com.example.core

/** Picks Vietnamese or English for text made outside the screens. */
object AppText {
    fun t(vi: String, en: String): String = if (HqHost.english.value) en else vi
}

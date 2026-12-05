package com.youtuberust.android

import android.content.Context
import org.json.JSONObject
import java.util.Locale

object AppLang {
    private const val PREFS_NAME = "youtuberust_prefs"
    private const val KEY_APP_SETTINGS = "app_settings_json"

    fun systemLang(): String {
        val code = Locale.getDefault().language ?: "en"
        return if (code.equals("vi", ignoreCase = true)) "vi" else "en"
    }

    fun configuredLang(context: Context): String {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_APP_SETTINGS, null) ?: return "system"
        return runCatching {
            when (JSONObject(raw).optString("language", "system")) {
                "vi" -> "vi"
                "en" -> "en"
                else -> "system"
            }
        }.getOrDefault("system")
    }

    fun effectiveLang(context: Context): String {
        return when (configuredLang(context)) {
            "vi" -> "vi"
            "en" -> "en"
            else -> systemLang()
        }
    }

    fun isVi(context: Context): Boolean = effectiveLang(context) == "vi"

    fun t(context: Context, vi: String, en: String): String = if (isVi(context)) vi else en
}

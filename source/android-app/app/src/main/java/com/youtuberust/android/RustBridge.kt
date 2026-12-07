package com.youtuberust.android

object RustBridge {
    init {
        System.loadLibrary("youtuberust_android_core")
    }

    external fun nativeInit(filtersDir: String): Boolean
    external fun nativeShouldBlockUrl(url: String, sourceUrl: String, resourceType: String): Boolean
    external fun nativeGetBlockedCount(): Long
    external fun nativeSetAdblockEnabled(enabled: Boolean)
    external fun nativeGetStatusJson(): String
    external fun nativeSetListEnabled(listId: String, enabled: Boolean): String
    external fun nativeUpdateFiltersNow(): String
    external fun nativeGetCosmeticCss(url: String): String
    external fun nativeGetCosmeticScript(url: String): String
    external fun nativeAddCustomFilterList(url: String, label: String): String
    external fun nativeRemoveCustomFilterList(listId: String): String
    external fun nativeIsGoogleAuthUrl(url: String): Boolean
    external fun nativeIsAllowedInApp(url: String): Boolean
    external fun nativeSaveVideoState(videoId: String, payload: String): String
    external fun nativeLoadVideoState(videoId: String): String
    external fun nativeFlushVideoState()
    external fun nativeSaveDiagnosticReport(payload: String): String
}

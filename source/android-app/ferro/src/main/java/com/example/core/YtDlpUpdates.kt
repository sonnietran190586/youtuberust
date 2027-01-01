package com.example.core

import android.content.Context
import com.example.data.local.SettingsStore
import com.example.data.model.YtDlpChannel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** The yt-dlp in use, for the update page of the app. */
object YtDlpUpdates {
    data class Status(val version: String, val channel: YtDlpChannel, val busy: Boolean, val message: String)

    private val scope by lazy { CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate) }

    @Volatile var status: Status? = null
        private set

    /** Another version may be in use now: the page reads it again. */
    internal fun outdated() {
        if (status?.busy != true) status = null
    }

    fun refresh(context: Context) {
        val app = context.applicationContext
        if (status?.busy == true) return
        scope.launch {
            val channel = SettingsStore(app).settingsFlow.first().ytDlpChannel
            val version = YtDlpExtractorEngine(app).installedVersion().orEmpty()
            if (status?.busy != true) status = Status(version, channel, false, status?.message.orEmpty())
        }
    }

    /** Fetches the newest yt-dlp of [channel] and keeps to that channel from then on. */
    fun update(context: Context, channel: YtDlpChannel) {
        val app = context.applicationContext
        if (status?.busy == true) return
        status = Status(status?.version.orEmpty(), channel, true, "")
        scope.launch {
            SettingsStore(app).updateYtDlpChannel(channel)
            val extractor = YtDlpExtractorEngine(app)
            val done = extractor.updateNow(channel)
            if (done.isSuccess) LinkLookups.forgetAll()
            val message = done.getOrElse { AppText.t("Cập nhật thất bại: ${it.message}", "Update failed: ${it.message}") }
            status = Status(extractor.installedVersion().orEmpty(), channel, false, message)
        }
    }
}

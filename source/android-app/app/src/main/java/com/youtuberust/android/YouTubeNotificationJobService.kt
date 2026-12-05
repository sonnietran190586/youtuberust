package com.youtuberust.android

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import kotlin.concurrent.thread

/**
 * Periodic JobService (15-min interval) that polls YouTube inbox notifications
 * when the user enables YouTube notification sync in App Settings.
 */
class YouTubeNotificationJobService : JobService() {

    override fun onStartJob(params: JobParameters?): Boolean {
        if (!YouTubeNotificationPoller.isEnabled(applicationContext)) {
            return false
        }
        thread(name = "yt-noti-job", isDaemon = true) {
            runCatching { YouTubeNotificationPoller.checkNow(applicationContext, forceLatest = false) }
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters?): Boolean = true

    companion object {
        private const val JOB_ID = 7102

        fun syncSchedule(context: Context, enabled: Boolean) {
            val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler ?: return
            if (!enabled) {
                scheduler.cancel(JOB_ID)
                return
            }
            val component = ComponentName(context, YouTubeNotificationJobService::class.java)
            val info = JobInfo.Builder(JOB_ID, component)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPeriodic(15L * 60L * 1000L)
                .setPersisted(true)
                .build()
            runCatching { scheduler.schedule(info) }
        }
    }
}

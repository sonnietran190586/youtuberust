package com.example.core

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.data.local.FerroDatabase
import com.example.data.model.DownloadStatus
import kotlinx.coroutines.flow.firstOrNull

/**
 * WorkManager recovery worker ensuring interrupted `QUEUED` / `DOWNLOADING` tasks
 * are re-dispatched cleanly to [FerroDownloadService] after process death or restart.
 */
class FerroDownloadWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val dao = FerroDatabase.getInstance(applicationContext).downloadTaskDao()
        val tasks = dao.observeAllTasks().firstOrNull().orEmpty()
        val pending = tasks.filter {
            it.parsedStatus == DownloadStatus.QUEUED || it.parsedStatus == DownloadStatus.DOWNLOADING
        }
        pending.forEach { task ->
            val intent = Intent(applicationContext, FerroDownloadService::class.java).apply {
                action = FerroDownloadService.ACTION_ENQUEUE
                putExtra(FerroDownloadService.EXTRA_TASK_ID, task.id)
            }
            runCatching { ContextCompat.startForegroundService(applicationContext, intent) }
        }
        return Result.success()
    }

    companion object {
        private const val UNIQUE_WORK_NAME = "ferrodl_download_recovery"

        fun enqueueRecovery(context: Context) {
            runCatching {
                val request = OneTimeWorkRequestBuilder<FerroDownloadWorker>().build()
                WorkManager.getInstance(context.applicationContext)
                    .enqueueUniqueWork(UNIQUE_WORK_NAME, ExistingWorkPolicy.KEEP, request)
            }
        }
    }
}

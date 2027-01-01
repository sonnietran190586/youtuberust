package com.example.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.ArrayDeque
import java.util.concurrent.ConcurrentHashMap

/**
 * Pure-Kotlin concurrency coordinator enforcing `maxConcurrent` active downloads.
 * Queued tasks are automatically promoted as active slots free up or when `maxConcurrent` increases.
 */
class DownloadQueueCoordinator(
    private val scope: CoroutineScope,
    initialMaxConcurrent: Int = 2,
    private val onExecute: suspend (taskId: Long, resume: Boolean) -> Unit,
    private val onIdle: () -> Unit = {}
) {
    private val lock = Any()
    private var maxConcurrent: Int = initialMaxConcurrent.coerceIn(1, 5)
    private val activeJobs = ConcurrentHashMap<Long, Job>()
    private val pendingQueue = ArrayDeque<Pair<Long, Boolean>>()

    fun activeCount(): Int = activeJobs.size

    fun pendingCount(): Int = synchronized(lock) { pendingQueue.size }

    fun updateMaxConcurrent(newLimit: Int) {
        synchronized(lock) {
            maxConcurrent = newLimit.coerceIn(1, 5)
        }
        drainQueue()
    }

    fun enqueue(taskId: Long, resume: Boolean = false) {
        synchronized(lock) {
            if (activeJobs.containsKey(taskId)) return
            pendingQueue.removeAll { it.first == taskId }
            pendingQueue.addLast(taskId to resume)
        }
        drainQueue()
    }

    fun cancel(taskId: Long) {
        val jobToCancel: Job?
        val becameIdle: Boolean
        synchronized(lock) {
            pendingQueue.removeAll { it.first == taskId }
            jobToCancel = activeJobs.remove(taskId)
            becameIdle = activeJobs.isEmpty() && pendingQueue.isEmpty()
        }
        jobToCancel?.cancel()
        if (becameIdle) {
            onIdle()
        } else {
            drainQueue()
        }
    }

    fun cancelAll() {
        val jobs: List<Job>
        synchronized(lock) {
            pendingQueue.clear()
            jobs = activeJobs.values.toList()
            activeJobs.clear()
        }
        jobs.forEach { it.cancel() }
        onIdle()
    }

    private fun drainQueue() {
        val jobsToStart = mutableListOf<Job>()
        synchronized(lock) {
            while (activeJobs.size < maxConcurrent && pendingQueue.isNotEmpty()) {
                val (taskId, resume) = pendingQueue.removeFirst()
                if (activeJobs.containsKey(taskId)) continue
                val job = scope.launch(start = CoroutineStart.LAZY) {
                    try {
                        onExecute(taskId, resume)
                    } finally {
                        val idle = synchronized(lock) {
                            activeJobs.remove(taskId)
                            activeJobs.isEmpty() && pendingQueue.isEmpty()
                        }
                        if (idle) {
                            onIdle()
                        } else {
                            drainQueue()
                        }
                    }
                }
                activeJobs[taskId] = job
                jobsToStart += job
            }
        }
        jobsToStart.forEach { it.start() }
    }
}

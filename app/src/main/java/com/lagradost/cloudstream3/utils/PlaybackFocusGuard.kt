package com.lagradost.cloudstream3.utils

import android.content.Context
import android.util.Log
import coil3.SingletonImageLoader
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

object PlaybackFocusGuard {
    private const val TAG = "PlaybackFocusGuard"

    val isStreamingActive = AtomicBoolean(false)
    private val backgroundJobs = Collections.newSetFromMap(ConcurrentHashMap<Job, Boolean>())

    fun enterPlaybackMode(context: Context?) {
        val firstEntry = isStreamingActive.compareAndSet(false, true)
        backgroundJobs.toList().forEach { it.cancel() }

        if (firstEntry) {
            try {
                context?.applicationContext?.let { appContext ->
                    SingletonImageLoader.get(appContext).memoryCache?.clear()
                }
            } catch (exception: Exception) {
                Log.e(TAG, "Failed to clear Coil's memory cache on playback start", exception)
            }
        }
    }

    fun exitPlaybackMode() {
        isStreamingActive.set(false)
    }

    fun shouldDeferBackgroundWork(): Boolean = isStreamingActive.get()

    fun registerBackgroundJob(job: Job) {
        if (shouldDeferBackgroundWork()) {
            job.cancel()
            return
        }

        backgroundJobs.add(job)
        job.invokeOnCompletion { backgroundJobs.remove(job) }
        if (shouldDeferBackgroundWork() && backgroundJobs.remove(job)) {
            job.cancel()
        }
    }

    suspend fun registerCurrentBackgroundJob(): Boolean {
        val job = currentCoroutineContext()[Job] ?: return !shouldDeferBackgroundWork()
        registerBackgroundJob(job)
        return job.isActive
    }
}

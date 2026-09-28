package com.example.service

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Schedules one delayed sound for each distinct, confirmed Accept event. */
class AcceptSoundScheduler(
    private val scope: CoroutineScope,
    private val playSound: () -> Unit
) {
    private val seenEventIds = mutableSetOf<String>()
    private val pendingJobs = mutableMapOf<String, Job>()

    val pendingCount: Int
        @Synchronized get() = pendingJobs.size

    @Synchronized
    fun schedule(eventId: String, confirmedAccept: Boolean, soundEnabled: Boolean): Boolean {
        if (!confirmedAccept || !soundEnabled || eventId in seenEventIds) return false
        seenEventIds += eventId
        pendingJobs[eventId] = scope.launch {
            delay(ACCEPT_SOUND_DELAY_MS)
            val shouldPlay = synchronized(this@AcceptSoundScheduler) {
                pendingJobs.remove(eventId) != null
            }
            if (shouldPlay) playSound()
        }
        return true
    }

    @Synchronized
    fun cancelAll() {
        pendingJobs.values.forEach { it.cancel() }
        pendingJobs.clear()
        seenEventIds.clear()
    }

    companion object {
        const val ACCEPT_SOUND_DELAY_MS = 2_000L
    }
}

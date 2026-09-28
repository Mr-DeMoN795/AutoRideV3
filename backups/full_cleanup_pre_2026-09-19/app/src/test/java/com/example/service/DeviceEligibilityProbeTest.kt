package com.example.service

import org.junit.Assert.*
import org.junit.Test

class DeviceEligibilityProbeTest {
    private class Harness {
        val probe = DeviceEligibilityProbe()
        val results = mutableListOf<DeviceEligibility>()
        val reads = mutableListOf<Pair<String, (Boolean?) -> Unit>>()
        val timers = mutableListOf<() -> Unit>()
        fun start(auth: Boolean = true) = probe.start(
            authenticate = { _, done -> done(auth) },
            readServer = { collection, done -> reads.add(collection to done) },
            scheduleTimeout = { timers.add(it); {} },
            onResult = { results.add(it) })
    }

    @Test fun serverAbsenceRequiresBothReads() {
        val h = Harness(); h.start()
        assertEquals("registered_devices", h.reads[0].first)
        h.reads[0].second(false)
        assertTrue(h.results.isEmpty())
        assertEquals("user_devices", h.reads[1].first)
        h.reads[1].second(false)
        assertEquals(listOf(DeviceEligibility.CONFIRMED_UNUSED), h.results)
    }
    @Test fun eitherDocumentBlocksSignup() {
        for (first in listOf(true, false)) {
            val h = Harness(); h.start(); h.reads[0].second(first)
            if (!first) h.reads[1].second(true)
            assertEquals(listOf(DeviceEligibility.CONFIRMED_USED), h.results)
        }
    }
    @Test fun failuresNeverEnableSignup() {
        val auth = Harness(); auth.start(false)
        assertTrue(auth.reads.isEmpty()); assertEquals(listOf(DeviceEligibility.UNKNOWN), auth.results)
        for (second in listOf(false, true)) {
            val h = Harness(); h.start()
            if (second) { h.reads[0].second(false); h.reads[1].second(null) }
            else h.reads[0].second(null)
            assertEquals(listOf(DeviceEligibility.UNKNOWN), h.results)
        }
    }
    @Test fun timeoutWinsOverLateCallback() {
        val h = Harness(); h.start(); h.timers[0]()
        h.reads[0].second(false)
        assertEquals(1, h.reads.size)
        assertEquals(listOf(DeviceEligibility.UNKNOWN), h.results)
    }
    @Test fun oldAttemptCannotOverwriteRetry() {
        val h = Harness(); h.start(); h.start()
        h.reads[1].second(false); h.reads[2].second(false)
        h.reads[0].second(true); h.timers[0]()
        assertEquals(listOf(DeviceEligibility.CONFIRMED_UNUSED), h.results)
    }
    @Test fun unknownCanRetryToEitherServerVerdict() {
        for (used in listOf(false, true)) {
            val h = Harness(); h.start(false); h.start()
            h.reads[0].second(used)
            if (!used) h.reads[1].second(false)
            assertEquals(if (used) DeviceEligibility.CONFIRMED_USED else DeviceEligibility.CONFIRMED_UNUSED, h.results.last())
            assertEquals(!used, DeviceSecurity.canOfferAccountCreation(h.results.last()))
        }
    }
    @Test fun cancellationPreventsAuthContinuation() {
        val probe = DeviceEligibilityProbe()
        var callback: (Boolean) -> Unit = {}
        var reads = 0
        probe.start({ _, done -> callback = done }, { _, _ -> reads++ }, { {} }, { fail("cancelled") })
        probe.cancel(); callback(true)
        assertEquals(0, reads)
    }
}

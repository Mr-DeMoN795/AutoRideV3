package com.example.service

import java.util.Locale

private fun milliseconds(nanos: Long): String =
    String.format(Locale.US, "%.3f", nanos / 1_000_000.0)

data class AcceptLatencyResult(
    val t0ToT1Nanos: Long,
    val t1ToT2Nanos: Long,
    val t2ToT3Nanos: Long,
    val t3ToT4Nanos: Long,
    val t4ToT5Nanos: Long,
    val totalNanos: Long
) {
    fun toLogLine(): String =
        "ACCEPT_LATENCY provider=JEENY " +
            "t0_t1_ms=${milliseconds(t0ToT1Nanos)} " +
            "t1_t2_ms=${milliseconds(t1ToT2Nanos)} " +
            "t2_t3_ms=${milliseconds(t2ToT3Nanos)} " +
            "t3_t4_ms=${milliseconds(t3ToT4Nanos)} " +
            "t4_t5_ms=${milliseconds(t4ToT5Nanos)} " +
            "total_ms=${milliseconds(totalNanos)}"
}

/** In-memory, single-order correlation for Jeeny Accept measurement only. */
class AcceptLatencyTracker {
    private data class Sample(
        val candidateKey: String,
        val t0: Long,
        var actionId: String? = null,
        var t1: Long? = null,
        var t2: Long? = null,
        var t3: Long? = null,
        var t4: Long? = null,
        var t5: Long? = null
    )

    private var sample: Sample? = null

    fun markOrderDetectable(candidateKey: String, atNanos: Long) {
        if (sample?.candidateKey != candidateKey) sample = Sample(candidateKey, atNanos)
    }

    fun markFieldsReady(candidateKey: String, atNanos: Long) {
        sample?.takeIf { it.candidateKey == candidateKey && it.t1 == null }?.t1 = atNanos
    }

    fun bindAction(candidateKey: String, actionId: String) {
        val current = sample?.takeIf { it.candidateKey == candidateKey } ?: return
        if (current.actionId != null && current.actionId != actionId) {
            // The same screen region can be reused for a later offer. Never carry its older T0/T1
            // into a different order fingerprint; the next scan may start a fresh sample.
            sample = null
            return
        }
        current.actionId = actionId
    }

    fun markDecisionAccept(actionId: String, atNanos: Long) {
        sample?.takeIf { it.actionId == actionId && it.t2 == null }?.t2 = atNanos
    }

    fun markLiveTarget(actionId: String, atNanos: Long) {
        sample?.takeIf { it.actionId == actionId && it.t3 == null }?.t3 = atNanos
    }

    fun markClickRequested(actionId: String, atNanos: Long) {
        sample?.takeIf { it.actionId == actionId }?.apply {
            t4 = atNanos
            t5 = null
        }
    }

    fun markClickReturned(actionId: String, atNanos: Long) {
        sample?.takeIf { it.actionId == actionId && it.t4 != null }?.t5 = atNanos
    }

    fun completeAccepted(actionId: String): AcceptLatencyResult? {
        val current = sample ?: return null
        if (current.actionId != actionId) return null
        sample = null
        val t1 = current.t1 ?: return null
        val t2 = current.t2 ?: return null
        val t3 = current.t3 ?: return null
        val t4 = current.t4 ?: return null
        val t5 = current.t5 ?: return null
        if (!(current.t0 <= t1 && t1 <= t2 && t2 <= t3 && t3 <= t4 && t4 <= t5)) return null
        return AcceptLatencyResult(
            t0ToT1Nanos = t1 - current.t0,
            t1ToT2Nanos = t2 - t1,
            t2ToT3Nanos = t3 - t2,
            t3ToT4Nanos = t4 - t3,
            t4ToT5Nanos = t5 - t4,
            totalNanos = t5 - current.t0
        )
    }

    fun clear() {
        sample = null
    }
}

data class NavigationLatencyResult(
    val n0ToN1Nanos: Long,
    val n1ToN2Nanos: Long,
    val n2ToN3Nanos: Long,
    val totalNanos: Long
) {
    fun toLogLine(): String =
        "NAVIGATION_LATENCY provider=JEENY " +
            "n0_n1_ms=${milliseconds(n0ToN1Nanos)} " +
            "n1_n2_ms=${milliseconds(n1ToN2Nanos)} " +
            "n2_n3_ms=${milliseconds(n2ToN3Nanos)} " +
            "total_ms=${milliseconds(totalNanos)}"
}

/** Separate lifecycle correlation for post-Accept Jeeny navigation measurement. */
class NavigationLatencyTracker {
    private data class Sample(
        val actionId: String,
        val n0: Long,
        var n1: Long? = null,
        var n2: Long? = null,
        var n3: Long? = null
    )

    private var sample: Sample? = null

    fun arm(actionId: String, atNanos: Long) {
        sample = Sample(actionId, atNanos)
    }

    fun markTargetFound(actionId: String, atNanos: Long) {
        sample?.takeIf { it.actionId == actionId && it.n1 == null }?.n1 = atNanos
    }

    fun markClickRequested(actionId: String, atNanos: Long) {
        sample?.takeIf { it.actionId == actionId }?.apply {
            n2 = atNanos
            n3 = null
        }
    }

    fun markClickReturned(actionId: String, atNanos: Long) {
        sample?.takeIf { it.actionId == actionId && it.n2 != null }?.n3 = atNanos
    }

    fun complete(actionId: String): NavigationLatencyResult? {
        val current = sample ?: return null
        if (current.actionId != actionId) return null
        sample = null
        val n1 = current.n1 ?: return null
        val n2 = current.n2 ?: return null
        val n3 = current.n3 ?: return null
        if (!(current.n0 <= n1 && n1 <= n2 && n2 <= n3)) return null
        return NavigationLatencyResult(
            n0ToN1Nanos = n1 - current.n0,
            n1ToN2Nanos = n2 - n1,
            n2ToN3Nanos = n3 - n2,
            totalNanos = n3 - current.n0
        )
    }

    fun clear(actionId: String? = null) {
        if (actionId == null || sample?.actionId == actionId) sample = null
    }
}

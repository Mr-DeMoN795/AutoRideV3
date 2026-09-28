package com.example.bubble

object BubbleHealth {

    enum class WmLiveness { NORMAL, PROBE_THREW }

    const val MIN_VISIBLE_OVERLAP = 0.25

    fun needsRepair(
        viewNull: Boolean,
        attached: Boolean,
        hasToken: Boolean,
        overlapFraction: Double,
        wmLiveness: WmLiveness
    ): Boolean {
        if (viewNull) return true
        if (!attached || !hasToken) return true
        if (wmLiveness == WmLiveness.PROBE_THREW) return true
        return overlapFraction < MIN_VISIBLE_OVERLAP
    }
}
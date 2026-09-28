package com.example.service

/**
 * Bounded cancellation tombstones that prevent re-accepting a recently cancelled order when
 * price/ETA flickers and the order fingerprint changes. Each tombstone records the order's
 * quantized screen-region bounds and price/ETA buckets at cancel time. The accept path checks
 * whether a candidate order matches any active (non-expired) tombstone; if so, the order is
 * treated as still-cancelled and blocked.
 *
 * Design constraints (Section F):
 *  - Per-package bounded ring (max 4 tombstones); oldest evicted first.
 *  - TTL-based expiry (30 s) + explicit per-package clear on foreground departure / stop.
 *  - Identity is tolerant of small price/ETA changes (within 2 units / 5 minutes).
 *  - No unbounded maps, no Firebase, no network.
 */
object CancellationTombstones {

    data class Tombstone(
        val pkg: String,
        val priceBucket: Int,
        val timeBucket: Int,
        val boundsLeft: Int,
        val boundsTop: Int,
        val boundsWidth: Int,
        val boundsHeight: Int,
        val createdAtMs: Long
    )

    private const val MAX_TOMBSTONES_PER_PACKAGE = 4
    private const val PRICE_BUCKET_SIZE = 1.0f
    private const val TIME_BUCKET_SIZE = 5
    private const val PRICE_TOLERANCE = 2.0f
    private const val TIME_TOLERANCE = 5
    private const val TTL_MS = 30_000L

    // Main-dispatcher-only; no synchronization needed.
    internal val tombstones = mutableListOf<Tombstone>()

    fun record(
        pkg: String,
        price: Float?,
        time: Int?,
        boundsLeft: Int,
        boundsTop: Int,
        boundsWidth: Int,
        boundsHeight: Int
    ) {
        tombstones.add(
            Tombstone(
                pkg = pkg,
                priceBucket = price?.let { (it / PRICE_BUCKET_SIZE).toInt() } ?: -1,
                timeBucket = time?.let { it / TIME_BUCKET_SIZE } ?: -1,
                boundsLeft = boundsLeft,
                boundsTop = boundsTop,
                boundsWidth = boundsWidth,
                boundsHeight = boundsHeight,
                createdAtMs = System.currentTimeMillis()
            )
        )
        val pkgTombstones = tombstones.filter { it.pkg == pkg }
        if (pkgTombstones.size > MAX_TOMBSTONES_PER_PACKAGE) {
            tombstones.removeAll { it.pkg == pkg }
            tombstones.addAll(pkgTombstones.takeLast(MAX_TOMBSTONES_PER_PACKAGE))
        }
    }

    fun isCancelledOrder(
        pkg: String,
        price: Float?,
        time: Int?,
        boundsLeft: Int,
        boundsTop: Int,
        boundsWidth: Int,
        boundsHeight: Int
    ): Boolean {
        val now = System.currentTimeMillis()
        return tombstones.any { t ->
            t.pkg == pkg &&
                (now - t.createdAtMs) < TTL_MS &&
                t.boundsLeft == boundsLeft &&
                t.boundsTop == boundsTop &&
                t.boundsWidth == boundsWidth &&
                t.boundsHeight == boundsHeight &&
                (price == null || t.priceBucket == -1 || kotlin.math.abs(price - t.priceBucket * PRICE_BUCKET_SIZE) <= PRICE_TOLERANCE) &&
                (time == null || t.timeBucket == -1 || kotlin.math.abs(time - t.timeBucket * TIME_BUCKET_SIZE) <= TIME_TOLERANCE)
        }
    }

    fun clearPackage(pkg: String) {
        tombstones.removeAll { it.pkg == pkg }
    }

    fun clear() {
        tombstones.clear()
    }
}

package com.example.service

/** Blocks a still-visible order already handled by a successful Accept or Reject. */
class AcceptedOrderGuard {
    private val acceptedOrderByPackage = mutableMapOf<String, String>()
    private var foregroundPackage: String? = null

    /**
     * A confirmed foreground transition ends visibility of the previous provider order.
     * null is accepted only from the rebuilt engine's stable-departure signal; transient missing
     * roots are filtered before this method is called.
     */
    @Synchronized
    fun observeForegroundPackage(packageName: String?) {
        if (foregroundPackage == packageName) return
        foregroundPackage?.let { acceptedOrderByPackage.remove(it) }
        foregroundPackage = packageName
    }

    @Synchronized
    fun mayProcess(packageName: String, orderFingerprint: String): Boolean {
        val accepted = acceptedOrderByPackage[packageName] ?: return true
        return accepted != orderFingerprint
    }

    @Synchronized
    fun markAccepted(packageName: String, orderFingerprint: String) {
        markHandled(packageName, orderFingerprint)
    }

    @Synchronized
    fun markHandled(packageName: String, orderFingerprint: String) {
        acceptedOrderByPackage[packageName] = orderFingerprint
    }

    /** Read-only pre-click check: an old queued identity must not erase a newer winner. */
    @Synchronized
    fun isHandled(packageName: String, orderFingerprint: String): Boolean =
        acceptedOrderByPackage[packageName] == orderFingerprint

    /**
     * Clears only one provider's handled fingerprint after the rebuilt engine has observed a stable
     * no-order gap. This prevents a later genuine offer with identical price/ETA/bounds from being
     * suppressed forever, without letting a single incomplete redraw erase the guard.
     */
    @Synchronized
    fun forget(packageName: String) {
        acceptedOrderByPackage.remove(packageName)
    }

    @Synchronized
    fun onNoActionableOrder(packageName: String) {
        // Handled fingerprints are intentionally NOT cleared here. An incomplete/non-actionable
        // scan (accept missing, price absent, correlation fail) must not erase the handled
        // fingerprint — the order may still be visible and re-scanned as complete. Clear only
        // via observeForegroundPackage departure, markHandled overwrite, or clear().
    }

    @Synchronized
    fun clear() {
        acceptedOrderByPackage.clear()
        foregroundPackage = null
    }
}

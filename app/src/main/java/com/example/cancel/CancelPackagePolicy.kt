package com.example.cancel

// Central configuration for the AUTOMATIC order-CANCEL/REJECT (X click) feature.
// Automatic cancellation is enabled ONLY for Jeeny.
// This application's own overlay must never be treated as a cancellation target.
object CancelPackagePolicy {

    // Jeeny "Jeeny - Drive and earn money" driver app application ID (Google Play).
    const val JEENY_PACKAGE = "me.com.easytaxista"

    // This app's own package — its overlay X must NEVER be a cancellation target.
    const val OWN_APP_PACKAGE = "com.aistudio.autoclicker.arclick"

    // The exact set of packages for which automatic cancellation is enabled.
    val CANCEL_PACKAGES: Set<String> = setOf(
        JEENY_PACKAGE
    )

    // True only for a supported cancellation package. This gates ONLY the reject/cancel-X
    // branch — it does NOT restrict normal scanning or accepting for any taxi app.
    fun supportsCancellation(packageName: String?): Boolean =
        packageName != null && CANCEL_PACKAGES.contains(packageName)
}
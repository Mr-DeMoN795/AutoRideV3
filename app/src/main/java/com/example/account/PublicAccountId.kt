package com.example.account

import java.security.MessageDigest
import java.util.Locale

/**
 * Creates a compact, stable identifier that may be displayed to users and support staff.
 *
 * This identifier is not secret and must never be used for authentication, authorization,
 * ownership, subscriptions, device binding, or any other security decision. The Firebase UID
 * remains authoritative. Because the digest is mapped into a compact eight-digit space,
 * collisions are theoretically possible.
 */
object PublicAccountId {
    private const val RANGE_START = 10_000_000L
    private const val RANGE_SIZE = 90_000_000L

    fun fromFirebaseUid(firebaseUid: String?): String? {
        if (firebaseUid.isNullOrBlank()) return null

        val digest = MessageDigest.getInstance("SHA-256")
            .digest(firebaseUid.toByteArray(Charsets.UTF_8))

        // Reduce the complete digest without converting any UID substring into display data.
        val offset = digest.fold(0L) { remainder, byte ->
            (remainder * 256L + (byte.toInt() and 0xFF)) % RANGE_SIZE
        }
        return String.format(Locale.ROOT, "#TC-%08d", RANGE_START + offset)
    }
}

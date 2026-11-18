package com.example.account

import java.security.MessageDigest
import java.util.Locale

/**
 * Utility for generating, validating, and sharing user invitation codes.
 *
 * Each user receives a unique, deterministic 6-character code derived from their
 * Firebase UID. Codes use an unambiguous 32-character alphabet (omitting 0, O, 1, I)
 * so they are easy to read and type on mobile devices.
 */
object InvitationCodeHelper {
    // 32 unambiguous characters (excludes 0, O, 1, I to prevent visual confusion)
    private const val CHARSET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    const val CODE_LENGTH = 6
    const val BONUS_DAYS = 3
    const val BONUS_DAYS_MS = BONUS_DAYS * 24L * 60L * 60L * 1000L

    /**
     * Deterministically generates a 6-character invitation code from the user's Firebase UID.
     * Guaranteed to produce the exact same code for the same UID across app launches.
     */
    fun fromUid(firebaseUid: String?): String? {
        if (firebaseUid.isNullOrBlank()) return null
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("AR_INVITE:$firebaseUid".toByteArray(Charsets.UTF_8))

        val chars = CharArray(CODE_LENGTH)
        for (i in 0 until CODE_LENGTH) {
            val b1 = digest[i].toInt() and 0xFF
            val b2 = digest[digest.size - 1 - i].toInt() and 0xFF
            val idx = (b1 xor b2) % CHARSET.length
            chars[i] = CHARSET[idx]
        }
        return String(chars)
    }

    /**
     * Normalizes an invitation code entered by the user (trims, uppercases, removes leading #).
     */
    fun normalize(raw: String?): String {
        if (raw == null) return ""
        return raw.trim().uppercase(Locale.ROOT).removePrefix("#")
    }

    /**
     * Validates whether a raw code matches the expected format (non-blank, 6 alphanumeric chars).
     */
    fun isValidCode(raw: String?): Boolean {
        val code = normalize(raw)
        return code.length == CODE_LENGTH && code.all { it in CHARSET || it in 'A'..'Z' || it in '0'..'9' }
    }

    /**
     * Calculates the new subscription expiry in epoch milliseconds after applying
     * the 3-day bonus. If existing expiry is already in the future, 3 days are appended
     * to it; otherwise 3 days are added from current time.
     */
    fun calculateBonusExpiryMs(nowMs: Long, existingExpiryMs: Long): Long {
        val base = if (existingExpiryMs > nowMs) existingExpiryMs else nowMs
        return base + BONUS_DAYS_MS
    }

    /**
     * Creates a friendly localized share message for sending the code to friends.
     */
    fun shareMessage(code: String, isArabic: Boolean): String {
        return if (isArabic) {
            "انضم إلى تطبيق اوتو رايد باستخدام رمز الدعوة الخاص بي: $code واستمتع بالنظام الذكي لتلقي الطلبات!"
        } else {
            "Join Auto Ride using my invitation code: $code and enjoy the smart ride automation system!"
        }
    }
}

package com.example.service

/**
 * Pure helper for phone-number–based policy decisions.
 *
 * Isolated from [CurrencyHelper] because this deals with phone validation
 * and payment-eligibility, not currency formatting.
 */
object PhoneHelper {

    private const val JORDAN_CODE = "+962"
    private const val SAUDI_CODE = "+966"
    private val JORDAN_MOBILE = Regex("^\\+9627\\d{8}$")
    private val SAUDI_MOBILE = Regex("^\\+9665\\d{8}$")
    private val DIGITS = Regex("^\\d+$")
    private val RESERVED_VALUES = setOf("+966500000000")

    /**
     * Normalizes supported Jordanian and Saudi mobile numbers to E.164-like form.
     * A country code is required for an unprefixed national number unless its
     * domestic 07/05 prefix identifies Jordan/Saudi unambiguously.
     */
    fun normalizeSupportedPhone(phone: String?, countryCode: String? = null): String? {
        val raw = phone?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (raw != raw.filter { it == '+' || it.isDigit() } || raw.count { it == '+' } > 1) return null

        val candidate = when {
            raw.startsWith("+") -> raw
            countryCode == JORDAN_CODE || countryCode == SAUDI_CODE -> {
                if (!DIGITS.matches(raw)) return null
                countryCode + raw.removePrefix("0")
            }
            raw.startsWith("07") -> JORDAN_CODE + raw.removePrefix("0")
            raw.startsWith("05") -> SAUDI_CODE + raw.removePrefix("0")
            else -> return null
        }

        if (candidate in RESERVED_VALUES) return null
        return candidate.takeIf { JORDAN_MOBILE.matches(it) || SAUDI_MOBILE.matches(it) }
    }

    fun isValidSupportedPhone(phone: String?): Boolean = normalizeSupportedPhone(phone) != null

    /**
     * Returns `true` when [phone] is a valid Jordanian mobile number.
     *
     * Rules:
     *  - surrounding whitespace is trimmed
     *  - international `+9627...` and local `07...` forms are accepted
     *  - accepted values are normalized before the country check
     *  - `null` / blank → `false`
     */
    fun isJordanianPhone(phone: String?): Boolean {
        return normalizeSupportedPhone(phone)?.startsWith(JORDAN_CODE) == true
    }

    /**
     * Whether the user is eligible for the CliQ payment option.
     * Currently equivalent to [isJordanianPhone].
     */
    fun isCliqEligible(phone: String?): Boolean {
        return isJordanianPhone(phone)
    }

    /**
     * Decides what the new local `user_phone` value should be after a
     * Firestore read.
     *
     * A valid Firestore value wins over the local cache. Invalid, blank,
     * reserved, and simulated values are ignored; the valid local value is
     * retained instead. Returns `null` when neither source is valid.
     */
    fun resolvePhoneUpdate(
        existingLocalPhone: String?,
        firestorePhone: String?
    ): String? {
        return resolvePhoneForPersistence(
            explicitPhone = null,
            existingFirestorePhone = firestorePhone,
            localPhone = existingLocalPhone
        )
    }

    /**
     * Single persistence priority: explicit validated input, existing valid
     * Firestore value, validated local cache, or no phone write.
     */
    fun resolvePhoneForPersistence(
        explicitPhone: String?,
        existingFirestorePhone: String?,
        localPhone: String?
    ): String? {
        return normalizeSupportedPhone(explicitPhone)
            ?: normalizeSupportedPhone(existingFirestorePhone)
            ?: normalizeSupportedPhone(localPhone)
    }
}

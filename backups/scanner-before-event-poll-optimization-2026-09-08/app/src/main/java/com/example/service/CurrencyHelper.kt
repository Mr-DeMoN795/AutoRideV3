package com.example.service

import android.content.Context

object CurrencyHelper {

    // Possible currency representations for Saudi Arabia (SAR / SR)
    val SAUDI_CURRENCY_ARABIC = listOf("ريال", "هللة", "ريال سعودي", "ر.س", "ر. س", "ر.س.", "ريالات", "رس", "رس.", "﷼", "هللات")
    val SAUDI_CURRENCY_ENGLISH = listOf("SR", "S.R", "S.R.", "SAR", "S.A.R", "Riyal", "Riyals", "RS", "R.S", "Halala", "Halalas")
    val ALL_SAUDI_CURRENCIES = SAUDI_CURRENCY_ARABIC + SAUDI_CURRENCY_ENGLISH

    // Possible currency representations for Jordan (JOD / JD)
    val JORDAN_CURRENCY_ARABIC = listOf("دينار", "فلس", "د.أ", "د.أ.", "د.ا", "د.ا.", "دينار أردني", "دنانير", "جود", "فلسات")
    val JORDAN_CURRENCY_ENGLISH = listOf("JOD", "J.O.D", "JD", "J.D", "J.D.", "Dinar", "Dinars", "Fils")
    val ALL_JORDAN_CURRENCIES = JORDAN_CURRENCY_ARABIC + JORDAN_CURRENCY_ENGLISH

    /**
     * Checks if the user is in Jordan based on phone number or saved country preference.
     */
    fun isJordanRegion(context: Context): Boolean {
        val prefs = context.getSharedPreferences("taxi_clicker_prefs", Context.MODE_PRIVATE)
        val userPhone = prefs.getString("user_phone", "") ?: ""
        val countryCode = prefs.getString("selected_country_code", "") ?: ""
        return userPhone.startsWith("+962") || userPhone.startsWith("962") || userPhone.startsWith("00962") ||
               countryCode == "+962" || countryCode.contains("JOR", ignoreCase = true) || countryCode.contains("JO", ignoreCase = true)
    }

    /**
     * Returns the primary currency symbol for display in the app UI (دينار for JOR, ريال for SR).
     */
    fun getCurrencySymbol(context: Context, isArabic: Boolean): String {
        val isJordan = isJordanRegion(context)
        return if (isJordan) {
            if (isArabic) "دينار" else "JOD"
        } else {
            if (isArabic) "ريال" else "SR"
        }
    }

    /**
     * Returns the currency sub-unit symbol for display in the app UI (فلس for JOR, هللة for SR).
     */
    fun getSubUnitSymbol(context: Context, isArabic: Boolean): String {
        val isJordan = isJordanRegion(context)
        return if (isJordan) {
            if (isArabic) "فلس" else "Fils"
        } else {
            if (isArabic) "هللة" else "Halala"
        }
    }

    /**
     * Returns all possible currency symbols/variations for the current user's region (Arabic & English).
     */
    fun getActiveRegionCurrencyVariants(context: Context): List<String> {
        return if (isJordanRegion(context)) ALL_JORDAN_CURRENCIES else ALL_SAUDI_CURRENCIES
    }

    /**
     * Returns all supported currency keywords across both Saudi Arabia and Jordan (for detection in screen text).
     */
    fun getAllSupportedCurrencyKeywords(): List<String> {
        return ALL_SAUDI_CURRENCIES + ALL_JORDAN_CURRENCIES
    }

    /**
     * Formats the monthly subscription cost text with the appropriate region currency.
     */
    fun getSubscriptionText(context: Context, isArabic: Boolean): String {
        val isJordan = isJordanRegion(context)
        return if (isArabic) {
            if (isJordan) {
                "قيمة الاشتراك الشهري: 15.00 دينار فقط"
            } else {
                "قيمة الاشتراك الشهري: 15.00 ريال سعودي فقط"
            }
        } else {
            if (isJordan) {
                "Monthly Subscription: 15.00 JOD"
            } else {
                "Monthly Subscription: 15.00 SR"
            }
        }
    }

    /**
     * Converts any Eastern/Arabic digits in a string to standard Western English digits (0-9).
     * Single pass: maps U+0660..U+0669 and U+06F0..U+06F9 to '0'..'9' in one traversal, allocating
     * a StringBuilder only when a conversion is actually needed and returning the original input
     * otherwise. Output is exactly identical to the previous repeated String.replace() version.
     */
    fun toEnglishDigits(input: String): String {
        var builder: StringBuilder? = null
        for (i in 0 until input.length) {
            val char = input[i]
            val converted = when (char) {
                in '٠'..'٩' -> '0' + (char - '٠')
                in '۰'..'۹' -> '0' + (char - '۰')
                else -> char
            }
            if (converted != char) {
                if (builder == null) {
                    builder = StringBuilder(input.length)
                    builder.append(input, 0, i)
                }
                builder.append(converted)
            } else {
                builder?.append(char)
            }
        }
        return builder?.toString() ?: input
    }
}

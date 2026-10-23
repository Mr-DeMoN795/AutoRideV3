package com.example.settings

import android.content.SharedPreferences

data class ProviderConditionDraft(
    val priceFloat: Float,
    val isPriceSet: Boolean,
    val isPriceEnabled: Boolean,
    val isPriceGreater: Boolean,
    val timeMinutes: Int,
    val isTimeSet: Boolean
)

object OrderConditionsPrefs {
    const val KEY_SEPARATE_CONDITIONS_ENABLED = "separate_conditions_enabled"

    const val KEY_PRICE = "price_condition"
    const val KEY_TIME = "time_condition"
    const val KEY_PRICE_ENABLED = "is_price_enabled"
    const val KEY_PRICE_GREATER = "is_price_greater"
    const val KEY_PRICE_SET = "is_price_set"
    const val KEY_TIME_SET = "is_time_set"

    const val PREFIX_JEENY = "jeeny_"
    const val PREFIX_PETRA = "petra_"

    fun isSeparateEnabled(prefs: SharedPreferences): Boolean =
        prefs.getBoolean(KEY_SEPARATE_CONDITIONS_ENABLED, false)

    fun readDraft(prefs: SharedPreferences, prefix: String = ""): ProviderConditionDraft {
        val priceKey = "${prefix}$KEY_PRICE"
        val timeKey = "${prefix}$KEY_TIME"
        val priceEnabledKey = "${prefix}$KEY_PRICE_ENABLED"
        val priceGreaterKey = "${prefix}$KEY_PRICE_GREATER"
        val priceSetKey = "${prefix}$KEY_PRICE_SET"
        val timeSetKey = "${prefix}$KEY_TIME_SET"

        val defaultPrice = prefs.getFloat(KEY_PRICE, 2.50f)
        val defaultTime = prefs.getInt(KEY_TIME, 0)
        val defaultPriceEnabled = prefs.getBoolean(KEY_PRICE_ENABLED, true)
        val defaultPriceGreater = prefs.getBoolean(KEY_PRICE_GREATER, true)
        val defaultPriceSet = prefs.getBoolean(KEY_PRICE_SET, false)
        val defaultTimeSet = prefs.getBoolean(KEY_TIME_SET, false)

        return ProviderConditionDraft(
            priceFloat = prefs.getFloat(priceKey, defaultPrice),
            isPriceSet = prefs.getBoolean(priceSetKey, defaultPriceSet),
            isPriceEnabled = prefs.getBoolean(priceEnabledKey, defaultPriceEnabled),
            isPriceGreater = prefs.getBoolean(priceGreaterKey, defaultPriceGreater),
            timeMinutes = prefs.getInt(timeKey, defaultTime),
            isTimeSet = prefs.getBoolean(timeSetKey, defaultTimeSet)
        )
    }

    fun saveDraft(
        editor: SharedPreferences.Editor,
        prefix: String,
        draft: ProviderConditionDraft
    ): SharedPreferences.Editor {
        return editor
            .putFloat("${prefix}$KEY_PRICE", draft.priceFloat)
            .putInt("${prefix}$KEY_TIME", draft.timeMinutes)
            .putBoolean("${prefix}$KEY_PRICE_ENABLED", draft.isPriceEnabled)
            .putBoolean("${prefix}$KEY_PRICE_GREATER", draft.isPriceGreater)
            .putBoolean("${prefix}$KEY_PRICE_SET", draft.isPriceSet)
            .putBoolean("${prefix}$KEY_TIME_SET", draft.isTimeSet)
    }
}

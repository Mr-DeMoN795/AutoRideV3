package com.example.service

import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import com.example.R
import java.util.Locale

data class RideHoldCopy(
    val title: String,
    val acceptedFrom: String,
    val message: String,
    val complete: String,
    val sourceTaxi: String
)

/** Resolves HOLD visibility and text from the dashboard's existing language preference. */
object RideHoldPresentation {
    const val LANGUAGE_PREFERENCE_KEY = "app_lang"

    fun shouldShow(selectedTaxi: TaxiApp): Boolean = selectedTaxi == TaxiApp.ALL_SUPPORTED

    fun dashboardLanguage(context: Context): String =
        context.getSharedPreferences("taxi_clicker_prefs", Context.MODE_PRIVATE)
            .getString(LANGUAGE_PREFERENCE_KEY, "ar")
            .let { if (it == "en") "en" else "ar" }

    fun resolve(context: Context, dashboardLanguage: String, sourceTaxi: TaxiApp?): RideHoldCopy {
        val locale = Locale(if (dashboardLanguage == "en") "en" else "ar")
        val configuration = Configuration(context.resources.configuration).apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                setLocales(LocaleList(locale))
            } else {
                @Suppress("DEPRECATION")
                setLocale(locale)
            }
        }
        val localized = context.createConfigurationContext(configuration)
        val sourceLabel = when (sourceTaxi) {
            TaxiApp.PETRA_RIDE -> localized.getString(R.string.taxi_app_petra_ride)
            else -> localized.getString(R.string.taxi_app_jeeny)
        }
        return RideHoldCopy(
            title = localized.getString(R.string.ride_hold_title),
            acceptedFrom = localized.getString(R.string.ride_hold_accepted_from),
            message = localized.getString(R.string.ride_hold_message),
            complete = localized.getString(R.string.ride_hold_complete),
            sourceTaxi = sourceLabel
        )
    }
}

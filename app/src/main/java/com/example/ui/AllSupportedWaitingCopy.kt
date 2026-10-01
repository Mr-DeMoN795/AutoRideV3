package com.example.ui

import com.example.service.AcceptedTaxiProvider

data class AllSupportedWaitingCopy(
    val title: String,
    val acceptedFrom: String,
    val providerName: String,
    val explanation: String,
    val continueLabel: String
)

fun allSupportedWaitingCopy(
    isArabic: Boolean,
    provider: AcceptedTaxiProvider
): AllSupportedWaitingCopy {
    val providerName = when (provider) {
        AcceptedTaxiProvider.JEENY -> if (isArabic) "جيني" else "Jeeny"
        AcceptedTaxiProvider.PETRA -> if (isArabic) "بترا رايد" else "Petra Ride"
    }
    return if (isArabic) {
        AllSupportedWaitingCopy(
            title = "أوتو رايد في وضع الانتظار",
            acceptedFrom = "تم قبول طلب من:",
            providerName = providerName,
            explanation = "لن يتم قبول أي طلب آخر حتى تنتهي الرحلة الحالية.",
            continueLabel = "إكمال"
        )
    } else {
        AllSupportedWaitingCopy(
            title = "Auto Ride is Waiting",
            acceptedFrom = "An order was accepted from:",
            providerName = providerName,
            explanation = "No other order will be accepted until the current trip is finished.",
            continueLabel = "Continue"
        )
    }
}

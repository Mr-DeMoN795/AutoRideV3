package com.example.service

/**
 * CliQ is the only subscription payment handoff in the rebuilt Auto Ride app.
 *
 * This object remains informational and cannot grant entitlement. The user transfers through CliQ
 * and sends the payment proof to support; only the server/admin-side Firestore entitlement update
 * can activate or extend a subscription.
 */
object CliQDetails {
    const val SUPPORT_WHATSAPP = "962795998525"
    const val CLIQ_ID = "MMAB9090"
    const val CLIQ_NAME = "محمد محمود"
    const val SUBSCRIPTION_VALUE_AR = "3 دنانير"
    const val FREE_DAYS_KEYWORD = "هليومين"
    const val FREE_DAYS_COUNT = 2
    const val DIALOG_TITLE = "تفاصيل الاشتراك الشهري"

    const val ACTIVATES_SUBSCRIPTION = false
    const val SINGLE_ACTION_NAME = "SEND_TRANSFER_VIA_WHATSAPP"
    const val PAYMENT_METHOD = "CLIQ"

    fun supportWhatsAppUrl(): String = "https://wa.me/$SUPPORT_WHATSAPP"
}

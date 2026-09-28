package com.example.service

/**
 * Pure data + policy object for the CliQ payment option shown to Jordanian
 * users (+962...) in the subscription plans dialog.
 *
 * The CliQ details dialog is STRICTLY informational:
 *  - It shows transfer instructions.
 *  - Its only action is "send the transfer screenshot via WhatsApp".
 *  - It NEVER activates a subscription, modifies expiry, sets
 *    subscriptionActive, or writes an entitlement.
 *
 * Google Play billing remains the primary (unchanged) flow; CliQ is an
 * additional parallel option for Jordanian users only.
 */
object CliQDetails {

    /** Existing support WhatsApp destination (also used by the Support button). */
    const val SUPPORT_WHATSAPP = "962795998525"

    /** CliQ transfer identifier shown in the dialog. */
    const val CLIQ_ID = "MMAB9090"

    /** CliQ recipient name shown in the dialog. */
    const val CLIQ_NAME = "محمد محمود"

    /** Monthly subscription price in Arabic. */
    const val SUBSCRIPTION_VALUE_AR = "3 دنانير"

    /** Manual free-days keyword the user sends to support (informational only). */
    const val FREE_DAYS_KEYWORD = "هليومين"

    /** How many free days support grants after the manual keyword (informational). */
    const val FREE_DAYS_COUNT = 2

    /** Dialog title. */
    const val DIALOG_TITLE = "تفاصيل الاشتراك الشهري"

    /** CliQ dialog is informational only: it NEVER activates a subscription. */
    const val ACTIVATES_SUBSCRIPTION = false

    /** The single user-facing action in the CliQ dialog. */
    const val SINGLE_ACTION_NAME = "SEND_TRANSFER_VIA_WHATSAPP"

    /** Google Play billing product id (unchanged pre-existing flow). */
    const val GOOGLE_PLAY_PRODUCT_ID = "autoride_premium_monthly"

    /** Google Play remains available for CliQ-eligible users (CliQ is parallel). */
    const val GOOGLE_PLAY_STILL_AVAILABLE_FOR_CLIQ_USERS = true

    /** Builds the wa.me link for the support destination. */
    fun supportWhatsAppUrl(): String = "https://wa.me/$SUPPORT_WHATSAPP"
}
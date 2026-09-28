package com.example.service

import android.app.Activity
import android.content.Context
import android.util.Log
import com.android.billingclient.api.AcknowledgePurchaseParams
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.PurchasesUpdatedListener
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams
import com.google.firebase.functions.FirebaseFunctions

/**
 * Google Play Billing wrapper for the Auto Ride monthly subscription.
 *
 * Flow: connect -> loadProduct -> purchase(activity) -> [Google Play sheet] ->
 * handlePurchase -> acknowledge -> verifyPurchase Cloud Function -> Firestore updated
 * by server (Admin SDK), so clients can never self-grant subscriptions.
 */
class BillingManager(private val context: Context) {

    companion object {
        /** Subscription product ID configured in Google Play Console (Monetize > Subscriptions). */
        const val PRODUCT_ID = "autoride_premium_monthly"
        private const val TAG = "BillingManager"
    }

    /** Called when product info arrives from Google Play (localized title + price). */
    var onProductLoaded: ((title: String, price: String) -> Unit)? = null

    /** Called after a purchase attempt / verification finishes. */
    var onPurchaseResult: ((success: Boolean, messageAr: String, messageEn: String) -> Unit)? = null

    private var productDetails: ProductDetails? = null
    private var offerToken: String? = null

    private val purchasesUpdatedListener = PurchasesUpdatedListener { result, purchases ->
        when {
            result.responseCode == BillingClient.BillingResponseCode.OK && purchases != null -> {
                purchases.forEach { handlePurchase(it) }
                if (purchases.isEmpty()) {
                    onPurchaseResult?.invoke(false, "لم تكتمل عملية الشراء", "Purchase was not completed")
                }
            }
            result.responseCode == BillingClient.BillingResponseCode.USER_CANCELED -> {
                onPurchaseResult?.invoke(false, "تم إلغاء عملية الشراء", "Purchase canceled")
            }
            else -> {
                onPurchaseResult?.invoke(
                    false,
                    "فشل الشراء (رمز ${result.responseCode})",
                    "Purchase failed (code ${result.responseCode})"
                )
            }
        }
    }

    private val billingClient: BillingClient = BillingClient.newBuilder(context.applicationContext)
        .setListener(purchasesUpdatedListener)
        .enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())
        .build()

    val isReady: Boolean get() = billingClient.isReady

    fun connect(onReady: () -> Unit = {}, onError: (String) -> Unit = {}) {
        if (billingClient.isReady) {
            loadProduct()
            onReady()
            return
        }
        billingClient.startConnection(object : BillingClientStateListener {
            override fun onBillingSetupFinished(result: BillingResult) {
                if (result.responseCode == BillingClient.BillingResponseCode.OK) {
                    loadProduct()
                    onReady()
                } else {
                    Log.e(TAG, "Billing setup failed: ${result.debugMessage}")
                    onError("Google Play services are unavailable on this device.")
                }
            }

            override fun onBillingServiceDisconnected() {
                Log.w(TAG, "Billing service disconnected")
            }
        })
    }

    private fun loadProduct() {
        val params = QueryProductDetailsParams.newBuilder()
            .setProductList(
                listOf(
                    QueryProductDetailsParams.Product.newBuilder()
                        .setProductId(PRODUCT_ID)
                        .setProductType(BillingClient.ProductType.SUBS)
                        .build()
                )
            )
            .build()

        billingClient.queryProductDetailsAsync(params) { result, productList ->
            if (result.responseCode != BillingClient.BillingResponseCode.OK || productList.isEmpty()) {
                Log.e(TAG, "Product $PRODUCT_ID not found: ${result.debugMessage}")
                return@queryProductDetailsAsync
            }
            val details = productList.firstOrNull() ?: return@queryProductDetailsAsync
            productDetails = details
            offerToken = details.subscriptionOfferDetails?.firstOrNull()?.offerToken

            val price = details.subscriptionOfferDetails?.firstOrNull()
                ?.pricingPhases?.pricingPhaseList?.firstOrNull()?.formattedPrice
                ?: ""
            onProductLoaded?.invoke(details.title ?: PRODUCT_ID, price)
        }
    }

    fun launchPurchase(activity: Activity) {
        val details = productDetails
        val token = offerToken
        if (details == null || token == null) {
            onPurchaseResult?.invoke(
                false,
                "لم يتم تحميل بيانات الاشتراك بعد، حاول مجدداً.",
                "Subscription details are still loading, please retry."
            )
            return
        }

        val flowParams = BillingFlowParams.newBuilder()
            .setProductDetailsParamsList(
                listOf(
                    BillingFlowParams.ProductDetailsParams.newBuilder()
                        .setProductDetails(details)
                        .setOfferToken(token)
                        .build()
                )
            )
            .build()
        billingClient.launchBillingFlow(activity, flowParams)
    }

    private fun handlePurchase(purchase: Purchase) {
        if (purchase.purchaseState != Purchase.PurchaseState.PURCHASED) return
        val productId = purchase.products.firstOrNull() ?: PRODUCT_ID
        if (productId != PRODUCT_ID) return

        // Verify entitlement with the server FIRST; acknowledge afterwards
        // (Google refunds unacknowledged purchases after 3 days, but the
        // entitlement write must not depend on a flaky ack round-trip).
        verifyWithServer(purchase.purchaseToken, productId)
    }

    private fun acknowledgeBestEffort(purchaseToken: String) {
        val ackParams = AcknowledgePurchaseParams.newBuilder()
            .setPurchaseToken(purchaseToken)
            .build()
        billingClient.acknowledgePurchase(ackParams) { ackResult ->
            Log.d(TAG, "Acknowledge result: ${ackResult.responseCode}")
            if (ackResult.responseCode != BillingClient.BillingResponseCode.OK) {
                Log.w(TAG, "Ack failed; will retry on next Restore/queryPurchases")
            }
        }
    }

    /** Re-checks Google Play for an existing subscription (used by Restore button). */
    fun restorePurchases() {
        if (!billingClient.isReady) {
            connect(
                onReady = { doRestore() },
                onError = {
                    onPurchaseResult?.invoke(false, "خدمة Google Play غير متوفرة على هذا الجهاز", "Google Play services are unavailable on this device")
                }
            )
            return
        }
        doRestore()
    }

    private fun doRestore() {
        billingClient.queryPurchasesAsync(
            QueryPurchasesParams.newBuilder().setProductType(BillingClient.ProductType.SUBS).build()
        ) { result, purchases ->
            if (result.responseCode != BillingClient.BillingResponseCode.OK) {
                onPurchaseResult?.invoke(false, "تعذر استعادة المشتريات", "Could not restore purchases")
                return@queryPurchasesAsync
            }
            val mine = purchases.filter {
                it.purchaseState == Purchase.PurchaseState.PURCHASED && it.products.contains(PRODUCT_ID)
            }
            if (mine.isEmpty()) {
                onPurchaseResult?.invoke(false, "لا يوجد اشتراك سابق في هذا الحساب", "No previous subscription found on this account")
            } else {
                mine.forEach { handlePurchase(it) }
            }
        }
    }

    /**
     * Sends the purchase token to the verifyPurchase Cloud Function.
     * The server validates against Google Play and writes the entitlement to Firestore.
     */
    private fun verifyWithServer(purchaseToken: String, productId: String) {
        val functions = try {
            FirebaseFunctions.getInstance()
        } catch (e: Exception) {
            Log.e(TAG, "Firebase Functions unavailable", e)
            onPurchaseResult?.invoke(
                false,
                "تعذر الاتصال بالخادم للتحقق من الدفع.",
                "Could not reach the verification server."
            )
            return
        }

        val payload = mapOf(
            "purchaseToken" to purchaseToken,
            "productId" to productId,
            "packageName" to context.packageName
        )

        functions.getHttpsCallable("verifyPurchase")
            .call(payload)
            .addOnSuccessListener { task ->
                @Suppress("UNCHECKED_CAST")
                val data = task.data as? Map<String, Any>
                val active = data?.get("active") as? Boolean ?: false
                val expiresAtMs = (data?.get("expiresAtMs") as? Number)?.toLong() ?: 0L
                if (active) {
                    acknowledgeBestEffort(purchaseToken)
                    saveLocally(expiresAtMs)
                    onPurchaseResult?.invoke(
                        true,
                        "تم تفعيل الاشتراك بنجاح! شكراً لك.",
                        "Subscription activated successfully! Thank you."
                    )
                } else {
                    onPurchaseResult?.invoke(
                        false,
                        "تم الدفع لكن لم يتم التحقق بعد، سيتم التفعيل تلقائياً قريباً.",
                        "Payment received but verification is pending; activation happens automatically shortly."
                    )
                }
            }
            .addOnFailureListener { e ->
                Log.e(TAG, "verifyPurchase failed", e)
                onPurchaseResult?.invoke(
                    false,
                    "تم الدفع! جارٍ تأكيد الاشتراك من الخادم خلال دقائق.",
                    "Payment received! The server confirms your subscription within minutes."
                )
            }
    }

    private fun saveLocally(expiresAtMs: Long) {
        val prefs = DeviceSessionPrefs.get(context)
        val uid = FirebaseManager.currentFirestoreUid() ?: return
        val state = SubscriptionStateResolver.resolveServerDocument(
            serverReadSucceeded = true,
            documentExists = true,
            subscriptionEndsAt = expiresAtMs,
            expiresAt = null,
            subscriptionActive = true,
            nowMs = DeviceManager.getEffectiveNow(prefs)
        )
        SubscriptionStateStore.save(prefs, uid, state)
    }
}

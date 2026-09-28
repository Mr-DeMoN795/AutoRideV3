/**
 * Auto Ride - Google Play purchase verification.
 *
 * Callable from the app as `verifyPurchase`. The client sends only a
 * purchaseToken; this function validates it directly against Google Play
 * using a service account, then writes the entitlement to Firestore with
 * the Admin SDK (bypasses security rules, so clients can never self-grant).
 *
 * Required setup (see BILLING_SETUP.md):
 *  1. Place the service-account key file at functions/play-service-account.json
 *     (Play Console > Setup > API access > grant "View financial data" role).
 *  2. If your applicationId ever changes, update DEFAULT_PACKAGE below.
 */

const functions = require("firebase-functions");
const admin = require("firebase-admin");
const { google } = require("googleapis");

admin.initializeApp();
const db = admin.firestore();

const DEFAULT_PACKAGE = "com.aistudio.autoclicker.arclick";
const SUBSCRIPTION_PRODUCT_ID = "autoride_premium_monthly";
const BILLING_PERIOD_DAYS = 31;

// States that still entitle the user to use the app.
const ENTITLED_STATES = new Set([
  "SUBSCRIPTION_STATE_ACTIVE",
  "SUBSCRIPTION_STATE_IN_GRACE_PERIOD",
  "SUBSCRIPTION_STATE_CANCELED", // canceled but paid period not over yet
]);

function getAndroidPublisher() {
  const auth = new google.auth.GoogleAuth({
    keyFile: "./play-service-account.json",
    scopes: ["https://www.googleapis.com/auth/androidpublisher"],
  });
  return google.androidpublisher({ version: "v3", auth });
}

/** Validates via subscriptionsv2 (works for all products created in the current Play Console UI). */
async function verifyWithSubscriptionsV2(androidpublisher, packageName, purchaseToken) {
  const res = await androidpublisher.purchases.subscriptionsv2.get({
    packageName,
    token: purchaseToken,
  });
  const sub = res.data;
  const expiryMs =
    Date.parse(sub.expiryTime || "") ||
    Date.parse((sub.lineItems && sub.lineItems[0] && sub.lineItems[0].expiryTime) || "");
  const state = sub.subscriptionState;
  // Bind the token to OUR product: a valid token from another app/package
  // must never grant this subscription.
  const hasOurProduct =
    Array.isArray(sub.lineItems) &&
    sub.lineItems.some((item) => item.productId === SUBSCRIPTION_PRODUCT_ID);
  return {
    valid: expiryMs > Date.now() && ENTITLED_STATES.has(state) && hasOurProduct,
    expiryMs,
  };
}

/** Legacy fallback for older-style subscription products. */
async function verifyLegacy(androidpublisher, packageName, productId, purchaseToken) {
  const res = await androidpublisher.purchases.subscriptions.get({
    packageName,
    subscriptionId: productId,
    token: purchaseToken,
  });
  const sub = res.data;
  // paymentState: 1 = received payment; cancelReason undefined = not refunded/canceled-by-developer
  const paid = sub.paymentState === 1;
  const expiryMs = parseInt(sub.expiryTimeMillis || "0", 10);
  return { valid: paid && expiryMs > Date.now(), expiryMs };
}

exports.verifyPurchase = functions.https.onCall(async (data, context) => {
  if (!context.auth) {
    throw new functions.https.HttpsError("unauthenticated", "Login required.");
  }

  const purchaseToken = data && data.purchaseToken;
  const productId = (data && data.productId) || SUBSCRIPTION_PRODUCT_ID;
  // SECURITY: never trust a client-supplied packageName. The token is always
  // validated against OUR package, so tokens from other apps are rejected.
  const packageName = DEFAULT_PACKAGE;

  if (!purchaseToken || typeof purchaseToken !== "string") {
    throw new functions.https.HttpsError("invalid-argument", "purchaseToken is required.");
  }
  if (productId !== SUBSCRIPTION_PRODUCT_ID) {
    throw new functions.https.HttpsError("invalid-argument", "Unknown product.");
  }

  let result;
  try {
    const androidpublisher = getAndroidPublisher();
    try {
      result = await verifyWithSubscriptionsV2(androidpublisher, packageName, purchaseToken);
    } catch (v2Error) {
      console.warn("subscriptionsv2 failed, trying legacy API:", v2Error.message);
      result = await verifyLegacy(androidpublisher, packageName, productId, purchaseToken);
    }
  } catch (err) {
    console.error("Google Play verification failed:", err.message);
    throw new functions.https.HttpsError("internal", "Could not verify purchase with Google Play.");
  }

  if (!result.valid) {
    return { active: false, expiresAtMs: result.expiryMs || 0 };
  }

  const uid = context.auth.uid;
  const userRef = db.collection("users").doc(uid);

  await db.runTransaction(async (tx) => {
    const doc = await tx.get(userRef);
    const existingExpiryMs = doc.exists && doc.get("subscriptionEndsAt")
      ? doc.get("subscriptionEndsAt").toMillis()
      : 0;
    // Renewals stack on top of remaining time instead of resetting it.
    const baseMs = Math.max(Date.now(), existingExpiryMs || 0);
    const newExpiryMs = baseMs + BILLING_PERIOD_DAYS * 24 * 60 * 60 * 1000;
    const expiresTimestamp = admin.firestore.Timestamp.fromMillis(newExpiryMs);

    tx.set(
      userRef,
      {
        subscriptionActive: true,
        expiresAt: expiresTimestamp,
        subscriptionEndsAt: expiresTimestamp,
        lastVerifiedPurchaseAt: admin.firestore.FieldValue.serverTimestamp(),
        lastPurchaseToken: purchaseToken,
      },
      { merge: true }
    );
    return newExpiryMs;
  }).then((newExpiryMs) => {
    result.expiryMs = newExpiryMs;
  });

  console.log(`Subscription verified for ${uid}, product=${productId}`);
  return { active: true, expiresAtMs: result.expiryMs };
});

package com.example.service

import com.google.firebase.Timestamp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Date
import java.util.Locale

class SubscriptionStateResolverTest {
    private val now = 1_800_000_000_000L
    private val future = now + 31L * 24 * 60 * 60 * 1000
    private val past = now - 1L

    private fun resolve(
        current: Any? = Timestamp(Date(future)),
        legacy: Any? = null,
        active: Any? = true,
        serverReadSucceeded: Boolean = true,
        documentExists: Boolean = true
    ) = SubscriptionStateResolver.resolveServerDocument(
        serverReadSucceeded = serverReadSucceeded,
        documentExists = documentExists,
        subscriptionEndsAt = current,
        expiresAt = legacy,
        subscriptionActive = active,
        nowMs = now
    )

    @Test fun `current future expiry is active`() = assertEquals(SubscriptionStatus.ACTIVE, resolve().status)

    @Test fun `current past expiry is expired`() =
        assertEquals(SubscriptionStatus.EXPIRED, resolve(current = Timestamp(Date(past))).status)

    @Test fun `current expiry equal to now is expired`() =
        assertEquals(SubscriptionStatus.EXPIRED, resolve(current = Timestamp(Date(now))).status)

    @Test fun `missing current uses future legacy expiry`() =
        assertEquals(SubscriptionStatus.ACTIVE, resolve(current = null, legacy = Timestamp(Date(future))).status)

    @Test fun `missing current uses expired legacy expiry`() =
        assertEquals(SubscriptionStatus.EXPIRED, resolve(current = null, legacy = Timestamp(Date(past))).status)

    @Test fun `server read failure is unverified`() =
        assertEquals(SubscriptionStatus.UNVERIFIED, resolve(serverReadSucceeded = false).status)

    @Test fun `loading never shows expired dialog`() =
        assertFalse(SubscriptionUiPolicy.shouldShowExpiredDialog(SubscriptionState.loading()))

    @Test fun `stale local expired loses to server active`() {
        val selected = SubscriptionStateResolver.preferServer(
            SubscriptionState.expired(past, SubscriptionExpiryField.SUBSCRIPTION_ENDS_AT),
            resolve()
        )
        assertEquals(SubscriptionStatus.ACTIVE, selected.status)
    }

    @Test fun `stale local active loses to server expired`() {
        val selected = SubscriptionStateResolver.preferServer(
            SubscriptionState.active(future, SubscriptionExpiryField.SUBSCRIPTION_ENDS_AT),
            resolve(current = Timestamp(Date(past)))
        )
        assertEquals(SubscriptionStatus.EXPIRED, selected.status)
    }

    @Test fun `app update old local subscription data cannot override server`() {
        val oldLocal = SubscriptionState.active(future + 1000, SubscriptionExpiryField.EXPIRES_AT)
        assertEquals(SubscriptionStatus.EXPIRED,
            SubscriptionStateResolver.preferServer(oldLocal, resolve(current = Timestamp(Date(past)))).status)
    }

    @Test fun `false boolean cannot contradict future authoritative expiry`() =
        assertEquals(SubscriptionStatus.ACTIVE, resolve(active = false).status)

    @Test fun `true boolean cannot contradict past authoritative expiry`() =
        assertEquals(SubscriptionStatus.EXPIRED, resolve(current = Timestamp(Date(past)), active = true).status)

    @Test fun `current Timestamp is supported`() {
        val state = resolve(current = Timestamp(Date(future)))
        assertEquals(future, state.expiresAtMs)
        assertEquals(SubscriptionExpiryField.SUBSCRIPTION_ENDS_AT, state.expiryField)
    }

    @Test fun `legacy Long milliseconds are supported`() =
        assertEquals(SubscriptionStatus.ACTIVE, resolve(current = null, legacy = future).status)

    @Test fun `legacy Double milliseconds are supported`() =
        assertEquals(future, resolve(current = null, legacy = future.toDouble()).expiresAtMs)

    @Test fun `legacy numeric String milliseconds are supported`() =
        assertEquals(future, resolve(current = null, legacy = future.toString()).expiresAtMs)

    @Test fun `legacy Date is supported`() =
        assertEquals(future, resolve(current = null, legacy = Date(future)).expiresAtMs)

    @Test fun `malformed current falls back to valid legacy`() {
        val state = resolve(current = "not-a-timestamp", legacy = future)
        assertEquals(SubscriptionStatus.ACTIVE, state.status)
        assertEquals(SubscriptionExpiryField.EXPIRES_AT, state.expiryField)
    }

    @Test fun `malformed fields are inactive not unverified`() =
        assertEquals(SubscriptionStatus.INACTIVE, resolve(current = "bad", legacy = mapOf("x" to 1)).status)

    @Test fun `Arabic locale does not alter expiry decision`() {
        val original = Locale.getDefault()
        try {
            Locale.setDefault(Locale("ar"))
            assertEquals(SubscriptionStatus.ACTIVE, resolve().status)
        } finally { Locale.setDefault(original) }
    }

    @Test fun `English locale does not alter expiry decision`() {
        val original = Locale.getDefault()
        try {
            Locale.setDefault(Locale.ENGLISH)
            assertEquals(SubscriptionStatus.EXPIRED, resolve(current = Timestamp(Date(past))).status)
        } finally { Locale.setDefault(original) }
    }

    @Test fun `under 24 hours is warning not expired`() {
        val expiry = now + 60 * 60 * 1000
        val state = resolve(current = Timestamp(Date(expiry)))
        assertEquals(SubscriptionStatus.ACTIVE, state.status)
        assertTrue(SubscriptionUiPolicy.shouldShowWarning(state, now))
        assertFalse(SubscriptionUiPolicy.shouldShowExpiredDialog(state))
    }

    @Test fun `expired is expired flow not warning`() {
        val state = resolve(current = Timestamp(Date(past)))
        assertTrue(SubscriptionUiPolicy.shouldShowExpiredDialog(state))
        assertFalse(SubscriptionUiPolicy.shouldShowWarning(state, now))
    }

    @Test fun `active transition closes stale expired dialog`() {
        assertFalse(SubscriptionUiPolicy.expiredDialogVisible(previouslyVisible = true, state = resolve()))
    }

    @Test fun `unverified cannot start protected automation`() =
        assertFalse(SubscriptionUiPolicy.canUseProtectedAutomation(SubscriptionState.unverified()))

    @Test fun `genuine expired cannot bypass protected automation`() =
        assertFalse(SubscriptionUiPolicy.canUseProtectedAutomation(resolve(current = Timestamp(Date(past)))))

    @Test fun `active can start protected automation`() =
        assertTrue(SubscriptionUiPolicy.canUseProtectedAutomation(resolve()))

    @Test fun `Admin plus 31 days document is read correctly`() {
        val adminExpiry = Timestamp(Date(future))
        val state = resolve(current = adminExpiry, legacy = adminExpiry, active = true)
        assertEquals(SubscriptionStatus.ACTIVE, state.status)
        assertEquals(future, state.expiresAtMs)
    }

    @Test fun `Admin Edit Subscription document is read correctly`() {
        val editedExpiry = Timestamp(Date(future))
        assertEquals(SubscriptionStatus.ACTIVE, resolve(current = editedExpiry, legacy = editedExpiry, active = false).status)
    }

    @Test fun `existing current-only user works`() =
        assertEquals(SubscriptionStatus.ACTIVE, resolve(current = Timestamp(Date(future)), legacy = null).status)

    @Test fun `existing legacy-only user works`() =
        assertEquals(SubscriptionStatus.ACTIVE, resolve(current = null, legacy = future.toString()).status)

    @Test fun `missing document on successful server read is inactive not unverified`() =
        assertEquals(SubscriptionStatus.INACTIVE, resolve(documentExists = false).status)

    @Test fun `boolean alone never grants active - inactive instead`() =
        assertEquals(SubscriptionStatus.INACTIVE, resolve(current = null, legacy = null, active = true).status)

    @Test fun `boolean alone never asserts expired - inactive instead`() =
        assertEquals(SubscriptionStatus.INACTIVE, resolve(current = null, legacy = null, active = false).status)

    @Test fun `read failure is unverified not inactive`() =
        assertEquals(SubscriptionStatus.UNVERIFIED, resolve(serverReadSucceeded = false, documentExists = false).status)

    @Test fun `current field wins when both fields differ`() {
        val state = resolve(current = Timestamp(Date(future)), legacy = Timestamp(Date(past)))
        assertEquals(SubscriptionStatus.ACTIVE, state.status)
        assertEquals(SubscriptionExpiryField.SUBSCRIPTION_ENDS_AT, state.expiryField)
    }

    @Test fun `unverified server result replaces stale local active`() {
        val selected = SubscriptionStateResolver.preferServer(
            SubscriptionState.active(future, SubscriptionExpiryField.EXPIRES_AT),
            resolve(serverReadSucceeded = false)
        )
        assertEquals(SubscriptionStatus.UNVERIFIED, selected.status)
    }
}

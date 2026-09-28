package com.example.service

import org.junit.Assert.assertEquals
import org.junit.Test

class DeviceSecurityTest {

    // ---------------- decideOwnershipBackfill ----------------

    @Test
    fun `blank owner with logged-in uid backfills`() {
        assertEquals(OwnershipBackfill.BACKFILL, DeviceSecurity.decideOwnershipBackfill("uid1", null))
        assertEquals(OwnershipBackfill.BACKFILL, DeviceSecurity.decideOwnershipBackfill("uid1", ""))
        assertEquals(OwnershipBackfill.BACKFILL, DeviceSecurity.decideOwnershipBackfill("uid1", "  "))
    }

    @Test
    fun `same owner leaves unchanged`() {
        assertEquals(OwnershipBackfill.UNCHANGED_OK, DeviceSecurity.decideOwnershipBackfill("uid1", "uid1"))
    }

    @Test
    fun `different owner fails closed - never transfer`() {
        assertEquals(OwnershipBackfill.FAIL_CLOSED, DeviceSecurity.decideOwnershipBackfill("uid1", "uid2"))
    }

    @Test
    fun `no logged-in uid always fails closed`() {
        assertEquals(OwnershipBackfill.FAIL_CLOSED, DeviceSecurity.decideOwnershipBackfill(null, null))
        assertEquals(OwnershipBackfill.FAIL_CLOSED, DeviceSecurity.decideOwnershipBackfill("", "uid1"))
        assertEquals(OwnershipBackfill.FAIL_CLOSED, DeviceSecurity.decideOwnershipBackfill(null, "uid1"))
    }

    // ---------------- ownerValueForBackfill ----------------

    @Test
    fun `ownerValueForBackfill returns uid only on backfill`() {
        assertEquals("uid1", DeviceSecurity.ownerValueForBackfill("uid1", null))
        assertEquals(null, DeviceSecurity.ownerValueForBackfill("uid1", "uid1"))
        assertEquals(null, DeviceSecurity.ownerValueForBackfill("uid1", "uid2"))
        assertEquals(null, DeviceSecurity.ownerValueForBackfill(null, null))
    }

    // ---------------- isEntitled ----------------

    @Test
    fun `expired account is never entitled despite stale active flag`() {
        val now = 1_000_000L
        assertEquals(false, DeviceSecurity.isEntitled(expiryMs = now, nowMs = now, subscriptionActive = true))
        assertEquals(false, DeviceSecurity.isEntitled(expiryMs = now - 1, nowMs = now, subscriptionActive = true))
        assertEquals(false, DeviceSecurity.isEntitled(expiryMs = 0, nowMs = now, subscriptionActive = false))
    }

    @Test
    fun `future expiry with active flag is entitled`() {
        val now = 1_000_000L
        assertEquals(true, DeviceSecurity.isEntitled(expiryMs = now + 1, nowMs = now, subscriptionActive = true))
    }

    @Test
    fun `future expiry with blank active flag defaults to entitled`() {
        val now = 1_000_000L
        assertEquals(true, DeviceSecurity.isEntitled(expiryMs = now + 1, nowMs = now, subscriptionActive = null))
    }

    @Test
    fun `no expiry cannot be granted by active flag alone`() {
        val now = 1_000_000L
        assertEquals(false, DeviceSecurity.isEntitled(expiryMs = 0, nowMs = now, subscriptionActive = true))
        assertEquals(false, DeviceSecurity.isEntitled(expiryMs = 0, nowMs = now, subscriptionActive = false))
    }

    @Test
    fun `future expiry cannot be vetoed by stale inactive flag`() {
        val now = 1_000_000L
        assertEquals(true, DeviceSecurity.isEntitled(expiryMs = now + 1, nowMs = now, subscriptionActive = false))
    }
}

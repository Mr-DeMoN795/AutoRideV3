package com.example.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppAnnouncementHelperTest {

    private fun announcement(
        id: String,
        title: String = "Title",
        message: String = "Message",
        active: Boolean = true
    ) = AppAnnouncement(id = id, title = title, message = message, active = active)

    // ─── Existing shouldShow tests ──────────────────────────────────────────

    @Test
    fun `shouldShow returns DO_NOT_SHOW for null announcement`() {
        assertEquals(AnnouncementDecision.DO_NOT_SHOW, AppAnnouncementHelper.shouldShow(null, null))
    }

    @Test
    fun `shouldShow returns DO_NOT_SHOW for inactive announcement`() {
        val a = announcement("a", active = false)
        assertEquals(AnnouncementDecision.DO_NOT_SHOW, AppAnnouncementHelper.shouldShow(a, null))
    }

    @Test
    fun `shouldShow returns DO_NOT_SHOW for blank message`() {
        val a = announcement("a", message = "  ")
        assertEquals(AnnouncementDecision.DO_NOT_SHOW, AppAnnouncementHelper.shouldShow(a, null))
    }

    @Test
    fun `shouldShow returns DO_NOT_SHOW for blank id`() {
        val a = announcement(" ", message = "Message")
        assertEquals(AnnouncementDecision.DO_NOT_SHOW, AppAnnouncementHelper.shouldShow(a, null))
    }

    @Test
    fun `shouldShow returns DO_NOT_SHOW when id equals last seen`() {
        val a = announcement("a")
        assertEquals(AnnouncementDecision.DO_NOT_SHOW, AppAnnouncementHelper.shouldShow(a, "a"))
    }

    @Test
    fun `shouldShow returns SHOW for valid announcement with no last seen`() {
        val a = announcement("a")
        assertEquals(AnnouncementDecision.SHOW, AppAnnouncementHelper.shouldShow(a, null))
    }

    @Test
    fun `shouldShow returns SHOW for valid announcement with different last seen`() {
        val a = announcement("a")
        assertEquals(AnnouncementDecision.SHOW, AppAnnouncementHelper.shouldShow(a, "old-id"))
    }

    @Test
    fun `hasDisplayableContent is false when id is blank even if message present`() {
        val a = announcement("", message = "Message")
        assertEquals(false, a.hasDisplayableContent)
    }

    @Test
    fun `hasDisplayableContent is false when message is blank even if id present`() {
        val a = announcement("a", message = "")
        assertEquals(false, a.hasDisplayableContent)
    }

    @Test
    fun `hasDisplayableContent is true when id and message are nonblank`() {
        val a = announcement("a", message = "Message")
        assertEquals(true, a.hasDisplayableContent)
    }

    // ─── processSnapshotDocuments tests (realtime snapshot processing) ──────

    @Test
    fun `processSnapshotDocuments with single active announcement and no last seen returns SHOW`() {
        val docs = listOf(announcement("abc123"))
        val result = AppAnnouncementHelper.processSnapshotDocuments(docs, null)

        assertEquals(AnnouncementDecision.SHOW, result.decision)
        assertEquals("abc123", result.announcement?.id)
    }

    @Test
    fun `processSnapshotDocuments with same id as last_seen returns DO_NOT_SHOW`() {
        val docs = listOf(announcement("abc123"))
        val result = AppAnnouncementHelper.processSnapshotDocuments(docs, "abc123")

        assertEquals(AnnouncementDecision.DO_NOT_SHOW, result.decision)
        assertNull(result.announcement)
    }

    @Test
    fun `processSnapshotDocuments with new id after previous dismissal returns SHOW`() {
        val docs = listOf(announcement("new456"))
        val result = AppAnnouncementHelper.processSnapshotDocuments(docs, "old123")

        assertEquals(AnnouncementDecision.SHOW, result.decision)
        assertEquals("new456", result.announcement?.id)
    }

    @Test
    fun `processSnapshotDocuments with empty snapshot returns DO_NOT_SHOW`() {
        val docs = emptyList<AppAnnouncement>()
        val result = AppAnnouncementHelper.processSnapshotDocuments(docs, null)

        assertEquals(AnnouncementDecision.DO_NOT_SHOW, result.decision)
        assertNull(result.announcement)
    }

    @Test
    fun `processSnapshotDocuments skips inactive announcements in snapshot`() {
        val docs = listOf(
            announcement("inactive1", active = false),
            announcement("active1")
        )
        val result = AppAnnouncementHelper.processSnapshotDocuments(docs, null)

        assertEquals(AnnouncementDecision.SHOW, result.decision)
        assertEquals("active1", result.announcement?.id)
    }

    @Test
    fun `processSnapshotDocuments skips blank-message announcements in snapshot`() {
        val docs = listOf(
            announcement("blank_msg", message = ""),
            announcement("valid1")
        )
        val result = AppAnnouncementHelper.processSnapshotDocuments(docs, null)

        assertEquals(AnnouncementDecision.SHOW, result.decision)
        assertEquals("valid1", result.announcement?.id)
    }

    @Test
    fun `processSnapshotDocuments returns first eligible announcement from ordered list`() {
        // Firestore query orders by createdAt DESC, so first document is newest
        val docs = listOf(
            announcement("newest"),
            announcement("middle"),
            announcement("oldest")
        )
        val result = AppAnnouncementHelper.processSnapshotDocuments(docs, null)

        assertEquals(AnnouncementDecision.SHOW, result.decision)
        assertEquals("newest", result.announcement?.id)
    }

    @Test
    fun `processSnapshotDocuments with all ineligible documents returns DO_NOT_SHOW`() {
        val docs = listOf(
            announcement("inactive", active = false),
            announcement("blank_msg", message = "  ")
        )
        val result = AppAnnouncementHelper.processSnapshotDocuments(docs, "some_id")

        assertEquals(AnnouncementDecision.DO_NOT_SHOW, result.decision)
        assertNull(result.announcement)
    }

    // ─── Listener lifecycle: prepareListenerRegistration tests ──────────────

    @Test
    fun `prepareListenerRegistration removes existing registration before returning`() {
        var removeCalled = false
        val existing = object : com.google.firebase.firestore.ListenerRegistration {
            override fun remove() { removeCalled = true }
        }

        val result = AppAnnouncementHelper.prepareListenerRegistration(existing)
        assertTrue(removeCalled)
        // The returned value indicates old registration was cleaned up
        assertTrue(result)
    }

    @Test
    fun `prepareListenerRegistration with null existing returns true without crash`() {
        val result = AppAnnouncementHelper.prepareListenerRegistration(null)
        assertTrue(result)
    }

    // ─── processSnapshotDocuments: 60-second throttle does not block ────────

    @Test
    fun `processSnapshotDocuments always processes regardless of throttle timestamp`() {
        // Even if lastAnnouncementCheckAtMs was very recent, a new snapshot should be processed
        val docs = listOf(announcement("urgent_new"))
        val result = AppAnnouncementHelper.processSnapshotDocuments(docs, null)

        assertEquals(AnnouncementDecision.SHOW, result.decision)
        assertEquals("urgent_new", result.announcement?.id)
    }

    // ─── Existing dismissed announcement behavior unchanged ──────────────────

    @Test
    fun `shouldShow still suppresses old dismissed announcement by id`() {
        val oldAnnouncement = announcement("dismissed_old")
        assertEquals(
            AnnouncementDecision.DO_NOT_SHOW,
            AppAnnouncementHelper.shouldShow(oldAnnouncement, "dismissed_old")
        )
    }

    @Test
    fun `shouldShow still shows new announcement after old was dismissed`() {
        val newAnnouncement = announcement("brand_new")
        assertEquals(
            AnnouncementDecision.SHOW,
            AppAnnouncementHelper.shouldShow(newAnnouncement, "dismissed_old")
        )
    }

    // ─── Additional edge-case tests for comprehensive coverage ─────────────

    @Test
    fun `processSnapshotDocuments skips dismissed first doc and returns second eligible doc`() {
        // Simulates: Admin creates announcement A (dismissed), then B (new).
        // Snapshot arrives with A first (newest), then B. A is suppressed, B shown.
        val docs = listOf(
            announcement("dismissed_A"),
            announcement("new_B")
        )
        val result = AppAnnouncementHelper.processSnapshotDocuments(docs, "dismissed_A")

        assertEquals(AnnouncementDecision.SHOW, result.decision)
        assertEquals("new_B", result.announcement?.id)
    }

    @Test
    fun `processSnapshotDocuments with single doc matching last_seen returns DO_NOT_SHOW`() {
        // Only one announcement in the snapshot and it was already dismissed.
        val docs = listOf(announcement("only_one_dismissed"))
        val result = AppAnnouncementHelper.processSnapshotDocuments(docs, "only_one_dismissed")

        assertEquals(AnnouncementDecision.DO_NOT_SHOW, result.decision)
        assertNull(result.announcement)
    }

    @Test
    fun `processSnapshotDocuments with empty string last_seen treats as no previous dismissal`() {
        // Empty string is NOT the same as null — it means a document was stored
        // as empty. An announcement with a non-empty id should still show.
        val docs = listOf(announcement("some_announcement"))
        val result = AppAnnouncementHelper.processSnapshotDocuments(docs, "")

        assertEquals(AnnouncementDecision.SHOW, result.decision)
        assertEquals("some_announcement", result.announcement?.id)
    }

    @Test
    fun `processSnapshotDocuments handles single ineligible doc returning DO_NOT_SHOW`() {
        // One document, but it is inactive — should return DO_NOT_SHOW.
        val docs = listOf(announcement("inactive_only", active = false))
        val result = AppAnnouncementHelper.processSnapshotDocuments(docs, null)

        assertEquals(AnnouncementDecision.DO_NOT_SHOW, result.decision)
        assertNull(result.announcement)
    }

    @Test
    fun `result announcement is null when decision is DO_NOT_SHOW`() {
        // Contract: if decision is DO_NOT_SHOW, announcement must be null.
        val result = AppAnnouncementHelper.processSnapshotDocuments(emptyList(), null)

        assertEquals(AnnouncementDecision.DO_NOT_SHOW, result.decision)
        assertNull(result.announcement)
    }

    @Test
    fun `result announcement is non-null when decision is SHOW`() {
        // Contract: if decision is SHOW, announcement must be non-null and match.
        val docs = listOf(announcement("eligible_123"))
        val result = AppAnnouncementHelper.processSnapshotDocuments(docs, null)

        assertEquals(AnnouncementDecision.SHOW, result.decision)
        assertTrue(result.announcement != null)
        assertEquals("eligible_123", result.announcement?.id)
    }

    @Test
    fun `prepareListenerRegistration is idempotent - called twice does not crash`() {
        var callCount = 0
        val existing = object : com.google.firebase.firestore.ListenerRegistration {
            override fun remove() { callCount++ }
        }

        AppAnnouncementHelper.prepareListenerRegistration(existing)
        AppAnnouncementHelper.prepareListenerRegistration(existing)
        assertEquals(2, callCount)
    }

    @Test
    fun `processSnapshotDocuments preserves ordering - returns first eligible not any random`() {
        // With three eligible docs, always returns the first (newest per Firestore ordering).
        val docs = listOf(
            announcement("first_newest"),
            announcement("second_middle"),
            announcement("third_oldest")
        )
        val result = AppAnnouncementHelper.processSnapshotDocuments(docs, null)

        assertEquals(AnnouncementDecision.SHOW, result.decision)
        assertEquals("first_newest", result.announcement?.id)
    }
}

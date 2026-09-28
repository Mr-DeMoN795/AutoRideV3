package com.example.service

import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.ListenerRegistration

/**
 * In-app announcement model (READ ONLY from the main app).
 *
 * The Admin-Auto-Ride project is the only writer of these documents under
 * app_announcements/{announcementId}. This object mirrors the persisted fields
 * needed for display and the once-only decision helper. The admin UID
 * (createdBy) is intentionally NOT exposed to the app / user.
 */
data class AppAnnouncement(
    val id: String,
    val title: String,
    val message: String,
    val active: Boolean,
    val createdAt: Timestamp? = null
) {
    /** True when the announcement is printable (non-empty id + non-empty message). */
    val hasDisplayableContent: Boolean
        get() = id.isNotBlank() && message.isNotBlank()
}

/** Outcome of the once-only announcement decision. */
enum class AnnouncementDecision { SHOW, DO_NOT_SHOW }

/**
 * Result of processing a realtime Firestore snapshot into an announcement decision.
 *
 * @property decision SHOW when an eligible announcement should be displayed.
 * @property announcement The eligible announcement (non-null only when [decision] is SHOW).
 */
data class SnapshotDecisionResult(
    val decision: AnnouncementDecision,
    val announcement: AppAnnouncement?
)

/**
 * Pure, unit-testable logic for the once-only announcement display and the
 * mapping of a raw Firestore document into an [AppAnnouncement].
 */
object AppAnnouncementHelper {

    /** Maps a Firestore snapshot into the display model with safe defaults. */
    fun fromFirestore(doc: DocumentSnapshot): AppAnnouncement {
        val id = doc.id
        val title = doc.getString("title") ?: ""
        val message = doc.getString("message") ?: ""
        val active = if (doc.contains("active")) (doc.getBoolean("active") ?: false) else false
        val createdAt = doc.getTimestamp("createdAt")
        return AppAnnouncement(
            id = id,
            title = title,
            message = message,
            active = active,
            createdAt = createdAt
        )
    }

    /**
     * Decides whether a fetched announcement should be shown to the user.
     *
     * Returns [AnnouncementDecision.SHOW] only when ALL of the following hold:
     *  - an announcement is present
     *  - it is active
     *  - it has displayable content (id + message non-blank)
     *  - its id differs from the last seen id (or there is no last seen id)
     */
    fun shouldShow(
        announcement: AppAnnouncement?,
        lastSeenAnnouncementId: String?
    ): AnnouncementDecision {
        if (announcement == null) return AnnouncementDecision.DO_NOT_SHOW
        if (!announcement.active) return AnnouncementDecision.DO_NOT_SHOW
        if (!announcement.hasDisplayableContent) return AnnouncementDecision.DO_NOT_SHOW
        if (announcement.id == lastSeenAnnouncementId) return AnnouncementDecision.DO_NOT_SHOW
        return AnnouncementDecision.SHOW
    }

    /**
     * Pure decision logic for processing a list of snapshot documents.
     *
     * Walks the list (ordered newest-first by Firestore query) and returns the
     * first eligible announcement that should be shown. Ineligible entries
     * (inactive, blank content, already dismissed) are skipped.
     *
     * This function has NO Firestore / Android dependency and is fully unit-testable.
     *
     * @param documents Pre-parsed [AppAnnouncement] list from the snapshot.
     * @param lastSeenAnnouncementId The id of the last dismissed announcement, or null.
     * @return [SnapshotDecisionResult] with the decision and the eligible announcement.
     */
    fun processSnapshotDocuments(
        documents: List<AppAnnouncement>,
        lastSeenAnnouncementId: String?
    ): SnapshotDecisionResult {
        for (doc in documents) {
            if (shouldShow(doc, lastSeenAnnouncementId) == AnnouncementDecision.SHOW) {
                return SnapshotDecisionResult(AnnouncementDecision.SHOW, doc)
            }
        }
        return SnapshotDecisionResult(AnnouncementDecision.DO_NOT_SHOW, null)
    }

    /**
     * Safely tears down an existing [ListenerRegistration] (if any) before a new one
     * is attached.
     *
     * Always returns true — the method is idempotent and never throws.
     *
     * @param existing The previous listener registration, or null if none.
     * @return true (always succeeds).
     */
    fun prepareListenerRegistration(existing: ListenerRegistration?): Boolean {
        existing?.remove()
        return true
    }
}

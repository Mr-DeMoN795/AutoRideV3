package com.example.service

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import com.google.firebase.firestore.Query

/**
 * Periodically checks active admin announcements in Firestore while the app is closed
 * and posts unseen announcements as sticky notifications + Notification Center entries.
 */
class AnnouncementSyncJobService : JobService() {

    @Volatile
    private var isCancelled = false

    override fun onStartJob(params: JobParameters?): Boolean {
        isCancelled = false
        val appCtx = applicationContext ?: this
        runCatching { FirebaseManager.initialize(appCtx) }
        if (!FirebaseManager.isLoggedIn(appCtx)) return false
        val db = FirebaseManager.firestore ?: return false

        db.collection("app_announcements")
            .whereEqualTo("active", true)
            .orderBy("createdAt", Query.Direction.DESCENDING)
            .limit(5)
            .get()
            .addOnCompleteListener { task ->
                if (!isCancelled && task.isSuccessful) {
                    val snapshot = task.result
                    if (snapshot != null && !snapshot.isEmpty) {
                        val ar = OrderNotificationHelper.isArabic(appCtx)
                        val fallbackTitle = if (ar) "رسالة من الإدارة" else "Admin Message"
                        for (doc in snapshot.documents) {
                            val ann = AppAnnouncementHelper.fromFirestore(doc)
                            if (ann.active && (ann.title.isNotBlank() || ann.message.isNotBlank())) {
                                OrderNotificationHelper.showAdminMessage(
                                    context = appCtx,
                                    announcementId = ann.id,
                                    title = ann.title.ifBlank { fallbackTitle },
                                    message = ann.message
                                )
                            }
                        }
                    }
                }
                runCatching { jobFinished(params, !task.isSuccessful) }
            }

        return true
    }

    override fun onStopJob(params: JobParameters?): Boolean {
        isCancelled = true
        return true
    }

    companion object {
        const val JOB_ID = 7101
        private const val SYNC_INTERVAL_MS = 15L * 60L * 1000L

        fun schedule(context: Context) {
            runCatching {
                val appCtx = context.applicationContext ?: context
                val scheduler = appCtx.getSystemService(JobScheduler::class.java) ?: return
                if (scheduler.getPendingJob(JOB_ID) != null) return
                val component = ComponentName(appCtx, AnnouncementSyncJobService::class.java)
                val info = JobInfo.Builder(JOB_ID, component)
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setPeriodic(SYNC_INTERVAL_MS)
                    .setPersisted(true)
                    .build()
                scheduler.schedule(info)
            }
        }

        fun cancel(context: Context) {
            runCatching {
                val appCtx = context.applicationContext ?: context
                val scheduler = appCtx.getSystemService(JobScheduler::class.java) ?: return
                scheduler.cancel(JOB_ID)
            }
        }
    }
}

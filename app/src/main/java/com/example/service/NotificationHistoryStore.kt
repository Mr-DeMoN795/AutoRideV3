package com.example.service

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject

enum class NotificationType {
    ADMIN_MESSAGE,
    SUBSCRIPTION,
    SYSTEM
}

data class NotificationRecord(
    val id: String,
    val title: String,
    val message: String,
    val type: NotificationType,
    val timestampMs: Long,
    val isRead: Boolean = false
)

/**
 * Thread-safe persistent store for Notification Center items backed by SharedPreferences.
 * Exposes [unreadCountFlow] so Compose UI updates immediately when alerts arrive or are cleared.
 */
object NotificationHistoryStore {
    internal const val PREFS_NAME = "autoride_notifications"
    private const val KEY_RECORDS_JSON = "notification_records_json"
    private const val KEY_POSTED_ADMIN_IDS = "posted_admin_notification_ids"
    private const val MAX_RECORDS = 100

    private val lock = Any()
    val unreadCountFlow = MutableStateFlow(0)

    private fun prefs(context: Context): SharedPreferences =
        (context.applicationContext ?: context).getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun readRecordsLocked(prefs: SharedPreferences): MutableList<NotificationRecord> {
        val raw = prefs.getString(KEY_RECORDS_JSON, null).orEmpty()
        if (raw.isBlank()) return mutableListOf()
        val list = mutableListOf<NotificationRecord>()
        runCatching {
            val array = JSONArray(raw)
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val id = obj.optString("id").trim()
                if (id.isEmpty()) continue
                val typeName = obj.optString("type", NotificationType.SYSTEM.name)
                val type = runCatching { NotificationType.valueOf(typeName) }.getOrDefault(NotificationType.SYSTEM)
                list.add(
                    NotificationRecord(
                        id = id,
                        title = obj.optString("title"),
                        message = obj.optString("message"),
                        type = type,
                        timestampMs = obj.optLong("timestampMs", 0L),
                        isRead = obj.optBoolean("isRead", false)
                    )
                )
            }
        }
        list.sortByDescending { it.timestampMs }
        return list
    }

    private fun writeRecordsLocked(prefs: SharedPreferences, records: List<NotificationRecord>) {
        val capped = records.sortedByDescending { it.timestampMs }.take(MAX_RECORDS)
        val array = JSONArray()
        for (record in capped) {
            val obj = JSONObject()
                .put("id", record.id)
                .put("title", record.title)
                .put("message", record.message)
                .put("type", record.type.name)
                .put("timestampMs", record.timestampMs)
                .put("isRead", record.isRead)
            array.put(obj)
        }
        prefs.edit().putString(KEY_RECORDS_JSON, array.toString()).apply()
        unreadCountFlow.value = capped.count { !it.isRead }
    }

    fun exists(context: Context, id: String): Boolean {
        val cleanId = id.trim()
        if (cleanId.isEmpty()) return false
        synchronized(lock) {
            return readRecordsLocked(prefs(context)).any { it.id == cleanId }
        }
    }

    fun wasAdminNotificationPosted(context: Context, announcementId: String): Boolean {
        val cleanId = announcementId.trim()
        if (cleanId.isEmpty()) return false
        synchronized(lock) {
            val posted = prefs(context).getStringSet(KEY_POSTED_ADMIN_IDS, emptySet()) ?: emptySet()
            return posted.contains(cleanId)
        }
    }

    fun markAdminNotificationPosted(context: Context, announcementId: String) {
        val cleanId = announcementId.trim()
        if (cleanId.isEmpty()) return
        synchronized(lock) {
            val sp = prefs(context)
            val current = (sp.getStringSet(KEY_POSTED_ADMIN_IDS, emptySet()) ?: emptySet()).toMutableSet()
            if (current.add(cleanId)) {
                sp.edit().putStringSet(KEY_POSTED_ADMIN_IDS, current).apply()
            }
        }
    }

    fun addIfNew(context: Context, record: NotificationRecord): Boolean {
        val cleanId = record.id.trim()
        if (cleanId.isEmpty()) return false
        synchronized(lock) {
            val sp = prefs(context)
            val records = readRecordsLocked(sp)
            if (records.any { it.id == cleanId }) {
                unreadCountFlow.value = records.count { !it.isRead }
                return false
            }
            records.add(record.copy(id = cleanId))
            writeRecordsLocked(sp, records)
            return true
        }
    }

    fun getAll(context: Context): List<NotificationRecord> {
        synchronized(lock) {
            val records = readRecordsLocked(prefs(context))
            unreadCountFlow.value = records.count { !it.isRead }
            return records.toList()
        }
    }

    fun unreadCount(context: Context): Int {
        synchronized(lock) {
            val count = readRecordsLocked(prefs(context)).count { !it.isRead }
            unreadCountFlow.value = count
            return count
        }
    }

    fun refreshUnreadCount(context: Context): Int = unreadCount(context)

    fun markAllRead(context: Context) {
        synchronized(lock) {
            val sp = prefs(context)
            val records = readRecordsLocked(sp)
            if (records.any { !it.isRead }) {
                val updated = records.map { if (it.isRead) it else it.copy(isRead = true) }
                writeRecordsLocked(sp, updated)
            } else {
                unreadCountFlow.value = 0
            }
        }
    }

    fun deleteById(context: Context, id: String) {
        val cleanId = id.trim()
        if (cleanId.isEmpty()) return
        synchronized(lock) {
            val sp = prefs(context)
            val records = readRecordsLocked(sp)
            val filtered = records.filterNot { it.id == cleanId }
            if (filtered.size != records.size) {
                writeRecordsLocked(sp, filtered)
            }
        }
    }

    fun clearAll(context: Context) {
        synchronized(lock) {
            val sp = prefs(context)
            sp.edit().putString(KEY_RECORDS_JSON, "[]").apply()
            unreadCountFlow.value = 0
        }
    }
}

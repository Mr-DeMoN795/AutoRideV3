package com.example.extractor.data

import android.content.Context
import android.net.Uri
import com.example.extractor.model.BoundingBoxPx
import com.example.extractor.model.ButtonElementDetail
import com.example.extractor.model.CaptureElements
import com.example.extractor.model.CaptureRecord
import com.example.extractor.model.ElementDetail
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.File

class CaptureRepository(private val context: Context, private val captureDao: CaptureDao) {
    private val moshi = Moshi.Builder().add(KotlinJsonAdapterFactory()).build()
    private val recordAdapter = moshi.adapter(CaptureRecord::class.java)
    private val prettyRecordAdapter = recordAdapter.indent("  ")
    private val listAdapter = moshi.adapter<List<CaptureRecord>>(
        Types.newParameterizedType(List::class.java, CaptureRecord::class.java)
    )
    private val prettyListAdapter = listAdapter.indent("  ")

    val allCapturesFlow: Flow<List<CaptureRecord>> = captureDao.getAllCaptures().map { entities ->
        entities.map { entity -> entity.toRecordOrFallback() }
    }

    fun formatRecordJson(record: CaptureRecord): String {
        return prettyRecordAdapter.toJson(record) ?: "{}"
    }

    suspend fun saveCapture(record: CaptureRecord) {
        withContext(Dispatchers.IO) {
            val json = recordAdapter.toJson(record) ?: "{}"
            val entity = CaptureEntity(
                captureId = record.captureId,
                timestampMs = System.currentTimeMillis(),
                targetPackage = record.targetPackage,
                extractionTier = record.extractionTier,
                recordJson = json
            )
            captureDao.insertCapture(entity)
            syncJsonFileFromDb()
        }
    }

    suspend fun deleteCapture(captureId: String) {
        withContext(Dispatchers.IO) {
            captureDao.deleteById(captureId)
            syncJsonFileFromDb()
        }
    }

    suspend fun clearHistory() {
        withContext(Dispatchers.IO) {
            captureDao.clearAll()
            val file = File(context.filesDir, "captures_log.json")
            if (file.exists()) file.delete()
        }
    }

    suspend fun exportToJsonFile(targetFileUri: Uri): Result<Int> = withContext(Dispatchers.IO) {
        try {
            val records = captureDao.getAllCapturesOnce().map { it.toRecordOrFallback() }
            if (records.isEmpty()) {
                return@withContext Result.success(0)
            }
            val formattedJson = prettyListAdapter.toJson(records)
            context.contentResolver.openOutputStream(targetFileUri)?.use { outputStream ->
                outputStream.write(formattedJson.toByteArray(Charsets.UTF_8))
                outputStream.flush()
            } ?: return@withContext Result.failure(IllegalStateException("Unable to open output stream"))
            Result.success(records.size)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private suspend fun syncJsonFileFromDb() {
        try {
            val records = captureDao.getAllCapturesOnce().map { it.toRecordOrFallback() }
            val file = File(context.filesDir, "captures_log.json")
            if (records.isEmpty()) {
                if (file.exists()) file.delete()
            } else {
                file.writeText(prettyListAdapter.toJson(records))
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun CaptureEntity.toRecordOrFallback(): CaptureRecord {
        val parsed = try {
            recordAdapter.fromJson(recordJson)
        } catch (_: Exception) {
            null
        }
        return parsed ?: CaptureRecord(
            captureId = captureId,
            timestampIso = "",
            targetPackage = targetPackage,
            extractionTier = extractionTier,
            redBoundingBoxPx = BoundingBoxPx(0, 0, 0, 0),
            elements = CaptureElements(
                ElementDetail("", null, BoundingBoxPx(0, 0, 0, 0)),
                ElementDetail("", null, BoundingBoxPx(0, 0, 0, 0)),
                ElementDetail("", null, BoundingBoxPx(0, 0, 0, 0)),
                ButtonElementDetail("", null, false, "INSIDE_BOX", BoundingBoxPx(0, 0, 0, 0)),
                ButtonElementDetail("", null, false, "INSIDE_BOX", BoundingBoxPx(0, 0, 0, 0))
            )
        )
    }
}

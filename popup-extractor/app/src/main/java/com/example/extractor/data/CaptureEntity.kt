package com.example.extractor.data

import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import com.example.extractor.model.CaptureRecord
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory

@Entity(tableName = "captures")
@TypeConverters(CaptureTypeConverters::class)
data class CaptureEntity(
    @PrimaryKey val captureId: String,
    val timestampMs: Long,
    val targetPackage: String,
    val extractionTier: String,
    val recordJson: String // Serialized CaptureRecord JSON matching exact schema
)

class CaptureTypeConverters {
    private val moshi = Moshi.Builder().add(KotlinJsonAdapterFactory()).build()
    private val adapter = moshi.adapter(CaptureRecord::class.java)

    @TypeConverter
    fun fromCaptureRecord(record: CaptureRecord): String {
        return adapter.toJson(record) ?: "{}"
    }

    @TypeConverter
    fun toCaptureRecord(json: String): CaptureRecord {
        return adapter.fromJson(json) ?: CaptureRecord(
            captureId = "",
            timestampIso = "",
            targetPackage = "",
            extractionTier = "",
            redBoundingBoxPx = com.example.extractor.model.BoundingBoxPx(0,0,0,0),
            elements = com.example.extractor.model.CaptureElements(
                com.example.extractor.model.ElementDetail("", null, com.example.extractor.model.BoundingBoxPx(0,0,0,0)),
                com.example.extractor.model.ElementDetail("", null, com.example.extractor.model.BoundingBoxPx(0,0,0,0)),
                com.example.extractor.model.ElementDetail("", null, com.example.extractor.model.BoundingBoxPx(0,0,0,0)),
                com.example.extractor.model.ButtonElementDetail("", null, false, "INSIDE_BOX", com.example.extractor.model.BoundingBoxPx(0,0,0,0)),
                com.example.extractor.model.ButtonElementDetail("", null, false, "INSIDE_BOX", com.example.extractor.model.BoundingBoxPx(0,0,0,0))
            )
        )
    }
}

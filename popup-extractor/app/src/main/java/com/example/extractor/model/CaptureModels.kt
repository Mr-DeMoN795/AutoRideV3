package com.example.extractor.model

import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass

@JsonClass(generateAdapter = true)
data class CaptureRecord(
    @Json(name = "capture_id") val captureId: String,
    @Json(name = "timestamp_iso") val timestampIso: String,
    @Json(name = "target_package") val targetPackage: String,
    @Json(name = "extraction_tier") val extractionTier: String,
    @Json(name = "node_type") val nodeType: String = "TEXT",
    @Json(name = "read_duration_ms") val readDurationMs: Long = 0L,
    @Json(name = "action_taken") val actionTaken: String = "CAPTURED",
    @Json(name = "red_bounding_box_px") val redBoundingBoxPx: BoundingBoxPx,
    @Json(name = "elements") val elements: CaptureElements
)

@JsonClass(generateAdapter = true)
data class BoundingBoxPx(
    @Json(name = "left") val left: Int,
    @Json(name = "top") val top: Int,
    @Json(name = "right") val right: Int,
    @Json(name = "bottom") val bottom: Int
)

@JsonClass(generateAdapter = true)
data class CaptureElements(
    @Json(name = "price") val price: ElementDetail,
    @Json(name = "time_eta") val timeEta: ElementDetail,
    @Json(name = "location_distance") val locationDistance: ElementDetail,
    @Json(name = "accept_button") val acceptButton: ButtonElementDetail,
    @Json(name = "reject_button") val rejectButton: ButtonElementDetail
)

@JsonClass(generateAdapter = true)
data class ElementDetail(
    @Json(name = "text") val text: String,
    @Json(name = "resource_id") val resourceId: String?,
    @Json(name = "bounds_px") val boundsPx: BoundingBoxPx
)

@JsonClass(generateAdapter = true)
data class ButtonElementDetail(
    @Json(name = "text") val text: String,
    @Json(name = "resource_id") val resourceId: String?,
    @Json(name = "clickable") val clickable: Boolean,
    @Json(name = "location_scope") val locationScope: String,
    @Json(name = "bounds_px") val boundsPx: BoundingBoxPx
)

data class NodeSnapshot(
    val text: String?,
    val contentDescription: String?,
    val viewIdResourceName: String?,
    val className: String?,
    val boundsInScreen: android.graphics.Rect,
    val isClickable: Boolean,
    val windowId: Int,
    val isVisibleToUser: Boolean,
    val isEnabled: Boolean,
    val isComposeNode: Boolean = false
)

enum class AutoClickMode {
    NONE,
    AUTO_ACCEPT,
    AUTO_REJECT
}

package com.example.extractor.domain

import android.graphics.Rect
import com.example.extractor.model.BoundingBoxPx
import com.example.extractor.model.ButtonElementDetail
import com.example.extractor.model.CaptureElements
import com.example.extractor.model.CaptureRecord
import com.example.extractor.model.ElementDetail
import java.security.MessageDigest
import java.time.Instant
import java.util.UUID

class CaptureValidator {
    private val recentFingerprints = mutableMapOf<String, Long>()
    private val cooldownMs = 60_000L

    private var activeSessionKey: String? = null
    private var noOfferStreak = 0

    fun onNoOfferDetected() {
        synchronized(recentFingerprints) {
            noOfferStreak++
            if (noOfferStreak >= 4) {
                activeSessionKey = null
            }
        }
    }

    fun validateAndBuildRecord(
        targetPackage: String,
        extractionTier: String,
        boxRect: Rect,
        result: ExtractedElementsResult,
        readDurationMs: Long = 0L,
        actionTaken: String = "CAPTURED"
    ): CaptureRecord? {
        val priceText = result.price.text?.let { NodeTreeParser.normalizeVisibleText(it) }?.takeIf { it.isNotBlank() }
        val etaText = result.timeEta.text?.trim()?.takeIf { it.isNotBlank() }
        val locationText = result.locationDistance.text?.trim()?.takeIf { it.isNotBlank() } ?: "N/A"
        val acceptText = result.acceptButton.text?.trim()?.takeIf { it.isNotBlank() } ?: "Accept"
        val rejectText = result.rejectButton.text?.trim()?.takeIf { it.isNotBlank() } ?: "Reject"

        if (priceText == null || etaText == null) {
            android.util.Log.d(
                "CaptureDiag",
                "Rejected target=$targetPackage: Missing field -> price=${priceText != null}, time_eta=${etaText != null}"
            )
            return null
        }

        val sessionKey = buildSessionKey(targetPackage, priceText, locationText)
        val fingerprint = sha256("$targetPackage|${normalizeForKey(priceText)}|${normalizeForKey(etaText)}|${normalizeForKey(locationText)}")

        if (!registerOfferIfNew(sessionKey, fingerprint)) {
            return null
        }

        val redBoxPx = boxRect.toPx()
        val elements = CaptureElements(
            price = ElementDetail(
                text = priceText,
                resourceId = result.price.viewIdResourceName,
                boundsPx = result.price.boundsInScreen.toPx()
            ),
            timeEta = ElementDetail(
                text = etaText,
                resourceId = result.timeEta.viewIdResourceName,
                boundsPx = result.timeEta.boundsInScreen.toPx()
            ),
            locationDistance = ElementDetail(
                text = locationText,
                resourceId = result.locationDistance.viewIdResourceName,
                boundsPx = result.locationDistance.boundsInScreen.toPx()
            ),
            acceptButton = ButtonElementDetail(
                text = acceptText,
                resourceId = result.acceptButton.viewIdResourceName,
                clickable = result.acceptButton.isClickable,
                locationScope = "INSIDE_BOX",
                boundsPx = result.acceptButton.boundsInScreen.toPx()
            ),
            rejectButton = ButtonElementDetail(
                text = rejectText,
                resourceId = result.rejectButton.viewIdResourceName,
                clickable = result.rejectButton.isClickable,
                locationScope = result.rejectScope,
                boundsPx = result.rejectButton.boundsInScreen.toPx()
            )
        )

        return CaptureRecord(
            captureId = UUID.randomUUID().toString(),
            timestampIso = Instant.now().toString(),
            targetPackage = targetPackage,
            extractionTier = extractionTier,
            nodeType = result.nodeType,
            readDurationMs = readDurationMs.coerceAtLeast(0L),
            actionTaken = actionTaken,
            redBoundingBoxPx = redBoxPx,
            elements = elements
        )
    }

    fun validateAndBuildOcrRecord(
        targetPackage: String,
        boxRect: Rect,
        priceText: String,
        etaText: String,
        locationText: String,
        acceptText: String,
        rejectText: String,
        readDurationMs: Long,
        actionTaken: String = "CAPTURED",
        acceptBounds: Rect? = null,
        rejectBounds: Rect? = null
    ): CaptureRecord? {
        val cleanPrice = NodeTreeParser.normalizeVisibleText(priceText).takeIf { it.isNotBlank() } ?: return null
        val cleanEta = etaText.trim().takeIf { it.isNotBlank() } ?: return null
        val cleanLocation = locationText.trim().takeIf { it.isNotBlank() } ?: "N/A"
        val cleanAccept = acceptText.trim().takeIf { it.isNotBlank() } ?: "Accept"
        val cleanReject = rejectText.trim().takeIf { it.isNotBlank() } ?: "Reject"

        val sessionKey = buildSessionKey(targetPackage, cleanPrice, cleanLocation)
        val fingerprint = sha256("$targetPackage|${normalizeForKey(cleanPrice)}|${normalizeForKey(cleanEta)}|${normalizeForKey(cleanLocation)}")

        if (!registerOfferIfNew(sessionKey, fingerprint)) {
            return null
        }

        val zeroBounds = BoundingBoxPx(0, 0, 0, 0)
        return CaptureRecord(
            captureId = UUID.randomUUID().toString(),
            timestampIso = Instant.now().toString(),
            targetPackage = targetPackage,
            extractionTier = "TIER_3_OCR_FALLBACK",
            nodeType = "TEXT",
            readDurationMs = readDurationMs.coerceAtLeast(0L),
            actionTaken = actionTaken,
            redBoundingBoxPx = boxRect.toPx(),
            elements = CaptureElements(
                price = ElementDetail(text = cleanPrice, resourceId = "ocr_price", boundsPx = zeroBounds),
                timeEta = ElementDetail(text = cleanEta, resourceId = "ocr_eta", boundsPx = zeroBounds),
                locationDistance = ElementDetail(text = cleanLocation, resourceId = "ocr_location", boundsPx = zeroBounds),
                acceptButton = ButtonElementDetail(
                    text = cleanAccept,
                    resourceId = "ocr_accept",
                    clickable = true,
                    locationScope = "INSIDE_BOX",
                    boundsPx = acceptBounds?.toPx() ?: zeroBounds
                ),
                rejectButton = ButtonElementDetail(
                    text = cleanReject,
                    resourceId = "ocr_reject",
                    clickable = true,
                    locationScope = "EXTERNAL_TO_BOX",
                    boundsPx = rejectBounds?.toPx() ?: zeroBounds
                )
            )
        )
    }

    private fun registerOfferIfNew(sessionKey: String, fingerprint: String): Boolean {
        val now = System.currentTimeMillis()
        synchronized(recentFingerprints) {
            noOfferStreak = 0

            val iterator = recentFingerprints.entries.iterator()
            while (iterator.hasNext()) {
                val entry = iterator.next()
                if (now - entry.value > cooldownMs) {
                    iterator.remove()
                }
            }

            if (activeSessionKey == sessionKey) {
                android.util.Log.d("CaptureDiag", "Suppressed duplicate while active offer remains on screen")
                return false
            }

            if (recentFingerprints.containsKey(fingerprint)) {
                activeSessionKey = sessionKey
                android.util.Log.d("CaptureDiag", "Suppressed duplicate within ${cooldownMs}ms cooldown")
                return false
            }

            activeSessionKey = sessionKey
            recentFingerprints[fingerprint] = now
            return true
        }
    }

    private fun buildSessionKey(targetPackage: String, priceText: String, locationText: String): String {
        return "$targetPackage|${normalizeForKey(priceText)}|${normalizeForKey(locationText)}"
    }

    private fun normalizeForKey(value: String): String {
        return value.replace("\u200e", "")
            .replace("\u200f", "")
            .replace("\u00a0", " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .lowercase()
    }

    private fun Rect.toPx(): BoundingBoxPx {
        return BoundingBoxPx(left = left, top = top, right = right, bottom = bottom)
    }

    private fun sha256(input: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(input.toByteArray())
        return bytes.joinToString("") { "%02x".format(it) }
    }
}

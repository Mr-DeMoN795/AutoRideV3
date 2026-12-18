package com.example

import android.content.Context
import android.graphics.Rect
import androidx.test.core.app.ApplicationProvider
import com.example.extractor.domain.CaptureValidator
import com.example.extractor.domain.NodeTreeParser
import com.example.extractor.model.NodeSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @Test
    fun `read app name from context`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("Popup Extractor", appName)
    }

    @Test
    fun `extract transaction elements inside capture zone and deduplicate`() {
        val captureZone = Rect(100, 300, 900, 1000)
        val snapshots = listOf(
            NodeSnapshot(
                text = "3.50 JOD",
                contentDescription = null,
                viewIdResourceName = "com.example.mocktaxi:id/fare_text",
                className = "android.widget.TextView",
                boundsInScreen = Rect(150, 360, 400, 420),
                isClickable = false,
                windowId = 1,
                isVisibleToUser = true,
                isEnabled = true
            ),
            NodeSnapshot(
                text = "4 min",
                contentDescription = null,
                viewIdResourceName = "com.example.mocktaxi:id/eta_text",
                className = "android.widget.TextView",
                boundsInScreen = Rect(150, 440, 350, 490),
                isClickable = false,
                windowId = 1,
                isVisibleToUser = true,
                isEnabled = true
            ),
            NodeSnapshot(
                text = "2.1 km",
                contentDescription = null,
                viewIdResourceName = "com.example.mocktaxi:id/pickup_distance",
                className = "android.widget.TextView",
                boundsInScreen = Rect(150, 510, 420, 560),
                isClickable = false,
                windowId = 1,
                isVisibleToUser = true,
                isEnabled = true
            ),
            NodeSnapshot(
                text = "Accept",
                contentDescription = null,
                viewIdResourceName = "com.example.mocktaxi:id/ride_offer_btn_accept",
                className = "android.widget.Button",
                boundsInScreen = Rect(150, 820, 500, 920),
                isClickable = true,
                windowId = 1,
                isVisibleToUser = true,
                isEnabled = true
            ),
            NodeSnapshot(
                text = "Reject",
                contentDescription = null,
                viewIdResourceName = "com.example.mocktaxi:id/ride_offer_btn_reject",
                className = "android.widget.Button",
                boundsInScreen = Rect(520, 820, 860, 920),
                isClickable = true,
                windowId = 1,
                isVisibleToUser = true,
                isEnabled = true
            )
        )

        val extracted = NodeTreeParser.extractTransactionElements(snapshots, captureZone)
        assertNotNull(extracted)
        assertEquals("3.50 JOD", extracted?.price?.text)
        assertEquals("4 min", extracted?.timeEta?.text)
        assertEquals("2.1 km", extracted?.locationDistance?.text)

        val validator = CaptureValidator()
        val firstRecord = validator.validateAndBuildRecord(
            targetPackage = "com.example.mocktaxi",
            extractionTier = "TIER_1_SEMANTIC",
            boxRect = captureZone,
            result = extracted!!
        )
        assertNotNull(firstRecord)

        val duplicateRecord = validator.validateAndBuildRecord(
            targetPackage = "com.example.mocktaxi",
            extractionTier = "TIER_1_SEMANTIC",
            boxRect = captureZone,
            result = extracted
        )
        assertNull(duplicateRecord)
    }

    @Test
    fun `ignore empty container views with matching ids and never crash validator`() {
        val captureZone = Rect(100, 300, 900, 1000)
        val snapshots = listOf(
            NodeSnapshot(
                text = null,
                contentDescription = null,
                viewIdResourceName = "com.jeeny:id/fare_container",
                className = "android.widget.LinearLayout",
                boundsInScreen = Rect(120, 320, 880, 500),
                isClickable = false,
                windowId = 1,
                isVisibleToUser = true,
                isEnabled = true
            ),
            NodeSnapshot(
                text = null,
                contentDescription = null,
                viewIdResourceName = "com.jeeny:id/pickup_address_icon",
                className = "android.widget.ImageView",
                boundsInScreen = Rect(130, 520, 180, 570),
                isClickable = false,
                windowId = 1,
                isVisibleToUser = true,
                isEnabled = true
            ),
            NodeSnapshot(
                text = "2.75 JOD",
                contentDescription = null,
                viewIdResourceName = "com.jeeny:id/fare_text",
                className = "android.widget.TextView",
                boundsInScreen = Rect(150, 360, 400, 420),
                isClickable = false,
                windowId = 1,
                isVisibleToUser = true,
                isEnabled = true
            ),
            NodeSnapshot(
                text = "3 min",
                contentDescription = null,
                viewIdResourceName = "com.jeeny:id/eta_text",
                className = "android.widget.TextView",
                boundsInScreen = Rect(150, 440, 350, 490),
                isClickable = false,
                windowId = 1,
                isVisibleToUser = true,
                isEnabled = true
            )
        )

        val extracted = NodeTreeParser.extractTransactionElements(snapshots, captureZone)
        assertNotNull(extracted)
        assertEquals("2.75 JOD", extracted?.price?.text)
        assertEquals("N/A", extracted?.locationDistance?.text)

        val validator = CaptureValidator()
        val record = validator.validateAndBuildRecord(
            targetPackage = "com.jeeny",
            extractionTier = "TIER_1_SEMANTIC",
            boxRect = captureZone,
            result = extracted!!,
            readDurationMs = 18L
        )
        assertNotNull(record)
        assertEquals("N/A", record?.elements?.locationDistance?.text)
        assertEquals("TEXT", record?.nodeType)
        assertEquals(18L, record?.readDurationMs)
    }

    @Test
    fun `detect jetpack compose node type and suppress repeated active offer captures`() {
        val captureZone = Rect(100, 300, 900, 1000)
        val composeSnapshots = listOf(
            NodeSnapshot(
                text = "4.20 JOD",
                contentDescription = null,
                viewIdResourceName = null,
                className = "android.widget.TextView",
                boundsInScreen = Rect(150, 360, 400, 420),
                isClickable = false,
                windowId = 1,
                isVisibleToUser = true,
                isEnabled = true,
                isComposeNode = true
            ),
            NodeSnapshot(
                text = "5 min",
                contentDescription = null,
                viewIdResourceName = null,
                className = "android.widget.TextView",
                boundsInScreen = Rect(150, 440, 350, 490),
                isClickable = false,
                windowId = 1,
                isVisibleToUser = true,
                isEnabled = true,
                isComposeNode = true
            )
        )

        val extractedFirst = NodeTreeParser.extractTransactionElements(composeSnapshots, captureZone)
        assertNotNull(extractedFirst)
        assertEquals("JETPACK_NODE", extractedFirst?.nodeType)

        val validator = CaptureValidator()
        val firstSaved = validator.validateAndBuildRecord(
            targetPackage = "com.jeeny",
            extractionTier = "TIER_1_SEMANTIC",
            boxRect = captureZone,
            result = extractedFirst!!,
            readDurationMs = 12L
        )
        assertNotNull(firstSaved)
        assertEquals("JETPACK_NODE", firstSaved?.nodeType)
        assertEquals(12L, firstSaved?.readDurationMs)

        // Simulate ETA ticking from 5 min -> 4 min while the same offer remains on screen
        val updatedEtaSnapshots = composeSnapshots.map {
            if (it.text == "5 min") it.copy(text = "4 min") else it
        }
        val extractedSecond = NodeTreeParser.extractTransactionElements(updatedEtaSnapshots, captureZone)
        assertNotNull(extractedSecond)

        val duplicateWhileActive = validator.validateAndBuildRecord(
            targetPackage = "com.jeeny",
            extractionTier = "TIER_1_SEMANTIC",
            boxRect = captureZone,
            result = extractedSecond!!,
            readDurationMs = 9L
        )
        assertNull(duplicateWhileActive)
    }

    @Test
    fun `record actionTaken AUTO_REJECTED when offer is below threshold`() {
        val captureZone = Rect(100, 300, 900, 1000)
        val lowFareSnapshots = listOf(
            NodeSnapshot(
                text = "1.65 دينار",
                contentDescription = null,
                viewIdResourceName = "com.jeeny:id/fare_text",
                className = "android.widget.TextView",
                boundsInScreen = Rect(150, 360, 400, 420),
                isClickable = false,
                windowId = 1,
                isVisibleToUser = true,
                isEnabled = true
            ),
            NodeSnapshot(
                text = "2 دقيقة",
                contentDescription = null,
                viewIdResourceName = "com.jeeny:id/eta_text",
                className = "android.widget.TextView",
                boundsInScreen = Rect(150, 440, 350, 490),
                isClickable = false,
                windowId = 1,
                isVisibleToUser = true,
                isEnabled = true
            ),
            NodeSnapshot(
                text = "إلغاء",
                contentDescription = null,
                viewIdResourceName = "com.jeeny:id/btn_cancel",
                className = "android.widget.Button",
                boundsInScreen = Rect(520, 820, 860, 920),
                isClickable = true,
                windowId = 1,
                isVisibleToUser = true,
                isEnabled = true
            )
        )

        val extracted = NodeTreeParser.extractTransactionElements(lowFareSnapshots, captureZone)
        assertNotNull(extracted)
        assertEquals("إلغاء", extracted?.rejectButton?.text)

        val validator = CaptureValidator()
        val record = validator.validateAndBuildRecord(
            targetPackage = "com.jeeny",
            extractionTier = "TIER_1_SEMANTIC",
            boxRect = captureZone,
            result = extracted!!,
            readDurationMs = 11L,
            actionTaken = "AUTO_REJECTED"
        )
        assertNotNull(record)
        assertEquals("AUTO_REJECTED", record?.actionTaken)
    }

    @Test
    fun `strip invisible unicode marks from saved price text while preserving fallback labels`() {
        val captureZone = Rect(100, 300, 900, 1000)
        val snapshots = listOf(
            NodeSnapshot(
                text = "\u200f\u202b 1.85\u00a0دينار \u202c\u200e",
                contentDescription = null,
                viewIdResourceName = null,
                className = "android.widget.TextView",
                boundsInScreen = Rect(150, 360, 400, 420),
                isClickable = false,
                windowId = 1,
                isVisibleToUser = true,
                isEnabled = true,
                isComposeNode = true
            ),
            NodeSnapshot(
                text = "3 دقيقة",
                contentDescription = null,
                viewIdResourceName = null,
                className = "android.widget.TextView",
                boundsInScreen = Rect(150, 440, 350, 490),
                isClickable = false,
                windowId = 1,
                isVisibleToUser = true,
                isEnabled = true,
                isComposeNode = true
            )
        )

        val extracted = NodeTreeParser.extractTransactionElements(snapshots, captureZone)
        assertNotNull(extracted)
        assertEquals("JETPACK_NODE", extracted?.nodeType)

        val validator = CaptureValidator()
        val record = validator.validateAndBuildRecord(
            targetPackage = "com.jeeny",
            extractionTier = "TIER_1_SEMANTIC",
            boxRect = captureZone,
            result = extracted!!,
            readDurationMs = 10L
        )
        assertNotNull(record)
        assertEquals("1.85 دينار", record?.elements?.price?.text)
        assertEquals("JETPACK_NODE", record?.nodeType)
        assertEquals("Accept button found text label", record?.elements?.acceptButton?.text)
        assertEquals("Reject button found text label", record?.elements?.rejectButton?.text)
    }
}



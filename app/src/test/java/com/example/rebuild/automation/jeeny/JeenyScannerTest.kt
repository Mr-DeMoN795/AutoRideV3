package com.example.rebuild.automation.jeeny

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import com.example.rebuild.automation.RebuildDecisionEngine
import com.example.rebuild.automation.RebuildLocationState
import com.example.rebuild.automation.RebuildOrderAction
import com.example.rebuild.automation.RebuildOrderFacts
import com.example.rebuild.automation.RebuildScannerConfig
import com.example.service.ScanConfigSnapshot
import com.example.service.TaxiApp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class JeenyScannerTest {
    private val pkg = JeenyFastPath.PACKAGE_NAME

    private fun node(
        text: String? = null,
        viewId: String? = null,
        packageName: String = pkg,
        bounds: Rect = Rect(0, 0, 200, 100)
    ) = AccessibilityNodeInfo.obtain().apply {
        this.text = text
        this.packageName = packageName
        this.viewIdResourceName = viewId
        isEnabled = true
        isVisibleToUser = true
        setBoundsInScreen(bounds)
    }

    private fun link(parent: AccessibilityNodeInfo, vararg children: AccessibilityNodeInfo) {
        children.forEach { Shadows.shadowOf(parent).addChild(it) }
    }

    private fun config(
        threshold: Float = 1.50f,
        reject: Boolean = true
    ) = ScanConfigSnapshot(
        selectedMode = TaxiApp.JEENY,
        rejectEnabled = reject,
        blockedLocations = emptySet(),
        isPriceEnabled = true,
        isPriceGreater = true,
        priceCondition = threshold,
        isTimeEnabled = true,
        isTimeGreater = false,
        timeCondition = 7
    )

    private fun card(
        price: String,
        eta: String,
        exactIds: Boolean
    ): AccessibilityNodeInfo {
        val root = node(bounds = Rect(0, 0, 1080, 2400))
        val card = node(bounds = Rect(40, 900, 1040, 2300))
        val accept = node(
            text = "قبول",
            viewId = JeenyFastPath.ACCEPT_ID.takeIf { exactIds },
            bounds = Rect(680, 2100, 1000, 2260)
        )
        val fare = node(
            text = price,
            viewId = JeenyFastPath.FARE_ID.takeIf { exactIds },
            bounds = Rect(100, 1200, 360, 1320)
        )
        val etaNode = node(
            text = eta,
            viewId = JeenyFastPath.ETA_ID.takeIf { exactIds },
            bounds = Rect(100, 1450, 400, 1570)
        )
        link(card, fare, etaNode, accept)
        link(root, card)
        return root
    }

    private fun decision(snapshotPrice: Float?, etaSeconds: Int?, cfg: ScanConfigSnapshot) =
        RebuildDecisionEngine.decide(
            RebuildScannerConfig(
                priceEnabled = cfg.isPriceEnabled,
                priceGreaterOrEqual = cfg.isPriceGreater,
                priceThreshold = cfg.priceCondition,
                maxEtaSeconds = cfg.timeCondition * 60,
                rejectEnabled = cfg.rejectEnabled,
                cancellationSupported = true
            ),
            RebuildOrderFacts(
                price = snapshotPrice,
                etaSeconds = etaSeconds,
                locationState = RebuildLocationState.CLEAR,
                orderAgeMs = 2_000L
            )
        )

    @Test
    fun `exact ids use fast path and retain condition evidence`() {
        val snapshot = JeenyScanner.scan(card("JOD 4.72", "3 min", exactIds = true), config())

        assertTrue(snapshot.fastPath)
        assertTrue(snapshot.complete)
        assertEquals(4.72f, snapshot.price!!, 0.001f)
        assertEquals(180, snapshot.etaSeconds)
        assertNotNull(snapshot.fingerprint)
        assertEquals(RebuildOrderAction.ACCEPT, decision(snapshot.price, snapshot.etaSeconds, config()).action)
    }

    @Test
    fun `semantic fallback rejects a real non matching offer`() {
        val cfg = config(threshold = 1.50f)
        val snapshot = JeenyScanner.scan(card("JOD 1.28", "بعد 4 دقائق", exactIds = false), cfg)

        assertFalse(snapshot.fastPath)
        assertTrue(snapshot.complete)
        assertEquals(1.28f, snapshot.price!!, 0.001f)
        assertEquals(240, snapshot.etaSeconds)
        assertEquals(RebuildOrderAction.REJECT, decision(snapshot.price, snapshot.etaSeconds, cfg).action)
    }

    @Test
    fun `missing eta remains incomplete instead of becoming reject`() {
        val root = node(bounds = Rect(0, 0, 1080, 2400))
        val card = node(bounds = Rect(40, 900, 1040, 2300))
        link(
            card,
            node("JOD 1.28", bounds = Rect(100, 1200, 360, 1320)),
            node("قبول", bounds = Rect(680, 2100, 1000, 2260))
        )
        link(root, card)

        val snapshot = JeenyScanner.scan(root, config())

        assertFalse(snapshot.complete)
        assertEquals(null, snapshot.etaSeconds)
    }

    @Test
    fun `foreign package fare never completes the order`() {
        val root = node(bounds = Rect(0, 0, 1080, 2400))
        val card = node(bounds = Rect(40, 900, 1040, 2300))
        link(
            card,
            node("JOD 1.28", packageName = "foreign.app", bounds = Rect(100, 1200, 360, 1320)),
            node("بعد 4 دقائق", bounds = Rect(100, 1450, 400, 1570)),
            node("قبول", bounds = Rect(680, 2100, 1000, 2260))
        )
        link(root, card)

        val snapshot = JeenyScanner.scan(root, config())

        assertEquals(null, snapshot.price)
        assertFalse(snapshot.complete)
    }
}

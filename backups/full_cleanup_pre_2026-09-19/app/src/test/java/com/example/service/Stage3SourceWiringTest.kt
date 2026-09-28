package com.example.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Stage 3 — Maximum Safe Scanner Performance: source wiring verification.
 *
 * Pure behavior (FallbackAcquisitionPolicy, ScanConfigSnapshot, and the snapshot overloads) is
 * verified by its own unit tests. This file verifies the AutoClickerService INTEGRATION points:
 * the fallback loop consults the acquisition budget, the hot paths read the observed snapshot, the
 * snapshot is refreshed when settings change, the 2 ms pacing constants are verbatim, the hot path
 * added NO new root acquisitions, and every Stage 2 marker in the gesture/cancel-confirm blocks
 * survives intact.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class Stage3SourceWiringTest {

    private fun src(path: String): String =
        File("src/main/java/$path").readText()

    private fun compact(text: String): String =
        text.replace(Regex("\\s+"), " ")

    private val autoClickerSrc by lazy { src("com/example/service/AutoClickerService.kt") }
    private val petraDetectorSrc by lazy { src("com/example/service/scanner/petra/PetraDetector.kt") }
    private val jeenyDetectorSrc by lazy { src("com/example/service/scanner/jeeny/JeenyDetector.kt") }

    private fun fallbackSpan(): String {
        val c = compact(autoClickerSrc)
        val start = c.indexOf("private fun startPeriodicScanner()")
        val end = c.indexOf("private fun stopPeriodicScanner()")
        assertTrue("fallback loop must exist", start >= 0 && end > start)
        return c.substring(start, end)
    }

    @Test
    fun `fallback loop consults the acquisition budget before acquiring root`() {
        val span = fallbackSpan()
        assertTrue(
            "fallback must gate root acquisition through the fallback budget",
            span.contains("FallbackAcquisitionPolicy.shouldAcquire(")
        )
        val policyIdx = span.indexOf("FallbackAcquisitionPolicy.shouldAcquire(")
        val acquireIdx = span.indexOf("rootInActiveWindow")
        assertTrue(
            "the acquisition budget must run BEFORE the fallback root acquisition",
            policyIdx >= 0 && acquireIdx > policyIdx
        )
    }

    @Test
    fun `fallback loop preserves the two millisecond delay pacing`() {
        val span = fallbackSpan()
        assertTrue(span.contains("delay(FALLBACK_POLL_DELAY_MS)"))
        assertTrue(span.contains("requestFreshRootScan(rootPkg"))
        assertTrue(
            "fallback must still coalesce a scan for a supported foreground",
            span.contains("sourceLabel = \"FALLBACK\"")
        )
    }

    @Test
    fun `fallback only coalesces a scan after learning the root package is reachable`() {
        val span = fallbackSpan()
        val learnIdx = span.indexOf("lastFallbackRootSupported =")
        val requestIdx = span.indexOf("requestFreshRootScan(rootPkg")
        assertTrue(
            "fallback must learn reachability before requesting a fresh-root scan",
            learnIdx >= 0
        )
        assertTrue(
            "fallback must request a fresh-root scan only after the root package is reachable",
            requestIdx > learnIdx
        )
    }

    @Test
    fun `fallback learns both supported and unsupported foreground packages`() {
        val span = fallbackSpan()
        assertTrue(
            "the reachability flag must be derived from the package, never hardcoded",
            !span.contains("lastFallbackRootSupported = true")
        )
        assertTrue(
            "unsupported foregrounds must be recorded so the slow recheck can engage",
            span.contains("lastFallbackRootSupported = rootPkg?.let")
        )
    }

    @Test
    fun `fallback filters packages through the observed snapshot selection`() {
        assertTrue(
            "fallback eligibility must use scanConfig.selectedMode",
            fallbackSpan().contains("mayReachScanner(scanConfig.selectedMode")
        )
    }

    @Test
    fun `event funnel and coalescer gates read selection from the cached snapshot`() {
        val c = compact(autoClickerSrc)
        val gates = FallbackAcquisitionPolicyGate
            .countMayReachScanner(compact(autoClickerSrc))
        assertTrue(
            "event path, coalescer gate, and funnel must all use the snapshot selection",
            gates >= 3
        )
        assertTrue(c.contains("val selected = scanConfig.selectedMode"))
        assertTrue(
            "fallback must no longer read the selection from SharedPreferences directly",
            !c.contains("SupportedTaxiPackages.isAllowed(this@AutoClickerService")
        )
    }

    @Test
    fun `funnel and live accept decision use the snapshot overload`() {
        val c = compact(autoClickerSrc)
        var idx = -1
        var decisions = 0
        while (c.indexOf("AcceptanceConditions.matches(scanConfig,", idx + 1).also { idx = it } >= 0) decisions++
        assertTrue("funnel + live verify must use the snapshot overload", decisions >= 2)
    }

    @Test
    fun `petra funnel and live re-verification use the snapshot overload`() {
        // R2A extraction: the Petra detection/evaluation logic now lives in the synchronous child
        // PetraDetector (detect + reVerifyAccept + reVerifyReject), so the snapshot-overload sites
        // are asserted there. The coordinator wires through those three entry points.
        val child = compact(petraDetectorSrc)
        assertTrue(child.contains("fun detect("))
        assertTrue(child.contains("fun reVerifyAccept("))
        assertTrue(child.contains("fun reVerifyReject("))
        val decisions = Regex("PetraOrderEvaluator\\.matches\\(\\s*scanConfig,").findAll(child).count()
        assertTrue("detect funnel + accept re-verify + reject re-verify must use the snapshot overload", decisions >= 3)
    }

    @Test
    fun `jeeny detector is the only scan entry point from the father jeeny funnel`() {
        val child = compact(jeenyDetectorSrc)
        assertTrue(child.contains("fun detect("))
        assertTrue(
            "jeeny child must route through the existing OrderScanner exactly once",
            Regex("OrderScanner\\.scan\\(rootNode\\)").findAll(child).count() == 1
        )
        assertTrue(child.contains("OrderActionChecks.fieldsReady(scanConfig,"))
        assertTrue(
            "father must continue to own correlation, guards, timers, and clicks",
            compact(autoClickerSrc).contains("OrderCardCorrelation.isInSameOrderCard(rootNode, acceptButtonNode, orderEvidenceNodes)")
        )
    }

    @Test
    fun `fieldsReady uses the snapshot overload in every scan funnel`() {
        // Whitespace-insensitive so multiline fieldsReady(\n scanConfig,...) callsites count too.
        val pattern = Regex("OrderActionChecks\\.fieldsReady\\(\\s*scanConfig,")
        val fatherSites = pattern.findAll(compact(autoClickerSrc)).count()
        val petraSites = pattern.findAll(compact(petraDetectorSrc)).count()
        val jeenySites = pattern.findAll(compact(jeenyDetectorSrc)).count()
        assertTrue(
            "jeeny live (father) + jeeny detect (child) + petra detect/accept/reject (child) must use the snapshot overload",
            fatherSites + petraSites + jeenySites >= 4
        )
        assertTrue("petra child must evaluate fields via the snapshot overload in the funnel and both re-verifications", petraSites >= 2)
        assertTrue("jeeny child must evaluate fields via the snapshot overload in the funnel", jeenySites >= 1)
    }

    @Test
    fun `reject and blocked settings come from the observed snapshot`() {
        val c = compact(autoClickerSrc)
        assertTrue(c.contains("scanConfig.rejectEnabled"))
        assertTrue(c.contains("scanConfig.blockedLocations"))
    }

    @Test
    fun `snapshot defaults until loaded and refreshed at each relevant settings change`() {
        val c = compact(autoClickerSrc)
        assertTrue(c.contains("private var scanConfig = ScanConfigSnapshot.DEFAULTS"))
        var idx = -1
        var loads = 0
        while (c.indexOf("scanConfig = ScanConfigSnapshot.load(", idx + 1).also { idx = it } >= 0) loads++
        assertTrue("onCreate + preference listener must refresh the snapshot", loads >= 2)
    }

    @Test
    fun `stage three hot path owns the single live root acquisition and the safety belt tripwire`() {
        val c = compact(autoClickerSrc)
        // Live fallback-funnel gate must be the single fallback root acquisition and the belt tripwire.
        assertTrue(c.contains("FallbackAcquisitionPolicy.shouldAcquire("))
        assertTrue(c.contains("lastFallbackRootSupported"))
        assertTrue(c.contains("lastFallbackAcquireElapsedRealtime"))
        assertTrue(c.contains("mayReachScanner(scanConfig.selectedMode"))
        assertTrue(c.contains("sourceLabel = \"FALLBACK\""))
        assertTrue(c.contains("requestFreshRootScan(rootPkg, sourceLabel = \"FALLBACK\", initialRoot = rootNode)"))
    }

    @Test
    fun `hot path added no new root acquisitions`() {
        val count = "rootInActiveWindow"
        var idx = -1
        var occurrences = 0
        var source = autoClickerSrc
        while (source.indexOf(count, idx + 1).also { idx = it } >= 0) occurrences++
        assertEquals("Stage 1 count of root acquisitions must not grow", 14, occurrences)
    }

    @Test
    fun `stage two gesture markers survive the snapshot refactor`() {
        val c = compact(autoClickerSrc)
        assertTrue(c.contains("TaxiAppPrefs.read(this@AutoClickerService) != queuedSelection"))
        assertTrue(c.contains("OrderActionChecks.sameOrder(queuedSelection, TaxiAppPrefs.read(this@AutoClickerService)"))
        assertTrue(c.contains("TaxiAppPrefs.read(this@AutoClickerService) == queuedSelection"))
    }

    @Test
    fun `the two millisecond pacing constants remain verbatim`() {
        val c = compact(autoClickerSrc)
        assertTrue(c.contains("const val FALLBACK_POLL_DELAY_MS = 2L"))
        assertTrue(c.contains("const val SCAN_THROTTLE_MS = 2L"))
    }

    @Test
    fun `throttle suppression is a distinct outcome that is never re-promoted to a fresh root`() {
        val c = compact(autoClickerSrc)
        assertTrue(
            "throttle-fast-path must use SCAN_THROTTLE_MS as its guard",
            c.contains("now - lastScanTime < SCAN_THROTTLE_MS")
        )
        assertTrue(
            "a throttled scan must record SUPPRESSED so the event path does not re-birth it as ROOT",
            c.contains("currentScanResult = ScanResultState.SUPPRESSED")
        )
        assertTrue(
            "the scan wrapper must return SUPPRESSED untouched (no ORDER_ENDED timing flip)",
            c.contains("if (currentScanResult == ScanResultState.SUPPRESSED) return ScanResultState.SUPPRESSED")
        )
    }
}

// Private helper so the test body above stays readable.
private object FallbackAcquisitionPolicyGate {
    fun countMayReachScanner(c: String): Int {
        var idx = -1
        var n = 0
        while (c.indexOf("mayReachScanner(scanConfig.selectedMode", idx + 1).also { idx = it } >= 0) n++
        return n
    }
}
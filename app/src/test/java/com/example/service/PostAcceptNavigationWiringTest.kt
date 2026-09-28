package com.example.service

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PostAcceptNavigationWiringTest {
    private val service =
        File("src/main/java/com/example/service/AutoClickerService.kt").readText()
    private val scheduler =
        File("src/main/java/com/example/service/PostAcceptNavigation.kt").readText()
    private val executor =
        File("src/main/java/com/example/service/PostAcceptNavigationExecutor.kt").readText()
    private val controller =
        File("src/main/java/com/example/service/PostAcceptFlowController.kt").readText()
    private val accept =
        File("src/main/java/com/example/service/AcceptConfirmationCoordinator.kt").readText()
    private val recovery =
        File("src/main/java/com/example/rebuild/automation/RebuildRecoveryPolicy.kt").readText()

    @Test
    fun `only confirmed accept can schedule navigation`() {
        val gate = accept.indexOf("if (confirmation.confirmed)")
        assertTrue(gate >= 0)
        assertTrue(accept.indexOf("postAcceptNavigationScheduler.schedule(request)") > gate)
        assertFalse(
            accept.substringBefore("if (confirmation.confirmed)")
                .contains("postAcceptNavigationScheduler.schedule(request)")
        )
    }

    @Test
    fun `every navigation attempt reacquires and validates provider root`() {
        assertTrue(executor.contains("rootResolver.findPackageRoot(request.sourcePackage)"))
        assertTrue(executor.contains("PostAcceptNavigationTargetFinder.find("))
        assertTrue(executor.contains("rootResolver.isPackageActive(request.sourcePackage)"))
        assertFalse(executor.contains("acceptButtonNode"))
        assertFalse(executor.contains("orderScope"))
    }

    @Test
    fun `native navigation click precedes a revalidated gesture fallback`() {
        val native = executor.indexOf("performAction(AccessibilityNodeInfo.ACTION_CLICK)")
        val secondRoot = executor.lastIndexOf("rootResolver.findPackageRoot(request.sourcePackage)")
        val gesture = executor.indexOf("gestureClick(")
        assertTrue(native >= 0 && native < secondRoot && secondRoot < gesture)
        assertTrue(executor.contains("fallbackTarget.refresh()"))
    }

    @Test
    fun `provider event retry stop and foreground cancellation remain connected`() {
        val event = service.substringAfter("override fun onAccessibilityEvent(")
            .substringBefore("// Legacy Jeeny/Petra scan funnels")
        assertTrue(event.contains("postAcceptFlowController.onProviderEvent(eventPackage)"))
        assertTrue(controller.contains("scheduler.retryPending(packageName)"))
        assertTrue(service.contains("postAcceptFlowController.cancelPending(\"FOREGROUND_PACKAGE_CHANGED\")"))
        assertTrue(
            service.substringAfter("private fun stopClicker(")
                .contains("postAcceptFlowController.cancelPending(\"CLICKER_STOPPED\")")
        )
    }

    @Test
    fun `scheduler stays delayed bounded and scanner recovery stays non busy polling`() {
        assertTrue(scheduler.contains("const val POST_ACCEPT_NAV_DELAY_MS = 1_000L"))
        assertTrue(scheduler.contains("const val POST_ACCEPT_NAV_TIMEOUT_MS = 5_000L"))
        assertTrue(executor.contains("const val POST_ACCEPT_NAV_GESTURE_DURATION_MS = 5L"))
        assertTrue(scheduler.contains("delay(delayMs)"))
        assertTrue(scheduler.contains("delay(timeoutMs)"))
        assertTrue(recovery.contains("BURST_DELAYS_MS = longArrayOf(2L, 8L, 16L, 32L)"))
        assertTrue(recovery.contains("SUPPORTED_RECOVERY_MS = 100L"))
        assertTrue(recovery.contains("UNSUPPORTED_RECOVERY_MS = 500L"))
    }
}

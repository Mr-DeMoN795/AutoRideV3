package com.example.service

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class RebuildSourceWiringTest {
    private val base = File(if (File("src/main").exists()) "." else "app")
    private fun source(path: String) =
        File(base, "src/main/java/com/example/$path").readText().replace(Regex("\\s+"), " ")

    private val service by lazy { source("service/AutoClickerService.kt") }
    private val engine by lazy { source("rebuild/automation/RebuildAutomationEngine.kt") }
    private val provider by lazy { source("rebuild/automation/RebuildProviderScanner.kt") }
    private val jeeny by lazy { source("rebuild/automation/jeeny/JeenyScanner.kt") }
    private val petra by lazy { source("rebuild/automation/petra/PetraScanner.kt") }
    private val recovery by lazy { source("rebuild/automation/RebuildRecoveryPolicy.kt") }
    private val resolver by lazy { source("service/AccessibilityRootResolver.kt") }

    @Test
    fun `event source root burst and recovery belong to rebuilt engine`() {
        assertTrue(service.contains("rebuildEngine.onAccessibilityEvent(event)"))
        assertTrue(engine.contains("event.source"))
        assertTrue(engine.contains("outcome = scan(source)"))
        assertTrue(engine.contains("rootResolver.findPackageRoot(pkg)"))
        assertTrue(engine.contains("RebuildRecoveryPolicy.BURST_DELAYS_MS"))
        assertTrue(recovery.contains("BURST_DELAYS_MS = longArrayOf(2L, 8L, 16L, 32L)"))
        assertTrue(recovery.contains("SUPPORTED_RECOVERY_MS = 100L"))
        assertTrue(recovery.contains("UNSUPPORTED_RECOVERY_MS = 500L"))
        assertTrue(recovery.contains("REQUIRED_UNSUPPORTED_OBSERVATIONS = 2"))
        assertTrue(engine.contains("noteUnsupportedForeground()"))
        assertTrue(service.contains("onForegroundPackageObserved = ::observeForegroundPackage"))
        assertFalse(service.contains("scannerCoordinator"))
        assertFalse(service.contains("cancellationCoordinator"))
    }

    @Test
    fun `root resolution remains outside the scanner engine`() {
        assertTrue(resolver.contains("service.rootInActiveWindow"))
        assertTrue(resolver.contains("service.windows.asSequence()"))
        assertTrue(resolver.contains("it.isActive || it.isFocused"))
        assertFalse(engine.contains("rootInActiveWindow"))
        assertFalse(engine.contains("windows.asSequence()"))
    }

    @Test
    fun `settings are cached and the engine has no cloud or preferences dependency`() {
        assertTrue(service.contains("private var scanConfig = ScanConfigSnapshot.DEFAULTS"))
        assertTrue(service.contains("configProvider = { scanConfig }"))
        val imports = engine.lineSequence()
            .map(String::trim)
            .filter { it.startsWith("import ") }
            .joinToString("\n")
        assertFalse(imports.contains("SharedPreferences"))
        assertFalse(imports.contains("com.google.firebase"))
    }

    @Test
    fun `provider router is thin and each provider owns its scanner`() {
        assertTrue(provider.contains("TaxiApp.JEENY -> JeenyScanner.scan(root, config)"))
        assertTrue(provider.contains("TaxiApp.PETRA_RIDE -> PetraScanner.scan(root, config)"))
        assertTrue(jeeny.indexOf("JeenyFastPath.probe(root)") < jeeny.indexOf("return semanticFallback(root, config)"))
        assertTrue(petra.contains("PetraFastPath.probe(root)"))
        assertTrue(petra.contains("return semanticFallback(root, config)"))
        assertFalse(provider.contains("JeenyDetector"))
        assertFalse(provider.contains("PetraOrderScanner"))
    }

    @Test
    fun `scanner telemetry is injected instead of imported`() {
        assertTrue(engine.contains("private val diagnostics: RebuildDiagnostics"))
        assertFalse(engine.contains("DiagnosticReporter"))
        assertFalse(engine.contains("OrderDiagnosticBridge"))
    }
}

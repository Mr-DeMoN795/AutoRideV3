package com.example.rebuild

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Pins the product-level rebuild contract so removed commercial/telemetry/runtime stacks cannot
 * silently creep back into the scanner app.
 */
class CoreRebuildContractTest {
    private val module = File(if (File("src/main").exists()) "." else "app")
    private val project = module.parentFile ?: File(".")
    private val gradle = File(module, "build.gradle.kts").readText()
    private val service = File(
        module,
        "src/main/java/com/example/service/AutoClickerService.kt"
    ).readText()
    private val engine = File(
        module,
        "src/main/java/com/example/rebuild/automation/RebuildAutomationEngine.kt"
    ).readText()

    @Test
    fun `release identity is Auto Ride 2 0`() {
        assertTrue(gradle.contains("versionCode = 4"))
        assertTrue(gradle.contains("versionName = \"2.0\""))
    }

    @Test
    fun `Google Play billing is completely absent`() {
        assertFalse(gradle.contains("billing", ignoreCase = true))
        assertFalse(
            File(module, "src/main/java/com/example/service/BillingManager.kt").exists()
        )
        val manifest = File(module, "src/main/AndroidManifest.xml").readText()
        assertFalse(manifest.contains("com.android.vending.BILLING"))
    }

    @Test
    fun `Crashlytics Analytics Functions and Room are absent from Android dependencies`() {
        assertFalse(gradle.contains("crashlytics", ignoreCase = true))
        assertFalse(gradle.contains("firebase.analytics", ignoreCase = true))
        assertFalse(gradle.contains("firebase.functions", ignoreCase = true))
        assertFalse(gradle.contains("room", ignoreCase = true))
        assertFalse(
            File(module, "src/main/java/com/example/service/CrashlyticsHelper.kt").exists()
        )
    }

    @Test
    fun `only Auth and Firestore Firebase SDKs remain in the Android app`() {
        assertTrue(gradle.contains("libs.firebase.auth"))
        assertTrue(gradle.contains("libs.firebase.firestore"))
        assertFalse(gradle.contains("libs.firebase.functions"))
        assertFalse(gradle.contains("libs.firebase.analytics"))
    }

    @Test
    fun `live scanner engine has no cloud UI billing analytics or network dependency`() {
        val imports = engine.lineSequence()
            .map(String::trim)
            .filter { it.startsWith("import ") }
            .joinToString("\n")

        listOf(
            "com.google.firebase",
            "androidx.compose",
            "Billing",
            "Analytics",
            "HttpURLConnection",
            "OkHttp",
            "Retrofit",
            "DiagnosticReporter",
            "OrderDiagnosticBridge"
        ).forEach { forbidden ->
            assertFalse("$forbidden must stay out of RebuildAutomationEngine imports", imports.contains(forbidden))
        }
    }

    @Test
    fun `legacy provider detectors and generic order scanners are removed`() {
        listOf(
            "src/main/java/com/example/service/scanner/jeeny/JeenyDetector.kt",
            "src/main/java/com/example/service/scanner/petra/PetraDetector.kt",
            "src/main/java/com/example/scanner/OrderScanner.kt",
            "src/main/java/com/example/petra/PetraOrderScanner.kt",
            "src/main/java/com/example/petra/PetraOrderEvaluator.kt"
        ).forEach { relative ->
            assertFalse(File(module, relative).exists())
        }
    }

    @Test
    fun `blocked location resolution is owned by rebuilt scanner module`() {
        assertTrue(
            File(
                module,
                "src/main/java/com/example/rebuild/automation/RebuildLocationResolver.kt"
            ).exists()
        )
        assertFalse(
            File(
                module,
                "src/main/java/com/example/service/BlockedLocationGate.kt"
            ).exists()
        )
        assertFalse(
            File(
                module,
                "src/main/java/com/example/service/OrderLocationTexts.kt"
            ).exists()
        )
        val support = File(
            module,
            "src/main/java/com/example/rebuild/automation/RebuildScannerSupport.kt"
        ).readText()
        assertFalse(support.contains("AcceptanceConditions"))
        assertFalse(support.contains("OrderLocationTexts"))
    }

    @Test
    fun `provider scanning is split into Jeeny and Petra modules`() {
        assertTrue(
            File(module, "src/main/java/com/example/rebuild/automation/jeeny/JeenyScanner.kt").exists()
        )
        assertTrue(
            File(module, "src/main/java/com/example/rebuild/automation/petra/PetraScanner.kt").exists()
        )
        assertTrue(
            File(module, "src/main/java/com/example/rebuild/automation/petra/PetraFastPath.kt").exists()
        )
        val router = File(
            module,
            "src/main/java/com/example/rebuild/automation/RebuildProviderScanner.kt"
        ).readText()
        assertFalse(router.contains("PetraOrderScanner"))
        assertFalse(router.contains("JeenyDetector"))
    }

    @Test
    fun `scanner diagnostics are adapter based`() {
        assertTrue(
            File(module, "src/main/java/com/example/rebuild/automation/RebuildDiagnostics.kt").exists()
        )
        assertTrue(
            File(module, "src/main/java/com/example/service/ServiceRebuildDiagnostics.kt").exists()
        )
        assertFalse(engine.contains("com.example.service.DiagnosticReporter"))
        assertFalse(engine.contains("com.example.service.OrderDiagnosticBridge"))
    }

    @Test
    fun `unused one x scanner helpers are removed from the rebuilt runtime`() {
        listOf(
            "JeenyCancelFallbackFinder.kt",
            "SystemProcessStats.kt",
            "SupportedTaxiPackages.kt",
            "CancellationTombstones.kt"
        ).forEach { name ->
            assertFalse(File(module, "src/main/java/com/example/service/$name").exists())
        }
        assertFalse(
            File(module, "src/test/java/com/example/service/CancellationTombstonesTest.kt").exists()
        )
    }

    @Test
    fun `old runtime coordinators and provider cancellation runners are gone`() {
        listOf(
            "ScannerCoordinator.kt",
            "CancellationCoordinator.kt",
            "JeenyCancellationRunner.kt",
            "PetraCancellationRunner.kt"
        ).forEach { name ->
            assertFalse(File(module, "src/main/java/com/example/service/$name").exists())
        }
        assertFalse(service.contains("scannerCoordinator"))
        assertFalse(service.contains("cancellationCoordinator"))
    }

    @Test
    fun `provider order snapshot is a standalone model not nested in router`() {
        assertTrue(
            File(
                module,
                "src/main/java/com/example/rebuild/automation/model/RebuildOrderSnapshot.kt"
            ).exists()
        )
        val router = File(
            module,
            "src/main/java/com/example/rebuild/automation/RebuildProviderScanner.kt"
        ).readText()
        assertFalse(router.contains("data class Snapshot"))
    }

    @Test
    fun `service shell delegates Firebase entitlement checks outside scanner lifecycle code`() {
        val serviceImports = service.lineSequence()
            .map(String::trim)
            .filter { it.startsWith("import ") }
            .joinToString("\n")
        assertFalse(serviceImports.contains("FirebaseManager"))
        assertFalse(service.contains("FirebaseManager.currentFirestoreUid"))
        assertTrue(service.contains("AutomationEligibilityGate"))
        assertTrue(
            File(
                module,
                "src/main/java/com/example/service/AutomationEligibilityGate.kt"
            ).exists()
        )
    }

    @Test
    fun `reject target routing does not rescan an already fresh provider snapshot`() {
        val router = File(
            module,
            "src/main/java/com/example/rebuild/automation/RebuildProviderScanner.kt"
        ).readText()
        val rejectResolver = router.substringAfter("fun resolveRejectTarget(")
        assertFalse(rejectResolver.contains("val fresh = scan("))
        assertFalse(rejectResolver.contains("config: ScanConfigSnapshot"))
    }

    @Test
    fun `scanner action dedupe memory is explicitly bounded`() {
        assertTrue(engine.contains("private const val MAX_RECENT_ACTIONS = 64"))
        assertTrue(engine.contains("pruneRecentActions"))
    }

    @Test
    fun `service preference routing is extracted from accessibility service`() {
        assertTrue(
            File(
                module,
                "src/main/java/com/example/service/AutomationSettingsObserver.kt"
            ).exists()
        )
        assertTrue(service.contains("AutomationSettingsObserver"))
        assertFalse(service.contains("OnSharedPreferenceChangeListener"))
        assertFalse(service.contains("dashboardPreferenceListener"))
    }

    @Test
    fun `removed Firebase Functions and Room source trees stay absent`() {
        assertFalse(File(project, "functions").exists() && File(project, "functions").walkTopDown().any { it.isFile })
        listOf(
            "AppDatabase.kt",
            "ConfigDao.kt",
            "ConfigRepository.kt"
        ).forEach { name ->
            assertFalse(File(module, "src/main/java/com/example/data/$name").exists())
        }
    }

    @Test
    fun `reject disappearance confirmation fails closed on unreadable scans`() {
        val rejectExecutor = File(
            module,
            "src/main/java/com/example/rebuild/automation/RebuildRejectExecutor.kt"
        ).readText()
        assertTrue(rejectExecutor.contains("if (current == null)"))
        assertTrue(rejectExecutor.contains("consecutiveGone = 0"))
        assertFalse(
            rejectExecutor.contains(
                "if (current == null ||\n                (current.acceptNode == null"
            )
        )
    }

    @Test
    fun `release build uses shrinking for the rebuilt commercial shell`() {
        assertTrue(gradle.contains("isMinifyEnabled = true"))
        assertTrue(gradle.contains("isShrinkResources = true"))
    }
}

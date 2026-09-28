# PROJECT MAP — current review branch

Source base: `app/src/main/java/com/example/`. This page describes `autoride-petra-reject-scope`; old dated history may reference removed components.

| Concern | Current entry/owner |
|---|---|
| App and UI | `MainActivity.kt`, `ui/AutoRideRedesign.kt`, `ui/AuthScreen.kt` |
| Process start | `MyApplication.kt`, `service/DiagnosticReporter.kt` |
| Accessibility service | `service/AutoClickerService.kt` |
| Scan scheduling/decision | `rebuild/automation/RebuildAutomationEngine.kt`, `RebuildDecisionEngine.kt` |
| Package routing | `service/TaxiAppPolicy.kt`, `rebuild/automation/RebuildProviderScanner.kt` |
| Jeeny | `rebuild/automation/jeeny/JeenyScanner.kt`, `JeenyFastPath.kt`, `JeenyCancel.kt` |
| Petra | `rebuild/automation/petra/PetraScanner.kt`, `PetraFastPath.kt`, `PetraCancel.kt` |
| Action and confirmation | `rebuild/automation/RebuildAcceptExecutor.kt`, `RebuildRejectExecutor.kt`, `click/RebuildClickExecutor.kt`, `service/AcceptConfirmationCoordinator.kt` |
| Root and conditions | `service/AccessibilityRootResolver.kt`, `ScanConfigSnapshot.kt`, `location/*`, `scanner/EtaParser.kt` |
| Diagnostic boundary | `rebuild/automation/RebuildDiagnostics.kt`, `RebuildLatency.kt`, `service/ServiceRebuildDiagnostics.kt`, `ServiceRebuildLatency.kt`, `DiagnosticReporter.kt`, `DiagnosticOrderTrace.kt` |
| Eligibility/security | `service/AutomationEligibilityGate.kt`, `SubscriptionState.kt`, `DeviceManager.kt`, `RemoteKillSwitch.kt`, `TamperDetection.kt` |
| Overlay/navigation | `overlay/OverlayController.kt`, `service/ActiveOrderPauseController.kt`, `PostAcceptFlowController.kt`, `PostAcceptNavigation*.kt` |

Build: `app/build.gradle.kts`, `gradle/libs.versions.toml`, `firestore.rules`. Tests: `app/src/test/java/com/example/`. See FILE_INDEX and FUNCTION_INDEX for detailed pointers.

# FILE INDEX — current review branch

Base path: `app/src/main/java/com/example/`. Only files present at the reviewed branch head are listed. Use the source tree for an exhaustive inventory.

| Directory | Files to open first | Responsibility |
|---|---|---|
| `rebuild/automation/` | `RebuildAutomationEngine.kt`, `RebuildDecisionEngine.kt`, `RebuildProviderScanner.kt`, `RebuildScannerContracts.kt`, `RebuildOrderSnapshot.kt` in `model/` | Runtime, decision, routing, contracts |
| `rebuild/automation/jeeny/` | `JeenyScanner.kt`, `JeenyFastPath.kt`, `JeenyCancel.kt` | Jeeny snapshot/target logic |
| `rebuild/automation/petra/` | `PetraScanner.kt`, `PetraFastPath.kt`, `PetraCancel.kt` | Petra snapshot/target logic |
| `rebuild/automation/click/` | `RebuildClickExecutor.kt` | Click execution component |
| `service/` | `AutoClickerService.kt`, `AccessibilityRootResolver.kt`, `ScanConfigSnapshot.kt`, `TaxiAppPolicy.kt`, `AcceptConfirmationCoordinator.kt` | Android service, package roots/settings, confirmation |
| `service/` diagnostics | `ServiceRebuildDiagnostics.kt`, `ServiceRebuildLatency.kt`, `DiagnosticReporter.kt`, `DiagnosticOrderTrace.kt`, `OrderDiagnosticBridge.kt` | Adapter, measurements, Firestore session writer |
| `service/` gates | `AutomationEligibilityGate.kt`, `SubscriptionState.kt`, `DeviceManager.kt`, `FirebaseManager.kt` | Account, subscription, device |
| `cancel/`, `scanner/`, `petra/`, `location/` | `CancelDetector.kt`, `OrderCardCorrelation.kt`, `EtaParser.kt`, `PetraOrderParser.kt`, `BlockedLocationMatcher.kt` | Reused provider utilities |
| `overlay/`, `bubble/`, `ui/` | `OverlayController.kt`, `BubbleStateMonitor.kt`, `AutoRideRedesign.kt`, `AuthScreen.kt` | Display and controls |
| root `com/example/` | `MainActivity.kt`, `MyApplication.kt`, `RemoteKillSwitch.kt`, `TamperDetection.kt` | App host and process/security entry |

Current tests include `rebuild/automation/jeeny/JeenyScannerTest.kt`, `JeenyFastPathTest.kt`, `rebuild/automation/petra/PetraFastPathTest.kt`, `service/DiagnosticSessionCloseRegressionTest.kt`, and `service/LatencyMeasurementWiringTest.kt`. Do not use the old ScannerCoordinator, Room, BillingManager, or Stage 3 test names in older historical indexes as current file pointers.

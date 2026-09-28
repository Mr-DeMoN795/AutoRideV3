# FUNCTION / SYMBOL INDEX — current review branch

| Symbol | File |
|---|---|
| `AutoClickerService.onAccessibilityEvent` | `service/AutoClickerService.kt` |
| `RebuildAutomationEngine.onAccessibilityEvent`, `start`, `stop`, `requestImmediate` | `rebuild/automation/RebuildAutomationEngine.kt` |
| `RebuildProviderScanner.scan`, `resolveRejectTarget` | `rebuild/automation/RebuildProviderScanner.kt` |
| `JeenyFastPath.probe`, `JeenyScanner.scan` | `rebuild/automation/jeeny/` |
| `PetraFastPath.probe`, `PetraScanner.scan` | `rebuild/automation/petra/` |
| `RebuildDecisionEngine.decide`, `mayExecuteReject` | `rebuild/automation/RebuildDecisionEngine.kt` |
| `RebuildAcceptExecutor.execute`, `RebuildRejectExecutor.execute` | `rebuild/automation/` |
| `AccessibilityRootResolver.findPackageRoot`, `findSupportedRoot` | `service/AccessibilityRootResolver.kt` |
| `ScanConfigSnapshot.load` | `service/ScanConfigSnapshot.kt` |
| `TaxiAppPolicy.mayReachScanner`, `sourceTaxiForPackage` | `service/TaxiAppPolicy.kt` |
| `DiagnosticReporter.startAutomationRun`, `endAutomationRun` | `service/DiagnosticReporter.kt` |
| `DiagnosticOrderTrace.beginOrder`, `stage`, `buildCloseTraces` | `service/DiagnosticOrderTrace.kt` |
| `ServiceRebuildDiagnostics`, `ServiceRebuildLatency` | `service/` |
| `RemoteKillSwitch`, `TamperDetection` | root `com/example/` |

Verify signatures in source before editing; this is a navigation index, not a generated API reference. Removed ScannerCoordinator and provider cancellation-runner symbols in older entries are historical.

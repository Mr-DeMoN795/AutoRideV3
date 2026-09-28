# ARCHITECTURE — current rebuild

## Runtime route
```text
MainActivity / Compose UI
  → AutoClickerService (Android lifecycle, eligibility, overlay, pause)
  → RebuildAutomationEngine (event source, package root, bounded burst/recovery, decision)
  → RebuildProviderScanner (package gate/router)
  → JeenyScanner or PetraScanner (snapshot; provider fast path then fallback)
  → RebuildDecisionEngine (ACCEPT / REJECT / WAIT / MANUAL)
  → RebuildAcceptExecutor or RebuildRejectExecutor
  → verified click, confirmation, post-action service integration
```

`AccessibilityRootResolver` acquires package-matched roots. `RebuildSemanticNodes` bounds fallback traversal. `RebuildOrderSnapshot` carries ephemeral nodes and primitive facts only. The engine's `RebuildDiagnostics` and `RebuildLatency` ports are implemented outside the engine by `ServiceRebuildDiagnostics` and `ServiceRebuildLatency`; `DiagnosticReporter` writes Firestore session documents at open/close. No scanner module imports Firebase.

## Providers and timing
- Jeeny production package `me.com.easytaxista` has an exact-resource-ID fast path. Its semantic fallback is used for incomplete production trees and the debug simulator `com.example.mocktaxi`.
- Petra production package `com.PetraRide_Captain` and debug simulator `com.aistudio.petraride.kapzmv` use a bounded Petra fast path and semantic fallback.
- Debug simulators are admitted only in debug builds under matching provider selection; see `TaxiAppPolicy`.
- Relevant events scan `event.source` first and then a package root if incomplete. Bounded render checks use 2/8/16/32 ms delays; background recovery uses 100/500 ms policy. These are scheduling delays, not end-to-end click latency.

## Other ownership
- `AcceptConfirmationCoordinator`, `AcceptConfirmationClassifier`, and `RebuildAcceptExecutor` manage post-click confirmation together with service integration. `PostAcceptFlowController` and navigation components handle optional follow-up behavior.
- `RebuildRejectExecutor` delegates provider target logic to `JeenyCancel` and `PetraCancel`; an action remains gated by settings and provider safety checks.
- `AutomationEligibilityGate`, subscription/device components, Firebase Auth/Firestore, `RemoteKillSwitch`, and tamper components remain outside the scanner.
- `DiagnosticOrderTrace` retains up to ten finished traces with token-only stages. Its synthetic counter makes `deltaMs` unsuitable for performance claims; `RebuildLatency` is a separate measurement boundary.

The former ScannerCoordinator, provider cancellation runners, Room layer, BillingManager, Functions, Analytics, and Crashlytics are absent from this branch. Older history files describe earlier revisions.

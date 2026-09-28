# DEPENDENCY MAP — current review branch

```text
MainActivity / UI → AutoClickerService → RebuildAutomationEngine
                                       ├→ AccessibilityRootResolver
                                       ├→ RebuildProviderScanner → JeenyScanner / PetraScanner
                                       ├→ RebuildDecisionEngine
                                       └→ RebuildAcceptExecutor / RebuildRejectExecutor
ServiceRebuildDiagnostics → DiagnosticReporter → Firestore diagnosticSessions
ServiceRebuildLatency → local measurement adapter
Firebase Auth / Firestore / eligibility / kill switch → service/UI gates
```

- The engine sees `RebuildDiagnostics` and `RebuildLatency` interfaces, not Firebase types. `DiagnosticReporter` is the session Firestore writer.
- `TaxiAppPolicy` gates packages by selected provider and debug/release variant before a provider scanner runs. The separate Jeeny and Petra adapters build ephemeral, package-scoped snapshots.
- Native click is attempted through the validated action boundary; confirmation is separate from the click result.
- No Room, Play Billing, Firebase Functions, Crashlytics, or Analytics runtime dependency is present in the active app module.
- `firestore.rules` is a tracked deployment artifact, not proof of currently deployed Console rules. Its current diagnostic close clause is stale relative to the user's successful closed-session test.

# DEVELOPMENT RULES — current review branch

## Source of truth
- Repository: `Mr-DeMoN795/AutoRideEdit`; active review branch: `autoride-petra-reject-scope`, targeting `autoride-core-rebuild`. The user's Windows checkout is a ZIP of that branch; it is not a separate authoritative source.
- Verify every claim against the current branch before changing code. This PROJECT_BRAIN is a navigation aid and dated ledger.
- Work in the active Auto Ride Edit project. Do not edit sibling apps, backups, the separate AutoRide-Test repository, or the Petra test archive unless the task specifically requests them.
- Update the architecture/map and append a dated history entry when a task changes code architecture or behavior. Do not rewrite old history as if it described today's code.

## Current boundaries
- `AutoClickerService` owns Android service lifecycle and delegates events to `RebuildAutomationEngine`. The engine owns event-driven scans, bounded bursts, decisions, and action coordination.
- Keep provider-specific scanning in `rebuild/automation/jeeny/` and `rebuild/automation/petra/`. `RebuildProviderScanner` is a package-gated router.
- `RebuildDiagnostics` and `RebuildLatency` are engine interfaces; Firestore access stays in service adapters and `DiagnosticReporter`.
- Keep the own-package, provider-package, fresh-root, same-card, blocked-location, and action-gate checks intact. Do not infer a successful provider state from a click return value alone.
- Firebase Auth, Firestore, subscription/device checks, kill switch, and CliQ/WhatsApp remain. Room, Google Play Billing, Crashlytics, Analytics, and Firebase Functions were removed on this rebuild branch.

## Configuration and privacy
- Never commit secrets or a real `app/google-services.json`. The Google Services plugin requires the user's local file or a CI-injected equivalent for builds; the tracked repository intentionally lacks it.
- Do not add rider identity, addresses, raw order text, or screenshots to Firestore diagnostics. Current traces store bounded tokens, no price/ETA values, and their `deltaMs` is synthetic, not wall-clock latency.
- A Firebase Console rule change is separate from a repository change. The tracked `firestore.rules` still rejects a session close changing `automationRunning` from true to false as of this documentation update; the user's later closed session shows their deployed rules were changed independently. Reconcile the tracked rule before the next rules deployment.

## Verification
- After Kotlin changes, run the relevant unit tests and `:app:compileDebugKotlin`; run `:app:lintDebug`, `:app:assembleDebug`, and release/R8 verification for release-ready work. CI can use a dummy Firebase configuration for compilation; that does not prove production Firebase connectivity.
- For documentation-only changes, check paths and claims against the branch; no Android build is required.
- Keep behavior changes accompanied by meaningful regression tests. Report exactly which checks ran and which still require device testing.

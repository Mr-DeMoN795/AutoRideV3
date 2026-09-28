# KEY DECISIONS — ledger & their reasons

## Current applicability — 2026-09-26 rebuild
- D-01, D-02, D-04, D-06, D-08, and the decision-vs-execution rule in D-09 remain design goals, with their current owners in `RebuildAutomationEngine`, provider adapters, `RebuildDecisionEngine`, `AutomationEligibilityGate`, and `TaxiAppPolicy`.
- D-03's named `CancellationTombstones` and D-07's `DiagnosticSessionCloseManager` are absent from the active source; do not use these old names as implementation instructions. Diagnostics now enter the engine through `RebuildDiagnostics` and leave through `ServiceRebuildDiagnostics`/`DiagnosticReporter`.
- D-10/D-11 document earlier confirmation design. Current ownership includes `RebuildAcceptExecutor`, `AcceptConfirmationCoordinator`, and service callbacks; confirm exact timing and side effects in source before modifying.
- Open decisions: tracked `firestore.rules` still disagrees with the deployed session-close behavior observed by the user; asynchronous close retry and real-clock traces require separate implementation review. These are not recorded as completed decisions.


Canonical, dated decisions with who/what/why. Append; never rewrite a decided fact. Source code is authoritative — a report that disagrees with code loses. See `01_PROJECT_BLUEPRINT/DEVELOPMENT_RULES.md` for active rules (these are the archived "why"s).

## D-01 — Accessibility-scan is the only truth for "what is on screen"
`AutoClickerService` reads the active window through the accessibility API; every decision (accept/reject/cancel/blocked) flows from scanned, package-correlated nodes. We do NOT overlay "fake" UI state, do NOT trust memory of previous cards, and never click coordinates without a current, verified node. Bootstrap note: initial prototype used raw gesture injection; rejected → accessibility API (safer, correlated).
Evidence: `OrderScanner`, `JeenyDetector`, `PetraDetector` all consume accessibility nodes only; `performClickAt` (:2360) is the single click funnel with correlated-region + package guard.

## D-02 — Per-card correlation — never accept the wrong order
An order card is only acted on when text, bounds, and package identity correlate; accept vs reject resolution and cancellation targets are node-scoped and guarded. This blocks wrong-card clicks and the "reject the just-accepted order" class of bugs.
Evidence: `OrderCardCorrelation.kt`, `OrderIdentity.kt`, `OrderLocationTexts.kt` (identity of what we clicked), `BlockedLocationGate.kt`, tombstones.

## D-03 — Tombstones keep us from re-accepting what we just cancelled/rejected
`CancellationTombstones` / `Tombstone ring` block acceptance of an order identity that was just non-matched (reject) or cancelled, even if a fresh scan re-renders the same card at a new coordinate. TTL-bounded; per-package.
Evidence: `cancel/*`, `CancellationReliabilityWiringTest`, `OrderCancellationTombstonesTest`.

## D-04 — Accept only when conditions are OURS, else NO_ACTION/REJECT/WAIT/MANUAL
Jeeny + Petra each define price/ETA/acceptance via `AcceptanceConditions`; `BlockedLocationMatcher` (blocked gate) makes an order `UNKNOWN` until location text is readable — never accept a blocked/unreadable location. `ALL_SUPPORTED` pause keeps the RUN surface honest (repeat: no TOGGLE-RANDOM).
Evidence: `accept/*`, `order/` wiring tests.

## D-05 — Blocked locations are a per-order advisory first, gate second
Blocked-location warnings are shown (overlay warning) but location gate is the acceptance-decision gate (never auto-accept a blocked order; may auto-reject). Manual gate = user confirmation only for unmatched/ambiguous.
Evidence: `BlockedLocationMatcher`, `BlockedOrderWarnTracker`, `BlockedOrderGuard`.

## D-06 — Subscription + device registry are the RUN gate (fail-closed)
No subscription (trial/active) + no registered device → RUN path disabled; kill switch realtime read; tamper signature check. All security/eligibility decisions fail-closed (missing = blocked).
Evidence: `SubscriptionState`, `DeviceManager`, `RemoteKillSwitch`, `TamperDetection`, `DisabledActivity`.

## D-07 — Diagnostics are single-writer and close-on-session
Only `DiagnosticReporter` writes Firestore `diagnosticSessions`; open/close/unexpected-end via `DiagnosticSessionCloseManager`; `OrderDiagnosticBridge`/`DiagnosticOrderTrace` are local. No other component may write diagnostic collections.
Evidence: `DiagnosticReporter`, `orderDiagnosticBridge`, `DiagnosticSessionCloseRegressionTest`.

## D-08 — Own-app guard, never click ourselves
Service ignores nodes that belong to its own package (overlay/bubble/dashboard); automation never clicks the app's own UI.
Evidence: `isOwnAppNode`/package check in click paths (`performClickAt`, `OrderScanner`), `OrderScannerTest`.

## D-09 — Two-Decision Order Model: every evaluated order is ACCEPT or REJECT
Supersedes the business-decision half of D-04. A non-matching order with complete evidence is
**always** REJECT — `OrderAction.NONE` (NO_ACTION) is never produced as a business decision.
`WAIT` (location UNKNOWN within grace) and `MANUAL` (blocked) remain the only safety no-ops. The
reject opt-in (`RejectSettings`) and provider cancellation support gate the **execution** of REJECT
(`mayExecuteReject = rejectEnabled && cancellationSupported`, pure AND, test-pinned, re-checked
mid-flight on both Jeeny and Petra retry paths), not the decision itself. `REJECT_UNCONFIRMED` and
`OrderFinal.NO_ACTION` are diagnostic-only observer notes — never a handled-mark, tombstone,
suppression, or eligibility blocker.
Evidence: `accept/AcceptanceConditions.kt` decision funcs, `service/AutoClickerService.kt`
`mayExecuteReject` + gates, `accept/TwoDecisionOrderModelTest.kt`,
`service/CancellationReliabilityWiringTest.kt`, `docs/reports/TWO_DECISION_ORDER_MODEL_FIX_REPORT.md`.

## D-10 — ACCEPT is only real after a post-click confirmation (sound/nav/mark for REAL accepts only)
Click-success alone is no longer ACCEPT_CONFIRMED. A successful accept click holds the action lock
for `ACCEPT_CONFIRMATION_WINDOW_MS = 1_500L` (supersedes the original 300 L one-shot, which missed
the real-device post-accept teardown), re-reading a FRESH `rootInActiveWindow` every
`ACCEPT_CONFIRMATION_OBSERVATION_INTERVAL_MS = 150L` until the deadline, and classifies each
observation via `AcceptanceConfirmationPolicy` (`CONFIRMED_GONE`/`CONFIRMED_REPLACED` confirm;
`SAME_ORDER_VISIBLE`/`AMBIGUOUS` never do). `CONFIRMED_GONE` additionally requires TWO
CONSECUTIVE observations (`ACCEPT_CONFIRMATION_STABLE_REQUIRED = 2`; `NO_ROOT`/`WRONG_PACKAGE`/
non-GONE frames reset the streak) so a single blank teardown/mid-redraw frame can never mark an
order handled. Only confirmed accepts mark the order handled, schedule the ~2 s accept sound
(exactly once), complete the Jeeny latency row, and arm post-accept navigation. Missing/foreign
root is AMBIGUOUS (never GONE) but the window keeps polling, so a transient shade/app-switch does
not end the attempt. The Jeeny-only ride-state rescue (both-absent or fare-lingering screens)
confirms only when the fresh root visibly carries ride-control vocabulary
(`TaxiClickTargetSafety.hasRideStateEvidence` over package+visibility-filtered nodes); anything
else stays retryable. Unconfirmed attempts are bounded per fingerprint
(`MAX_ACCEPT_CONFIRM_ATTEMPTS = 2`), observer-only: exhaustion NEVER marks the order handled
(natural ~1.5 s/attempt pacing replaces the old suppression). A stop/reload mid-window aborts via
the `CONTEXT_STALE` version gate (no post-stop sound). The two-decision ACCEPT/REJECT business
decision is unchanged; this gates only ACCEPT *execution*.
Evidence: `service/AcceptanceConfirmationPolicy.kt` (new), `service/AutoClickerService.kt`
`finishAcceptAction`/`confirmAcceptClick`/`confirmJeenyAccept`/`confirmPetraAccept`,
`service/AcceptanceConfirmationPolicyTest`/`AcceptConfirmationWiringTest`/
`AcceptSoundLifecycleWiringTest`/`AcceptReviewHardeningWiringTest`/`AcceptConfirmationWindowWiringTest`/
`TaxiClickTargetClickableParentTest`/`RejectZeroStageWiringTest`,
`docs/reports/ACCEPT_CONFIRMATION_AND_POST_ACCEPT_FIX_REPORT.md`.

## D-11 — Accept confirmation streak cadence, ride-state rescue, and ALL_SUPPORTED pause routing
To guarantee real-device reliability without timing out valid accepts:
1. When an initial `CONFIRMED_GONE` observation occurs, the observation cadence accelerates to 50 ms so the second required streak check completes before deadline expiry.
2. Both-absent frames (`confirmAccept == null && !confirmHasEvidence`) classify as `CONFIRMED_GONE`, while lingering fare frames without an accept button are rescued via expanded ride-state vocabulary in `TaxiClickTargetSafety`.
3. In `ALL_SUPPORTED` mode, any post-accept navigation cancellation due to foreground transition (such as the map opening) or rejected/duplicate scheduling immediately routes into `enterActiveOrderPause(provider)`, and UI reconciliation reads dynamic mode via `TaxiAppPrefs.read(context)` to display the pause popup and hide the bubble reliably.
Evidence: `service/AutoClickerService.kt`, `service/SoundHelper.kt`, `service/TaxiClickTargetSafety.kt`.

## Non-decisions (still open / deliberately not chosen)
- No single "generic provider" abstraction merging Jeeny + Petra beyond the scan/accept coordinator (kept package-separated to preserve app-specific semantics + tests). → see D-04.
- No OCR/vision re-detect layer (kept accessibility-text only).
- No auto-trigger of billing gating from UI state snapshot alone; pillars/wiring checked on each gate decision.

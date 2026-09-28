# CANCELLATION SAFETY — history

## 2026-09-26 — Current reject boundary on rebuild branch
- The old `CancellationCoordinator`, provider runners, and tombstone component named below are absent from the active source. `RebuildRejectExecutor` owns the current reject attempt lifecycle; `JeenyCancel` and `PetraCancel` resolve provider-specific targets. `RebuildDecisionEngine.mayExecuteReject` gates execution by opt-in and provider support.
- `CancelDetector`, `CancelScorer`, `CancelPackagePolicy`, `CancellationConfirmationPolicy`, and `AcceptedOrderGuard` remain as separate utilities/guards. Do not treat historical tombstone claims as current implementation.
- Simulator diagnostics show both providers' reject traces, but tokens alone cannot reconstruct fare/ETA or independently verify the provider's final state.


Order-cancel/reject reliability: retries, tombstones (never re-accept a just-cancelled order), non-matching-order cancel correlation, confirm-window + tombstone-gated double-cancel. Canonical docs at `docs/reports/`, root `*_REPORT.md`.

## 2026-09-23 — Two-Decision Order Model
- Every evaluated order resolves to **ACCEPT** or **REJECT** — `OrderAction.NONE` (NO_ACTION) is
  eliminated as a business decision; `WAIT`/`MANUAL` remain the only safety no-ops (untouched).
- Reject execution stays a strict opt-in `mayExecuteReject(rejectEnabled, cancellationSupported)`
  (pure AND, test-pinned); gates on Jeeny branch + both retry paths. Petra retry loop gained the
  mid-flight `RejectSettings.isEnabled` re-check (security Medium-1).
- `REJECT_UNCONFIRMED` confirmed diagnostic-only: `markHandled`/tombstone only on positive
  confirmation.
- Reports: `docs/reports/TWO_DECISION_ORDER_MODEL_AUDIT.md`, `docs/reports/TWO_DECISION_ORDER_MODEL_FIX_REPORT.md`.
- Tests: `accept/TwoDecisionOrderModelTest.kt` (new, 16), `service/CancellationReliabilityWiringTest.kt` (7),
  plus NONE→REJECT updates across `accept/*` and `cancel/CancelAttemptState*`.

## 2026-09-15 — Non-matching order cancellation reliability hardening
- Orders that don't match acceptance conditions are reliably cancelled (retries bounded, `MAX_CANCEL_ATTEMPTS=2`, `CANCEL_RETRY_DELAY_MS=250`, confirmation window `CANCEL_CONFIRMATION_WINDOW_MS=300`); rejected orders get tombstones so the same card isn't accepted (map re-render / price flicker).
- Reports: `docs/reports/ORDER_CLICK_IDENTITY_CANCELLED_GUARD_REPORT.md`, `NON_MATCHING_ORDER_CANCELLATION_RELIABILITY_REPORT.md` (root), `docs/reports/ORDER_CANCELLATION_TOMBSTONES_REPORT.md`, `docs/reports/CANCELLATION_TOMBSTONES_TEST_REPORT.md`.
- Tests: `service/CancellationTombstonesTest.kt`, `OrderCancellationTombstonesTest.kt`, `CancellationReliabilityWiringTest.kt`, `JeenyCancellationReliabilityWiringTest.kt`, `Petra...`.

## 2026-09-13 — Non-matching order cancellation
- Cancellation of orders that don't match acceptance conditions (Jeeny non-matching, Petra non-matching), with matched-order correlation guard so we never cancel the wrong card.
- Reports: `JeenyNonMatchingRejectReport.md`? → root `JEENY_NON_MATCHING_REJECT_FIX_REPORT.md`, `PETRA_NON_MATCHING_ORDER_CANCELLATION_REPORT.md`, `docs/reports/ORDER_ACCEPTANCE_CONDITIONS_SIMPLIFICATION_REPORT.md`.

## 2026-09-12 — Cancellation reliability rework
- Cancel pipeline rewritten for reliability: confirm-window reads, tombstone-in-cancel, retry on stale/cancel-target drift.
- Reports: `docs/reports/SCANNER_REFACTOR_R2B_JEENY_REPORT.md` (cancel reliability wiring), `CANCELLATION_SYSTEM_OVERVIEW.md`? (→ see `docs/CANCEL_SYSTEM.md`).

## 2026-09-10 — Non-matching-order + cancellation audit
- `NON_MATCHING_ORDER_CANCEL_OPTIONS_REPORT.md`, `NON_MATCHING_ORDER_CANCELLATION_AUDIT.md` (root).

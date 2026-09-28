# REFACTOR & CLEANUP — history

## 2026-09-26 — Core rebuild and PROJECT_BRAIN catch-up
- The review branch now uses `RebuildAutomationEngine` live; it separates Jeeny and Petra scanner/fast-path/cancel adapters, isolates diagnostics behind engine ports, and extracts foreground, eligibility, pause, bubble, and post-accept helpers from the service.
- Legacy ScannerCoordinator, old provider cancellation runners, Room, BillingManager, Crashlytics, Analytics, and Firebase Functions were removed. The active source file index and architecture were refreshed in `01_PROJECT_BLUEPRINT/` and `02_PROJECT_MAP/`; older entries below are historical only.
- Initial documentation catch-up commit `01ed5f2` changed 12 PROJECT_BRAIN files. A follow-up updated the six missed files so all 18 tracked files have a current-state note or refreshed content. No production code changed during those documentation commits.


## 2026-09-23 — Markdown and Test Files Hygiene Cleanup
- Markdown Cleanup: Removed all 71 obsolete `.md` files outside `PROJECT_BRAIN/` (interim audit notes, historical sprint reports, plans, root reports). Only authoritative files in `PROJECT_BRAIN/` remain.
- Test Suite Audit: Audited `app/src/test/`. Preserved all 99 essential test files protecting active product behaviors (scanner, correlation, acceptance, reject, ETA, post-accept navigation, bubble health, diagnostics, device security, and subscriptions).
- Removed Obsolete Tests:
  - `Stage3BLiveVerifyTest.kt` (obsolete pre-click live reverify test superseded by one-scan architecture)
  - `Stage2SourceVerificationTest.kt` (obsolete interim source verification with stale gesture fallback checks)
  - `OrderAcceptanceConditionsSimplificationTest.kt` (obsolete report assertion test superseded by two-decision model tests)
  - `UiMinorPolishTest.kt` (obsolete transient string check)
  - `AcceptedOrderGuardStage2Test.kt` (duplicate of `AcceptedOrderGuardTest.kt`; merged unique cases)
- Verification: All verification gates passed: `testDebugUnitTest` (all tests passing), `compileDebugKotlin`, `lintDebug` (0 errors), and `assembleDebug`.

## 2026-09-22 — Full applicability refactor (AUTO RIDE EDIT — PROJECT BRAIN creation session)
- Refactor of the Auto Clicker Edit branch (Path `Auto Ride Edit`). Koop service coordinator (`AutoClickerService.kt` 2952→ 2952 w/ extracted leaves) decomposed into `scanner/`, `accept/`, `cancel/`, `location/`, `diagnostics/`, `petra/`, `jeeny/`, `overlay/` while preserving source-pinned constants (D-SCAN_THROTTLE_MS 2, D-FALLBACK_POLL_DELAY_MS 2), tombstones, cancellation safety. Characterization + wiring test suite added; all gates (compile, unit test, lint 0 errors, assembleDebug) green; STOP + no commit (folder untracked; see PROJECT_BRAIN DEVELOPMENT_RULES + Git skip).
- Record: `FULL_PROJECT_REFACTOR_REPORT.md` (root), `PROJECT_BRAIN/03_PROJECT_HISTORY/PROJECT_HISTORY_REFACTOR.md`.
- Tests (service/): `OrderIdentityAndLocationGateTest.kt`, `CancellationReliabilityWiringTest.kt`, `Stage3SourceWiringTest.kt`, `OrderDiagnosticBridgeTest.kt`, `SubscriptionGatingWiringTest.kt` (Stage 3B), `PostAcceptNavigationWiringTest.kt` (Stage 3F).

## 2026-09-19 — Full project cleanup (pre-refactor hygiene)
- Removed dead code, stale Room entries, old overlay scaffolding, updated lint; all gates green.
- Reports: root `FULL_PROJECT_CLEANUP_REPORT.md`, `docs/reports/FULL_PROJECT_REFACTOR_REPORT.md`?; `docs/reports/CLEANUP_COMPLETION_REPORT.md`, `docs/audits/CLEANUP_DRY_RUN.md`.

## 2026-09-16 — UI polish responsive pass
- Style-only redesign + UI polish (compose redesign screens); tests `ui/AutoRideRedesignTest`; Roborazzi snapshots.
- Reports: root `AUTO_RIDE_STYLE_ONLY_REDESIGN_REPORT.md`, `AUTO_RIDE_UI_POLISH_RESPONSIVE_REPORT.md`, `docs/reports/UI_MINOR_POLISH_REPORT.md`, `docs/reports/AUTO_RIDE_UI_POLISH_REPORT.md`.

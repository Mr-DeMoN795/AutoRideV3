# SCANNER & DETECTION — history

## 2026-09-26 — Current rebuild scanner
- The live route is `AutoClickerService → RebuildAutomationEngine → RebuildProviderScanner → JeenyScanner/PetraScanner`. Old `ScannerCoordinator`, `OrderScanner`, and provider cancellation runners in the September 24 entries below were removed on the rebuild branch.
- Jeeny exact-ID fast path is production-package-specific; its debug simulator uses semantic fallback. Petra has a bounded fast path for its provider package and debug simulator. Event-source first, 2/8/16/32 ms bounded retries, and 100/500 ms recovery are scheduling policies, not measured click latency.
- Session traces show simulator Jeeny REJECT decisions and a separate Jeeny ACCEPT path, but cannot explain an individual decision without parsed-value/reason instrumentation. See current `02_PROJECT_MAP/` files for active symbols.


The detection/scanner subsystem: order-card layout correlation (Jeeny / Petra), event-driven scan pipeline, and the accessibility-root click funnel. See `docs/reports/SCANNER_REFACTOR_R1_INVENTORY.md`, `docs/reports/SCANNER_REFACTOR_R2A_PETRA_REPORT.md`, `docs/reports/SCANNER_REFACTOR_R2B_JEENY_REPORT.md`, `SCANNER_REFACTOR_R2B_JEENY_REPORT.md`.

## 2026-09-24 — Hybrid Event-First Scanner / Multi-Window / Lightweight Evidence

- Goal: combine Friend-1-style simple/event-driven burst scanning with Friend-2-style Accessibility acquisition/click resilience while retaining Auto Ride correlation, conditions, package safety, blocked locations, reject opt-in, Firebase/UI, and confirmation semantics.
- Event source is now actually wired: `EventScanPolicy` routes a usable `event.source` into a partial scan before promoting incomplete/no-order results to a full root.
- Full-root acquisition order: package-matched `rootInActiveWindow` → active/focused matching root from `getWindows()`. Periodic fallback and resume/retry/confirmation paths use the same interactive-window recovery principle where appropriate.
- Added bounded render burst delays `[2, 8, 16, 32] ms`; newer event requests remain coalesced, and the permanent periodic path is recovery rather than the low-latency primary path.
- Periodic recovery now learns foreground support and backs off to 100 ms for a known supported taxi app and 500 ms for unsupported foregrounds. `SCAN_THROTTLE_MS = 2L` and `FALLBACK_POLL_DELAY_MS = 2L` remain verbatim.
- `OrderScanner` now performs one semantic-node tree pass (text/contentDescription/resource ID) and retains distance along with price/ETA. Jeeny narrows likely evidence before card correlation rather than correlating every label node.
- Text-less/resource-ID Accept controls become reachable; Petra can use contentDescription when text is absent. Existing package and card gates remain fail-closed.
- `TaxiClickTargetSafety.resolve` no longer re-walks a full descendant subtree at every ancestor level; only the actual clickable candidate is safety-scanned, then rechecked after refresh at native click.
- Reject reliability: Jeeny's existing scored app-specific fallback remains; Petra/Jeeny validated reject attempts may use a coordinate gesture only after native/clickable-ancestor failure and existing order/package/opt-in re-verification.
- Accept gesture fallback for both providers re-verifies the current provider/order and exact target bounds before dispatch; post-click confirmation remains mandatory.
- No Firebase schema/auth/UI feature changes.
- After the first hybrid implementation, a maintainability pass decomposed the service into focused scanner/root, accept-confirmation, provider-cancellation, and navigation-execution components.
- Tests were updated for bounded burst, event-first recovery, semantic detection, contentDescription, distance, validated reject gesture wiring, and the new ownership boundaries.

## 2026-09-24 — Service Decomposition / Maintainability Pass
- `AutoClickerService.kt` reduced from about 3,613 lines to about 1,936 lines while preserving Android lifecycle, UI/Firebase integration, provider decision semantics, source-pinned pacing constants, and verified click primitives.
- Added `AccessibilityRootResolver` for package root/window acquisition and `ScannerCoordinator` for event routing, coalescing, burst retries, and periodic recovery.
- Added `AcceptConfirmationCoordinator` + `AcceptConfirmationClassifier`; blank Jeeny post-click redraw frames remain fail-closed unless ride-state evidence is visible.
- Added `CancellationCoordinator` as a small facade plus `JeenyCancellationRunner`, `PetraCancellationRunner`, and `JeenyCancelFallbackFinder`.
- Added `PostAcceptNavigationExecutor`; `PostAcceptNavigationScheduler` keeps timer/event lifecycle ownership.
- Rewrote source-wiring tests to follow component ownership instead of removed private methods in the monolithic service.
- Structural sanity pass: balanced Kotlin braces across all modified production/test files and stale-symbol sweep across service tests.

## 2026-09-23 — One-Scan-Per-Attempt Pipeline & Unpause Immediate Resume
- Architecture: Enforced strict `SCAN ONCE → DECIDE → CLICK → CONFIRM`.
- Event/Fallback Convergence: Accessibility events and fallback polling act strictly as triggers (not authoritative scans). Both route through `requestFreshRootScan` and the single-flight gate.
- Single Fresh Root: Exactly ONE full `rootInActiveWindow` is acquired for each action attempt before click. Complete order evidence snapshot is constructed from this root.
- Decoupled Decisions: Accept target missing no longer suppresses REJECT decisions. Evaluators can decide REJECT and act on the safe Reject target even when the Accept node is absent.
- Removed Secondary Rescans: Eliminated all secondary pre-click re-verifications (`liveRoot`) and gesture fallbacks. Replaced with lightweight candidate node validation (`refresh()`, bounds, visibility).
- Post-Click Confirmation: Preserved intact with isolated fresh post-click root acquisitions.
- Immediate Resume: Pressing "إكمال" on the ALL_SUPPORTED dialog clears pause state, dismisses the overlay popup, and initiates an immediate scan pass.

## 2026-09-15 — Scanner refactor R2B (Jeeny) — event-poll
- Jeeny detector: replace screenSource/windowSource parsing with **correlated order-card layout** (card nodes → accept region), keyed bounds, classifier-gated. Removed reliance on stale event windows; scan driven by events with a 2 ms fallback poll and 2 ms scan throttle.
- Files: `scanner/jeeny/JeenyDetector.kt` (correlated accept), `scanner/OrderCardCorrelation.kt`, `scanner/OrderScanner.kt`, `scanner/JeenyOrderScanner.kt`, scan wiring in `service/AutoClickerService.kt`.
- Reports: `docs/reports/SCANNER_REFACTOR_R2B_JEENY_REPORT.md`, tests `service/OrderScannerTest.kt`, `service/scanner/jeeny/JeenyDetectorTest.kt`.

## 2026-09-14 → 2026-09-15 — Scanner refactor R2A (Petra)
- Petra detection moved to correlation-based detection; detector narrowly verifies `.petra` package + card layout, and (map/nav after accept) uses the correlated control.
- Petra was refactored to relax blank/unknown handling and re-correlate on state change (Stage 2-b `RideHold` rework era).
- Files: `scanner/petra/PetraDetector.kt`, `PetraOrderScanner.kt`, `PetraOrderCardSource.kt`, `scanner/petra/*`.
- Report: `docs/reports/SCANNER_REFACTOR_R2A_PETRA_REPORT.md`, tests `PetraDetectorTest.kt`, `PetraOrderScannerTest.kt`.

## 2026-09-08 — Scanner round 1 — inventory + correlation
- R1 inventory of the scanner surface, moved scanner entry points into `service/scanner`; event-driven detection kept.
- Report: `docs/reports/SCANNER_REFACTOR_R1_INVENTORY.md`, tests `OrderScannerTest.kt`, `JeenyDetectorTest.kt`.

## Earlier — original single-service scanner
- Legacy `AutoClickerService` wrote card handling inline with Jeeny ("jekeny") + Petra glass scanning. Nothing of the image/OCR-rescan layer remains from the initial prototype aside from the accessibility-root scan architecture.

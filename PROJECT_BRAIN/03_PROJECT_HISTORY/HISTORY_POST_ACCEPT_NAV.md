# POST-ACCEPT NAVIGATION — history

## 2026-09-26 — Current post-action ownership
- `PostAcceptFlowController`, `PostAcceptNavigation.kt`, `PostAcceptNavigationExecutor.kt`, `PostAcceptNavigationPrefs.kt`, `ActiveOrderPauseController.kt`, and `AllSupportedActiveOrderPause.kt` are present on the rebuild branch. `AutoClickerService` retains lifecycle/UI integration; `RebuildAcceptExecutor` hands confirmed action handling through service callbacks.
- Earlier behavior described below belongs to the pre-rebuild implementation. Re-check source and device behavior before assuming a historical delay, confirmation window, or navigation result still applies. Simulator traces do not prove navigation success.


Auto-open navigation after accepting an order (Jeeny + Petra). User-toggleable; 2 s delay / 5 s timeout / 5 s nav timeout. Canonical: root `POST_ACCEPT_NAVIGATION_*_REPORT.md`, `docs/reports/POST_ACCEPT_NAVIGATION_*`.

## 2026-09-23 — Post-accept navigation cancel resilience & ALL_SUPPORTED pause routing
- In `ALL_SUPPORTED` mode, when post-accept navigation is cancelled because the foreground package switches (e.g. navigation map takes the window) or when navigation request scheduling is rejected/duplicate, `enterActiveOrderPause(provider)` is immediately invoked so the active order pause state is not lost.
- `reconcileActiveOrderPauseUi` was updated to read dynamic preferences via `TaxiAppPrefs.read(this)` to ensure the active order pause popup is displayed and the floating bubble is hidden.

## 2026-09-13 — Post-accept navigation: 2-second delay
- After accepting, navigation opens after a fixed 2 s delay (configurable user toggle); bounded by a 5 s readiness timeout; nav must be verified by `PostAcceptNavigationTargetFinder` before any auto-open (no blind opens).
- Reports: root `POST_ACCEPT_NAVIGATION_2_SECOND_DELAY_REPORT.md`, `POST_ACCEPT_NAVIGATION_IMPLEMENTATION_REPORT.md`, `docs/reports/POST_ACCEPT_NAVIGATION_INSTANT_DETECTION_REPORT.md`, `POST_ACCEPT_NAVIGATION_USER_TOGGLE_REPORT.md`.
- Wiring: `PostAcceptNavigationScheduler` (service/: 2 s delay + 5 s timeout), `PostAcceptNavigationTargetFinder`, `PostAcceptNavigationUserToggle`; tests `PostAcceptNavigationSchedulerTest`, `TargetFinder` tests.

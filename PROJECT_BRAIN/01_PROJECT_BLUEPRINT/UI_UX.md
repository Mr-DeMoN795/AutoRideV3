# UI / UX — current review branch

## Screens and controls
- `MainActivity.kt` hosts account and dashboard state. `ui/AuthScreen.kt` contains auth screens; `ui/AutoRideRedesign.kt` contains the Main, Options, and Profile Compose surfaces. Theme files live under `ui/theme/`.
- Main shows three provider selections (Jeeny, Petra Ride, ALL_SUPPORTED), order conditions, blocked locations, and the sound/reject/map options. Options shows Permissions and App Update; language choice sits in the header. Profile retains account/subscription information.
- `overlay/OverlayController.kt` owns the floating control and warning surfaces. `bubble/BubbleStateMonitor.kt` and `BubbleHealth.kt` observe bubble health. `ActiveOrderPauseController.kt`/`AllSupportedActiveOrderPause.kt` handle pause integration.
- `DisabledActivity.kt` and `TamperedActivity.kt` are separate security end-state screens.

## Current boundaries
- UI starts/stops the service; `AutoClickerService` performs lifecycle/eligibility checks and delegates scan events to `RebuildAutomationEngine`.
- Device/subscription, kill-switch, and permission gates remain before the running state. The UI does not write `diagnosticSessions` directly.
- Billing plans and Play Billing UI are absent on this rebuild branch. CliQ/WhatsApp and trial/subscription state remain.
- The UI style is Material3/Compose, with relevant `ui/*Test.kt` and Roborazzi coverage. Do not assume the old Navigation Compose dependency: inspect `MainActivity.kt` and `app/build.gradle.kts` for actual routing.

## Test visibility
The Jeeny simulator is a separate overlay app with a 10-second timeout; the Petra simulator is a separate Compose app with 45 seconds. Their counters should not be treated as equivalent UI signals for the main app. Current Firestore traces report bounded action tokens, not raw screen content or measured response time.

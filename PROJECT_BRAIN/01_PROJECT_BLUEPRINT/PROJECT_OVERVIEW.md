# PROJECT OVERVIEW — Auto Ride Edit

Current source: `Mr-DeMoN795/AutoRideEdit` branch `autoride-petra-reject-scope` (review branch for `autoride-core-rebuild`). Android application ID `com.aistudio.autoclicker.arclick`; source namespace `com.example`. Version `2.0`, code `4` at the reviewed head.

## Current app
The Android app has Main, Options, Profile, and Auth screens, a foreground AccessibilityService, and an overlay control. It observes selected supported app screens, builds provider-specific order snapshots, evaluates user price/ETA and blocked-location settings, and records bounded diagnostic sessions. The active path is `AutoClickerService → RebuildAutomationEngine → RebuildProviderScanner → JeenyScanner/PetraScanner`; the old ScannerCoordinator pipeline is removed.

The app keeps Firebase Auth and Firestore, trial/subscription/device checks, kill switch, CliQ/WhatsApp, and post-action UI. The rebuild removed Room, Play Billing, Crashlytics, Analytics, and Firebase Functions. Release minification and resource shrinking are enabled.

## Status and limits (2026-09-26)
- Both provider paths are wired; Petra and Jeeny have separate bounded fast paths and semantic fallbacks.
- The diagnostic close document now appeared correctly in user testing after the user changed deployed Firestore rules. The repository's `firestore.rules` has not yet been synchronized with that deployed change.
- A simulator session retained five Jeeny REJECT traces and Petra mixed ACCEPT/REJECT traces. Another session retained two Jeeny ACCEPT traces. These traces cannot identify the exact price, ETA, or reason behind each decision.
- Trace `deltaMs` values use a synthetic counter; they are not accept-speed measurements. End-to-end timing and device behavior remain unverified.
- The Jeeny tester is a separate `AutoRide-Test` repository; the Petra tester was supplied as a separate archive. Neither is part of the main app repository.

Source code and deployed state take precedence over this summary. See `../02_PROJECT_MAP/PROJECT_MAP.md` and dated history.

# SUBSCRIPTION, BILLING & ACCOUNT — history

## 2026-09-26 — Current account/subscription stack
- Firebase Auth, Firestore, trial/subscription state, device registration/security, and the remote kill switch remain in the rebuilt app. CliQ/WhatsApp remain payment/contact surfaces.
- Google Play Billing, `BillingManager`, purchase-verification Cloud Functions, Analytics, and Crashlytics were removed from the active app. Entries below describe older versions, not current dependencies.
- `app/google-services.json` is required for a real local build but is intentionally not tracked in GitHub. The user added their own local configuration; CI can compile using a placeholder without proving live backend connectivity.


Play Billing subscription + Cloud Function purchase verification, device registration (deviceId guard), subscription state resolver, public account identity, remote kill switch, diagnostics (Firestore session writer = `DiagnosticReporter`), tamper (fail-closed), body/device registry (registered_devices / user_devices).

## 2026-09-22 — Full project refactor / Stage 3 (see 03_PROJECT_HISTORY/PROJECT_HISTORY_REFACTOR.md)
- Coordinator + detectors + acceptance conditions decomposed; 12-wiring-test regression suite; source-pinned constants kept verbatim (SCAN_THROTTLE_MS etc.); `FULL_PROJECT_REFACTOR_REPORT.md`; tests `OrderIdentityAndLocationGateTest.kt` (12 tests), `CancellationReliabilityWiringTest`, `Stage3SourceWiringTest`, `OrderDiagnosticBridgeTest`, `AcceptedOrderCorrelation...`.

## 2026-09-11 — Subscription + account + public id
- Public account ID (restored 2026-09-11 PRE_UI_ACCOUNT_ID_RECOVERY_REPORT), device/phone auth; subscription + device registry fail-closed.
- Reports: `PHONE_DEVICE_AUTH_PRODUCTION_COMPATIBILITY_AUDIT.md`, `PHONE_DEVICE_AUTH_ROLLBACK_REPORT.md`, `PRE_UI_ACCOUNT_ID_RECOVERY_REPORT.md`, `PUBLIC_ACCOUNT_ID_RESTORATION_REPORT.md`, `PUBLIC_ACCOUNT_ID_IMPLEMENTATION_REPORT.md`, `DEVICE_SESSION_STATE_ENUM_REPORT.md`, `BILLING_SETUP.md`.

## 2026-09-10 — Remote kill switch + tamper
- Remote kill switch (Firestore realtime + one-shot), tamper detection + tamper-disabled activity, signature/tamper checks fail-closed.
- Reports: `REMOTE_KILL_SWITCH_IMPLEMENTATION_REPORT.md`, `docs/reports/REMOTE_KILL_SWITCH_AUDIT.md`? (see root), `TAMPER_DETECTION_REPORT.md`, `docs/reports/DEVICE_SESSION_STATE_ENUM_REPORT.md`.

## 2026-09-08 — Diagnostics + subscription gating
- Diagnostics (Firestore writer = `DiagnosticReporter` only), session open/close/end; subscription resolver + billing gate wiring.
- Reports: `DIAGNOSTIC_DIAGNOSTIC_SESSION_CLOSE_FIX_REPORT.md`, `DIAGNOSTIC_SESSION_CLOSE_AUDIT.md`.

## 2026-09-05 — Original release (billing + auth minimum)
- Play Billing subscribe / verifyPurchase Cloud Function; email+password device auth; public account id. `versionCode 3` / versionName "1.7".

# DIAGNOSTICS & DEVICE SECURITY — history

## 2026-09-26 — Session close and trace interpretation
- The user's initially OPEN document exposed a mismatch: tracked `firestore.rules` disallows changing `automationRunning` on update and omits it from affected keys, while `DiagnosticReporter.endAutomationRun` writes false. After the user changed deployed rules, a later session closed normally with codes and traces. Do not assume the tracked rule file was changed; it remains stale at this documentation commit.
- `DiagnosticReporter` clears its local pending-open state before asynchronous close write success; failure/restart retry needs review. The current document holds at most ten finished traces, and the trace clock is a synthetic sequence counter, not actual elapsed time. No raw price/ETA/decision reason can be inferred from trace tokens alone.


Overlay/bubble, blocked-location warnings, tamper/tamper-screen, kill switch, device registry; diagnostics writes (single writer), signatures/tamper detection.

## 2026-09-22 — (see 03_PROJECT_HISTORY/PROJECT_HISTORY_REFACTOR.md)
- Stage 3 decomposition kept diagnostics single-writer invariant; `DiagnosticReporter` remains the only Firestore writer of `diagnosticSessions`; `OrderDiagnosticBridge` + `DiagnosticOrderTrace` local-only (wiring tests `OrderDiagnosticBridgeTest`, `Stage3SourceWiringTest`).

## 2026-09-15+ — Bubble + overlay
- OverlayController (bubble RUN/STOP surface), BlockedOrderWarnTracker (one-warn-per-order), TamperActivity + tamper kill → `TamperedActivity`/`DisabledActivity`.
- Reports: root `*_REPORT.md` set; `BUBBLE_WATCHDOG_*`?; `TAMPER_DETECTION_*`? (see 02_PROJECT_MAP/DEPENDENCY_MAP.md for the full Firestore/paths list).

## 2026-09-10 — Tamper + kill switch audit
- Tamper detection + remote kill switch + signature helper; tampered → TamperedActivity; kill switch → DisabledActivity. Fail-closed by design.
- Reports: `TAMPER_DETECTION_IMPLEMENTATION_REPORT.md`?; see `docs/reports/` + root `*_REPORT.md`.

## 2026-09-05 — Original release
- Tamper/signature/tamper checks present from first release (release build minifies via SignatureHelper/device-id guards).

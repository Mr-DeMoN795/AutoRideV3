# PROJECT HISTORY

## 2026-09-26 — Review branch documentation and simulator/diagnostic observations
- Active review head before this documentation commit: `b741bfb948c0d255e06e956f2c34c2f5a2ad4380` on `autoride-petra-reject-scope`. RebuildAutomationEngine is the live path; provider adapters are split; Room, Play Billing, Crashlytics, Analytics, and Functions are removed. Previous PROJECT_BRAIN maps were not updated alongside those code changes; this commit refreshes current-state documentation without rewriting historical entries.
- User observed an OPEN diagnostic document before changing deployed Firestore rules. The supplied rules and tracked `firestore.rules` forbid `automationRunning: true → false` on close. After the user changed deployed rules, a session closed with `NORMAL_USER_STOP`, `runs=1`, `stops=1`, codes, and ten retained traces. The repository rule file remains stale and still needs synchronization before deployment from source.
- In a debug simulator run, retained traces included five Jeeny REJECT actions and mixed Petra ACCEPT/REJECT actions. A separate Jeeny session had two ACCEPT traces. The traces do not include parsed price/ETA or decision reasons; no end-to-end timing is proven. `DiagnosticOrderTrace` uses a synthetic counter, so its `deltaMs=0` is not a speed measurement.
- The separate Jeeny tester (`Mr-DeMoN795/AutoRide-Test`) generates random fare/ETA, uses a 10-second overlay timeout, and increments Declined on timeout. The supplied Petra tester archive uses fixed/custom examples in a Compose screen with a 45-second timeout. These are different test conditions and do not isolate a provider bug.
- Status: documentation updated; no production code/rules deployed by this documentation commit. Further controlled testing and tracked-rule/retry reconciliation remain open.


Real, dated work record for `Auto Ride Edit` — auto-accept accessibility tool for ride apps (Jeeny/Petra).
**Git is the source of truth for commits.** This file is a human/agent-readable ledger of *work events*, the reasons behind them, and the canonical report each links to. Never rewrite history here to match new claims. When in doubt, verify against code and the git repo (wheel current root: parent `D:\Work\Auto Ride`, remote `AutoRide.git`, branch `master`, one commit `3f0ad51`).

**Conventions:** newest on top. `[report: path]` = canon full detail. `[wiring-test]` = the test that pins a behavior (see 02_PROJECT_MAP/FILE_INDEX.md). `[status]` states whether the change shipped or was reverted. Dates are event-dates, inferred from the report files' git/working-tree state where not stamped.

---

## 2026-09-23 — Real-device fixes: Jeeny accept confirmation in-ride recognition, ETA formats (6.53, 2.35, 1:51), and active-order pause popup top-center repositioning
- **Event:** Addressed remaining real-device issues on Jeeny accept confirmation, unrecognized ETA formats, and active-order pause popup placement.
- **Root causes & fixes:**
  1. **Jeeny Accept confirmation (`AMBIGUOUS` / `WRONG_PACKAGE`):** On real Jeeny devices, post-click transitions disable the accept candidate (`isEnabled = false`) while transitioning to in-ride status where destination/rider controls appear. In `AutoClickerService.confirmJeenyAccept`, `confirmAccept` now requires `it.isEnabled && it.isVisibleToUser`, allowing the disappearance of actionable accept targets to trigger `CONFIRMED_GONE`. Expanded `TaxiClickTargetSafety.hasRideStateEvidence` with complete in-ride vocabulary ("العميل", "الراكب", "في الطريق", "إلى العميل", "موقع الركوب", "مكان الركوب", "نقطة الالتقاء", "موقع النزول", "مكان النزول", "الذهاب إلى", "اتصال", "اتصل", "محادثة", "رسالة", "تواصل", "إلغاء الرحلة", "إلغاء الطلب", "طلب قيد التنفيذ", "رحلة جارية", "طلب جاري", "رحلة نشطة", "تم قبول الطلب", "تم القبول", "جاري التنفيذ", "رمز الأمان", "رمز التحقق", "عرض على الخريطة", "فتح الخريطة", "خريطة", "client", "rider", "passenger", "call", "chat", "message", "contact", "on the way", "to pickup", "trip details", "active ride", "active trip", "accepted") so lingering fare/evidence frames safely classify as `CONFIRMED_GONE`.
  2. **ETA format support (6.53, 2.35, 1:51):** Created `com.example.scanner.EtaParser` supporting colon format `M:SS` (e.g. `1:51` → 1m 51s) and dot format `M.SS` (e.g. `6.53` → 6m 53s, `2.35` → 2m 35s) strictly within confirmed ETA context (`ride_offer_eta` resource ID, time unit keywords, or associated time unit nodes). For integer condition evaluations (`detectedTime`), the minute component is used (rounded down to minutes: 6m, 2m, 1m) preserving full backward compatibility with existing tests; fractional decimal minutes are preserved for Petra (`detectedTimeMinutes`). Fare extraction is strictly protected: non-ETA dot values with currency context remain fares, and colon formats are excluded from the price fallback pass. Added `findAssociatedEta` in `JeenyDetector` to associate separate minute keyword nodes with adjacent number candidates.
  3. **ALL_SUPPORTED Active-Order Pause Popup positioning:** Updated `OverlayController.showActiveOrderPause` layout parameters to `Gravity.TOP or Gravity.CENTER_HORIZONTAL` with `y = dp(48f)`. The popup now appears centered at the top of the screen with a 48dp system bar margin, non-blocking, touchable, and clearly visible.
- **Gates:**
  - `gradle :app:testDebugUnitTest` SUCCESS (all 1272 tests passed)
  - `gradle :app:compileDebugKotlin` SUCCESS
  - `gradle :app:lintDebug` SUCCESS (0 errors)
  - `gradle :app:assembleDebug` SUCCESS
- **Status:** IMPLEMENTED and VERIFIED.

## 2026-09-23 — Firebase Android configuration & google-services.json verification & preservation
- **Event:** Verified and confirmed preservation of the existing Firebase Android configuration for Auto Ride.
- **Verification points:**
  1. `app/google-services.json` is present and verified for package/applicationId `com.aistudio.autoclicker.arclick`.
  2. Points to project `tclickx-1143e` matching `.firebaserc` default project.
  3. Google Services Gradle plugin (`libs.plugins.google.services`) and Firebase Crashlytics plugin (`libs.plugins.google.firebase.crashlytics`) fully preserved and applied in `build.gradle.kts` and `app/build.gradle.kts`.
  4. Firebase dependencies (Auth, Firestore, Functions, Analytics, Crashlytics via Firebase BOM 34.15.0) fully preserved and not made optional or conditional.
  5. Mandatory rule set: `app/google-services.json` must NOT be deleted or omitted in future edits.
- **Gates:**
  - `gradle :app:compileDebugKotlin` SUCCESS
  - `gradle :app:testDebugUnitTest` SUCCESS
  - `gradle :app:lintDebug` SUCCESS (0 errors)
  - `gradle :app:assembleDebug` SUCCESS
- **Status:** PRESERVED and VERIFIED.

## 2026-09-23 — Accept pipeline real-device fixes: Jeeny both-absent classification, Petra streak timing, sound lookup, and ALL_SUPPORTED pause resilience
- **Event:** Addressed real-device failure traces where Jeeny accepts remained `AMBIGUOUS`, Petra confirmed-gone was dropped as `ACCEPT_UNCONFIRMED`, Sound on Acceptance failed to play, and `ALL_SUPPORTED` active-order pause popup did not show.
- **Root causes & fixes:**
  1. **Jeeny Accept confirmation (`AMBIGUOUS`):** The previous both-absent frame check required in-ride controls to be visible on that exact frame, causing mid-transition/dismissed cards to classify as `AMBIGUOUS`. Restored pure `CONFIRMED_GONE` for both-absent (`confirmAccept == null && !confirmHasEvidence`) and expanded `TaxiClickTargetSafety.hasRideStateEvidence` with in-ride and navigation vocabulary ("انتقال", "التوجه", "الاتجاهات", "موقع العميل", "تفاصيل الرحلة", "directions", "heading", "pickup") to rescue lingering-fare frames.
  2. **Petra confirmation (`CONFIRMED_GONE` drop):** With a 150 ms observation interval, when a first `CONFIRMED_GONE` was observed near deadline expiration, the loop broke out before evaluating the second mandatory consecutive observation, timing out as unconfirmed. Updated the polling loop to accelerate cadence to 50 ms while `stableConfirmations > 0`, ensuring completion of the confirmation streak before timeout; also added ride-state evidence safety checks to `confirmPetraAccept`.
  3. **Sound on Acceptance reliability:** Fixed resource resolution in `SoundHelper.kt` to directly resolve `com.example.R.raw.accept_sound` with dynamic identifier fallback, ensuring reliable audio playback upon genuine `ACCEPT_CONFIRMED`.
  4. **ALL_SUPPORTED Active-Order Pause:** Updated `cancelPendingPostAcceptNavigation` so that cancellations due to foreground package transitions (e.g. navigation app taking focus) or map transitions route to `enterActiveOrderPause(provider)`. Added fallbacks in `finishAcceptAction` for rejected or duplicate navigation requests in `ALL_SUPPORTED` mode, and updated `reconcileActiveOrderPauseUi` to check `TaxiAppPrefs.read(this)` dynamically so the pause popup is shown and bubble hidden.
- **Gates:** `compile_applet` SUCCESS · `:app:testDebugUnitTest` SUCCESS (full test suite passed).
- **Status:** IMPLEMENTED and VERIFIED.

## 2026-09-23 — Accept-confirmation bounded window + stability + ride-state rescue (Jeeny real-device fix)
- **Event:** Real Jeeny device: `ACCEPT_CONFIRMED=0` / `ACCEPT_UNCONFIRMED=8` (every attempt `ACTION_CLICK=OK` then `CONFIRMATION NOT_CONFIRMED`). The 300 ms single-fresh-root confirmation was redesigned into a **1_500 ms bounded polling window (150 ms interval, FRESH `rootInActiveWindow` per observation)** inside `finishAcceptAction` with a deadline, `CONTEXT_STALE` abort, and last-observation tokens (`NO_ROOT`/`WRONG_PACKAGE`/`SAME_ORDER_VISIBLE`/`AMBIGUOUS`).
- **Why:** the post-accept teardown on real Jeeny exceeds 300 ms; a lone snapshot mid-transition reads SAME_ORDER/AMBIGUOUS and instantly finished UNCONFIRMED with no second chance inside one bounded attempt.
- **Review-driven hardening (converging HIGH from this session's code + security reviews):** the original Jeeny ride-state rescue was **unreachable dead code** — `AcceptanceConfirmationPolicy.classify` already returns `CONFIRMED_GONE` for both-absent, so `AMBIGUOUS && confirmAccept==null && !confirmHasEvidence` can never occur — and a single both-absent frame could instantly mark-handled + sound + navigate with no vocabulary gate. Fix: the rescue is now a reachable `when`, gated on `TaxiClickTargetSafety.hasRideStateEvidence` over package+visibility-filtered nodes (applies to both-absent and fare-lingering, Jeeny only); **`CONFIRMED_GONE` requires two consecutive observations** (`ACCEPT_CONFIRMATION_STABLE_REQUIRED = 2`; `NO_ROOT`/`WRONG_PACKAGE`/any non-GONE resets the streak); confirmed side effects wrapped in a defensive try/catch; `lastObservation="CONFIRMED_GONE"` recorded on the lone vote.
- **Also:** zero-stage accept traces eliminated (trace begins at the ACCEPT decision; every pre-click abort stages `TARGET_SAFETY FAIL`; `!clicked || !isBusy` stages `ACTION_CLICK FAIL`); mark-handled-on-exhaustion removed (observer-only; ~1.5 s/attempt self-pacing replaces suppression); clickable-parent target acquisition pinned behaviorally (Robolectric, non-clickable text child → safe clickable parent).
- **Tests:** new `AcceptanceConfirmationPolicyTest`, `AcceptConfirmationWindowWiringTest` (9, incl. stability arithmetic, transition resets, rescue reachability ordering), `AcceptReviewHardeningWiringTest`, `AcceptConfirmationWiringTest`, `AcceptSoundLifecycleWiringTest`, `TaxiClickTargetClickableParentTest`, `RejectZeroStageWiringTest`; existing accept/post-accept wiring + Stage-3 root-count (18) pins re-pinned.
- **Gates:** `testDebugUnitTest` SUCCESS (full suite) · `compileDebugKotlin` SUCCESS · `lintDebug` 0 errors · `assembleDebug` SUCCESS. Post-fix reviews: code **RESOLVED** (one MED closed), security **LOW / acceptable**.
- **Report:** `docs/reports/ACCEPT_CONFIRMATION_AND_POST_ACCEPT_FIX_REPORT.md` (supersedes the 300 ms iteration in `docs/reports/ORDER_EXECUTION_RELIABILITY_FIX_REPORT.md` for this scope).
- **Status:** STOP (feature-goal met); NOT committed/pushed (user not requested; uncommitted on top of `d25d049`).

## 2026-09-23 — Order execution reliability: ACCEPT confirmation gate + accept sound for REAL accepts
- **Event:** Fixed the accept path concluding ACCEPT_CONFIRMED from click-success alone. `finishAcceptAction` now holds the action lock through a 300 ms post-click window, re-reads one fresh provider root, and classifies via new pure `AcceptanceConfirmationPolicy` (mirror of `CancellationConfirmationPolicy`). Only confirmed accepts (offer gone or replaced on a package-matched root) mark the order handled, play the ~2 s acceptance sound exactly once, complete Jeeny latency, and arm post-accept navigation.
- **Why:** click-dispatch alone is not proof of acceptance — the same order could still be visible, yet the code sounded/navigated/marked-handled. "Sound on Acceptance" only earned for REAL accepts.
- **Hardening (review findings applied):** missing/foreign root ⇒ AMBIGUOUS (never GONE); per-fingerprint retry budget `MAX_ACCEPT_CONFIRM_ATTEMPTS = 2` prevents a ~3 Hz click loop on ineffective accepts; `CONTEXT_STALE` version gate blocks post-stop sound/mark/nav; Jeeny confirm fingerprint reuses stable price/time; `EXCEPTION` trace on detector failure. Zero-stage reject wiring (Petra P1–P3, Jeeny J1–J6) added as diagnostics only.
- **Tests:** +27 new (policy, wiring, sound-lifecycle, reject zero-stage, review-hardening); 6 pre-existing wiring tests re-pinned to the new structure (guard token `if (confirmation.confirmed)`, root count 17→18, labeled receiver).
- **Gates:** `compileDebugKotlin` SUCCESS · `testDebugUnitTest` **1242 tests, 0 failures** · `lintDebug` 0 errors · `assembleDebug` SUCCESS.
- **Reviews:** code APPROVE (after REQUEST_CHANGES→hardening); security PASS (M1/M2 fixed).
- **Report:** `docs/reports/ORDER_EXECUTION_RELIABILITY_FIX_REPORT.md`
- **Status:** STOP (feature-goal met); NOT committed/pushed (user not requested; uncommitted on top of `d25d049`).

## 2026-09-22 — Full project refactor (large-arrow edit session)
- **Event:** Decomposed the two monolith files (`AutoClickerService.kt`, `MainActivity.kt`) into feature packages and pinned the many internal invariants (order correlation, scanning pipeline, cancellation tombstones, diagnostics bridge, subscription gate) with wiring/regression tests. Stage 3 rotated out legacy Room/legacy config; `StartupStateResolutionTest` → `Stage3SourceWiringTest`. Rewrote UI: old dashboard → new AutoRide Compose surfaces (see `FULL_PROJECT_REFACTOR_REPORT.md`).
- **Why:** long-running dev-only monolith was unmaintainable and untestable; each subsystem had grown a fragile dependence on the giant files.
- **Outcome:** buildable at the end of each stage (compile + unit tests): `:app:assembleDebug`, `:app:testDebugUnitTest`, `:app:lintDebug` green; STOP called, not committed; untracked.
- **Tests added:** `service/Stage3SourceWiringTest.kt` (:265), `service/CancellationReliabilityWiringTest.kt` (2), `service/OrderIdentityAndLocationGateTest.kt` (:116, 12 tests), `service/OrderIdentityAndLocationGateTest.kt`; `service/OrderDiagnosticBridgeTest.kt`, `service/DiagnosticSessionCloseRegressionTest.kt`.
- **New files (from stage structure):** `service/orderidentity/OrderIdentity.kt` (93), `service/orderidentity/OrderLocationTexts.kt` (76), `service/blockedlocation/BlockedLocationGate.kt` (37), `service/statistics/SystemProcessStats.kt` (21). Plus `PROJECT_BRAIN/` layer.
- **Report:** `FULL_PROJECT_REFACTOR_REPORT.md`
- **Status:** STOP (feature-goal met); NOT committed/pushed (user not requested; untracked).

## 2026-09-22 — Working-session tidying (pre-refactor)
- Fixed diagnostics session-close wiring so a closed session is not left in a half-closed ring; added tombstone/cancellation safety report.
- Report: `docs/reports/DIAGNOSTIC_SESSION_CLOSE_FIX_REPORT.md` (see also `docs/reports/DIAGNOSTIC_SESSION_CLOSE_AUDIT.md`).

## 2026-09-19 — Full project cleanup (pre-refactor build/CI hygiene)
- Removed stale/backup junk from repo (build artifacts, leftover branches), pinned versions, fixed `.env`/secrets wiring; all gates green at end of stage.
- Reports: `FULL_PROJECT_CLEANUP_REPORT.md`, `docs/audits/CLEANUP_DRY_RUN.md`.

## 2026-09-17 — UI polish responsive pass + style-only redesign
- Responsive/polish pass + style-only redesign of the Compose dashboard (fixed overflow at common widths, tightened densities). Snapshot redeployed; separate style-only variant of the redesign kept.
- Reports: `docs/reports/UI_MINOR_POLISH_REPORT.md`, `AUTO_RIDE_UI_POLISH_RESPONSIVE_REPORT.md`, `AUTO_RIDE_STYLE_ONLY_REDESIGN_REPORT.md`, `UI_MINOR_POLISH_REPORT.md`.
- Gates: `lintDebug` 0 errors; `testDebugUnitTest` green.

## 2026-09-16 — Subscription + billing hardening; device/phone auth; public account id
- Billing: added `BillingManager`, `SubscriptionStateResolver`, plans dialog; KillSwitch / kill-switch UI; device+subscription fail-closed.
- Device/auth: phone/email sign-in for device registry + public account id; rollback of phone-device auth for production compatibility (kept email+password/auth, kept public account id).
- Reports: `PUBLIC_ACCOUNT_ID_IMPLEMENTATION_REPORT.md`, `PRE_UI_ACCOUNT_ID_RECOVERY_REPORT.md`, `PUBLIC_ACCOUNT_ID_RESTORATION_REPORT.md`, `PHONE_DEVICE_AUTH_PRODUCTION_COMPATIBILITY_AUDIT.md`, `PHONE_DEVICE_AUTH_ROLLBACK_REPORT.md`, `BILLING_SETUP.md`.
- Status: kept; later refinement. See `docs/audits/STAGE4_SUBSCRIPTION_ACCOUNT_AUDIT.md`.

## 2026-09-15 — Post-accept navigation (2s delay / 5s timeout)
- After accepting an order, optionally auto-open the navigation/map after 2 s (user-toggle). Navigation candidates bounded by region; no blind clicks.
- Reports: `POST_ACCEPT_NAVIGATION_IMPLEMENTATION_REPORT.md`, `POST_ACCEPT_NAVIGATION_2_SECOND_DELAY_REPORT.md`, `POST_ACCEPT_NAVIGATION_INSTANT_DETECTION_REPORT.md`, `POST_ACCEPT_NAVIGATION_USER_TOGGLE_REPORT.md`, `POST_ACCEPT_NAVIGATION_IMPLEMENTATION_REPORT.md`.
- Wiring: `service/PostAcceptNavigation*.kt`; tests `PostAcceptNavigation*Test`.

## 2026-09-23 — ETA full-duration decision, Jeeny ride-state scoping, safe top popup insets
- ETA Decision: Replaced integer minute flooring with full parsed duration (`detectedTimeSeconds`) in `AcceptanceConditions.matches`, `OrderScanner`, and `JeenyDetector`. Preserved currency context protection (`6.53 SAR`, `4.72 د.أ` cannot parse as ETA; invalid seconds `3.99`, `4:88` rejected).
- Jeeny Confirmation Safety: Verified `WRONG_PACKAGE` never confirms acceptance. Scoped `hasRideStateEvidence` strictly to unambiguous ride progression keywords, keeping generic terms ("client", "rider", "call", "chat", "message", "contact") as forbidden targets without triggering ride state confirmation.
- Safe Top Popup Inset: Updated ALL_SUPPORTED active order pause overlay to dynamically respect top system insets (status bar / display cutout / window insets) + 16dp visual margin at TOP CENTER.
- Test Coverage: Added comprehensive 20-case test suite in `AcceptanceConditionsEtaDurationTest.kt`. All 20 tests pass.

## 2026-09-14 — Non-matching order cancellation + reliability
- Cancellations for orders that don't match acceptance conditions (tombstones so just-cancelled not accepted again); matched-order cancellation reliability, cancellation reliability wiring.
- Reports: `NON_MATCHING_ORDER_CANCELLATION_FIX_REPORT.md`, `PULLED_ORDER_CANCELLATION_FIX_REPORT.md`?, `ORDER_ACCEPTANCE_CONDITIONS_CORRECTION_REPORT.md`, `CANCELLATION_RELIABILITY_*`.
- Wiring/tests: `service/CancellationReliabilityWiringTest`, `CancellationTombstonesTest`, `OrderCancellationTombstonesTest`.

## 2026-09-13 — Order acceptance conditions + Jeeny/Petra correct gating
- Acceptance conditions (price/ETA) + decision states; Jeeny ("Jeeny") and Petra ("Petra") detections separate; blocked-locations gate; order card correlation safety.
- Reports: `ORDER_ACCEPTANCE_CONDITIONS_SIMPLIFICATION_REPORT.md`, `SCANNER_REFACTOR_R2A_PETRA_REPORT.md`, `SCANNER_REFACTOR_R2B_JEENY_REPORT.md`, `STAGE3B_JEENY_LIVE_VERIFY_REPORT.md`.

## 2026-09-12 — Scanner refactor (event-poll)
- Scanner decoupled from event stream → event-driven with scan-throttle + fallback poll (SCAN_THROTTLE_MS=2, FALLBACK_POLL_DELAY_MS=2).
- Reports: `SCANNER_REFACTOR_R1_INVENTORY.md`, `docs/reports/SCANNER_REFACTOR_R2A_PETRA_REPORT.md`, `SCANNER_REFACTOR_R2B_JEENY_REPORT.md`, `PETRA_AUTO_OPEN_*`.

## 2026-09-11 — Petra (Petra app) acceptance + Jeeny safety
- Petra accept/reject/cancel detector, Jeeny acceptance conditions, blocked widget gate, PENDING diagnostics path.
- Reports: `PETRA_AUTO_OPEN_NAVIGATION_FIX_REPORT.md`, `JEENY_NON_MATCHING_REJECT_FIX_REPORT.md`, `PETRA_AUTO_OPEN_MAP_FIX_REPORT.md`, `OrderDiagnosticBridge`.

## 2026-09-10 — Post-accept & cancel audits
- Non-matching order cancellation audit, post-accept navigation fix, diagnostic owner UID.
- Reports: `NON_MATCHING_ORDER_CANCELLATION_AUDIT.md`, `REMOTE_DIAGNOSTIC_RECORDER_V2_REPORT.md`, `DIAGNOSTIC_OWNER_UID_IMPLEMENTATION_REPORT.md`.

## 2026-09-08 — Diagnostics (Firestore session recorder)
- Process diagnostics: `DiagnosticReporter` (Firestore `diagnosticSessions`), `OrderDiagnosticBridge`, `DiagnosticSessionManager`, per-order trace (`DiagnosticOrderTrace`), remote kill switch + tamper detection. Rev: `schemaVersion 2`, `MAX_ORDER_TRACES=10`, `MAX_STAGES_PER_TRACE=20`, rollback-prevented config.
- Reports: `REMOTE_DIAGNOSTIC_RECORDER_V2_REPORT.md`, `DIAGNOSTIC_FIRESTORE_RULE_READINESS_REPORT.md`, `DIAGNOSTIC_SESSION_CLOSE_AUDIT.md`, `DETAILED_ORDER_DIAGNOSTIC_TRACING_REPORT.md`.

## 2026-09-05 — Subscription + billing (first run)
- Play Billing subscription + verify via Cloud Function; remote kill switch; device/subscription gating of RUN; subscription/plans UI. "the new update 1.4" (git HEAD commit, single).

## 2026-09-02 (approx.) — Initial app architecture (pre-brain)
- Original auto-clicker built as a single service using accessibility events; Jeeny acceptance hard-coded. Nothing kept unrecorded belongs here; see opencode session logs / git history note.

# AutoRide V3 UI wiring and taxi simulators

Starting main SHA: `698fc6c9088f0315b0117fed7189e8e39e13f49f`.
Starting branch: `main`; initial source tree matched GitHub exactly and was clean.
Working/pushed branch: `codex/ui-wiring-test-apps`.
The final commit SHA is supplied in the completion message and is the branch's first commit
after the starting SHA. No merge or force push is part of this task.

The repository was retrieved through the GitHub plugin because local HTTPS git authentication
was unavailable. Every blob, the complete tree, and the original commit were verified by Git
hash before the working branch was created. Baseline tests ran from an untouched archived copy.

## Findings and fixes

1. Main STOP previously passed through startup subscription/permission/condition checks. It
   now dispatches the existing STOP action first when the canonical service state is active.
2. STOP previously removed the window without gating accessibility events. Stopped sessions
   now return before acquisition, and canonical STOP clears transient pending actions and
   scheduled post-Accept callbacks. Accessibility permission, settings and login stay intact.
3. Bubble attachment can occur after `WindowManager.addView` returns. Its attach/detach callback
   now updates the same `isOverlayActiveFlow`; successful asynchronous attachment no longer
   leaves a visible bubble with RUN displayed. START also requires a connected service.
4. RUN/STOP labels are exactly `RUN` / `STOP`, or `تشغيل` / `إيقاف`. Existing green RUN and red
   STOP styling are retained. There is no new independent UI session Boolean.
5. Permission rows now open their existing settings action even when already granted.
6. Debug-only simulator package and Petra resource namespace aliases reach every existing
   acquisition, scanning, action, confirmation and navigation package/ID check. Release aliases
   are disabled. No new provider preference or scanner algorithm was introduced.
7. Firebase JSON, keystores and all module build outputs are excluded from commits.

## Control audit

"Wired" below means the source was traced to the named final action. It does not claim a live
Firebase, WhatsApp, OEM settings, or installed-APK test where none was available.

| Visible control | Final path/status |
| --- | --- |
| Profile, profile Back | Dashboard profile state -> profile screen -> return |
| Options, options Back | Dashboard options state -> options screen -> return |
| Home Language; auth Language | `onLanguageChanged` -> `app_lang` persistence and composition language |
| RUN | Existing subscription, permissions and configured-condition gates -> START intent -> attached bubble state |
| STOP | STOP intent before startup gates -> canonical service stop -> remove windows, cancel pending work, flow false |
| Jeeny, Petra, All Supported | `TaxiAppPrefs.write` -> existing selected taxi key -> service listener -> provider mode |
| Sound on Acceptance | `sound_on_accept` -> live settings -> unchanged confirmed-Accept sound path |
| Reject Non-Matching | `RejectSettings.setEnabled` -> live settings -> unchanged opt-in rejection path |
| Auto Opens Map | `PostAcceptNavigationPrefs.write` -> live settings -> unchanged post-confirmation navigation |
| Fourth reserved tile | Not rendered in the current home layout; existing unused helper has no action |
| Order Conditions | Opens existing draft dialog |
| Price enable, comparison choices, dinar/quroosh inputs | Draft values, digit normalization and input limits -> Save -> existing preference keys -> integer price snapshot |
| ETA input | Always-active <= condition; draft input -> Save -> time threshold snapshot |
| Conditions Save | Persists values/configured flags/comparison/enable state; service listener rebuilds current settings |
| Conditions Cancel, X, outside dismissal | Discards draft; reopening reads persisted values |
| Blocked Locations | Opens draft from saved set |
| Location input, ADD, delete | Trim/add/remove draft entries |
| Blocked Save | `BlockedLocationPrefs.save` -> listener -> unchanged pickup/destination/stop scope matching |
| Blocked Cancel, X, dismissal | Discards draft; reopening restores saved set |
| Display Over Apps | Package-specific overlay settings intent |
| Accessibility Service | Accessibility settings intent |
| Battery Settings | Existing battery optimization exemption/settings intent |
| Notifications | Package-specific notification settings intent |
| Service Health | Existing live diagnostic display; no watchdog added |
| Accessibility recovery | Same accessibility settings action |
| Battery recovery | Same battery settings action |
| Copy Diagnostic Report | Existing report generator -> Android clipboard + success toast |
| App Update | **PLACEHOLDER / NOT IMPLEMENTED**: disabled version row; no updater added |
| Resubscription | Existing subscription plans -> CliQ payment-information flow |
| CliQ details close/cancel and payment-support action | Close existing dialog / existing WhatsApp proof-of-payment intent |
| Join WhatsApp Group | Existing group URL via ACTION_VIEW |
| Support | Existing WhatsApp support URL via ACTION_VIEW |
| Log out | Opens confirmation; cancel/dismiss preserves login |
| Logout confirmation | STOP action -> existing Firebase logout -> auth UI |
| Auth email and email confirmation inputs | Existing email sanitization/validation and form state |
| Auth phone, country selector/dropdown choices | Existing country-aware phone normalization/validation and form state |
| Password, confirmation password, visibility button | Form values/validation and visibility state |
| Login/Create Account mode selector | Existing sign-up/login form mode |
| Device-verification Retry | Retry counter -> existing device eligibility probe, with real eligibility retained |
| Login | Existing validations -> `FirebaseManager.loginWithEmailAndPassword` -> account/device checks -> success/failure handling |
| Create Account | Existing validations/device eligibility -> confirmation dialog -> Firebase account creation |
| Email confirmation Create Account | `createAccountWithEmailPhoneAndPassword`, with confirmed device eligibility |
| Email confirmation Edit/dismiss | Closes confirmation, returns to form, performs no account creation |
| Forgot Password | Opens reset-email dialog |
| Reset email input, Send, Cancel | Existing reset-email request -> Firebase callback / dialog dismissal |
| Auth verification/error dialogs | Existing state and callbacks; no simulated login, ownership or subscription bypass |
| Bubble drag | Existing touch handler -> WindowManager position update |
| Bubble tap | Existing floating conditions editor |
| Bubble editor price/ETA/enable/comparison/save/close | Existing product preference keys; service observes the same store |
| Bubble X | Existing `onCloseRequested` -> the same service `stopOverlay` used by main STOP |

Live preference tests cover all provider choices, sound, reject, map, price/comparison, ETA,
blocked add/delete and restoration after service recreation. Compose tests cover English and
Arabic RUN/STOP, no optimistic STOP, canonical changes and screen remounting. Existing auth,
device ownership, subscription and protected-state tests remain in the full suite.

## Simulators and validation boundaries

Added Android modules: `:jeenyTestApp` and `:petraTestApp`. `testSupport` is a shared fixture
source directory, not an Android module or production dependency.

Jeeny package: `com.example.mocktaxi`, verified against the read-only old repository's
`MockTaxiTester/app/build.gradle`. Petra package: `com.example.mockpetra`; no previous Petra
simulator was found. Production application ID remains `com.aistudio.autoclicker.arclick`.

Both provide configurable matching/nonmatching fare and ETA, pickup/destination/stops, Accept,
Reject, partial rendering, same-order updates, different orders, confirmed trips and navigation.
Petra exposes the exact semantic resource names required by its frozen scanner. Jeeny exposes
the frozen semantic labels and location anchors. Simulator clicks are counted and logged.

App integration tests enter through `onAccessibilityEvent`, acquire Android node trees, run
the existing scan/parse/match path, and observe actual ACTION_CLICK requests. They cover both
Accept paths, opt-in Reject paths, blocked pickup, partial evidence, duplicates, provider routing,
stopped sessions and Petra trip confirmation. Standalone simulator UI tests additionally cover
configured values/stops, Accept + navigation, Reject and delayed evidence for each package.

**Installed-APK/device end-to-end validation is pending.** `adb devices` showed no device or
emulator. Live sign-in, real confirmed-Accept audio output, external Maps, OEM permission screens,
WhatsApp destinations and complete hardware scenarios have not been asserted as tested.
The repeatable device procedure and ADB fixtures are in `testSupport/README.md`.

Release accessibility filter, unchanged in `src/main`:
`me.com.easytaxista,com.PetraRide_Captain`.

Debug source-set override:
`me.com.easytaxista,com.PetraRide_Captain,com.example.mocktaxi,com.example.mockpetra`.

The built AutoRide APK was inspected and contains no simulator Activity. Each separate
simulator APK contains `com.example.simulator.TaxiSimulatorActivity`.

## Build and safety results

| Check | Result |
| --- | --- |
| Untouched baseline unit tests | PASS: 884 tests; zero failures/errors/skips |
| Updated AutoRide unit tests | PASS: 922 tests; zero failures/errors/skips |
| New AutoRide tests | 38: session/settings 18, identity/frozen source 5, event path 11, Compose state 4 |
| Jeeny simulator unit tests | PASS: 4 |
| Petra simulator unit tests | PASS: 4 |
| Combined updated total | 930 tests across three modules |
| `:app:compileDebugKotlin` | PASS |
| `:app:testDebugUnitTest` | PASS |
| `:app:assembleDebug` | PASS; 17,032,071 bytes |
| `:jeenyTestApp:assembleDebug` | PASS |
| `:petraTestApp:assembleDebug` | PASS |
| Production/scanner source safety check | PASS |
| Git whitespace/diff check | PASS |
| Installed-device validation | PENDING; no attached device/emulator |

All builds use the repository's Gradle 9.3.1/AGP 9.1.1, JDK 25 and Android 36.1 SDK.
The absent private Firebase JSON was supplied only as an ignored, nonfunctional local build
fixture. No real credential, auth bypass or release signing material was read or committed;
the test AutoRide APK is not a production Firebase-configured distribution artifact.

The full service source, after reversing only explicit simulator identity substitutions,
session gate/STOP cleanup, connected START guard and bubble attachment callback, matches the
baseline SHA-256 `079a14c22d7754973dda2f5145bd45d44a8faf8ffdc83006674de33fd9de822e`.
That assertion is included in the tests. Scanner, parsing, matching, blocked-location algorithms,
Accept/Reject action chains, ancestor limits, fallback acquisition, 50 ms gestures, 750 ms
duplicate windows/keys, confirmation windows, sound and navigation timing are unchanged.

Step 15 remains unchanged. Step 16 KeepAlive, ServiceHealth and ServiceDiagnostics implementation
files and existing tests remain unchanged. STOP does not stop KeepAlive or disable accessibility.
Firebase/auth/signing configuration and rules are unchanged. Existing tests are preserved; only
two expected visible-label assertions were updated to the newly requested RUN/STOP wording.

Final git diff summary: 22 files changed, 1193 insertions(+), 69 deletions(-).

Exact changed/added files:

- `.gitignore`
- `UI_WIRING_REPORT.md`
- `app/src/debug/res/xml/accessibility_service_config.xml`
- `app/src/main/java/com/example/MainActivity.kt`
- `app/src/main/java/com/example/overlay/OverlayController.kt`
- `app/src/main/java/com/example/service/ProductShellAccessibilityService.kt`
- `app/src/main/java/com/example/service/TaxiTestIdentity.kt`
- `app/src/main/java/com/example/ui/AutoRideRedesign.kt`
- `app/src/test/java/com/example/service/TaxiSimulatorEventPathTest.kt`
- `app/src/test/java/com/example/service/TaxiTestIdentityTest.kt`
- `app/src/test/java/com/example/service/UiRuntimeWiringTest.kt`
- `app/src/test/java/com/example/ui/AutoRideStyleOnlyUiTest.kt`
- `app/src/test/java/com/example/ui/UiSessionPresentationTest.kt`
- `jeenyTestApp/build.gradle.kts`
- `jeenyTestApp/src/main/AndroidManifest.xml`
- `petraTestApp/build.gradle.kts`
- `petraTestApp/src/main/AndroidManifest.xml`
- `settings.gradle.kts`
- `testSupport/README.md`
- `testSupport/src/main/java/com/example/simulator/TaxiSimulatorActivity.kt`
- `testSupport/src/main/res/values/ids.xml`
- `testSupport/src/test/java/com/example/simulator/TaxiSimulatorActivityTest.kt`

No scan retry burst, 1 ms gesture conversion, wake lock, health watchdog, event-type optimization,
APK self-updater, automatic merge or further stage is included.

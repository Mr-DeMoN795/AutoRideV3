# Auto Ride (`com.autoride.mq`)

**Auto Ride** is a bilingual (English / Arabic RTL) Android application built with **Kotlin** and **Jetpack Compose** that helps ride-hailing drivers automatically monitor incoming trip offers, evaluate them against custom fare, ETA, and blocked-location rules, and dispatch fast accept or reject actions through an Android Accessibility Service and floating overlay.

---

## Key Features

### 1. Multi-Provider Offer Automation
- **Supported Ride-Hailing Apps (`TaxiAppPolicy`):**
  - **Jeeny** (`me.com.easytaxista`)
  - **Petra Ride** (`com.PetraRide_Captain`)
  - **All Supported Apps** — monitors both Jeeny and Petra Ride simultaneously and pauses automation with an in-overlay waiting prompt when a trip is accepted so no conflicting order is accepted mid-ride.
- **High-Speed Accessibility Scanner (`ProductShellAccessibilityService`):**
  - Top-layer-first, bounded node collection with early exit once required offer signals are resolved.
  - Immediate filtering of noisy map-canvas `TYPE_WINDOW_CONTENT_CHANGED` events when no action is pending.
  - **Red Box Capture (`JeenyCaptureBoxManager` & `JeenyRedBoxExtractor`):** User-configurable capture and reject screen regions with lazy `getBoundsInScreen` evaluation and clickable-ancestor resolution.
  - **Petra Fast Path (`PetraFastPath` & `PetraOrderParser`):** Dedicated parser for Petra Ride offer cards and confirmation dialogs.
  - **Safety Guards:** Prevents accepting on history, earnings, already-taken banners, or non-offer/past-tense screens; includes unified gesture tap dispatch with `performNodeClick` fallback and real physical display metrics across Android 7.0–16 (API 24–36) and major OEM skins.

### 2. Configurable Order Rules & Filtering
- **Fare & ETA Matching (`OrderMatcher`, `OrderConditionsPrefs`):**
  - Enable/disable fare filtering with `>=` (minimum fare) or `<=` (maximum fare) comparison, plus maximum pickup ETA (minutes).
  - Supports **shared conditions** across providers or **separate per-provider rules** for Jeeny and Petra Ride.
  - **Regional Currency & Digit Normalization (`CurrencyHelper`):** Handles Arabic/Eastern digits (`٠-٩`) and regional currency variants for **Jordan (`JOD` / دينار / فلس)** and **Saudi Arabia (`SR` / ريال / هللة)**.
- **Blocked Locations (`BlockedLocationPrefs`):**
  - Case-insensitive keyword matching against pickup, destination, and stop fields inside the offer card.
- **Opt-In Auto-Reject & Post-Accept Actions:**
  - Optional automatic rejection of non-matching offers (`RejectSettings`).
  - Optional audio feedback on confirmed acceptance (`SoundHelper`).
  - Optional automatic navigation/directions trigger after trip confirmation (`PostAcceptNavigationPrefs`).

### 3. Floating Overlay & Background Continuity
- **Floating Bubble & Quick Editor (`OverlayController`):**
  - Draggable `SYSTEM_ALERT_WINDOW` overlay bubble showing active status.
  - Tapping the bubble opens an in-overlay conditions editor synced to the same live preferences; tapping close stops the active session cleanly.
- **Foreground Keep-Alive (`KeepAliveService`):**
  - Decoupled `specialUse` foreground service that helps preserve process continuity while protection is active.

### 4. Multi-Channel Notifications & Notification Center
- **Notification Channels (`OrderNotificationHelper`):**
  - `autoride_live_run` (`IMPORTANCE_LOW`) — ongoing live status pinned to the keep-alive notification, with duplicate suppression and 2.5s scan-update throttling while dispatching `Accepted` / `Rejected` updates immediately with scan duration (`ms`).
  - `autoride_order_alerts` (`IMPORTANCE_HIGH`, silent) — heads-up alerts for accepted, rejected, blocked-location, and protection-stopped events without clashing with `SoundHelper`.
  - `autoride_subscription_alerts` (`IMPORTANCE_HIGH`) — automated local `AlarmManager` expiry reminders at **3 days**, **1 day**, and **12 hours** prior to expiration (`SubscriptionReminderScheduler` + `BOOT_COMPLETED` recovery via `SubscriptionReminderReceiver`).
  - `autoride_admin_messages` (`IMPORTANCE_HIGH`) — sticky admin announcements synced periodically in the background via `AnnouncementSyncJobService` (`JobScheduler`).
- **In-App Notification Center (`AutoRideNotificationsScreen`, `NotificationHistoryStore`):**
  - Persistent unread badge on the dashboard bell icon, categorized history (`ADMIN_MESSAGE`, `SUBSCRIPTION`, `SYSTEM`), mark-all-read, and swipe/delete controls.

### 5. Diagnostics & Service Health
- **Live Health & Scan Telemetry (`ServiceHealthCard`, `ServiceDiagnostics`, `LastTaxiScanDiagnostics`):**
  - Tracks accessibility service connection state, overlay permission, battery optimization exemption, and latest scan metrics (provider, read duration in `ms`, fare source, ETA, payment method, rule evaluation results, click strategy, and failure reasons).
  - Prevents transient button-only UI frames from overwriting complete scan diagnostics, and provides one-tap clipboard export of diagnostic reports.

### 6. Account, Subscription, Referrals & Security
- **Firebase Auth & Firestore (`FirebaseManager`):**
  - Email/password authentication, phone verification metadata, and single-device session/trial eligibility checks (`DeviceManager`, `DeviceCheck`).
  - Strict zero-trust `firestore.rules` protecting user roles, server/admin subscription fields, immutable renewal logs, and V2 `diagnosticSessions`.
- **Invitation Codes (`InvitationCodeHelper`):**
  - Deterministic 6-character referral codes derived from Firebase UID (`ABCDEFGHJKLMNPQRSTUVWXYZ23456789`), granting a 3-day bonus extension upon valid referral signup.
- **Subscription Handoff (`CliQDetails`):**
  - Displays manual CliQ transfer instructions and opens WhatsApp support for payment confirmation (server/admin Firestore updates remain the sole source of entitlement).
- **App Integrity & Remote Control:**
  - **Remote Kill Switch (`RemoteKillSwitch` & `DisabledActivity`):** Real-time Firestore listener and startup check on `app_config/kill_switch` supporting global or per-version lockout.
  - **Tamper Detection (`TamperDetection`, `SignatureHelper`, `TamperedActivity`):** Release-build signing certificate, installer source, debugger, and emulator checks.

---

## Tech Stack

| Component | Technology |
| --- | --- |
| Language | Kotlin (`2.0.21`), Coroutines & StateFlow |
| UI Framework | Jetpack Compose (`BOM 2024.09.00`), Material 3 |
| Android SDK | `minSdk 24`, `targetSdk 36`, `compileSdk 36.1` |
| Build System | Gradle Kotlin DSL, AGP `9.1.1`, Version Catalog (`gradle/libs.versions.toml`) |
| Backend | Firebase BOM `34.15.0` (Firebase Auth & Cloud Firestore) |
| Configuration | Google Services Gradle Plugin (`4.5.0`), Secrets Gradle Plugin (`2.0.1`) |
| Testing | JUnit 4, Kotlinx Coroutines Test, Robolectric (`4.16.1`), Compose UI Test, Roborazzi (`1.59.0`) |

---

## Project Structure

```text
.
├── app/
│   ├── build.gradle.kts                 # App build config, release signing env vars, dependencies
│   └── src/
│       ├── main/
│       │   ├── AndroidManifest.xml      # Permissions, activities, Accessibility/KeepAlive/Job services
│       │   ├── res/                     # Adaptive icons, strings, dimensions, accessibility XML config
│       │   └── java/com/example/
│       │       ├── MainActivity.kt      # Entry point, locale wrapper, Compose host, lifecycle wiring
│       │       ├── MyApplication.kt
│       │       ├── RemoteKillSwitch.kt  # Firestore kill-switch listener & lockout routing
│       │       ├── TamperDetection.kt   # Signature, installer, debugger & emulator verification
│       │       ├── account/             # PublicAccountId, InvitationCodeHelper
│       │       ├── automation/          # ConditionTypes, OrderSnapshot, SettingsSnapshot, OrderMatcher
│       │       ├── bubble/              # BubbleHealth state tracking
│       │       ├── cancel/              # CancelPackagePolicy
│       │       ├── location/            # BlockedLocationPrefs
│       │       ├── overlay/             # OverlayController, JeenyCaptureBoxManager
│       │       ├── petra/               # PetraFastPath, PetraOrderParser
│       │       ├── service/             # AccessibilityService, Extractors, Notifications, Firebase, Diagnostics
│       │       ├── settings/            # OrderConditionsPrefs, RejectSettings
│       │       └── ui/                  # Compose screens (Home, Auth, Options, Profile, Notifications, ServiceHealthCard)
│       └── test/java/com/example/       # Robolectric & JVM unit/UI test suites
├── gradle/libs.versions.toml            # Centralized dependency versions
├── firestore.rules                      # Cloud Firestore security rules
├── firestore.indexes.json               # Firestore composite indexes
├── firebase.json                        # Firebase project configuration
├── .env.example                         # Environment variable template for Secrets Gradle Plugin
└── .github/workflows/
    └── product-shell-check.yml          # CI workflow (compile, unit tests, debug APK assembly)
```

---

## Required Android Permissions

| Permission | Purpose |
| --- | --- |
| `BIND_ACCESSIBILITY_SERVICE` | Reads ride offer popups and performs Accept/Reject actions on supported taxi apps. |
| `SYSTEM_ALERT_WINDOW` | Renders the floating control bubble, conditions editor, and waiting popup over other apps. |
| `POST_NOTIFICATIONS` | Displays live run status, silent heads-up order alerts, subscription reminders, and admin messages. |
| `FOREGROUND_SERVICE` / `FOREGROUND_SERVICE_SPECIAL_USE` | Keeps `KeepAliveService` active during user-enabled automation sessions. |
| `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | Guides drivers through OEM battery exemption settings to prevent background service termination. |
| `RECEIVE_BOOT_COMPLETED` | Reschedules pending subscription expiry alarms after device reboot. |

---

## Getting Started

### Prerequisites
- **JDK 17** (or compatible with AGP 9.1.1)
- **Android Studio** / Android SDK Platform **36**
- A **Firebase project** with Authentication (Email/Password) and Cloud Firestore enabled

### Local Setup

1. **Clone the repository:**
   ```bash
   git clone <your-repository-url>
   cd <repository-folder>
   ```

2. **Add Firebase configuration:**
   Place your Firebase Android config file at:
   ```text
   app/google-services.json
   ```
   *(Excluded from git via `.gitignore`.)*

3. **Configure environment variables (optional if using Secrets Plugin placeholders):**
   Copy `.env.example` to `.env` and populate your Firebase values if needed:
   ```bash
   cp .env.example .env
   ```

4. **Deploy Firestore rules & indexes (optional for backend setup):**
   ```bash
   firebase deploy --only firestore:rules,firestore:indexes
   ```

5. **Build the debug APK:**
   ```bash
   ./gradlew :app:assembleDebug
   ```

---

## Running Tests

Run the full JVM & Robolectric unit test suite:

```bash
./gradlew :app:testDebugUnitTest
```

If running unit tests locally without `app/google-services.json` present:

```bash
./gradlew :app:testDebugUnitTest -x :app:processDebugGoogleServices
```

---

## Release Signing & CI/CD

### Release Builds
`app/build.gradle.kts` enables R8 minification (`isMinifyEnabled = true`, `isShrinkResources = true`) for `release` builds and reads upload keystore credentials from environment variables when provided:

- `KEYSTORE_PATH` (defaults to `${rootDir}/my-upload-key.jks`)
- `STORE_PASSWORD`
- `KEY_PASSWORD`

### GitHub Actions
The workflow at `.github/workflows/product-shell-check.yml` runs automatically on pushes to `main` (and via manual `workflow_dispatch`):
1. Decodes the `GOOGLE_SERVICES_JSON` repository secret into `app/google-services.json`.
2. Runs `./gradlew :app:compileDebugKotlin`.
3. Runs `./gradlew :app:testDebugUnitTest`.
4. Assembles the debug APK (`./gradlew :app:assembleDebug`) and reports the output size.

> **Repository Secret Required:** Add `GOOGLE_SERVICES_JSON` under **Settings → Secrets and variables → Actions** in GitHub before running the CI workflow.

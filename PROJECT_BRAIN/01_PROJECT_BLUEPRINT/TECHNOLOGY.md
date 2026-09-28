# TECHNOLOGY STACK — review branch

| Area | Current source |
|---|---|
| Android | AGP 9.1.1; Kotlin 2.0.21; minSdk 24, targetSdk 36, compileSdk 36.1 |
| UI | Jetpack Compose and Material3; MainActivity plus `ui/` |
| Runtime | AccessibilityService, coroutines, foreground service, overlay |
| Backend | Firebase Auth and Cloud Firestore via Firebase BOM 34.15.0 |
| Identity | Google Play services App Set ID plus device/account checks |
| Tests | JUnit4, Robolectric 4.16.1, Roborazzi 1.59.0 |
| Build | Google Services and secrets plugins; release R8 minification and resource shrinking |

No Room/KSP database, Google Play Billing, Firebase Functions, Crashlytics, or Firebase Analytics dependency is present in `app/build.gradle.kts`. The Google Services plugin still needs `app/google-services.json` supplied locally or in CI. Do not commit the real configuration.

Verify exact versions in `gradle/libs.versions.toml` and `app/build.gradle.kts` before changing dependencies.

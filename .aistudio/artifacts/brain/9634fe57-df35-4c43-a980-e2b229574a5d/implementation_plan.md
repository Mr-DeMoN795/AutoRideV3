# Fix Subscription Expired Dialog Close Button Behavior

Update the subscription expiration dialog's "Close" button to dismiss the startup barrier and open the main app dashboard directly, replacing the current activity termination (`finish()`), while preserving background automation safeguards.

## User Review & Critical Decisions

> [!IMPORTANT]
> Based on your answers to the clarifying questions, here are the confirmed behaviors for this update:
> - **Destination on Close**: Clicking "Close" ("إغلاق") dismisses the modal and navigates directly to the main dashboard.
> - **Automation Service State**: Automated order acceptance remains guarded and disabled until the subscription is renewed, while browsing settings, conditions, and profile remains fully accessible.

---

## 1. Overview & Core Concept

- **What It Does**: When a user's free trial or active subscription ends, an informational popup appears notifying them of expiration. Previously, tapping "Close" ("إغلاق") immediately called `finish()`, shutting down the app. This update changes the Close button action so that it dismisses the popup and loading screen, allowing the user into the main dashboard to view their configurations and app status.
- **Target Audience**: Drivers whose subscription or trial has elapsed, who want to review their settings, check account status, or interact with the app without being abruptly forced out.
- **Key Value**: Eliminates the jarring app-exit behavior, providing a smooth user experience while keeping protected automated order acceptance disabled until active subscription status is restored.

---

## 2. User Experience & Visual Design

### Key User Flows

1. **Startup Check**:
   - The app performs startup verification against Firebase / local cache.
   - If the status is `STARTUP_TRIAL_ENDED` or `STARTUP_SUBSCRIPTION_ENDED`, the expired dialog appears over the dark startup backdrop.
2. **Dismissing the Dialog**:
   - User taps the gold-toned **"Close" ("إغلاق")** button.
   - The dialog immediately dismisses.
   - The loading state (`isStartupLoading`) concludes, transitioning the user into the main dashboard view.
   - If the user has not yet accepted terms/rules, the rules popup appears as standard; otherwise, the main screen renders immediately.
3. **Dashboard Interaction with Expired Status**:
   - The user can browse all tabs, view condition rules, inspect driver profiles, and adjust language.
   - Tapping the "Start" toggle to run automated acceptance triggers an informative toast: `"انتهت مدة اشتراكك"` / `"Your subscription has expired"`, preventing automation while expired.

---

## 3. Key Product Decisions & Trade-Offs

- **Transition Logic (`isStartupLoading = false`)**:
  - *Chosen Approach*: Setting `startupBlockTrialEnded = false`, `startupBlockSubEnded = false`, and `isStartupLoading = false` upon clicking Close.
  - *Why*: In `MainActivity`, the startup gate is held open by `isStartupLoading`. Clearing the ended flags alone without resetting `isStartupLoading` would leave the app on a perpetual dark loading screen. Resetting `isStartupLoading` transitions smoothly to the dashboard.
- **Service Protection Policy**:
  - *Chosen Approach*: Rely on the existing `SubscriptionUiPolicy.canUseProtectedAutomation` and `SubscriptionStatus.EXPIRED` checks in `onRunToggle`.
  - *Why*: Protects against unauthorized order scraping while giving users full transparency over their preferences and UI.

---

## 4. Technical Architecture & Data Strategy

```
┌────────────────────────────────────────────────────────┐
│                      App Startup                       │
│           (performStartupVerification Check)           │
└──────────────────────────┬─────────────────────────────┘
                           │
                           ▼
          ┌───────────────────────────────────┐
          │  Subscription State == EXPIRED    │
          │  Show Expired Alert Dialog        │
          └────────────────┬──────────────────┘
                           │
                 [ Click "Close" / "إغلاق" ]
                           │
                           ▼
          ┌───────────────────────────────────┐
          │   OLD: finish() [Terminated App]  │
          │   ─────────────────────────────   │
          │   NEW:                            │
          │   • startupBlockTrialEnded = false│
          │   • startupBlockSubEnded = false  │
          │   • isStartupLoading = false      │
          │   • check showRulesPopup          │
          └────────────────┬──────────────────┘
                           │
                           ▼
          ┌───────────────────────────────────┐
          │         Main Dashboard            │
          │   • Settings & Profiles Active    │
          │   • Automated Run Toggle Guarded  │
          └───────────────────────────────────┘
```

### Component & State Mapping

- **Target File**: `app/src/main/java/com/example/MainActivity.kt`
- **Location**: `AlertDialog` inside `// ⛔ Trial / Subscription ended popups over the loading screen` (around line 386).
- **Modification**:
  - Replace `finish()` in `confirmButton`'s `onClick` handler.
  - Set `isStartupLoading = false`.
  - Ensure rules popup check (`if (!hasAcceptedRules) showRulesPopup = true`) is evaluated if applicable.

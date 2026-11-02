# Comprehensive Stability & Failure Prevention Architecture

An exhaustive root-cause diagnosis and actionable hardening plan to prevent **Auto Ride («اوتو رايد»)** from malfunctioning, stalling, or terminating mid-operation during all-day background execution.

---

## User Review & Critical Decisions

> [!IMPORTANT]
> Based on your clarifications, this plan addresses **all three failure domains** (Accessibility Service, Memory/Pipeline Accumulation, and OEM Killers) across **Xiaomi, Huawei, Samsung, and Stock Android**, structured as a **comprehensive diagnostic audit paired with automated self-healing and watchdog mechanisms**.

- **Confirmed Scope**: Accessibility pipeline stability, memory & cache cleanup on stop, OEM battery optimization survival, and reliable Run button synchronization.
- **Key Strategy**: Implement an active **Watchdog & Self-Healing Service**, a **Comprehensive Pipeline Teardown on Stop**, and an **OEM Optimization Guard** that actively detects zombie service states and recovers them automatically.

---

## 1. Overview & Core Failure Domains

When an automated assistant app runs continuously throughout the day, failures occur across three interdependent layers:

```
┌────────────────────────────────────────────────────────────────────────┐
│                        FAILURE DOMAIN TAXONOMY                         │
├──────────────────────────┬─────────────────────────┬───────────────────┤
│  1. INTERNAL CODE BASE   │  2. ACCESSIBILITY STALL │ 3. OEM OS KILLERS │
│  - Pipeline accumulation │  - Binder buffer crash  │ - Xiaomi HyperOS  │
│  - Coroutine leaks       │  - Unhandled exception  │ - Huawei EMUI     │
│  - Stale order caches    │  - Zombie service state │ - Samsung One UI  │
│  - Run button race cond. │  - Node info leaks      │ - Android Doze    │
└──────────────────────────┴─────────────────────────┴───────────────────┘
```

---

## 2. Root-Cause Diagnostic Audit

### Domain A: Accessibility Service Malfunctions & Stalls

1. **The "Zombie" Accessibility Service State**:
   - *Problem*: Android OS may quietly disconnect the `AccessibilityService` connection if the system enters low memory or if a minor unhandled exception occurs inside a callback. In Android Settings, the toggle still appears "ON", but `ProductShellAccessibilityService` is dead and receives zero events.
   - *Root Cause in Code*: Lack of a bidirectional heartbeat between the UI/ViewModel and `ProductShellAccessibilityService`. If `isOverlayActive` is true but `rootInActiveWindow` returns null indefinitely, the app silently stops clicking.

2. **Binder Buffer Exhaustion (`TransactionTooLargeException`)**:
   - *Problem*: In high-frequency taxi app updates (Jeeny or Petra firing continuous `TYPE_WINDOW_CONTENT_CHANGED`), deep recursive searches across hundreds of `AccessibilityNodeInfo` objects can flood Android's 1MB system Binder transaction buffer.
   - *Root Cause in Code*: Inefficient tree traversal or querying the node hierarchy without depth constraints, leading to Binder transaction crashes that force the OS to terminate the service connection.

3. **Node Retention & Memory Leaks**:
   - *Problem*: Retaining references to `AccessibilityNodeInfo` in pending action objects (e.g., `pendingJeenyAction`, `pendingPetraAction`, or inspection callbacks).
   - *Root Cause in Code*: `AccessibilityNodeInfo` objects are backed by native system memory. If held across event cycles or stored in lists, they prevent garbage collection and trigger memory pressure unbinds.

4. **Main Thread Blocking & Event Dropping**:
   - *Problem*: `onAccessibilityEvent` executes directly on the AccessibilityService's main thread.
   - *Root Cause in Code*: Heavy regex matching, string sanitization, and currency parsing executed synchronously inside `onAccessibilityEvent` without debouncing. If the main thread stalls for >50ms, the system drops subsequent taxi order events; if stalled for >5s, an ANR occurs.

---

### Domain B: Internal Pipeline & Memory Accumulation (Running All Day)

1. **Pipeline & Cache Piling Up Over Hours**:
   - *Problem*: Over an 8–12 hour shift, the app captures, evaluates, and rejects dozens of orders.
   - *Root Cause in Code*:
     - In-memory duplicate trackers (`seenTripKeys`, `processedEventTimestamps`, recent scan rows) accumulate thousands of entries if not bounded by a strict sliding-time-window (TTL) and max-entry cap.
     - Audio sound pool resources and speech synthesis pipes retain buffers unless explicitly reset.

2. **Clean Cache Button Working Only Once**:
   - *Problem*: The "Clean Cache & Refresh Connection" button in Options executes successfully on the first tap, but subsequent taps feel unresponsive or fail to refresh.
   - *Root Cause in Code*:
     - Debounce or cooldown flags (e.g. `isCleaning`) get stuck if an asynchronous coroutine does not execute within a `try/finally` block.
     - Singletons or static cached instances of Firestore listeners or service state are not re-registered after being cleared.

3. **Incomplete Cleanup When User Clicks "Stop"**:
   - *Problem*: Stopping the app via the main toggle leaves lingering background jobs, pending click gestures, and queued events. When the user taps "Run" again later, stale pending actions fire unexpectedly.
   - *Root Cause in Code*: When `isRunning` is toggled to false, only `isOverlayActive` is set to false. The underlying pending actions (`pendingJeenyAction`, `pendingPetraAction`), coroutine channels, and gesture completion callbacks remain queued in memory.

4. **Run Button Desynchronization**:
   - *Problem*: User clicks the "Run" button, but the app does not start scanning or immediately reverts to stopped.
   - *Root Cause in Code*:
     - **Race Condition**: The ViewModel state (`isRunning`), the Foreground Service (`KeepAliveService`), and the Accessibility Service (`ProductShellAccessibilityService`) can become desynchronized. If `KeepAliveService` fails to start (e.g. due to Android 14 `ForegroundServiceStartNotAllowedException`), the UI toggle toggles on then flips off.
     - **Permission Latency**: If the system revoked battery exemption or overlay permission in the background, clicking "Run" without pre-flight validation causes silent failure.

---

### Domain C: Aggressive OEM Battery Killers & Doze Mode

| OEM Brand | Aggressive Mechanism | Impact on Auto Ride | Required Self-Healing Solution |
| :--- | :--- | :--- | :--- |
| **Xiaomi (MIUI / HyperOS)** | • Default "MIUI Battery Saver"<br>• "Clear memory after lock"<br>• Disabled Auto-start | Kills process after 10–15 min screen lock; prevents service from auto-restarting | Deep-link to MIUI Auto-start & "No restrictions" battery mode; Wakelock acquisition during active RUN. |
| **Huawei & Honor (EMUI / MagicOS)** | • PowerGenie engine<br>• "Manage Automatically"<br>• Secondary launch blocker | Freezes background CPU, disables gesture dispatch, suspends socket connections | Dedicated Huawei App Launch dialog; guide user to set "Manage Manually" (Auto-launch, Secondary, Run in background ON). |
| **Samsung (One UI)** | • "Sleeping Apps"<br>• "Deep Sleeping Apps"<br>• "Adaptive Battery" | Marks app as sleeping after 3 days without UI interaction; revokes notification permissions | Register in Device Care "Never Sleeping Apps"; periodic foreground ping. |
| **Stock Android (12–15)** | • Doze Mode & App Standby Buckets<br>• FGS Special Use restrictions | Throttles network and timers during stationary screen-off | Foreground Service with type `specialUse`; `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`. |

---

## 3. Technical Architecture & Self-Healing Strategy

```
┌────────────────────────────────────────────────────────────────────────────────┐
│                       SELF-HEALING STABILITY ENGINE                            │
├────────────────────────────────────────────────────────────────────────────────┤
│                                                                                │
│  ┌───────────────────────┐             ┌────────────────────────────────────┐  │
│  │   MainActivity / UI   │             │   KeepAliveService (Foreground)    │  │
│  │   - Run/Stop Toggle   │◄───────────►│   - Persistent Notification        │  │
│  │   - Health Status Card│   State     │   - CPU Partial WakeLock (Opt.)    │  │
│  │   - Options / Clean   │   Channel   │   - Watchdog Heartbeat Checker     │  │
│  └───────────┬───────────┘             └─────────────────┬──────────────────┘  │
│              │                                           │                     │
│              │ Start/Stop Pipeline                       │ 5-sec Heartbeat     │
│              ▼                                           ▼                     │
│  ┌──────────────────────────────────────────────────────────────────────────┐  │
│  │            ProductShellAccessibilityService (Automation Core)            │  │
│  │  - onAccessibilityEvent debounced dispatch                               │  │
│  │  - Zero Node Leaks (fast recycling, bounds-only storage)                 │  │
│  │  - Sliding TTL Cache: Prunes old trip IDs every 60s                      │  │
│  │  - Flush & Teardown on STOP (cancels coroutines, clears gestures)        │  │
│  └──────────────────────────────────────────────────────────────────────────┘  │
│                                                                                │
└────────────────────────────────────────────────────────────────────────────────┘
```

### Self-Healing Mechanisms:

1. **Bidirectional Heartbeat Watchdog**:
   - `KeepAliveService` emits a heartbeat every 5 seconds.
   - `ProductShellAccessibilityService` updates a volatile timestamp `lastAccessibilityPulseMs`.
   - If `KeepAliveService` detects that the service is running and orders should be scanned, but no pulse is received for >15 seconds while a taxi app is in the foreground, it logs a health warning and prompts the user or restarts internal controllers.

2. **Automated Pipeline Teardown on Stop (`teardownPipelineOnStop`)**:
   - When the user taps the Stop button:
     - Clear `pendingJeenyAction` and `pendingPetraAction` immediately.
     - Cancel all pending coroutine jobs in the service scope.
     - Clear all duplicate order caches (`seenTripKeys.clear()`).
     - Release any held gesture dispatchers.
     - Clear the accessibility node inspection queue.
     - Flush sound effects and release memory back to the runtime GC.

3. **Re-entrant Clean Cache Routine**:
   - Fix the "Clean Cache" button to be strictly idempotent and re-entrant:
     - Use a `Mutex` or `AtomicBoolean` guarded by a `try/finally` block so the button can be pressed multiple times without locking up.
     - Reset SharedPreferences volatile flags.
     - Disconnect and re-bind Firestore real-time snapshot listeners.
     - Re-evaluate device permissions and protection health.

4. **Pre-Flight Run Button Validation**:
   - Before toggling `isRunning` to true:
     - Check 1: Is Accessibility Service connected and returning a valid binder? If not, direct the user directly to the system settings toggle.
     - Check 2: Is Overlay permission granted?
     - Check 3: Is Battery exemption active?
     - Only transition state once all three dependencies are verified healthy.

---

## 4. Key Product Decisions & Trade-Offs

- **Decision 1: Partial WakeLock vs. Battery Consumption**
  - *Chosen Approach*: Acquire a partial WakeLock only during active scanning (`isRunning == true` AND taxi app is visible), releasing it when paused or stopped.
  - *Why*: Prevents OEM CPU freezing while avoiding excessive battery drain when the user is idle.

- **Decision 2: In-Memory Sliding TTL Cache vs. Unbounded Caching**
  - *Chosen Approach*: Bound duplicate order trackers to a maximum of 50 entries and 60 seconds lifespan.
  - *Why*: Eliminates memory accumulation during 12-hour continuous operation without missing duplicate order alerts.

- **Decision 3: Zero-Node-Reference Architecture**
  - *Chosen Approach*: Never store `AccessibilityNodeInfo` in variables or class fields. Immediately extract required primitive data (bounds, text, viewId) and let the node be collected.
  - *Why*: Completely immunizes the app against Binder buffer exhaustion and native memory leaks.

---

## 5. Verification & Testing Strategy

1. **Local JVM & Robolectric Tests**:
   - Test `teardownPipelineOnStop` verifies all queues, pending actions, and caches are empty after stop.
   - Test `CleanCache` button logic verifies re-entrancy (callable 10+ times in succession without freeze).
   - Test cache TTL eviction under simulated 8-hour continuous order bursts.
2. **Device-Level Stability Verification**:
   - Verify Android 12, 13, and 14 compatibility for `ForegroundService` lifecycle.
   - Verify non-blocking UI response on the Run button under all permission permutations.

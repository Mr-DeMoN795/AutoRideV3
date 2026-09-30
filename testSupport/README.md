# Taxi simulators

These separate applications exercise AutoRide through Android accessibility events and real
View buttons. They contain no AutoRide engine calls and are not dependencies of `:app`.

| Module | Package | Historical reference |
| --- | --- | --- |
| `:jeenyTestApp` | `com.example.mocktaxi` | `Mr-DeMoN795/AutoRide-Test/MockTaxiTester` |
| `:petraTestApp` | `com.example.mockpetra` | New fixture; no existing Petra simulator was found |

The old Jeeny identity is preserved. Its visual fare label is adapted to V3's existing
`Estimated fare` recognition; the production parser is unchanged.

Build with the project's configured JDK and Android SDK, and your real ignored
`app/google-services.json` for AutoRide:

```sh
bash gradlew :app:compileDebugKotlin :app:testDebugUnitTest :app:assembleDebug
bash gradlew :jeenyTestApp:assembleDebug :petraTestApp:assembleDebug
bash gradlew :jeenyTestApp:testDebugUnitTest :petraTestApp:testDebugUnitTest
```

Install each debug APK independently. If an older simulator with the same package uses a
different signing key, uninstall that old simulator before installing this fixture.
AutoRide debug recognizes real and mock taxi packages. AutoRide release recognizes only
`me.com.easytaxista` and `com.PetraRide_Captain` and cannot process the mock identities.

## Device validation

1. Sign in to AutoRide with an authorized, active account. Enable accessibility and overlay
   permission. Select Jeeny, set price >= 3.00 and ETA <= 10, and enable RUN.
2. Confirm the button becomes red STOP only after the bubble appears.
3. Open Jeeny Test. Present fare 3.50, ETA 5, and unblocked locations. Confirm the simulator
   changes to Active trip and its counter shows one ACCEPT.
4. Use the bubble X. Confirm the bubble disappears and AutoRide shows RUN. Present another
   offer: no automatic clicks should occur. Repeat with the main STOP button.
5. Repeat for Petra Test after selecting Petra. Repeat Both selection with each simulator.
6. With Reject ON, present fare 1.00 or ETA 20: one REJECT is expected. With Reject OFF, the
   offer stays visible. Add the pickup/destination/stop to Blocked Locations: neither ACCEPT
   nor REJECT is expected, following V3's existing blocked-location behavior.
7. Enable Sound and Auto Opens Map. A confirmed Accept should use the unchanged sound and
   navigation delays. The fixture's NAVIGATE counter verifies receipt of the map-button click;
   it does not launch external Google Maps. Disable each toggle and repeat.
8. Set a partial-card delay, present the offer, and check no action happens before fare/ETA
   appear. Same order update preserves the fingerprint; Different new order changes fare
   so the frozen engine can distinguish it. Different location text alone is not claimed to
   identify a different order.
9. Change provider, sound, reject, map, conditions, blocked locations and language, close the
   UI, and reopen. Confirm preferences restore while RUN/STOP reflects the current service.
10. Return from Profile, Options and Android permission settings; recreate the screen and
    confirm the session state remains synchronized. Repeat in English and Arabic.

The editor exposes fare, ETA, pickup, destination, semicolon-separated stops, rendering delay,
and navigation language. The post-Accept Petra UI exposes `cancel_trip_card`, `trip_help_layout`,
`navigate_with_google_button`, English `Navigate With google` and the supported Arabic label.
Clicks are counted onscreen and logged under `TAXI_SIM`.

ADB can present repeatable fixtures without typing values:

```sh
adb shell am start -n com.example.mocktaxi/com.example.simulator.TaxiSimulatorActivity --ez offer true --es price 3.50 --es eta 5 --es pickup University --es destination Mall
adb shell am start -n com.example.mockpetra/com.example.simulator.TaxiSimulatorActivity --ez offer true --es price 3.50 --es eta 5 --es stops Airport --el delay_ms 500 --ez arabic_navigation true
adb logcat -s TAXI_SIM
```

Automated JVM integration tests send Android accessibility events into the service, using
Robolectric node trees and ACTION_CLICK listeners. They supplement, rather than replace,
installed-APK/device validation. No authentication or subscription bypass is provided.

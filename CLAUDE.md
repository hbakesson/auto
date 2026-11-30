# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Project

An Android Automotive OS app (Kotlin, single `:app` module) that shows the three nearest Circle K stations on a map. The target car is a Volvo XC40 (2024) with Google built-in. See README.md for distribution notes: the app reaches the car through Play internal testing, not ADB.

## Commands

No system JDK is installed. Use the JDK bundled with Android Studio:

```sh
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
./gradlew assembleDebug
./gradlew testDebugUnitTest
./gradlew testDebugUnitTest --tests "com.example.nearestcirclek.StationRepositoryTest.parse_deduplicatesElementsMatchedByBothQueries"
./gradlew lintDebug          # keep this clean; suppressions in the manifest are deliberate
./gradlew installDebug       # needs an Android Automotive emulator; only a phone image is installed now (setup steps in README)
```

## Architecture

- **No custom UI or Activity.** This is a Car App Library (`androidx.car.app`) templated app. The manifest launches the library's `CarAppActivity`, which binds to `StationsCarAppService`. The service creates a `Session`, and the session creates `NearbyStationsScreen`. The car's templates host renders everything. Don't add Views or Compose: AAOS rejects them for this app category.
- **The map belongs to the host.** `PlaceListMapTemplate` (allowed by the `androidx.car.app.MAP_TEMPLATES` permission and the `POI` category in the manifest) draws the map. The app supplies only `Row`s with `Place` metadata and markers. The rows act as the three buttons. A row tap fires `CarContext.ACTION_NAVIGATE` with a `geo:` URI.
- **`NearbyStationsScreen`** holds a small `UiState` state machine (NeedsPermission / Loading / Loaded / Error). It calls `invalidate()` on every state change and loads data in `lifecycleScope`. Location permission is requested through `CarContext.requestPermissions`.
- **`StationRepository`** queries the Photon geocoder (`photon.komoot.io`, no key) first. It falls back to OpenStreetMap's Overpass API, trying a list of endpoints, when Photon fails or returns too few stations. Results from both are merged by OSM id. Each Overpass search widens the radius (10 → 30 → 80 km) until there are enough results. The parsing and distance code sits in the `companion object` as pure functions so it can be unit tested on the JVM. The `org.json` test dependency exists because `android.jar` stubs it.
- **`LocationProvider`** does a one-shot `LocationManagerCompat.getCurrentLocation` and falls back to the last known location.

## Constraints and gotchas

- **Car API level.** `minCarApiLevel` is 1. Before using a newer template API, check its `@RequiresCarApi` level. The deprecated `MessageTemplate.setTitle`/`setHeaderAction` calls are kept on purpose (with `@Suppress`), because their replacement `setHeader` needs a newer host than the car may have.
- **Template refresh limits.** The host limits how often templates may change. A Loading → content transition on the same template type is allowed. Avoid pushing extra screens or rebuilding templates in quick succession.
- **Release `HostValidator`.** It uses `res/values/hosts_allowlist.xml`, which is copied from the Car App Library's private `hosts_allowlist_sample`. Re-sync it when you upgrade `androidx.car.app`. Debug builds allow all hosts.
- **Build setup.** AGP 9 has built-in Kotlin, so don't apply `org.jetbrains.kotlin.android`. Versions live in `gradle/libs.versions.toml`.
- Logs use the tag `NearbyStations`; in Logcat, filter on `tag:NearbyStations`.
- A "Couldn't load stations" error means both Photon and every Overpass endpoint failed. The public Overpass servers are often all at capacity at once (HTTP 502 or hanging), which is why Photon is the primary source. Check with `curl` before debugging. The endpoints are in `StationRepository`.
- A new AVD starts with location off for the driver profile (Android user 10) and no permission granted. Run `adb shell cmd location set-location-enabled true --user 10` and `adb emu geo fix <lon> <lat>`.
- **Application ID.** `applicationId` is still `com.example.nearestcirclek`. Change it before any Play upload.

# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Project

An Android Automotive OS app, "Soppa" (the same name in every language), written in Kotlin with a single `:app` module. It shows driving distance and time to the nearest Circle K stations (fuel button), or to the nearest Max restaurants plus the nearest McDonald's (burger button), or to Circle K stations with a Max or McDonald's within 500 m (combo button). Results can be searched near the car or near a destination the driver searched for. The target car is a Volvo XC40 (2024) with Google built-in. See README.md for distribution notes: the app reaches the car through Play internal testing, not ADB.

## Commands

No system JDK is installed. Use the JDK bundled with Android Studio:

```sh
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
./gradlew assembleDebug
./gradlew testDebugUnitTest
./gradlew testDebugUnitTest --tests "com.example.nearestcirclek.StationRepositoryTest.parse_deduplicatesElementsMatchedByBothQueries"
./gradlew lintDebug          # keep this clean; suppressions in the manifest are deliberate
./gradlew installDebug       # needs a running Android Automotive emulator (setup steps in README)
```

## Architecture

- **No custom UI or Activity.** This is a Car App Library (`androidx.car.app`) templated app. The manifest launches the library's `CarAppActivity`, which binds to `StationsCarAppService`. The service creates a `Session`, and the session creates `HomeScreen`. The car's templates host renders everything in the car's own (Volvo) style. Don't add Views or Compose: AAOS rejects them for this app category. The only custom visuals allowed are the vector icons in `res/drawable` (`ic_fuel_pump`, `ic_burger`, `ic_destination`), shown as `CarIcon`s.
- **`HomeScreen`** is a `SearchTemplate`. With an empty query it lists three large-icon rows (fuel, burger, combo), plus a row for the chosen destination if one is set. Typing runs a debounced `DestinationSearch` (Photon) and lists the matches. Picking a match sets the destination. The host ignores `setInitialSearchText` changes while the field is showing. It also asks for location permission through `CarContext.requestPermissions`.
- **`ResultsScreen`** takes a `Category` (`Brand`s with counts, defined in `Brand.kt`) and draws a `PlaceListMapTemplate`. That template is allowed by the `androidx.car.app.MAP_TEMPLATES` permission and the `POI` category. Without a destination (`nearCar`), it finds places near the car. `RouteRepository.fromOrigin` adds driving distance and time with one OSRM `table` request (`router.project-osrm.org`). A few extra candidates are fetched, and the fastest to drive to are kept. With a destination (`alongRoute`), it works in four steps:
  1. `RouteRepository.path` gets the route line.
  2. `StationRepository.alongRoute` searches Photon with a `bbox` for each `Corridor` segment, in parallel, at most 6 segments. It keeps places within `Corridor.WIDTH_METERS` of the line.
  3. `RouteRepository.via` makes one table request for car→place and place→destination. That gives the detour, capped at `MAX_VIA_CANDIDATES` because the demo server's table limit is 100 coordinates.
  4. It keeps the smallest detours, then sorts them by time from the car.

  If the route fails it shows `route_failed`. Row titles show the detour as "Max +2 min", using `Brand.shortName`, so McDonald's becomes "McD" to stay on one line. Rows show `DistanceSpan` and `DurationSpan`, and fall back to straight-line distance if OSRM fails. A row tap fires `CarContext.ACTION_NAVIGATE` with a `geo:` URI. The screen uses a small `UiState` (Loading / Loaded / Error).
- **Combo category.** `Category.pairedWith` turns on pairing. `ResultsScreen.pairWithFood` takes a fetch function. Near the car, that function returns a wide pool of stations (25) and food places (50 per chain). Along a route, it returns the corridor search. It accepts whatever Photon returns, because `required = 1` skips the slow Overpass widening. `Combos.pair` then keeps the stations that have food within `MAX_PAIR_METERS`. That costs one request per chain rather than one per station. Each row is titled with the food chain next door, because "Circle K + McDonald's" is too wide for the panel.
- **Row height.** Each row is a title plus one line: a `DistanceSpan`, " · ", then a `DurationSpan`. In the portrait panel that lets four rows fit without scrolling. The address gets its own line only when there are three or fewer rows. Use `SPAN_EXCLUSIVE_EXCLUSIVE` on spans in a `SpannableStringBuilder`: inclusive spans stretch over any text appended later, and the host then drops them.
- **`StationRepository`** finds places of a `Brand`. It queries the Photon geocoder (`photon.komoot.io`, no key) first. It falls back to OpenStreetMap's Overpass API, trying a list of endpoints, when Photon fails or returns too few stations. Results from both are merged by OSM id. Each Overpass search widens the radius (10 → 30 → 80 km) until there are enough results. The parsing and distance code sits in the `companion object` as pure functions so it can be unit tested on the JVM. The `org.json` test dependency exists because `android.jar` stubs it.
- **`Http`** holds the shared blocking GET/POST helper with timeouts and a User-Agent. It allows at most 2 requests in flight per host. During testing, Photon refused connections from this machine after bursts of parallel route searches (`ConnectException`, curl exit 7). If that happens again, wait it out rather than debugging the code.
- **`LocationProvider`** does a one-shot `LocationManagerCompat.getCurrentLocation` and falls back to the last known location.

## Constraints and gotchas

- **Car API level.** `minCarApiLevel` is 1. Before using a newer template API, check its `@RequiresCarApi` level. The deprecated `MessageTemplate.setTitle`/`setHeaderAction` calls are kept on purpose (with `@Suppress`), because their replacement `setHeader` needs a newer host than the car may have.
- **Template refresh limits.** The host limits how often templates may change. A Loading → content transition on the same template type is allowed. Avoid pushing extra screens or rebuilding templates in quick succession.
- **Release `HostValidator`.** It uses `res/values/hosts_allowlist.xml`, which is copied from the Car App Library's private `hosts_allowlist_sample`. Re-sync it when you upgrade `androidx.car.app`. Debug builds allow all hosts.
- **Build setup.** AGP 9 has built-in Kotlin, so don't apply `org.jetbrains.kotlin.android`. Versions live in `gradle/libs.versions.toml`.
- Logs use the tag `NearbyStations`; in Logcat, filter on `tag:NearbyStations`.
- **Strings.** English is in `values/` and Swedish in `values-sv/`. Keep both complete, because lint flags missing translations.
- Brand matching uses `Brand.nameMatch`. Photon matches loosely, so `Max` must not match "Maxi".
- A "Couldn't load places" error means both Photon and every Overpass endpoint failed. The public Overpass servers are often all at capacity at once (HTTP 502 or hanging), which is why Photon is the primary source. Check with `curl` before debugging. The endpoints are in `StationRepository`.
- A new AVD starts with location off for the driver profile (Android user 10) and no permission granted. Run `adb shell cmd location set-location-enabled true --user 10` and `adb emu geo fix <lon> <lat>`.
- **Application ID.** `applicationId` is still `com.example.nearestcirclek`. Change it before any Play upload.

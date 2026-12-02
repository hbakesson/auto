# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Project

An Android Automotive OS app, "Energi" (the same name in every language), written in Kotlin with a single `:app` module. It shows driving distance and time to the nearest Circle K stations (fuel button), or to the nearest Max restaurants plus the nearest McDonald's (burger button), or to Circle K stations with a Max or McDonald's within 500 m (combo button). Without a destination, the app searches near the car. With a destination the driver searched for, it searches along the driving route there and ranks places by the detour a stop adds. The target car is a Volvo XC40 (2024) with Google built-in. See README.md for distribution notes: the app reaches the car through Play internal testing, not ADB.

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

- **No custom UI or Activity.** This is a Car App Library (`androidx.car.app`) templated app. The manifest launches the library's `CarAppActivity`, which binds to `StationsCarAppService`. The service creates a `Session`, and the session creates `HomeScreen`. The car's templates host renders everything in the car's own (Volvo) style. Don't add Views or Compose: AAOS rejects them for this app category. The only custom visuals allowed are the vector icons in `res/drawable`:
  - `ic_fuel_pump`, `ic_burger`, `ic_fuel_burger`, `ic_search`, `ic_destination`, `ic_detour`, `ic_close`, `ic_arrow_up` and `ic_arrow_down`, shown as `CarIcon`s.
  - The adaptive launcher icon: `ic_launcher`, built from `_background` and `_foreground`.
- **`HomeScreen`** is a `GridTemplate`: four large icon tiles (`GridItem.IMAGE_TYPE_LARGE`), no dividers, a one-word title each. The order is Bensin, Burgare, Ett stopp (combo), then Resmål ("Where to?"). The design goal is big icons and minimal text, because the driver glances at it while driving.
  - The host fits **four tiles per row** in the portrait panel, so a title longer than about 9 characters gets cut off. Keep tile titles to one short word, with no subtitles on the category tiles.
  - The destination tile shows `ic_search` and "Resmål" until a destination is set. Then it shows `ic_destination`, the destination name, and "≤ 3 km" (the max detour).
  - It opens `DestinationScreen` with `pushForResult`. A `DestinationScreen.Result` sets or clears the destination; Back alone changes nothing.
  - It also asks for location permission through `CarContext.requestPermissions`.
- **`DestinationScreen`** is a `SearchTemplate`. With an empty field it lists:
  - The "Max avvikelse från rutt" row (`detourRow`). It has down and up arrows as row actions (`Row.addAction`, Car API 6+) that step `Settings.maxDetourKm` by 1 km. On older hosts, tapping the row steps up and wraps. Pressing an arrow at the 1 or 10 km limit shows a `CarToast`.
  - "Rensa destination" (`ic_close`), if a destination is set.

  The detour setting lives here, not on the home grid, because it only matters with a destination. When nothing is found along a route, the empty message names the detour used and points to this screen.

  Destination search runs **only on submit** (Return, the keyboard's ✓, or voice input). `onSearchTextChanged` just records the text, and only refreshes the template when the field is cleared, which returns to the home list. Don't search or `invalidate()` while the driver types: a newer templates host clears the field whenever the template refreshes. A submitted search lists its matches (`submitted != null`), and picking one returns it to `HomeScreen`. The host also ignores `setInitialSearchText` changes while the field is showing.
- **`ResultsScreen`** takes a `Category` (`Brand`s with counts, defined in `Brand.kt`) and draws a `PlaceListMapTemplate`. That template is allowed by the `androidx.car.app.MAP_TEMPLATES` permission and the `POI` category. Without a destination (`nearCar`), it finds places near the car. `RouteRepository.fromOrigin` adds driving distance and time with one OSRM `table` request (`router.project-osrm.org`). A few extra candidates are fetched, and the fastest to drive to are kept. With a destination (`alongRoute`), it works in four steps:
  1. `RouteRepository.path` gets the route line.
  2. `StationRepository.alongRoute` searches Photon with a `bbox` for each `Corridor` segment, in parallel, at most 6 segments. It keeps places within the driver's max detour of the line. That is `Settings.maxDetourKm`, stored in SharedPreferences: default 3 km, range 1–10 km.
  3. `RouteRepository.via` makes one table request for car→place and place→destination. That gives the detour, capped at `MAX_VIA_CANDIDATES` because the demo server's table limit is 100 coordinates.
  4. It keeps the smallest detours, then sorts them by time from the car.

  `load()` reads `maxDetourKm` once into `UiState.Loaded.detourKm`. The map title then starts with it, for example "≤ 3 km · Circle K". The value goes first because the host truncates titles after about 17 characters, and the action strip isn't used for it because newer hosts hide the strip until the map is touched. If the route fails it shows `route_failed`. Row titles show the detour as "Max +2 min", using `Brand.shortName`, so McDonald's becomes "McD" to stay on one line. Rows show `DistanceSpan` and `DurationSpan`, and fall back to straight-line distance if OSRM fails. A row tap fires `CarContext.ACTION_NAVIGATE` with a `geo:` URI. The screen uses a small `UiState` (Loading / Loaded / Error).
- **Combo category.** `Category.pairedWith` turns on pairing. `ResultsScreen.pairWithFood` takes a fetch function. Near the car, that function returns a wide pool of stations (25) and food places (50 per chain). Along a route, it returns the corridor search. It accepts whatever Photon returns, because `required = 1` skips the slow Overpass widening. `Combos.pair` then keeps the stations that have food within `MAX_PAIR_METERS`. That costs one request per chain rather than one per station. Each row is titled with the food chain next door, because "Circle K + McDonald's" is too wide for the panel.
- **Row height.** Each row is a title plus one line: a `DistanceSpan`, " · ", then a `DurationSpan`. In the portrait panel that lets four rows fit without scrolling. The address gets its own line only when there are three or fewer rows. Use `SPAN_EXCLUSIVE_EXCLUSIVE` on spans in a `SpannableStringBuilder`: inclusive spans stretch over any text appended later, and the host then drops them.
- **`StationRepository`** finds places of a `Brand`. It queries the Photon geocoder (`photon.komoot.io`, no key) first.
  - If Photon is unreachable, it uses `Nominatim` (`nominatim.openstreetmap.org`). That applies near the car (a 15 km box), and along a route for each segment whose Photon request failed.
  - Nominatim is only called when Photon fails, not when it merely returns few results. Its policy also forbids search-as-you-type. That is fine here, because `DestinationSearch` is only called on an explicit submit.
  - As a last resort near the car, it uses OpenStreetMap's Overpass API, trying a list of endpoints, when the geocoders find too few stations. Results from both are merged by OSM id. Each Overpass search widens the radius (10 → 30 → 80 km) until there are enough results. The parsing and distance code sits in the `companion object` as pure functions so it can be unit tested on the JVM. The `org.json` test dependency exists because `android.jar` stubs it.
- **`Http`** holds the shared blocking GET/POST helper with timeouts and a User-Agent. It allows at most 2 requests in flight per host. For `nominatim.openstreetmap.org` it allows one at a time, at least 1.1 s apart, as its usage policy requires. During testing, Photon refused connections from this machine after bursts of parallel route searches (`ConnectException`, curl exit 7). If that happens again, wait it out rather than debugging the code.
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
- **Emulator testing.** The usual test device is the AVD `Volvo_XC40_Portrait_API_35`: 768×1024 portrait, AAOS API 35 with Google Play, set to Swedish.
  - **Screenshots.** The AVD has a second (cluster) display, and the IDE screenshot tool may capture that one. To capture the main display, get its id from `adb shell dumpsys SurfaceFlinger --display-id` (first line), then run `adb exec-out screencap -p -d <id>`. Write each capture to a new file name, because re-reading the same path can return a cached image.
  - **Typing.** The Swedish keyboard autocorrects `adb shell input text`, so check a screenshot before tapping results.
  - **Navigation.** Tapping a result row starts Google Maps navigation, which stays active over the launcher. End it from the map's ✕ → *Avsluta navigering*.
  - **Mixed-up icons after a reinstall.** The templates host caches icons by resource id. When new drawables shift the ids, it can show the wrong icons, for example a burger on an arrow button. Restart the host with `adb shell am force-stop --user 10 com.google.android.apps.automotive.templates.host`.
  - **Keyboard language.** Both the keyboard layout and the app's language follow the system language. The app can't choose a keyboard.
- **Application ID.** `applicationId` is `io.github.hbakesson.energi`, the Play package name. Never change it. `namespace` (the code package `com.example.nearestcirclek`) is separate, and can stay.
- **Release signing.** `bundleRelease` signs with the upload key from `~/.android/keystores/energi-upload.properties` (store file, passwords, alias `upload`), or the file given with `-PenergiSigningProperties`. Without the file, the release build is unsigned. Never put keys or passwords in the repo; `.gitignore` excludes `*.jks`, `*.keystore` and `keystore.properties`. Raise `versionCode` for each Play upload.
- **Play tracks.** The manifest's `uses-feature android.hardware.type.automotive required="true"` must stay. Because of it, Play only accepts the bundle on the dedicated Android Automotive OS tracks (form factor added under Advanced settings). An upload to the phone track fails with "can't require the feature android.hardware.type.automotive", which is a Play Console setting, not a code bug. The deobfuscation-file warning is expected while minify is off.
- Since the `applicationId` changed, the emulator may still have the old debug app `com.example.nearestcirclek` installed next to the new one. Uninstall it with `adb uninstall com.example.nearestcirclek`.

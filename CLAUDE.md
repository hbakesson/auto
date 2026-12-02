# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Project

An Android Automotive OS app, "Energi" (the same name in every language), written in Kotlin with a single `:app` module. It shows driving distance and time to the nearest fuel stations (fuel button), to the nearest burger places (burger button), or to fuel stations with a burger place within 500 m (combo button). The driver picks the chains in the settings: any of the ten largest fuel chains and the five most common burger chains in Sweden, with one of each starred as primary. The defaults are Circle K, and Max (primary) plus McDonald's. Without a destination, the app searches near the car. With a destination the driver searched for, it searches along the driving route there and ranks places by the detour a stop adds. The target car is a Volvo XC40 (2024) with Google built-in. See README.md for distribution notes: the app reaches the car through Play internal testing, not ADB.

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
  - `ic_fuel_pump`, `ic_burger`, `ic_fuel_burger`, `ic_destination`, `ic_detour`, `ic_arrow_up`, `ic_arrow_down`, `ic_settings` (gear), `ic_star`, `ic_star_outline`, `ic_checked`, `ic_unchecked` and `ic_back`, shown as `CarIcon`s.
  - The adaptive launcher icon: `ic_launcher`, built from `_background` and `_foreground`.
  - The host draws row icons in a fixed box. So `ic_fuel_pump`, `ic_burger` and `ic_fuel_burger` wrap their paths in a `<group>` that scales the drawing to fill the 48-unit viewport edge to edge, with no padding. `ic_fuel_burger` puts the pump top left and the burger bottom right, because side by side they'd be tiny in a square box. Keep that when editing the art: recompute the group's scale and translate from the paths' bounds.
- **`HomeScreen`** is a `SearchTemplate`, so the destination field (with the host's voice input) sits on top. With no submitted search it lists, in order:
  - The "Max avvikelse från rutt" row (`detourRow`), showing the current value (default 3 km). It has down and up arrows as row actions (`Row.addAction`, Car API 6+) that step `Settings.maxDetourKm` by 1 km. On older hosts, tapping the row steps up and wraps. Pressing an arrow at the 1 or 10 km limit shows a `CarToast`.
  - The chosen destination, if one is set. Tapping it clears the destination.
  - Three rows with a large icon (`Row.IMAGE_TYPE_LARGE`) and a one-word title, and no secondary text: Bensin, Burgare, Ett stopp (combo). The driver glances at this while driving, so the icon does the talking.

  It also asks for location permission through `CarContext.requestPermissions`. A small gear (`ic_settings`) in the template's `ActionStrip`, right of the search field, opens `SettingsScreen`.

  **Layout limits (agreed with the user).** A search field exists only in `SearchTemplate`, which shows rows only. The host draws dividers between rows and caps the size of row icons. A `GridTemplate` has no dividers, but it can't hold a search field, and the host sets tile size: four small tiles per row in portrait. Custom drawing isn't allowed for POI apps, so big full-screen tiles aren't possible. A grid home with search on a second screen was tried and rejected in favour of search on top. When nothing is found along a route, the empty message names the detour used and suggests raising it.

  Destination search runs **only on submit** (Return, the keyboard's ✓, or voice input). `onSearchTextChanged` just records the text, and only refreshes the template when the field is cleared, which returns to the home list. Don't search or `invalidate()` while the driver types: a newer templates host clears the field whenever the template refreshes. A submitted search lists its matches (`submitted != null`), and picking one sets the destination. The host also ignores `setInitialSearchText` changes while the field is showing.
- **`SettingsScreen`** uses a `TabTemplate` (Car API 6+) with two tabs, "Bensinstationer" (`ic_fuel_pump`) and "Hamburgare" (`ic_burger`). Each tab is a `ListTemplate` with one row per `Brand` of that `Brand.Kind`, in enum order (largest chain first). On older hosts it falls back to one `ListTemplate` with both sections and a back arrow. The host enforces some things the library doesn't check:
  - A `TabTemplate` must use `Action.APP_ICON` as its header action, so there is no back arrow. The car has no back button, and the host doesn't show a tab list's `ActionStrip` either. So each tab starts with a **"Klar" row** (`ic_back`) that calls `finish()`. Don't remove it, or the driver is stuck in the settings.
  - The host **crashes** (`IllegalStateException: Either the title or start header action must be set`) on a tab's `ListTemplate` without a title. It gets one even though it isn't shown.
  - A `ListTemplate` `ActionStrip` allows only one titled action, so two titled "tab" buttons there aren't possible.
  - Tapping a row turns the chain on or off with `Settings.toggle`. At least one chain per kind stays on; otherwise a `CarToast` appears.
  - The star row action (Car API 6+) calls `Settings.setPrimary`. On older hosts, tapping a row cycles off → on → primary → off.
  - The state is shown in the **row image**: `ic_star` for primary, `ic_checked` for chosen, `ic_unchecked` for off. The star button always uses `ic_star_outline`. The templates host doesn't redraw row-action icons when a template refreshes, though it does redraw row images, so never put changing state in an action icon.
  - `Settings` stores the chosen chains and the primary per kind in SharedPreferences. `chosen(kind)` returns the primary first.
- **`Brand.kt`** defines 10 fuel and 5 burger `Brand`s: McDonald's, Max Burgers (its Google Maps name; `shortName` "Max"), Burger King, Sibylla and Bastard Burgers. Removing a `Brand` is safe, because `Settings` ignores stored names it no longer knows. Each has a `kind`, a brand name as shown in Google Maps, a `shortName` used where a row is too narrow, a Photon query, a `nameMatch` regex and an Overpass regex. Burger kinds accept OSM `amenity` `fast_food` or `restaurant`, because several chains are mapped as restaurants. Photon gets one `osm_tag` filter per amenity, which it ORs together. `SearchPlan.of(category, settings)` turns a `Category` into `Group`s:
  - **Bensin and Burgare:** a group of the primary chain with 3 places, then one group of all the other chosen chains, which keeps the single best place.
  - **Ett stopp:** one group of all chosen fuel chains with 4 places, `pairedWith` all chosen burger chains.

  Every chosen chain costs one Photon request near the car, or one per route segment (up to 6) along a route, so ten chains along a route is slow.
- **`ResultsScreen`** takes a `Category`, builds its `SearchPlan` in `load()`, and draws a `PlaceListMapTemplate`. Markers for the first group are numbered 1, 2, 3. A place from another chain is marked with `Brand.markerLabel`, its initial: "M" for McDonald's, "P" for Preem. That template is allowed by the `androidx.car.app.MAP_TEMPLATES` permission and the `POI` category. Without a destination (`nearCar`), it finds places near the car. `RouteRepository.fromOrigin` adds driving distance and time with one OSRM `table` request (`router.project-osrm.org`). A few extra candidates are fetched, and the fastest to drive to are kept. With a destination (`alongRoute`), it works in four steps:
  1. `RouteRepository.path` gets the route line.
  2. `StationRepository.alongRoute` searches Photon with a `bbox` for each `Corridor` segment, in parallel, at most 6 segments. It keeps places within the driver's max detour of the line. That is `Settings.maxDetourKm`, stored in SharedPreferences: default 3 km, range 1–10 km.
  3. `RouteRepository.via` makes one table request for car→place and place→destination. That gives the detour, capped at `MAX_VIA_CANDIDATES` because the demo server's table limit is 100 coordinates.
  4. It keeps the smallest detours, then sorts them by time from the car.

  `load()` reads `maxDetourKm` once into `UiState.Loaded.detourKm`. The map title then starts with it, for example "≤ 3 km · Bensin". The value goes first because the host truncates titles after about 17 characters, and the action strip isn't used for it because newer hosts hide the strip until the map is touched. If the route fails it shows `route_failed`. Row titles show the detour as "Max +2 min", using `Brand.shortName`, so McDonald's becomes "McD" to stay on one line. Rows show `DistanceSpan` and `DurationSpan`, and fall back to straight-line distance if OSRM fails. A row tap fires `CarContext.ACTION_NAVIGATE` with a `geo:` URI. The screen uses a small `UiState` (Loading / Loaded / Error).
- **Combo category.** `SearchPlan.pairedWith` turns on pairing. `ResultsScreen.fetchGroup` fetches every chain in a group in parallel and merges the results. `pairWithFood` takes a fetch function. Near the car, that function returns a wide pool of stations (25) and food places (50 per chain). Along a route, it returns the corridor search. It accepts whatever Photon returns, because `required = 1` skips the slow Overpass widening. `Combos.pair` then keeps the stations that have food within `MAX_PAIR_METERS`. That costs one request per chain rather than one per station. With one fuel chain, each row is titled with the food chain next door, because "Circle K + McDonald's" is too wide for the panel. With several fuel chains, it is titled with both short names, for example "OKQ8 + Max".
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

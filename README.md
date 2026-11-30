# Soppa

An Android Automotive OS (AAOS) app for cars with Google built-in, such as the Volvo XC40 (2024). It shows how far it is, and how long it takes to drive, to the nearest:

- **Fuel pump:** the three nearest Circle K stations.
- **Burger:** the three nearest Max restaurants, followed by the nearest McDonald's.
- **Fuel + Burger:** the four nearest Circle K stations that have a Max or McDonald's within 500 m, so you can refuel the car and yourself in one stop. Each row is titled with the burger chain next door; tapping it navigates to the Circle K.

Result rows show only the name, distance and driving time, so all four results fit in the portrait map panel without scrolling. The address is shown only when there are three results.

The search field at the top takes a destination, by typing or with the car's voice input. Once you pick one, all three buttons look for places **on the way** there instead of near the car:

- The app gets the driving route from OSRM and searches Photon in up to six pieces along it. Only places within 2 km of the road count.
- One OSRM table request then gives, for each place, the drive from the car and the **detour**: car → place → destination, minus car → destination.
- The places with the smallest detour are kept and listed in the order you reach them. A row shows the detour in its title, for example "Max +2 min", and nothing when the detour is under a minute. When the full name plus detour is too wide, McDonald's is shortened to "McD".

Distances and times are always counted from the car. Tap a place to navigate to it in the car's navigation app.

## How it works

- The app is built with the [Car App Library](https://developer.android.com/training/cars/apps) (`androidx.car.app` 1.7.0). It uses the **POI** category.
- The car's own templates host draws everything in the car's style. The home screen is a `SearchTemplate` with two large stylised icons: a fuel pump and a burger. The icons are vector drawables, Android's equivalent of SVG. Results appear in a `PlaceListMapTemplate` with numbered markers, and the extra McDonald's is marked **M**.
- Place data comes from OpenStreetMap, with no API key. The app first asks the [Photon](https://photon.komoot.io) geocoder for places of the chain near the search point, which takes one fast request. Destination search uses Photon too.
- Driving distance and time come from the public [OSRM](https://project-osrm.org) demo server, in one request for all places. If OSRM is unavailable, the app shows straight-line distance only. If Photon fails or finds fewer than three, it falls back to the public [Overpass API](https://wiki.openstreetmap.org/wiki/Overpass_API). That search covers a 10 km radius first, then 30 km, then 80 km.
- Tapping a station sends a `geo:` intent with `CarContext.ACTION_NAVIGATE` to the car's navigation app (Google Maps on Volvo).

## Requirements

- Android Studio. Its bundled JDK is used for the command-line builds below.
- Android SDK platform 37.
- To run on an emulator: an **Android Automotive** system image (see [Testing on the emulator](#testing-on-the-emulator)).

## Build & test

```sh
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
./gradlew assembleDebug        # APK in app/build/outputs/apk/debug/
./gradlew testDebugUnitTest    # JVM unit tests
./gradlew lintDebug
./gradlew installDebug         # onto a running AAOS emulator
```

## Testing on the emulator

### 1. Install an Automotive system image
1. Open **Android Studio → Settings → Languages & Frameworks → Android SDK** (or use the SDK Manager icon).
2. On the **SDK Platforms** tab, tick **Show Package Details** in the bottom-right corner.
3. Expand the newest Android version that has an Automotive image and select **Android Automotive with Google Play, ARM 64 v8a System Image**. Choose ARM 64 on Apple Silicon Macs. The Google Play variant includes Google Maps, so tapping a station actually starts navigation.
4. Click **Apply** to download it.

For an emulator that looks like the car's screen, Volvo publishes its own images through an extra SDK update site. The instructions are on the Volvo Cars developer portal (developer.volvocars.com).

### 2. Create the virtual device
1. Go to **Device Manager → + → Create Virtual Device**.
2. Pick the **Automotive** category on the left and a device, for example *Automotive (1408p landscape)*.
3. Select the Automotive image you downloaded and click **Finish**.

#### Optional: a portrait device closer to the XC40
The XC40's centre display is portrait, and `PlaceListMapTemplate` lays out the list and map differently in portrait. To test that layout, create a custom hardware profile:
1. In **Create Virtual Device**, pick the **Automotive** category and click **New Hardware Profile**.
2. Set **Device Type** to *Android Automotive*, the screen to **9"** at **768 × 1024**, and allow only the **Portrait** state.
3. Select the new profile and the same Automotive image (API 35, Google Play, ARM 64). Name it, for example, `Volvo_XC40_Portrait_API_35`.

The size and resolution are approximate. If Volvo's specification gives different values, use those.

### 3. Run the app
1. Open this folder in Android Studio and wait for Gradle sync to finish.
2. Select the emulator in the device list and click **Run ▶** with the `app` configuration. Alternatively, run `./gradlew installDebug` and open **Nearest Circle K** from the emulator's app launcher.
3. Tap **Grant access** and allow location access.

### 4. Set a location
The emulator has no real GPS.
1. Click **⋯ (Extended controls)** in the emulator's side panel and choose **Location**.
2. Search for or click a place on the map, for example in Stockholm, and click **Set location**.
3. Tap **Refresh** in the app.

### Troubleshooting
| Symptom | Likely cause |
|---|---|
| "Couldn't load places" | Both Photon and every Overpass server failed, or the emulator has no internet. Wait a moment and tap **Retry**. |
| "Waiting for the car's location…" on a new emulator | Location is off for the driver profile, or the app lacks permission. Turn on location in the emulator's settings, tap **Grant access**, and set a location (step 4). |
| "Waiting for the car's location…" | No location has been set. Do step 4, then tap **Retry**. |
| Nothing happens when you tap a station | No navigation app is installed. This is common on images without Google Play. |

To see the app's logs, filter Logcat on `tag:NearbyStations`.

## Getting it into the XC40

Production Volvo cars don't allow ADB sideloading. The usual way to install a third-party app is through Google Play:

1. In Play Console, create an app and enable the **Android Automotive OS** form factor.
2. Change `applicationId` in `app/build.gradle.kts`. Play rejects `com.example.*`.
3. Upload a signed release bundle (`./gradlew bundleRelease`) to the **internal testing** track and add your Google account as a tester.
4. Google reviews AAOS apps against the [car app quality guidelines](https://developer.android.com/docs/quality-guidelines/car-app-quality). Once the review passes, the app appears in Play Store in the car for the testers you added.

## Known limitations

- Photon, Overpass and OSRM are free public services with no uptime guarantee. The OSRM demo server is meant for light use only. The app falls back from one to the other, but it can still fail with "Couldn't load stations". For dependable use, switch to a paid places API or host your own instance.
- Photon ranks results by a mix of relevance and proximity. In areas where a chain's places are sparse, it can miss a nearby one; the Overpass fallback covers that only when Overpass is up.
- Station coverage and names depend on how complete the OpenStreetMap data is.
- After you pick a destination, the search field keeps the text you typed until you go back to the home screen. The car's host doesn't let the app replace text in a field that is showing. The destination row below the field shows what was picked.

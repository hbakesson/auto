# Nearest Circle K

An Android Automotive OS (AAOS) app for cars with Google built-in, such as the Volvo XC40 (2024). It shows a map with the three nearest Circle K fuel stations. Tap a station to start navigation to it in the car's navigation app.

## How it works

- The app is built with the [Car App Library](https://developer.android.com/training/cars/apps) (`androidx.car.app` 1.7.0). It uses the **POI** category.
- The car's own templates host draws the map using `PlaceListMapTemplate`. The app supplies three rows, one marker each (labelled 1–3), and the host renders the rows as tappable buttons.
- Station data comes from OpenStreetMap, with no API key. The app first asks the [Photon](https://photon.komoot.io) geocoder for Circle K fuel stations near the car, which takes one fast request. If Photon fails or finds fewer than three, it falls back to the public [Overpass API](https://wiki.openstreetmap.org/wiki/Overpass_API). That search covers a 10 km radius first, then 30 km, then 80 km.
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
| "Couldn't load stations" | Both Photon and every Overpass server failed, or the emulator has no internet. Wait a moment and tap **Retry**. |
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

- Photon and Overpass are free public services with no uptime guarantee. The app falls back from one to the other, but it can still fail with "Couldn't load stations". For dependable use, switch to a paid places API or host your own instance.
- Photon ranks results by a mix of relevance and proximity. In areas where Circle K stations are sparse, it can miss a nearby one; the Overpass fallback covers that only when Overpass is up.
- Station coverage and names depend on how complete the OpenStreetMap data is.
- The launcher icon is a placeholder.

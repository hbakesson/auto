# Nearest Circle K

An Android Automotive OS (AAOS) app for cars with Google built-in, such as the Volvo XC40 (2024). It shows a map with the three nearest Circle K fuel stations. Tap a station to start navigation to it in the car's navigation app.

## How it works

- The app is built with the [Car App Library](https://developer.android.com/training/cars/apps) (`androidx.car.app` 1.7.0). It uses the **POI** category.
- The car's own templates host draws the map using `PlaceListMapTemplate`. The app supplies three rows, one marker each (labelled 1–3), and the host renders the rows as tappable buttons.
- Station data comes from OpenStreetMap through the public [Overpass API](https://wiki.openstreetmap.org/wiki/Overpass_API). This needs no API key. The app searches a 10 km radius first, then 30 km, then 80 km, until it has found three stations.
- Tapping a station sends a `geo:` intent with `CarContext.ACTION_NAVIGATE` to the car's navigation app (Google Maps on Volvo).

## Requirements

- Android Studio. Its bundled JDK is used for the command-line builds below.
- Android SDK platform 37.
- To run on an emulator: an **Android Automotive** system image. Install one in Android Studio under SDK Manager → SDK Platforms → "Show package details" → *Android Automotive with Google APIs*. Volvo also publishes its own emulator images through an SDK update site.

## Build & test

```sh
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
./gradlew assembleDebug        # APK in app/build/outputs/apk/debug/
./gradlew testDebugUnitTest    # JVM unit tests
./gradlew lintDebug
./gradlew installDebug         # onto a running AAOS emulator
```

To set a location on the emulator, open Extended controls → Location.

## Getting it into the XC40

Production Volvo cars don't allow ADB sideloading. The usual way to install a third-party app is through Google Play:

1. In Play Console, create an app and enable the **Android Automotive OS** form factor.
2. Change `applicationId` in `app/build.gradle.kts`. Play rejects `com.example.*`.
3. Upload a signed release bundle (`./gradlew bundleRelease`) to the **internal testing** track and add your Google account as a tester.
4. Google reviews AAOS apps against the [car app quality guidelines](https://developer.android.com/docs/quality-guidelines/car-app-quality). Once the review passes, the app appears in Play Store in the car for the testers you added.

## Known limitations

- The public Overpass servers are sometimes overloaded. The app tries three servers in turn, but it can still fail with "Couldn't load stations". For dependable use, switch to a paid places API or host your own Overpass instance.
- Station coverage and names depend on how complete the OpenStreetMap data is.
- The launcher icon is a placeholder.

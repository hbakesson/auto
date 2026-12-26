# Energi

An Android Automotive OS (AAOS) app for cars with Google built-in, such as the Volvo XC40 (2024). Its name, Energi, covers both kinds of refuelling it helps with: the car and the driver. The home screen, titled **Energi**, has three rows with a large icon and a single word, and a small gear top right for the settings:

- **Bensin** (fuel pump): stations of your chosen fuel chains.
- **Burgare** (burger): places of your chosen burger chains.
- **Ett stopp** (pump + burger): fuel stations with one of your burger chains within 500 m, so you can refuel the car and yourself in one stop.

Each opens a second screen that asks where to look:

- **Längs denna vägen (E4)**: ahead on the road you're driving on. The road number is filled in when the direction is already known.
- **Mot destinationen**: along the route to a destination you search for. The last destination is shown as the row's second line.
- **Rakt av närmast**: nearest to the car, in any direction.

The results are a map with up to four rows: the first three places of your **primary** (★) chain, numbered 1–3, then the first place of any other chain you chose, marked with its initial ("M" for McDonald's). Each row shows the driving distance and time from the car. Tap a row to navigate there in the car's navigation app. The map title starts with the max detour used, for example **≤ 3 km · Bensin**.

### Längs denna vägen

1. The app takes a GPS fix. While the car is moving, its bearing is the direction of travel. Otherwise it takes a second fix 4 s later and uses the direction between the two. Meanwhile it shows *Kör en bit så att färdriktningen syns*, which closes by itself once the direction and the road are known. If the car hasn't moved, it says it couldn't tell which road you're on, with **Försök igen**.
2. With the direction, it follows the road you're on by its number (or name) up to 80 km ahead. Short stretches on other roads, up to the max detour long, such as roundabouts and slip roads, count as the same road. Where the road changes number or name, the search ends: places beyond it aren't shown, and nothing behind the car is either.
3. It lists the first three places of the primary chain you pass, then the first place of any other chosen chain. For **Ett stopp**, primary means your primary fuel chain next to your primary burger chain.

### Mot destinationen

The destination screen has a search field on top (*Vart ska du?*), by typing or with the car's voice input. Type the whole destination and press Return (the keyboard's ✓); nothing is looked up while you type. Pick a match, and the results show places along the route there.

- **Bensin and Burgare:** the route comes from Google Routes (traffic aware), or OSRM without a Google key. The list is the first three places of the primary chain you pass on the route, then the first place of any other chosen chain. Nothing beside or behind the car is shown.
- **Ett stopp:** the route comes from OSRM, and the stops that add the least time are kept, listed in the order you reach them. A row shows the detour in its title, for example "Max +2 min".

### Max detour

A place counts only if it is within the **max detour** (*Max avvikelse från rutt*) of the road or route, measured in a straight line. The default is 3 km. Change it under **Settings › GPS** with the down and up arrows, in 1 km steps from 1 to 10 km. If nothing is found, the message suggests raising it.

### Choosing chains

The gear opens the settings, with three tabs:

- **Bensinstationer:** the ten largest fuel station chains in Sweden (Circle K, OKQ8, Preem, St1, Ingo, Qstar, Tanka, Shell, Bilisten, Din-X).
- **Hamburgare:** the five most common burger chains (McDonald's, Max Burgers, Burger King, Sibylla, Bastard Burgers).
- **GPS:** the max detour.

Names are as they appear in Google Maps. Tap **Klar** at the top of a tab to go back.

- Tap a chain to turn it on (✓) or off (○). At least one of each kind stays on.
- Tap the ☆ at the end of a row to make that chain your **primary** one (★). The primary chain gets the top three places in the results.
- The defaults are Circle K (primary) and Ingo for fuel, and Max (primary) and McDonald's for burgers.
- Every chain you add is one more search, so many chains along a long route make results slower.

Result rows show only the name, distance and driving time, so all four results fit in the portrait map panel without scrolling. The address is shown only when there are three results or fewer.

## How it works

- The app is built with the [Car App Library](https://developer.android.com/training/cars/apps) (`androidx.car.app` 1.7.0). It uses the **POI** category.
- The car's own templates host draws everything in the car's style. The home screen is a `ListTemplate` with three large stylised icons: a fuel pump, a burger, and the two together. The destination search is a `SearchTemplate`, and the settings a `TabTemplate`. The car draws thin dividers between rows and decides how large the icons are; apps in the POI category can't draw their own layout. Results appear in a `PlaceListMapTemplate` with numbered markers, and the place from another chain is marked with its initial, such as **M**.
- The icons and the launcher icon are vector drawables, Android's equivalent of SVG. The launcher icon is a white pin with a light-blue pump on dark slate.
- The UI text is in English and Swedish and follows the car's language. The app name, "Energi", is the same in both.
- Place data comes from OpenStreetMap, with no API key, through the [Photon](https://photon.komoot.io) geocoder. Destination search uses Photon too. Along a road or route, Photon is searched in pieces of about 20 km. Photon returns at most 50 places per request, so a piece whose answer is full (a town with many burger places) is halved and searched again, up to twice.
- If Photon is unreachable, the app falls back to [Nominatim](https://nominatim.org), OpenStreetMap's own geocoder. It is used for places near the car, for each piece of a route, and for destination search.
- Nominatim's [usage policy](https://operations.osmfoundation.org/policies/nominatim/) allows at most one request per second and no search-as-you-type. The app enforces the rate. Destination search only runs when you press Return (the keyboard's ✓) or use voice input, never while you type, so the fallback is allowed there.
- Near the car, if the geocoders still find too few places, the app tries the public [Overpass API](https://wiki.openstreetmap.org/wiki/Overpass_API) as a last resort, searching a 10 km radius, then 30 km, then 80 km.
- With a Google API key in the build, routes towards a destination and driving distances and times come from the [Google Routes API](https://developers.google.com/maps/documentation/routes) (`computeRoutes` and `computeRouteMatrix`, traffic aware). The key is restricted to the app by its package name and signing certificate (debug, upload and Play app signing SHA-1).
- Without a key, or if Google fails, they come from the public [OSRM](https://project-osrm.org) demo server. The road ahead for *Längs denna vägen* always comes from OSRM, which gives each step's road number. If neither can give times, the app shows straight-line distance only.
- The app sends at most two requests at a time to each of these services, because they block clients that send bursts of requests.
- Tapping a place sends a `geo:` intent with `CarContext.ACTION_NAVIGATE` to the car's navigation app (Google Maps on Volvo).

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

For an emulator that looks like the car's screen, Volvo publishes its own images through an extra SDK update site. The instructions are on the Volvo Cars developer portal: [Android emulator XC40](https://developer.volvocars.com/in-car-apps/android-emulator-xc40). At the time of writing, that image was Android 11 (API 30) and in beta.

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
2. Select the emulator in the device list and click **Run ▶** with the `app` configuration. Alternatively, run `./gradlew installDebug` and open **Energi** from the emulator's app launcher.
3. Tap **Allow location** (*Tillåt plats*) and allow location access.

### 4. Set a location
The emulator has no real GPS.
1. Click **⋯ (Extended controls)** in the emulator's side panel and choose **Location**.
2. Search for or click a place on the map, for example in Stockholm, and click **Set location**.
3. Tap **Refresh** in the app.

You can also set the location from a terminal: `adb emu geo fix 18.0687 59.3294`. The order is longitude, then latitude.

### 5. Optional: Swedish text and keyboard
The app can't choose the keyboard layout, because the car's own keyboard is used. Both the keyboard and the app text follow the system language. In the emulator, open **Settings → System → Languages** and pick **Svenska (Sverige)**. You then get the Swedish layout with å, ä and ö, and the Swedish app text. In the car, set the car's language to Swedish.

### Troubleshooting
| Symptom | Likely cause |
|---|---|
| "Couldn't load places" | Both Photon and every Overpass server failed, or the emulator has no internet. Wait a moment and tap **Try again**. |
| Nothing happens while typing a destination | That's intended. Press Return (✓) to search. |
| "Search failed" | Both Photon and Nominatim are unreachable, or there's no internet. Photon has refused connections after bursts of requests during testing. Check with `curl https://photon.komoot.io/api/?q=test`. |
| Slow results along a route | Photon is unreachable, so each route piece is searched through Nominatim, at one request per second. |
| "Couldn't find a route to the destination" | OSRM is unavailable or found no road route. Tap **Try again**, or clear the destination. |
| "Waiting for the car's location…" | No location has been set, or on a new emulator, location is off for the driver profile or the app lacks permission. Turn on location in the emulator's settings, tap **Allow location**, set a location (step 4), then tap **Try again**. |
| "Couldn't tell which road you're on" | The car didn't move between the two fixes. In the emulator, send one `geo fix` on the road before tapping *Längs denna vägen* and a second one a little ahead within 4 s. |
| Drive times fail with a Google key | The key's restriction doesn't list this build's signing SHA-1, or the Routes API isn't enabled. Logcat shows "Drive times failed". |
| Nothing happens when you tap a station | No navigation app is installed. This is common on images without Google Play. |

To see the app's logs, filter Logcat on `tag:NearbyStations`.

## Getting it into the XC40

Production Volvo cars don't allow ADB sideloading. The usual way to install a third-party app is through Google Play:

1. In Play Console, create an app named **Energi** with the package name **`io.github.hbakesson.energi`**. That is the `applicationId` in `app/build.gradle.kts`, and it can never change once the app is on Play. Then enable the **Android Automotive OS** form factor.
2. Build the signed bundle with `./gradlew bundleRelease`. It is written to `app/build/outputs/bundle/release/app-release.aab`.
   - It is signed with the **upload key** in `~/.android/keystores/energi-upload.jks`. The passwords are in `energi-upload.properties` next to it.
   - Both files are outside the repo on purpose. Back them up somewhere safe, such as a password manager.
   - With Play App Signing, Google holds the real app signing key. A lost upload key can be reset through Play support, but that takes days.
   - To use a key file somewhere else, pass `-PenergiSigningProperties=/path/to/file`. Without the file, release builds are unsigned.
3. Upload the bundle to the **Android Automotive OS internal testing** track, not the ordinary (phone) one:
   - First add the form factor: **Test and release → Advanced settings → Form factors → Add form factor → Android Automotive OS**.
   - Then open **Test and release → Testing → Internal testing**, switch the form-factor selector at the top right to **Android Automotive OS**, and click **Create new release**.
   - Add your Google account, the one signed in in the car, under **Testers** for that track.
   - Raise `versionCode` before every new upload.
4. Google reviews AAOS apps against the [car app quality guidelines](https://developer.android.com/docs/quality-guidelines/car-app-quality). Once the review passes, the app appears in Play Store in the car for the testers you added.

### Play Console messages
| Message | What to do |
|---|---|
| *APKs and bundles can't require the feature android.hardware.type.automotive* (*APK-filer och arkiv får inte kräva följande funktioner…*) | The bundle was uploaded to the phone track. Discard that draft release and upload to the Android Automotive OS track (step 3). Keep the `uses-feature` in the manifest: it is what limits the app to cars. |
| *No deobfuscation file is associated with this App Bundle* | Ignore it. Code shrinking (R8) is off (`isMinifyEnabled = false`), so there is no mapping file to upload. |
| *Version code 1 has already been used* | Raise `versionCode` in `app/build.gradle.kts` and run `bundleRelease` again. |

## Known limitations

- Photon, Overpass and OSRM are free public services with no uptime guarantee. The OSRM demo server is meant for light use only, and Photon may block clients that send too many requests.
- When Photon is down, the Nominatim fallback is slower: one request per second. Along a route, the combo button needs up to 18 requests. Overpass isn't used along routes, because it is too slow for that many requests.
- Google Routes requests are billed above the monthly free quota. A budget alert and daily quotas on the Routes API in the Cloud project keep the cost in check.
- For dependable place search in the car, switch to a paid places API, for example Google Places, or host your own Photon instance.
- Photon ranks results by a mix of relevance and proximity. In areas where a chain's places are sparse, it can miss a nearby one. Near the car, the Overpass fallback covers that only when Overpass is up.
- **Ett stopp** near the car pairs only the 25 stations and 50 places per burger chain nearest the car. Along a road or route it uses those within the max detour. In rural areas a matching station further away can be missed.
- Along a route, a burger place further from the road than the max detour (plus 500 m along this road) isn't considered, even if it's next to a station that is within it.
- *Längs denna vägen* needs the car to move a little before it can tell the direction. Standing still, it can't search.
- Station coverage and names depend on how complete the OpenStreetMap data is.
- The car's host decides how large the home screen icons are and draws dividers between rows. Big, full-screen tiles together with a search field aren't possible with the car's templates.
- After you pick a destination, the search field keeps the text you typed until you leave the destination screen. The car's host doesn't let the app replace text in a field that is showing.

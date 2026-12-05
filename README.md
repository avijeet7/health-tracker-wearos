# Health Tracker (Wear OS)

A standalone Wear OS app that reads metrics from the watch's own sensors via **Health Services**
and POSTs them straight to the Go backend (`../health-tracker-api`). No phone app is involved.

## Pairing
The watch logs in with a pairing code instead of an API key:
1. On first launch (or after **Unpair**) the app calls `POST /v1/pair/start` and shows a 6-digit code
   with "Enter at `<host>/devices`".
2. Sign in on the backend's website, open `/devices` and type the code.
3. The watch polls `POST /v1/pair/poll` every 5 s. When the code is accepted it saves the device token
   (DataStore, encrypted with an AES-256-GCM key held in the Android Keystore; see `TokenCipher.kt`) and
   switches to the main screen. Expired codes are replaced automatically. Tokens stored in plaintext by
   older builds are encrypted on first use.

Uploads go to `POST /v1/metrics` with `Authorization: Bearer <token>`. If the server answers 401
(token revoked), the token is cleared and the pairing screen shows again; queued samples are kept
and uploaded after re-pairing. The **Unpair** chip on the main screen clears the token by hand.
While unpaired, data is still collected (once permissions are granted) and waits in the queue.

## What it collects
- **Passive (background)**: every data type the watch reports in
  `PassiveMonitoringCapabilities.supportedDataTypesPassiveMonitoring` (except `LOCATION`), typically
  heart rate, steps, daily steps, calories, daily calories, distance, daily distance, floors, daily floors
  and elevation. Passive heart rate needs the background permission. Health Services batches these and
  delivers them to `PassiveDataService` even when the app is closed.
- **User activity state**: `USER_ACTIVITY` samples (value 1, unit `ASLEEP` / `EXERCISE` / `PASSIVE` /
  `UNKNOWN`) whenever the state changes, if the watch supports it.
- **Live**: while the app is on screen, heart rate is measured continuously and queued every 5 s.

Type names are the Health Services constant names in UPPER_SNAKE (`STEPS_DAILY`, `CALORIES_DAILY`,
`DISTANCE_DAILY`, `FLOORS_DAILY`, `ELEVATION_GAIN`, …), except heart rate, which is `HEART_RATE`.
Known types get a unit (`BPM`, `count`, `kcal`, `m`, `floors`, …); unknown ones are sent with unit `""`.
The main screen lists the registered types; logcat shows `Registered passive types: [...]`.

**Not available through Health Services:** SpO2, stress, sleep stages, skin temperature, ECG and
body composition on Galaxy watches are Samsung-only. They need Samsung's Health Data SDK
(Samsung Health partner access), which this app doesn't use.

## Uploads and battery
Samples are buffered in a file on the watch (`SampleQueue`) and uploaded by WorkManager. They're
removed only after the server accepts them, so offline periods are fine; the server de-duplicates re-sends.
To save battery, new passive data only triggers an immediate upload if the last successful upload was
more than 30 min ago or more than 1000 samples are queued. Otherwise a periodic job uploads every 30 min.
**Upload now** uploads immediately.

## Server URL
Set at build time (`BuildConfig.SERVER_URL`); the first match wins:
1. `./gradlew installDebug -PserverUrl=https://<host>`
2. `serverUrl=...` in `local.properties` (not checked in), e.g. `serverUrl=https://<your-host>`
3. Default: debug builds `http://10.0.2.2:8080` (this PC as seen from the emulator), release builds
   production, `https://209-38-126-154.sslip.io`.

Plain HTTP is allowed only in debug builds (`src/debug/res/xml/network_security_config.xml`); release
builds are HTTPS-only.

## Releasing to Google Play
The watch app shares the package `com.avijeet.healthtracker`, the Play listing and the upload key with
the phone app ([health-tracker-app](https://github.com/avijeet7/health-tracker-app), whose
`store/PLAY_STORE.md` has the listing kit). **Version codes must be unique across both**: the watch
uses `1-100` (`versionCode` in `app/build.gradle.kts`), the phone `101+`.

1. Bump `versionCode` / `versionName` in `app/build.gradle.kts`.
2. Build the signed bundle (the upload key stays outside the repo):
   ```powershell
   $env:HT_KEY_PROPERTIES = "G:\Projects\health-tracker\.secrets\key.properties"
   .\gradlew bundleRelease
   ```
3. In Play Console, add the Wear OS form factor (Advanced settings, Form factors) and upload
   `app/build/outputs/bundle/release/app-release.aab` to a Wear OS track.

## Run on the emulator
1. Start the backend (see `../health-tracker-api`).
2. Start a Wear OS 6 (API 36) emulator, then `./gradlew installDebug` (or Run in Android Studio).
3. Open the app and pair it (enter the code on the Devices page of the web or phone app), then **Grant permissions** → **Allow background**.
4. Feed fake sensor data: in the emulator's **Extended controls (⋯) → Wear Health Services**,
   enable heart rate etc. and pick an activity, or use adb:
   ```bash
   adb shell am broadcast -a "whs.USE_SYNTHETIC_PROVIDERS" com.google.android.wearable.healthservices
   adb shell am broadcast -a "whs.synthetic.user.START_WALKING" com.google.android.wearable.healthservices
   ```
5. Logs: `adb logcat -s UploadWorker PassiveDataService PassiveRegistration PairScreen`.

## Real Galaxy Watch notes
- Enable Developer options + Wi-Fi debugging on the watch, `adb connect <watch-ip>:<port>`, then install.
- The watch must reach the server: use the same Wi-Fi for a LAN address. Over the Bluetooth proxy
  through the phone, LAN addresses may not be reachable; a public https host works either way.
- Permissions on Wear OS 6 are the granular `android.permission.health.*` ones; on Wear OS 5 and
  lower the app uses `BODY_SENSORS` / `BODY_SENSORS_BACKGROUND` instead.

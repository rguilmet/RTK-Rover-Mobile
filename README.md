# RTK-Rover-Mobile

Native Kotlin + Jetpack Compose Android companion app for the [RTK_Rover](https://github.com/rguilmet/RTK-Rover) Waveshare ESP32-S3-Touch-LCD-3.5B GNSS field rover, communicating via **FICP v1.0.0** over BLE 5.0 (`Field_Instrument_Core`).

## Modules & Features (`v0.5.23`)

- **`:fic-ble-sdk`** (`fic-ble-sdk/`): Reusable FICP v1.0.0 Android BLE Central library (`FicBleClient`, `FicFrameCodec`, `FicStateStore`, `FicStreamChannel`, `FicFileTransferClient`) with split sequential `"settings"` + `"runtime"` snapshot requests in `FicBleClient` staying under the `1024 B` `FICP_MAX_PAYLOAD_LEN` ceiling.
- **`:app` (`Setup (Gear)` | `Map (GIS)` | `Guide (NAV)` | `Pins (PIN)` | `Waypoints (WP)` | `Level (CMP)` w/ Mobile Version Header + Always-Visible 3-Row `RoverStatusHeader`)**:
  - **Standalone Offline Phone GPS & Compass Mode:** Pure-SDK `PhoneLocationCompassProvider` (`LocationManager` + `GnssStatus` + `SensorManager` + `GeomagneticField`) automatically powers `Map` (`GIS`), `Guide` (`NAV`), NAV Audio (`TTS` + `Geiger` w/ pocketed `location` FGS), `Level` (`CMP`), and `Waypoints` (`WP`, tagged `PHONE_GPS`) whenever Rover BLE is disconnected -- using distinct **Dodger Blue (`#38BDF8`) `"P"`** markers & `PHONE GPS` header badges, pausing automatically when backgrounded unless Audio Guidance is active, yielding instantly on BLE `0x81` telemetry, and keeping `Pins` (`PIN`) strictly locked to BLE Rover RTK.
  - **Persistent 3-Row Status Header:** Row 1 shows Master RTK status pill, `MSV:`, sub-unit-aware accuracy (`+/-x.xx in/cm` or `ft/m`), live correction source (`LoRa:-XXdB` / `NTRIP` / `NO CORR`), and `Rover:XX%[+] X.XV`; Row 2 shows Rover-matched heading-source pill (`SLV FIX` / `SLV FLT` / `HDG CMP`), `SSV:`, unit-aware `BL:`, and `A:x.xs`; Row 3 shows `[BLE]` / `[NO BLE]` + `[POS]`.
  - **Settings & Link (`Setup`):** Uniform `StateToggleButton` (`ON` / `OFF`) toggles across cards covering BLE Link w/ `Snap + Health` and Rover-synced `IMP` / `SI` units, `WakeLock` / `Screen On`, decoupled Cellular NTRIP (`Auto-Start: ON/OFF` toggle + 1-tap `Start NTRIP` / `Stop NTRIP` stream action, `CRC24Q` -> `STREAM_RX`), `Rover Logging & Power` (two 3-across rows: `SERIAL` / `NMEA` / `RTCM` and `TELEM` / `IMU` / `TOUCH` + `AUTO` battery shutdown), LoRa / RTCM / Display / Screenshot (`0x87`, `0x88`, `0x20`), Pole Geometry & Audio (`Apply Lever Arm`, `TTS Voice`, `Geiger L/R`, `0x8A`, `0x20`), and FICP Logs.
  - **Parcel GIS Map (`Map`):** Clip-safe slippy-tile canvas (`SAT`, `OSM`, offline `.mbtiles`, `CAD`), always-visible `SharedNavMapActionBar` (`CAD/SAT/OSM/MBTILE`, `SWAP A<->B`, `A:DEED`/`A:HERE`, `SET A`, Waypoints, `Import GIS/MBT`, `Export`), North indicator + bottom overlays, `CTR R` + `REC ON/OFF` (`0x86`), auto-loaded Rover SD CSV on connect, lossless CSV/GeoJSON/KML/DXF import/export, live `R` + `BS` + rotating dual-antenna crossbar + breadcrumbs, and Tap-to-Stake waypoints (`A: HERE`) or boundary segments (`A: DEED` `0x83`).
  - **Unified Stakeout & Audio (`Guide`):** Expanded Rover `Tile 0`-aligned 3-case `A-B-R` framing (`< 4.8 m / > 5.3 m` Bullseye + Log-Scale Triangle, top-right `LINE-UP` / `BULLSEYE` pill, `<` / `>` waypoint stepping with deed wrap-around anchor preservation, shared `SharedNavMapActionBar`), Android TTS spoken calls, stereo L/R Geiger tones, and `0x20` Rover speaker mute.
  - **QC Pin Survey (`Pins`):** Dedicated `PIN` tab with Rover `Tile 1` Prefix/Note pulldowns (Option A sticky `<DERIVED>` sync), `LOG: <Note Tag>` (`0x85` / `0xA1`), `Pull SD Pins`, and scrollable SQLite Field Book.
  - **Waypoint Files & Builder (`Waypoints`):** Dedicated `WP` tab with 1-tap Rover SD / phone waypoint-file switcher (`0x30`..`0x34`, `0x84`) and live-RTK field waypoint-file authoring mode kept separate from `survey_logged_pins.csv` QC records.
  - **Compass & Bubble Level (`Level`):** Precision surveying compass bezel (rotating degree graduations, 8-point rose, recessed plumb bubble well), heading/baseline readout, and synced `TARE LEVEL` / `CAL MAG` (`0x89`) toggle controls + live calibration progress bar.

## Planned Backlog

- **Persistent Multi-MBTiles Library & Semi-Transparent Terrain/Topo Overlay:** Store multiple raster `.mbtiles` archives (`filesDir/mbtiles/`) for 1-tap switching (`SAT` / `USGS Topo` / `LiDAR Hillshade`) plus an opacity-blended overlay layer (e.g., Topo/contours over Satellite) for woods navigation.

## Screenshots (`v0.5.17`)

| Setup (`Gear`) | Parcel Map (`GIS`) | Stakeout Guide CAD (`NAV`) | Stakeout Guide SAT (`NAV`) |
| :---: | :---: | :---: | :---: |
| ![RTK Rover Mobile - Settings & Link](docs/images/mobile-settings-link.png) | ![RTK Rover Mobile - Parcel GIS Map](docs/images/mobile-parcel-gis-map.png) | ![RTK Rover Mobile - Unified Stakeout](docs/images/mobile-unified-stakeout.png) | ![RTK Rover Mobile - Unified Stakeout (SAT)](docs/images/mobile-unified-stakeout-sat.png) |

| QC Pin Survey (`PIN`) | Waypoint Files (`WP`) | Compass & Level (`CMP`) |
| :---: | :---: | :---: |
| ![RTK Rover Mobile - QC Pin Survey](docs/images/mobile-qc-pin-survey.png) | ![RTK Rover Mobile - Waypoint Files](docs/images/mobile-waypoint-files.png) | ![RTK Rover Mobile - Compass & Level](docs/images/mobile-compass-level.png) |

## Build, Test & Deploy via ADB (Samsung Galaxy S23 Ultra)

```powershell
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio3\jbr"
$env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"

.\gradlew.bat :fic-ble-sdk:testDebugUnitTest :app:testDebugUnitTest :app:assembleDebug
& "$env:ANDROID_HOME\platform-tools\adb.exe" devices -l
& "$env:ANDROID_HOME\platform-tools\adb.exe" install -r app\build\outputs\apk\debug\app-debug.apk
```

## Privacy & Security Hooks

Do not hardcode private RTK2go emails, parcel coordinates, or survey records into source code. Runtime NTRIP credentials are populated from the connected Rover's `MSG_STATE_SNAPSHOT_RSP` (`0x11`) or entered interactively on-device.

```powershell
# Install pre-push secret scanner & run check_secrets.py v2.0.0
python scripts/install_git_hooks.py
python scripts/check_secrets.py
```

## Licensing & Attribution

* **Android Companion & BLE SDK (`:app`, `:fic-ble-sdk`, `scripts/`):** Licensed under the [MIT License](LICENSE).
* **Authored Documentation (`docs/`):** Licensed under [Creative Commons Attribution 4.0 International (CC-BY-4.0)](https://creativecommons.org/licenses/by/4.0/).
* **Author Attribution:** Roland Guilmet (`rguilmet`) -- see [`CITATION.cff`](CITATION.cff).

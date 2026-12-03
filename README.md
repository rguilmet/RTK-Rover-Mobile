# RTK-Rover-Mobile

Native Kotlin + Jetpack Compose Android companion app for the [RTK_Rover](https://github.com/rguilmet/RTK_Rover) Waveshare ESP32-S3-Touch-LCD-3.5B GNSS field rover, communicating via **FICP v1.0.0** over BLE 5.0 (`Field_Instrument_Core`).

## Modules & Features (`v0.4.0`)

- **`:fic-ble-sdk`** (`fic-ble-sdk/`): Reusable FICP v1.0.0 Android BLE Central library (`FicBleClient`, `FicFrameCodec`, `FicStateStore`, `FicStreamChannel`, `FicFileTransferClient`).
- **`:app` (`Link` | `Map` | `Guide` | `Pins` | `Ctrl` w/ Mobile Version Header + 3-Row Persistent `RoverStatusHeader`)**:
  - **Link & NTRIP:** `RoverCompanionService` Foreground Service, `Keep Screen On (While Active)`, `Add Home Shortcut` (`ShortcutManager`), `0x81` 83-byte telemetry decoder, and `CRC24Q`-filtered cellular NTRIP -> `STREAM_RX` RTCM3 bridge.
  - **Parcel GIS Map:** Clip-safe slippy-tile canvas (`SAT`, `OSM`, offline `.mbtiles`, `CAD`), auto-loaded Rover SD CSV on connect, bottom collapsible `Map Controls` w/ `WP Files` 1-tap switcher (`SD:` / `PH:`), `CTR R` + `REC ON/OFF` (`0x86`) overlay, lossless CSV/GeoJSON/KML/DXF import/export, live `R` + `BS` + rotating dual-antenna crossbar + breadcrumbs, and Tap-to-Stake waypoints (`A: HERE`) or boundary segments (`A: DEED` `0x83`).
  - **Unified Stakeout & Audio:** Rover `Tile 0`-aligned 3-case `A-B-R` framing (`< 4.8 m / > 5.3 m` Bullseye + Log-Scale Triangle, `[Switch A:DEED/A:HERE]`, `[SET A]`, `[SWAP A<->B]`), Android TTS spoken calls, stereo L/R Geiger tones, and `0x20` Rover speaker mute coordination.
  - **Survey & WP Files (`Pins`):** Dedicated QC Pin Recovery & crash-safe WAL SQLite Field Book (`0x85` / `0xA1` + Rover SD pin sync + CSV/GeoJSON export) plus `Build WP & Files` quick switcher and live-RTK waypoint-file builder (`0x30..0x34`, `0x84`).
  - **Hardware Control (`Ctrl`):** `4.8k/9.6k/19.2k` radio control (`0x87`), `AUTO/LORA/NTRIP` RTCM control (`0x88`), `REC ON/OFF` (`0x86`), live 2D bubble level + `TARE`/`CAL MAG` (`0x89`), `Dim Rover` (`0x20`), Screenshot, and `0x8A` pole geometry sync.

## Planned Backlog (Post-Phase 2.8)

- **Persistent Multi-MBTiles Library & Semi-Transparent Terrain/Topo Overlay:** Store multiple raster `.mbtiles` archives (`filesDir/mbtiles/`) for 1-tap switching (`SAT` / `USGS Topo` / `LiDAR Hillshade`) plus an opacity-blended overlay layer (e.g., Topo/contours over Satellite) for woods navigation.
- **Quick Waypoint File Switcher:** 1-tap switcher across cached phone datasets and Rover SD CSV files (`0x30` file listing + `0x84` active CSV selection) without re-browsing the Android file picker.
- **Field Waypoint-File Authoring Mode (Separate from QC Surveyed Pins):** Collect RTK points to build/save a brand-new waypoint/parcel CSV directly, kept distinct from `survey_logged_pins.csv` QC monument data used to evaluate waypoint accuracy and refine deed COGO solvers.

## Build, Test & Deploy via ADB (Samsung Galaxy S23 Ultra)

```powershell
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio3\jbr"
$env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"

.\gradlew.bat :fic-ble-sdk:testDebugUnitTest :app:testDebugUnitTest :app:assembleDebug
& "$env:ANDROID_HOME\platform-tools\adb.exe" devices -l
& "$env:ANDROID_HOME\platform-tools\adb.exe" install -r app\build\outputs\apk\debug\app-debug.apk
```

## Privacy Note

Do not hardcode private RTK2go emails, parcel coordinates, or survey records into source code. Runtime NTRIP credentials are populated from the connected Rover's `MSG_STATE_SNAPSHOT_RSP` (`0x11`) or entered interactively on-device.

# RTK-Rover-Mobile

Native Kotlin + Jetpack Compose Android companion app for the [RTK_Rover](https://github.com/rguilmet/RTK_Rover) Waveshare ESP32-S3-Touch-LCD-3.5B GNSS field rover, communicating via **FICP v1.0.0** over BLE 5.0 (`Field_Instrument_Core`).

## Modules & Features (`v0.2.0`)

- **`:fic-ble-sdk`** (`fic-ble-sdk/`): Reusable FICP v1.0.0 Android BLE Central library (`FicBleClient`, `FicFrameCodec`, `FicStateStore`, `FicStreamChannel`, `FicFileTransferClient`).
- **`:app` (`Link` | `Map` | `Guide`)**:
  - **Link & NTRIP:** `RoverCompanionService` Foreground Service, `0x81` 83-byte telemetry decoder, and `CRC24Q`-filtered cellular NTRIP -> `STREAM_RX` RTCM3 bridge.
  - **Parcel GIS Map:** Interactive slippy-tile canvas (`SAT`, `OSM`, offline `.mbtiles`, `CAD`), Rover SD CSV pull (`0x32..0x34`), lossless CSV/GeoJSON/KML/DXF import/export, live `R` + `BS` + rotating dual-antenna crossbar + breadcrumbs, and Tap-to-Stake (`0x82`/`0x83`/`0x84`).
  - **Unified Stakeout & Audio:** `< 4.8 m / > 5.3 m` Line-Up Log-Scale Triangle / Bullseye HUD, `[SWAP A<->B]`, Android TTS spoken calls, stereo L/R Geiger tones, and `0x20` Rover speaker mute coordination.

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

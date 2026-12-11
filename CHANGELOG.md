# Changelog

## [v0.5.23] - 2026-12-11
### Improved
- **Plan 3 Field Polish -- Header Clarity, Uncluttered NAV Canvas & WP Precision Provenance (`RoverStatusHeader.kt`, `GuidanceScreen.kt`, `SurveyFileInterop.kt`, `RoverCompanionService.kt`):**
  - Updated Row 1 header text when offline from `OFFLINE` to `ROVER OFFLINE` for unambiguous phone-vs-Rover status.
  - Removed the redundant floating `PHONE GPS (+/-...)` pill on `NAV (Guide)` that could overlap the target/marker dot, leaving `BULLSEYE` / `LINE-UP` clean while `RoverStatusHeader` displays live `hAcc`.
  - Extended `SurveyWaypoint` and 20-column CSV/GeoJSON export (`SurveyFileInterop`, `buildDraftWaypointFromTelemetry`) to preserve live `h_acc_m`, `v_acc_m`, `hdg_fix`, `sats`, `true_heading_deg`, UTC `timestamp`, and `(Phone GPS +/-X.Xm)` note provenance alongside `pos_fix = PHONE_GPS`.

## [v0.5.22] - 2026-12-11
### Added & Improved
- **Plan 3 Phase 3.4 -- Visual Distinction & Offline Screen Integrations (`RoverStatusHeader.kt`, `MapParcelScreen.kt`, `GuidanceScreen.kt`, `CompassLevelScreen.kt`, `WaypointFilesScreen.kt`, `PinSurveyScreen.kt`, `SettingsScreen.kt`):**
  - Updated `RoverStatusHeader` to display Dodger Blue `PHONE GPS` / `PHONE NO FIX`, `PHN CMP` / `PHN COG` (`[P-CMP]` / `[P-COG]`), `PHN POS`, live phone accuracy/altitude, `MAG!` calibration warnings, and a `PHONE` badge in place of Rover battery telemetry.
  - Updated `GIS (Map)` (`MapParcelScreen`) and `NAV (Guide)` (`GuidanceScreen`) to render Phone GPS as a distinct **Dodger Blue (`#38BDF8`) dot labeled `"P"`** with translucent blue accuracy halo and heading arrow (no dual-antenna crossbar), `CTR P` center lock, and a `"PHONE GPS (+/-Xm)"` overlay badge on NAV.
  - Wired `Level (CMP)` (`CompassLevelScreen`) to display live offline Phone Rotation Vector heading (`TN`/`MN`), magnetic declination, mag calibration status, phone GNSS SV count/accuracy, and phone tilt bubble (`[PHONE]`) while keeping BLE Rover calibration controls locked offline.
  - Tagged offline `WP` draft captures via `buildDraftWaypointFromTelemetry()` as `posFix = "PHONE_GPS"` with automatic `Phone GPS +/-X.Xm` provenance notes (`+ Add Phone GPS Pt` button), kept `PIN` QC Monument Survey strictly locked to connected BLE Rover RTK, and added live `phoneDiagnostics` sensor readouts inside `Setup`.

## [v0.5.21] - 2026-12-11
### Added & Changed
- **Plan 3 Phase 3.3 -- Dual-Source Telemetry Arbitration, Lifecycle Hook & Source-Aware Breadcrumbs (`RoverCompanionService.kt`, `RoverAppShell.kt`, `MapParcelScreen.kt`):**
  - Wired `PhoneLocationCompassProvider` into `RoverSessionRepository` with deterministic `ROVER_RTK` priority override on first `0x81` BLE telemetry frame, immediate stale Rover coordinate clear and fallback to `PHONE_GPS` on BLE disconnect, and `positionSource` / `phoneDiagnostics` state flows.
  - Added `LifecycleEventObserver` (`ON_START` / `ON_STOP`) in `RoverAppShell.kt` driving `setAppInForeground()` so Phone GPS & Compass pause automatically when backgrounded unless NAV Audio Guidance is active (starting/stopping `RoverCompanionService` `ACTION_START_OFFLINE_AUDIO` / `ACTION_STOP_OFFLINE_AUDIO` cleanly).
  - Replaced `Pair<Double, Double>` breadcrumbs with structured `BreadcrumbPoint(lat, lon, isPhoneSource, segmentBreak)` (`1.5 m` Phone GPS step filter vs `0.25 m` Rover RTK step filter), inserting automatic `segmentBreak` splits and `BullseyeHysteresis.reset()` across source handovers, and updated `MapParcelScreen.kt` to render broken blue (`#60A5FA`) vs cyan-mint (`#40FFD8`) segments.
  - Added `DualSourceArbitrationTest` JVM unit tests covering sensor/FGS gating and breadcrumb handover segmentation.

## [v0.5.20] - 2026-12-11
### Added
- **Plan 3 Phase 3.2 -- Pure-SDK `PhoneLocationCompassProvider` & Gimbal-Safe Heading Math (`PhoneLocationCompassProvider.kt`, `PhoneHeadingMath.kt`, `RoverProtocol.kt`):**
  - Extended `RoverTelemetry` cleanly with backwards-compatible defaults (`isPhoneSource`, `phoneMagAccuracy`, `phoneDeclinationDeg`, `phoneProviderLabel`) and `PositionSource` (`NONE`, `ROVER_RTK`, `PHONE_GPS`), mapping offline labels (`PHONE GPS` / `PHONE NO FIX`, `P-CMP` / `P-COG`, `PHN CMP` / `PHN COG`) without altering binary `0x81` decoding.
  - Added pure-Kotlin `PhoneHeadingMath.kt` providing display-rotation remapping (`ROTATION_0`..`ROTATION_270`), gimbal-safe horizontal forward-vector heading projection (continuous from flat through `90 deg` upright), circular `sin`/`cos` EMA smoothing across `359 <-> 1 deg`, `GeomagneticField` True North declination offset, walking-speed `P-COG` hysteresis (`0.8/1.2 m/s` engage, `< 0.5 m/s` release), and GPS-over-Fused/Network fix filtering.
  - Added pure-AOSP `PhoneLocationCompassProvider` (`LocationManager`, `GnssStatus.Callback`, `SensorManager`, `DisplayManager`, `GeomagneticField` -- zero Google Play Services) synthesizing live ~8 Hz orientation and 1 Hz GNSS snapshots even indoors before first fix.
  - Added `PhoneHeadingMathTest` and `PhoneTelemetryMappingTest` JVM unit test suites.

## [v0.5.19] - 2026-12-11
### Added & Improved
- **Plan 3 Phase 3.1 -- Android 12+ Location Permissions, FGS Guard & Offline GPS Controls (`AndroidManifest.xml`, `RoverCompanionService.kt`, `SettingsScreen.kt`, `MapParcelScreen.kt`, `GuidanceScreen.kt`, `SharedNavMapActionBar.kt`):**
  - Removed the legacy `maxSdkVersion="30"` cap on `ACCESS_FINE_LOCATION` and added `ACCESS_COARSE_LOCATION` + `FOREGROUND_SERVICE_LOCATION` with `connectedDevice|dataSync|location` declared on `RoverCompanionService`.
  - Added `resolveForegroundServiceTypeMask()` and `ACTION_START_OFFLINE_AUDIO` / `ACTION_STOP_OFFLINE_AUDIO` in `RoverCompanionService` so `FOREGROUND_SERVICE_TYPE_LOCATION` is only asserted on API 34+ when runtime location permission is granted, keeping BLE/NTRIP connections crash-free when location is denied.
  - Added persisted `offlinePhoneGpsEnabled` preference (`Auto Offline GPS` toggle + live Location permission status and grant button inside `Setup`) and compact non-blocking `OfflinePhoneGpsPermissionBanner` prompts on `GIS (Map)` and `NAV (Guide)` when disconnected.
  - Added `OfflinePermissionAndFgsTest` JVM unit tests covering permission requirements and API-level foreground service type masking.

## [v0.5.18] - 2026-12-03
### Improved & Added
- **Compass & Level Sensor Parity & Layout Fit (`CompassLevelScreen.kt`, `RoverProtocol.kt`):**
  - Decoded backwards-compatible 89-byte `0x81` telemetry (`extFlags` bits 1..5 for `baroBiasValid` / `beam10DofValid` / `beam10DofBusI2c1` / `beamGyroFocLocked` / `magPresent`, plus `magTotalUt`, `magTareOffsetDeg`, and `pressureHpa`).
  - Updated the `Level` card header lines to prevent right-edge ellipsis clipping, format Baseline and Baro Altitude in the active `IMP`/`SI` unit system, display Mag field/tare (`uT`, `Tare:*E`, `[IRON]`), show `[BEAM I2C1]` barometric pressure/altitude/FOC status, and display tared Pole Tilt (`Tilt dX:+/- | dY:+/- | Tot: deg [BEAM/LCD]`).

## [v0.5.17] - 2026-12-03
### Added
- **`TN` / `MN` Compass Reference Pill & `0x81` `extFlags` Decode (`CompassLevelScreen.kt`, `RoverProtocol.kt`):**
  - Decoded bit 0 of byte 47 (`extFlags -> magTrueNorthValid`) in `RoverTelemetry` without changing the 83-byte payload layout.
  - Added a top-right reference pill on the `Level` compass dial matching the Rover Tile 3 display (`TN` Emerald for True North GNSS / tared 9-DOF sources, `MN` Amber for un-tared Magnetic North prior to outdoor `DUAL FIX`, `--` when disconnected or heading invalid).

## [v0.5.16] - 2026-12-03
### Changed
- **Decoupled `Auto-Start: ON/OFF` + `Start/Stop NTRIP` Pair (`SettingsScreen.kt`, `RoverCompanionService.kt`):**
  - Replaced the single 3-state cycling NTRIP button with two unambiguous controls side-by-side: a persisted `Auto-Start: ON/OFF` toggle (`StateToggleButton`) and a 1-tap `Start NTRIP` / `Stop NTRIP` live stream action button, above the `Fwd` / `Err` / `Status` readout.

## [v0.5.15] - 2026-12-03
### Changed
- **Single 3-State Cycling NTRIP Button (`SettingsScreen.kt`, `RoverCompanionService.kt`):**
  - Replaced the 3 separate NTRIP buttons with one cycling 3-state button (`Auto NTRIP` -> `Start NTRIP` -> `Stop NTRIP` -> `Auto NTRIP` via `NtripControlMode.nextMode()`) beside the `Fwd` / `Err` telemetry readout.

## [v0.5.14] - 2026-12-03
### Added & Improved
- **3-State Cellular NTRIP Control (`Auto NTRIP` / `Start NTRIP` / `Stop NTRIP`) (`RoverCompanionService.kt`, `SettingsScreen.kt`):**
  - Added persisted `NtripControlMode` (`Auto NTRIP` default, `Start NTRIP`, `Stop NTRIP`) across 3 equal-width buttons in `Setup`.
  - When set to `Auto NTRIP`, automatically starts forwarding RTCM3 corrections as soon as the BLE FICP handshake receives Rover NTRIP host/mountpoint settings, and stops cleanly when BLE disconnects.
- **Throttled Foreground Notification Updates (`RoverCompanionService.kt`):**
  - Throttled background status notification updates to `1 Hz` (except connection title changes) to prevent Android `NotificationManager` rate-limiting log warnings.

## [v0.5.13] - 2026-12-03
### Changed
- **Unified `ON`/`OFF` Toggle Buttons Across `Setup` (`SettingsScreen.kt`):**
  - Replaced all 5 Material `Switch` sliders (`WakeLock`, `Screen On`, `Lever Arm`, `TTS Voice`, `Geiger L/R`) and `Phone Audio` with uniform rounded-rectangle `StateToggleButton`s matching `IMU` / `TELEM` (`ON` Emerald `#107C41`, `OFF` Slate-Blue `#1E3A5F`).
- **Split `PIN` & `WP` Tabs (`PinSurveyScreen.kt`, `WaypointFilesScreen.kt`, `RoverAppShell.kt`):**
  - Split the dual-mode `PIN` tab into dedicated `PIN` (`Pins` -> `QC Pin Survey`) and `WP` (`Waypoints` -> `Waypoint Files`) tabs in a 6-tab bottom bar, freeing vertical space on both screens and removing the extra segmented switcher.

## [v0.5.12] - 2026-12-03
### Changed
- **Header Space & `Setup` Tab Layout Polish (`RoverStatusHeader.kt`, `SettingsScreen.kt`):**
  - Moved the `[BLE]` / `[NO BLE]` pill to Row 3 immediately before `[POS]`, freeing horizontal room on Row 1 so `LoRa:-XXdB` displays without ellipsis.
  - Grouped the `Rover Logging & Power` toggles into two 3-across rows (`SERIAL` / `NMEA` / `RTCM` and `TELEM` / `IMU` / `TOUCH`) matching the Rover touchscreen.
  - Removed the redundant `REC ON/OFF` button from `Radio, RTCM & Companion Display`, expanding `Display` and right-justifying `Screenshot`.
  - Consolidated `IMP`/`SI` units directly beside `Snap + Health` in Card 1 and removed the unused `Add Home Shortcut` button and `"Display & Rover Units"` label.

## [v0.5.11] - 2026-12-03
### Fixed
- **Split FICP `requestSnapshot("all")` Into `settings` + `runtime` (`FicBleClient.kt`):**
  - Split `STATE_SNAPSHOT_REQ("all")` into sequential `"settings"` and `"runtime"` requests merged incrementally via `FicStateStore.applySnapshot()` so combined Rover v0.14.6 snapshots never exceed the `1024 B` `FICP_MAX_PAYLOAD_LEN` ceiling and trigger handshake reconnect loops.

## [v0.5.10] - 2026-12-03
### Changed & Added
- **Persistent 3-Row Header Polish (`RoverStatusHeader.kt`, `RoverProtocol.kt`):**
  - Removed the `[-]` / `[+]` header collapse toggle so all 3 status rows stay visible at all times.
  - Updated Row 1 (Master) to show `MSV:<n>`, sub-unit-aware accuracy (`+/-x.xx in`/`cm` below 1 ft/m, `+/-x.xx ft`/`m` at or above 1 ft/m), live correction state (`LoRa:-XXdB` / `NTRIP` / `NO CORR`), and right-aligned `Rover:<pct>%[+] <V>V` battery badge.
  - Updated Row 2 (Slave / Heading) so the left badge mirrors the Rover's active heading-source pill (`SLV FIX`, `SLV FLT`, `HDG CMP`, `HDG WALK`, `HDG GYRO`, `HDG COG`, `HDG HLD`, `HDG ---`), renamed `S:` to `SSV:`, formatted `BL:` in the active `IMP`/`SI` unit system (`in`/`ft` or `cm`/`m`), preserved `A:x.xs`, and removed the clipped `L:-...` suffix.
- **Bidirectional `IMP` / `SI` Units & Rover Logging/Power Controls (`SettingsScreen.kt`, `RoverCompanionService.kt`):**
  - Promoted `Display & Rover Units` (`IMP (ft / in)` / `SI (m / cm)`) into the main `BLE 5.0 FICP Link & App` card in `Setup`, syncing changes to Rover `use_imperial_units` via FICP `CONFIG_UPDATE`.
  - Added the `Rover Logging & Power` collapsible card with live Rover-mirrored toggles for `SERIAL`, `NMEA`, `RTCM`, `TELEM`, `IMU`, `TOUCH`, and `AUTO Power-Off` (`OFF` / `5 min` / `15 min` / `30 min`).

## [v0.5.9] - 2026-12-03
### Fixed
- **Preserve `A:DEED` Across Waypoint Wrap-Around (`RoverCompanionService.kt`):**
  - Added `resolveDeedAnchorPoint()` so stepping waypoints with `<` / `>` (`stepWaypoint`) preserves `A:DEED` across polygon wrap-around, witness tie points (`polyOrder < 0`), control/reference points (`polyOrder == 0`), and duplicate closing vertices instead of dropping to `A:HERE`.

## [v0.5.8] - 2026-12-03
### Changed
- **Expanded `Guide` (`NAV`) Canvas, Top-Right Mode Pill & `<` / `>` Waypoint Indexing (`GuidanceScreen.kt`, `RoverCompanionService.kt`):**
  - Expanded the `NAV` navigation canvas tile to fill vertical space freed when audio controls moved to `Setup`, anchoring the target metrics card neatly above `SharedNavMapActionBar` with uniform spacing.
  - Moved the `LINE-UP` / `BULLSEYE` pill to the top-right corner of the navigation canvas tile.
  - Added `<` (Prev) and `>` (Next) waypoint stepping buttons flanking the `A -> B` marquee header on `Guide`, wrapping cleanly across active dataset waypoints (`0x84` / `0x83` / `0x82`).
- **Frequency-Ordered `Map` & `Guide` Bottom Action Bar (`SharedNavMapActionBar.kt`):**
  - Reordered the shared action bar to: `CAD/SAT/OSM/MBTILE`, `SWAP A<->B`, `A:DEED`/`A:HERE`, `SET A`, `<filename> v` Waypoints, `Import GIS/MBT`, and `Export v`.

## [v0.5.7] - 2026-12-03
### Fixed & Changed
- **Fix `Stake Line (DEED)` Overwrite Race (`RoverCompanionService.kt`):**
  - Updated `pullActiveCsvFromRover(..., preserveActiveTarget = true)` for automatic BLE connect CSV pulls so an incoming SD download no longer overwrites an already-selected `REMOTE_LINE` (`A:DEED`) target with `A:HERE` when switching to the `Guide` (`NAV`) tab.
- **Surveying Compass Dial & Synchronized Tare / Mag Cal Controls (`CompassLevelScreen.kt`, `RoverProtocol.kt`):**
  - Upgraded the Compass bezel with 5/15/30-deg graduations, rotating degree numerals, 8-point shaded compass rose star, 12 o'clock green lubber triangle, and a recessed glass bubble level with specular highlight.
  - Decoded `levelTareActive` (flags bit 5), `magCalCollecting` (bit 6), `magCalValid` (bit 7), and `magCalPct` (`byte[46]`) from the Rover's `0x81` telemetry stream.
  - Removed the `Level & Magnetometer Calibration (0x89)` header label, synchronized `TARE LEVEL` <-> `RESET TARE` (`0x89` `tare_reset`) and `CAL MAG` <-> `CANCEL CAL` into two state-driven buttons, and added a live `LinearProgressIndicator` calibration progress bar.

## [v0.5.6] - 2026-12-03
### Changed
- **Shared Always-Visible `Map` & `Guide` Bottom Action Bar (`SharedNavMapActionBar.kt`):**
  - Replaced both the collapsible `Map Controls [-]` panel on `Map` (`GIS`) and the inline button bar on `Guide` (`NAV`) with one always-visible bottom `ScrollableActionRow` containing: per-tab layer cycler (`CAD` / `SAT` / `OSM` / `MBTILE`), system-wide waypoint file selector (`<filename> v`), active anchor indicator/toggle (`A:HERE` / `A:DEED`), `SET A`, `SWAP A<->B`, `Import GIS/MBT`, and `Export` (dropping redundant `Restore CSV`).
- **`Map` (`GIS`) North Badge & Bottom Overlays (`MapParcelScreen.kt`):**
  - Added a North-Up `N` indicator badge at top-left matching `Guide` (`NAV`), while keeping the top-right zoom/target readout in place.
  - Moved `CTR R` and `REC` pills to the bottom of the Map tile alongside new `FIT` and `CLR TRK` pills (automatically hiding while a Tap-to-Stake popup card is open).
- **Moved Audio & Units to `Setup` (`SettingsScreen.kt`):**
  - Moved `Phone Stakeout Audio & Units` (`Phone Audio ON/OFF`, `ft/m`, `TTS`, `Geiger L/R`) out of `Guide` (`NAV`) into a collapsible card on the Gear `Setup` tab.

## [v0.5.5] - 2026-12-03
### Changed
- **Unified `CAD` / `SAT` / `OSM` / `MBTILE` Layer Toggle Across `Map` & `Guide` (`MapParcelScreen.kt`, `GuidanceScreen.kt`):**
  - Replaced `BG: LOG` / `BG: <LAYER>` on `Guide` (`NAV`) and the separate `FilterChip` layer row + redundant `Pull CSV` button on `Map` (`GIS`) with an identical 1-tap cycling button (`CAD` -> `SAT` -> `OSM` -> `MBTILE` -> `CAD`) powered by `BaseMapLayer.nextLayer()`.
  - Moved `Pull Active Rover CSV` into the `Map` waypoint file dropdown menu and dropped the `"WP: "` prefix from the file switcher button.

## [v0.5.4] - 2026-12-03
### Added & Changed
- **NAV Anti-Jitter Filtering & Map Camera Lock (`GuidanceScreen.kt`):**
  - Added `NavPositionSmoother` to filter sub-decimeter stationary GNSS/compass wobble (e.g., at high zoom on shorter lines) while passing walking motion through promptly with minimal lag.
  - Added `NavMapCameraStabilizer` with viewport & zoom-drift hysteresis so the `MAP` background tiles and `A`/`B` line lock rock-steady while standing still, and smoothly pan/zoom only when `R` approaches the viewport margin.
- **Horizontally Scrollable Action Row Indicators (`ScrollableActionRow.kt`):**
  - Added reusable `ScrollableActionRow` across `Guide`, `Map`, `Pins`, `Level`, `Setup`, and `ControlFieldBook` screens to render subtle clickable `<` / `>` gradient edge indicators whenever off-screen buttons or chips are available.

## [v0.5.3] - 2026-12-03
### Changed
- **NAV (`Guide`) Plain `A`/`B` Labels & 1-Tap Oriented Background Map (`GuidanceScreen.kt`):**
  - Simplified canvas anchor labels on `A` and `B` dots to plain `A` and `B` (relying on the marquee header below for full pin names).
  - Added a 1-tap `BG: LOG` / `BG: <LAYER>` background toggle (`RoverSessionRepository.navMapBgEnabled`) on the NAV action row:
    - `LOG` mode retains the high-precision logarithmic cross-track grid.
    - `MAP` mode switches Line-Up to an isotropic 1:1 true-scale rotated frame (`A -> B` straight UP) and renders the active `SAT`, `OSM`, or `MBTILES` layer beneath a high-contrast scrim, complete with a rotated North arrow badge and ground scale bar (plus aligned North-up imagery in Bullseye mode).

## [v0.5.2] - 2026-12-03
### Changed
- **NAV (`Guide`) Screen Visual & Segment-Label Upgrades (`GuidanceScreen.kt`):**
  - Enlarged `A`, `B`, and `R` marker dots and labels with density-scaled (`dp`/`sp`) sizing across both Line-Up and Bullseye views.
  - Added top/bottom canvas whitespace (`padTopY`/`padBotY` margins) so markers never hug edges or collide with tick labels.
  - Brightened logarithmic vertical ticks, outer rails, horizontal grid lines, and Bullseye rings (`#475569`/`#263447`) for clear field readability.
  - Added smooth infinite `basicMarquee` scrolling to the `A: <pin> -> B: <pin>` header when pin names exceed viewport width.
  - Upgraded the bottom canvas `Brg` / `Hdg` readout font size and weight to `bodyMedium` (`FontWeight.Medium`).
  - Added collision-safe framed segment distance labels (`drawFramedSegmentLabel` + `planLineSegmentLabels`) for XTE (`R->Foot`), diagonal (`R->B`), vertical leg (`Foot->B`, `Foot->A` underrun, or `B->Foot` overrun), and total deed chord (`A<->B`) without duplicating values or overlapping labels/markers.
  - Split `Sta:` / `Rem:` and `XTE:` onto two static monospace rows so metrics are never clipped off-screen.

## [v0.5.1] - 2026-12-03
### Changed
- **Unified Button Corner Geometry (`RoverButtonShape`):**
  - Replaced Material 3's default pill-shaped (`CircleShape`) buttons with a shared `RoverButtonShape` (`RoundedCornerShape(8.dp)` in `ui/theme/Theme.kt`) across every `Button`, `FilledTonalButton`, and `OutlinedButton` control in all screens so buttons visually match `FilterChip` and `MaterialTheme.shapes.small` overlays.

## [v0.5.0] - 2026-12-03
### Changed
- **Rover-Aligned Tabs, Dropdowns, Tables & Dedicated Compass/Level (`v0.5.0`):**
  - Collapsed `BLE`/`Link` and `HW`/`Ctrl` into a single **Gear Settings** tab (`SettingsScreen.kt`) in Tab 1 organized with 5 collapsible dark cards (`BLE Link & App`, `Cellular NTRIP`, `Radio, RTCM & Display` w/ LoRa/RTCM/Display dropdowns, `Pole Geometry (0x8A)`, and `FICP Logs`).
  - Added dedicated **`CMP` (`Level`)** Tab 5 (`CompassLevelScreen.kt`) featuring Rover `Tile 3`'s rotating 8-point course-up compass ring (`N` red, `^ HDG` at 12 o'clock) + 2D Plumb Bubble Level and `TARE LEVEL` / `CAL MAG` controls (`0x89`).
  - Updated **`Pins`** (`PinSurveyScreen.kt`) to use Rover `Tile 1`'s exact 10 Prefix (`<DERIVED>`..`WP`) and 12 Monument Note Tag pulldowns with Option A sticky `<DERIVED>` prefix sync, a tag-echoing `LOG: <Note Tag>` button, fixed `0x85` prefix payload (`<DERIVED>`), and a scrollable vertical Waypoint File Table.
  - Replaced horizontal `SD:`/`PH:` file chips in `Map Controls` (`MapParcelScreen.kt`) with a vertical **`WP:` pulldown menu**.

## [v0.4.0] - 2026-12-03
### Added & Changed
- **Auto-Load Rover Waypoint File, Quick Switcher, Field WP Authoring, Dedicated `Pins` Tab & Custom App Icon:**
  - Automatically downloads and displays the Rover's active `wp_file` on BLE connect / runtime change, and persists pulled/imported datasets under `filesDir/datasets/` so subsequent cold starts open with your active parcel instead of the Boston demo sample.
  - Added 1-tap **`WP Files`** quick switcher on both `Map` (`SD:` / `PH:`) and the new `Pins -> Build WP & Files` view (listing Rover SD CSVs via FICP `0x30`, switching active file via `0x84`, and uploading phone CSVs via `0x32..0x34`).
  - Added **Field Waypoint-File Authoring** (`DraftWaypointFile`) to build new parcel/waypoint CSVs directly from live RTK positions (`Boundary Vertex` or `Control Pt`) separately from QC monument pins (`FieldBookStore` / `survey_logged_pins.csv`).
  - Split Pin Survey & WP File tools into a dedicated **`Pins`** (`PIN`) 5th tab aligned with Rover workflows while keeping **`Ctrl`** (`HW`) focused on radio/RTCM/IMU/pole hardware controls.
  - Added a custom high-contrast RTK survey crosshair adaptive launcher icon (`RTK Rover` app label) plus an **`Add Home Shortcut`** button on the `Link` tab (`ShortcutManager`).

## [v0.3.2] - 2026-11-28
### Changed
- **Compact Chrome for Maximum Map/Nav Viewport & Map `REC ON/OFF` Overlay:**
  - Replaced tall Material `TopAppBar` and `NavigationBar` in `RoverAppShell` with compact dark bars and tightened `RoverStatusHeader` row spacing (`2.dp`), reclaiming vertical pixels for the Map and Guidance canvases while keeping `Lat, Lon` at `13.sp`.
  - Renamed floating `Follow R` to `CTR R` (matching Rover `CTR`) and added a direct **`REC ON` / `REC OFF`** (`0x86`) SD route recording toggle right beside `CTR R` on `MapParcelScreen`.

## [v0.3.1] - 2026-11-28
### Changed
- **High-Contrast Dark Field Theme, Header Typography & Bottom Controls:**
  - Switched `RTKRoverMobileTheme` default to explicit high-contrast dark field palette (`onSurface = #F8FAFC`, bright borders/chips/inputs) and applied explicit bright/legible enabled + disabled colors across `HW` (`ControlFieldBookScreen`), `NAV` (`GuidanceScreen`), and `GIS` (`MapParcelScreen`) controls.
  - Tightened spacing between `RTK-Rover` and `Mobile vX.Y.Z` in `RoverAppShell` TopAppBar and increased Row 3 `Lat, Lon` (`13.sp`) & `H:` (`12.sp`) readability without increasing row height.
  - Moved `GIS` Map controls into a collapsible `Map Controls [-]` panel below the map (so the map starts directly under the persistent header) and moved `NAV` Dist/Station metrics + stakeout buttons directly below the Guidance Canvas (with collapsible `Phone Audio & Units`).

## [v0.3.0] - 2026-11-28
### Added
- **Phase 2.8 -- Mobile Version Header, Crash-Safe SQLite Field Book & Hardware Control Console (`Ctrl`):**
  - Added dynamic `Mobile vX.Y.Z` subtitle directly under the `RTK-Rover` top bar title in `RoverAppShell` and resolved the two Kotlin redundancy warnings in `RoverStatusHeader`.
  - Added WAL-backed `FieldBookStore` (`fieldbook/FieldBookStore.kt`) persisting remote `0x85` / `0xA1` surveyed pins into SQLite (`field_book.db`), syncing `/survey_logged_pins.csv` from Rover SD (`0x32..0x34`), and exporting CSV/GeoJSON.
  - Added dedicated 4th tab `Ctrl` (`ui/ControlFieldBookScreen.kt`) with `LOG PIN`/`ABORT` (`0x85`), E220 LoRa `4.8k/9.6k/19.2k` rate switching (`0x87`), RTCM source override (`0x88`), `REC ON/OFF` (`0x86`), `Dim Rover` (`0x20`), Screenshot, live 2D bubble level + `TARE`/`CAL MAG` (`0x89`), and `0x8A` pole geometry sync.
  - Added `FieldBookAndPhase28Test` unit tests for `0xA1` JSON parsing and CSV/GeoJSON round-trips.

## [v0.2.2] - 2026-11-28
### Added
- **Persistent Header Row 3 & Foreground Keep-Screen-On:**
  - Added Row 3 (`POS` badge, `%.8f, %.8f` live Ground Tip Lat/Lon, and `H` height in `m`/`ft`) to `RoverStatusHeader` across `Link`, `Map`, and `Guide`.
  - Added `keepScreenOn` state in `RoverSessionRepository`, window-scoped `view.keepScreenOn` handling in `RoverAppShell` (keeps screen awake only while active and automatically returns to default Android timeout/lock on close or background), and `Keep Screen On (While Active)` switch on the `Link` tab.

## [v0.2.1] - 2026-11-28
### Changed
- **Phase 2.7 Polish Pass -- UI Clipping, Segment Stakeout, Rover Tile 0 Nav Parity & Persistent Header:**
  - Added `RoverStatusHeader` (`ui/RoverStatusHeader.kt`) inside `RoverAppShell` across all three tabs (`Link` | `Map` | `Guide`) displaying ANT1 Master (`fixType`, `sv1`, `hAcc`, `RTCM`, `BAT`), ANT2 Slave (`slaveFixLabel`, `sv2`, baseline length, true heading + `[hdgSrcTag]`, diff age, LoRa RSSI), and BLE/NTRIP chips with 1-tap collapse.
  - Fixed `MapParcelScreen` canvas overflow onto toolbars via `.clipToBounds()` and `.zIndex(1f)`, enforced single-line `maxLines = 1, softWrap = false` button formatting, moved `Follow R` onto the map corner so the layer bar stays cleanly `SAT | OSM | MBTILES | CAD`, added an empty-MBTiles import hint banner, and implemented `pointToSegmentDistancePx` boundary-segment tap selection to directly pick/stake `A -> B` deed lines (`0x83`).
  - Upgraded `GuidanceScreen` and `RoverSessionRepository` to Rover `Tile 0` nav parity: full 3-case `A-B-R` vertical auto-framing (`station < 0`, `0..L`, `station > L`) with dashed extensions so `A`, `B`, and `R` remain simultaneously framed, symmetric `/ 0.25m` log-scale ticks (`1m/10m` or `3ft/30ft`), color-coded barbed heading arrows, Bullseye `A -> B` chord, plus `Switch A:DEED / A:HERE`, `SET A`, and `SWAP A<->B` controls.

## [v0.2.0] - 2026-11-28
### Added
- **Phase 2.7 -- Mobile Mapping, Parcel GIS, Bidirectional Stakeout & Audio:**
  - `GeodesicNavEngine` (`nav/GeodesicNavEngine.kt`): 64-bit `Double` WGS84 ellipsoid target & `A -> B` line stakeout math, `< 4.8 m / > 5.3 m` Bullseye hysteresis, 3-tier steering chevrons, and log-scale cross-track normalization.
  - `SurveyFileInterop` (`gis/SurveyFileInterop.kt`): Lossless importer/exporter for Rover `19/20-col` CSV (`poly_order > 0` boundary + `-k` tie-lines), GeoJSON, KML, and AutoCAD ASCII DXF, plus one-tap `Pull Rover CSV` over FICP `0x32..0x34`.
  - `MapTileManager` (`map/MapTileManager.kt`) & `MapParcelScreen`: Slippy-tile Web Mercator Canvas (`1..23` zoom) supporting disk-cached Esri Satellite, OSM Topo, offline SQLite `.mbtiles`, and Dark CAD Grid with `R`, `BS` symbol, rotating dual-antenna crossbar, GNSS breadcrumbs, and Tap-to-Stake (`0x82`/`0x83`/`0x84`).
  - `StakeoutAudioEngine` (`audio/StakeoutAudioEngine.kt`) & `GuidanceScreen`: Sunlight-readable Line-Up Log-Scale Triangle + Bullseye Canvas, Android TTS spoken distance/direction calls, stereo L/R Geiger beeps, and FICP `0x20` Rover speaker mute coordination inside a 3-tab (`Link` | `Map` | `Guide`) shell.

## [v0.1.0] - 2026-11-28
### Added
- **Phase 2.6 Baseline (`:fic-ble-sdk` + `:app`):**
  - Reusable `:fic-ble-sdk` FICP v1.0.0 BLE 5.0 Central (`FicBleClient`, `FicFrameCodec` w/ `CRC-16/CCITT-FALSE` + `CRC-32`, `FicStateStore` w/ `state_rev` gap recovery, `FicStreamChannel`, and `FicFileTransferClient`).
  - `RoverCompanionService` Foreground Service (`connectedDevice|dataSync`, persistent status notification, optional partial WakeLock).
  - `RoverTelemetry` 83-byte Little-Endian `0x81` binary decoder + `0x82..0x8A`/`0xA1` protocol IDs.
  - Cellular NTRIP v1.0 TCP client (`NtripClient`) + strict `CRC-24Q` `Rtcm3Framer` + message-type whitelist forwarding over `STREAM_RX`.
  - Jetpack Compose Phase 2.6 Bring-Up UI and JVM unit tests (`FicFrameCodecTest`, `RoverProtocolAndRtcmTest`).

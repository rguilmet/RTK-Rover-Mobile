# Changelog

## [v0.1.0] - 2026-11-28
### Added
- **Phase 2.6 Baseline (`:fic-ble-sdk` + `:app`):**
  - Reusable `:fic-ble-sdk` FICP v1.0.0 BLE 5.0 Central (`FicBleClient`, `FicFrameCodec` w/ `CRC-16/CCITT-FALSE` + `CRC-32`, `FicStateStore` w/ `state_rev` gap recovery, `FicStreamChannel`, and `FicFileTransferClient`).
  - `RoverCompanionService` Foreground Service (`connectedDevice|dataSync`, persistent status notification, optional partial WakeLock).
  - `RoverTelemetry` 83-byte Little-Endian `0x81` binary decoder + `0x82..0x8A`/`0xA1` protocol IDs.
  - Cellular NTRIP v1.0 TCP client (`NtripClient`) + strict `CRC-24Q` `Rtcm3Framer` + message-type whitelist forwarding over `STREAM_RX`.
  - Jetpack Compose Phase 2.6 Bring-Up UI and JVM unit tests (`FicFrameCodecTest`, `RoverProtocolAndRtcmTest`).

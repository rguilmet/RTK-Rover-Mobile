package com.fic.ble.sdk

import java.util.UUID

/**
 * Canonical constants for Field Instrument Companion Protocol (FICP v1.0.0)
 * matching `libraries/Field_Instrument_Core/src/ble/fic_ble_protocol.h`.
 */
object FicpConstants {
  const val FICP_VERSION_STR = "1.0.0"

  val SERVICE_UUID: UUID = UUID.fromString("5f494350-0001-4b10-a8e1-464943500001")
  val CTRL_RX_UUID: UUID = UUID.fromString("5f494350-0002-4b10-a8e1-464943500001")
  val CTRL_TX_UUID: UUID = UUID.fromString("5f494350-0003-4b10-a8e1-464943500001")
  val STREAM_RX_UUID: UUID = UUID.fromString("5f494350-0004-4b10-a8e1-464943500001")
  val STREAM_TX_UUID: UUID = UUID.fromString("5f494350-0005-4b10-a8e1-464943500001")
  val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

  const val SYNC_0: Int = 0xAA
  const val SYNC_1: Int = 0x55
  const val WIRE_VER: Int = 0x01
  const val HEADER_LEN: Int = 9
  const val CRC_LEN: Int = 2
  const val OVERHEAD_LEN: Int = HEADER_LEN + CRC_LEN
  const val MAX_PAYLOAD_LEN: Int = 1024
  const val MAX_FRAME_LEN: Int = OVERHEAD_LEN + MAX_PAYLOAD_LEN

  const val ATT_MTU_PREFERRED: Int = 517
  const val SAFE_WRITE_CHUNK_MAX: Int = 240
  const val FILE_CHUNK_HDR_LEN: Int = 6
  const val FILE_CHUNK_MAX_DATA: Int = 480

  const val HEARTBEAT_PAYLOAD_LEN: Int = 8
  const val HEARTBEAT_INTERVAL_MS: Long = 1000L

  const val FLAG_ACK_REQ: Int = 1 shl 0
  const val FLAG_IS_JSON: Int = 1 shl 1
  const val FLAG_FRAGMENT: Int = 1 shl 2

  // Core messages (0x00..0x7F)
  const val MSG_SYS_HELLO: Int = 0x01
  const val MSG_SYS_CAPS: Int = 0x02
  const val MSG_SYS_HEARTBEAT: Int = 0x03
  const val MSG_SYS_ACK: Int = 0x04
  const val MSG_SYS_NACK: Int = 0x05
  const val MSG_SYS_HEALTH_REQ: Int = 0x06
  const val MSG_SYS_HEALTH_RSP: Int = 0x07
  const val MSG_SYS_RTC_SET: Int = 0x08
  const val MSG_SYS_SCREENSHOT_REQ: Int = 0x09

  const val MSG_STATE_SNAPSHOT_REQ: Int = 0x10
  const val MSG_STATE_SNAPSHOT_RSP: Int = 0x11
  const val MSG_CONFIG_UPDATE: Int = 0x12
  const val MSG_STATE_EVENT: Int = 0x13

  const val MSG_CONTROL_MODE_SET: Int = 0x20
  const val MSG_CONTROL_MODE_EVENT: Int = 0x21

  const val MSG_FILE_LIST_REQ: Int = 0x30
  const val MSG_FILE_LIST_RSP: Int = 0x31
  const val MSG_FILE_OPEN_REQ: Int = 0x32
  const val MSG_FILE_CHUNK: Int = 0x33
  const val MSG_FILE_CLOSE_REQ: Int = 0x34

  const val MSG_EXT_BASE: Int = 0x80
}

enum class FicpErrCode(val code: Int) {
  NONE(0),
  BAD_CRC(1),
  UNSUPPORTED_MSG(2),
  INVALID_PARAM(3),
  REV_CONFLICT(4),
  BUSY_LOCKED(5),
  STORAGE_FAIL(6),
  UNAUTHORIZED(7);

  companion object {
    fun fromCode(code: Int): FicpErrCode = entries.firstOrNull { it.code == code } ?: INVALID_PARAM
  }
}

enum class FicControlMode(val wireValue: String, val wireCode: Int) {
  STANDALONE("standalone", 0),
  COMPANION_MIRROR("companion_mirror", 1),
  SLAVE_DIMMED("slave_dimmed", 2);

  companion object {
    fun fromWire(value: String?): FicControlMode =
      entries.firstOrNull { it.wireValue == value } ?: STANDALONE
  }
}

enum class FicLocalAudioMode(val wireValue: String) {
  ACTIVE("active"),
  MUTED("muted"),
  FOLLOW_INSTRUMENT("follow_instrument");

  companion object {
    fun fromWire(value: String?): FicLocalAudioMode =
      entries.firstOrNull { it.wireValue == value } ?: ACTIVE
  }
}

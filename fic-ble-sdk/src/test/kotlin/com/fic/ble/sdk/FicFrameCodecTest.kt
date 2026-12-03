package com.fic.ble.sdk

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FicFrameCodecTest {

  @Test
  fun crc16AndFrameRoundTripAcrossSplitChunks() {
    val json = """{"client_name":"TestPhone","ficp_ver":"1.0.0"}"""
    val raw = FicFrameCodec.encodeJsonFrame(
      msgId = FicpConstants.MSG_SYS_HELLO,
      json = json,
      seq = 42,
      ackReq = true
    )

    assertEquals(FicpConstants.OVERHEAD_LEN + json.toByteArray().size, raw.size)
    assertEquals(0xAA, raw[0].toInt() and 0xFF)
    assertEquals(0x55, raw[1].toInt() and 0xFF)

    val parser = FicStreamParser()
    // Feed in awkward fragments including split sync and split CRC
    assertTrue(parser.feed(raw.copyOfRange(0, 1)).isEmpty())
    assertTrue(parser.feed(raw.copyOfRange(1, 7)).isEmpty())
    assertTrue(parser.feed(raw.copyOfRange(7, raw.size - 1)).isEmpty())
    val decoded = parser.feed(raw.copyOfRange(raw.size - 1, raw.size))

    assertEquals(1, decoded.size)
    assertEquals(FicpConstants.MSG_SYS_HELLO, decoded[0].msgId)
    assertEquals(42, decoded[0].seq)
    assertTrue(decoded[0].isJson)
    assertTrue(decoded[0].ackRequested)
    assertEquals(json, decoded[0].payloadAsString())
    assertEquals(1L, parser.framesOk)
    assertEquals(0L, parser.crcErrors)
  }

  @Test
  fun corruptedFrameResyncsOnNextValidFrame() {
    val bad = FicFrameCodec.encodeJsonFrame(FicpConstants.MSG_SYS_CAPS, """{"ok":1}""", seq = 1)
    bad[9] = (bad[9].toInt() xor 0xFF).toByte()
    val good = FicFrameCodec.encodeJsonFrame(FicpConstants.MSG_SYS_ACK, """{"ack_seq":1}""", seq = 2)

    val parser = FicStreamParser()
    val combined = byteArrayOf(0x00, 0xFF.toByte()) + bad + good
    val out = parser.feed(combined)

    assertEquals(1, out.size)
    assertEquals(FicpConstants.MSG_SYS_ACK, out[0].msgId)
    assertEquals(2, out[0].seq)
    assertEquals(1L, parser.crcErrors)
    assertEquals(1L, parser.framesOk)
  }

  @Test
  fun heartbeatPackUnpackAndCrc32Match() {
    val hb = FicFrameCodec.packHeartbeat(123456L, 19L, FicControlMode.SLAVE_DIMMED, flags = 0x05)
    val parsed = FicFrameCodec.unpackHeartbeat(hb)
    assertNotNull(parsed)
    assertEquals(123456L, parsed!!.uptimeMs)
    assertEquals(19, parsed.stateRevLo16)
    assertEquals(FicControlMode.SLAVE_DIMMED.wireCode, parsed.controlMode)
    assertEquals(0x05, parsed.flags)

    val crc = FicFrameCodec.crc32("123456789".toByteArray(Charsets.US_ASCII))
    assertEquals(0xCBF43926L, crc)
  }

  @Test
  fun stateStoreMergesSnapshotAndDetectsRevisionGap() {
    val store = FicStateStore()
    store.applySnapshot(
      """
      {
        "state_rev": 10,
        "schema_ver": 2,
        "settings": {"antenna_height_m": 1.8, "rtcm_source_mode": "AUTO"},
        "runtime": {"control_mode": "standalone", "backlight_pct": 85, "local_audio": "active"}
      }
      """.trimIndent()
    )
    assertEquals(10L, store.state.value.stateRev)
    assertEquals("AUTO", store.state.value.settings["rtcm_source_mode"])

    val noGap = store.applyStateEvent("""{"state_rev":11,"origin":"local_ui","settings":{"rtcm_source_mode":"LORA"}}""")
    assertFalse(noGap)
    assertEquals(11L, store.state.value.stateRev)
    assertEquals("LORA", store.state.value.settings["rtcm_source_mode"])

    val hasGap = store.applyStateEvent("""{"state_rev":14,"origin":"local_ui","runtime":{"rec_active":true}}""")
    assertTrue(hasGap)
    assertEquals(14L, store.state.value.stateRev)
    assertEquals(true, store.state.value.runtime["rec_active"])
  }

  @Test
  fun stateStoreMergesSequentialSettingsAndRuntimeSnapshots() {
    val store = FicStateStore()
    store.applySnapshot(
      """
      {
        "state_rev": 20,
        "schema_ver": 2,
        "settings": {"use_imperial_units": true, "enable_serial_logging": true, "auto_shutdown_battery_min": 15},
        "runtime": {"control_mode": "standalone", "backlight_pct": 80, "local_audio": "active"}
      }
      """.trimIndent()
    )
    val merged = store.applySnapshot(
      """
      {
        "state_rev": 20,
        "schema_ver": 2,
        "settings": {},
        "runtime": {"control_mode": "standalone", "backlight_pct": 80, "local_audio": "active", "wp_file": "/waypoints.csv", "wp_idx": 3}
      }
      """.trimIndent()
    )
    assertEquals(true, merged.settings["use_imperial_units"])
    assertEquals(true, merged.settings["enable_serial_logging"])
    assertEquals(15, (merged.settings["auto_shutdown_battery_min"] as Number).toInt())
    assertEquals("/waypoints.csv", merged.runtime["wp_file"])
    assertEquals(3, (merged.runtime["wp_idx"] as Number).toInt())
  }
}

package com.rtkrover.mobile

import com.rtkrover.mobile.ntrip.Rtcm3Framer
import com.rtkrover.mobile.rover.RoverProtocol
import com.rtkrover.mobile.rover.RoverTelemetry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class RoverProtocolAndRtcmTest {

  @Test
  fun decode83ByteTelemetryMatchesFirmwareLayout() {
    val b = ByteBuffer.allocate(RoverProtocol.TELEM_MIN_PAYLOAD_LEN).order(ByteOrder.LITTLE_ENDIAN)
    b.putInt(98765)                // uptimeMs
    b.putDouble(42.36010000)       // tipLat
    b.putDouble(-71.09420000)      // tipLon
    b.putDouble(42.36020000)       // baseLat
    b.putDouble(-71.09430000)      // baseLon
    b.putShort(7)                  // baseId
    b.putInt(12345)                // tipHeightMm -> 12.345m
    b.putInt(-450)                 // baroRelMm -> -0.450m
    b.put(75.toByte())             // magCalPct = 75%
    b.put(0x01.toByte())           // extFlags (magTrueNorthValid)
    b.put(4.toByte())              // fixType = RTK FIX
    b.put(4.toByte())              // slaveFixType
    b.put(1.toByte())              // hdgSrc
    b.put(22.toByte())             // sv1
    b.put(16.toByte())             // sv2
    b.putShort(18025.toShort())    // trueHdg = 180.25 deg
    b.putShort(1000.toShort())     // blLen = 1.000m
    b.putShort((-125).toShort())   // blPitch = -1.25 deg
    b.putShort(350.toShort())      // beamPitch = 3.50 deg
    b.putShort((-50).toShort())    // beamRoll = -0.50 deg
    b.put(0xFA.toByte())           // flags (baseValid | leverArm | hdgValid | levelTare | magCalCollecting | magCalValid)
    b.putShort(14.toShort())       // hAcc = 0.014m
    b.putShort(21.toShort())       // vAcc = 0.021m
    b.putShort(12.toShort())       // diffAge = 1.2s
    b.put(2.toByte())              // rtcmActiveSrc = BLE_NTRIP
    b.put(0.toByte())              // rtcmMode = AUTO
    b.put(96.toByte())             // rateCode = 9.6 kbps
    b.put((-42).toByte())          // rssiDbm
    b.put((-95).toByte())          // noiseDbm
    b.putShort(4120.toShort())     // vbatMv
    b.put(91.toByte())             // battPct
    b.put(0x01.toByte())           // pwrFlags (vbusGood)
    b.putShort(3.toShort())        // activeWpIdx
    b.put(0.toByte())              // surveyPct
    b.put(0x03.toByte())           // sdFlags (sdMounted | recActive)

    val tel = RoverTelemetry.decode(b.array())
    assertNotNull(tel)
    tel!!
    assertEquals(98765L, tel.uptimeMs)
    assertEquals(42.3601, tel.tipLat, 1e-8)
    assertEquals(-71.0942, tel.tipLon, 1e-8)
    assertEquals(7, tel.baseId)
    assertEquals(12.345, tel.tipHeightM, 1e-4)
    assertEquals(-0.45f, tel.baroRelM, 1e-4f)
    assertEquals("RTK FIX", tel.fixLabel)
    assertEquals(22, tel.sv1)
    assertEquals(16, tel.sv2)
    assertEquals(180.25f, tel.trueHdgDeg, 0.01f)
    assertEquals(0.014f, tel.hAccM, 0.001f)
    assertEquals("BLE NTRIP", tel.rtcmSourceLabel)
    assertEquals(9.6f, tel.airRateKbps, 0.05f)
    assertEquals(-42, tel.rssiDbm)
    assertEquals(-95, tel.noiseDbm)
    assertEquals(4120, tel.vbatMv)
    assertEquals(91, tel.battPct)
    assertEquals(3, tel.activeWpIdx)
    assertTrue(tel.sdMounted)
    assertTrue(tel.recActive)
    assertTrue(tel.hdgValid)
    assertEquals(75, tel.magCalPct)
    assertTrue(tel.levelTareActive)
    assertTrue(tel.magCalCollecting)
    assertTrue(tel.magCalValid)
    assertTrue(tel.magTrueNorthValid)
    assertEquals("TN", tel.northReferenceLabel)
    assertEquals(0f, tel.magTotalUt, 0.01f)
    assertEquals(0f, tel.magTareOffsetDeg, 0.01f)
    assertEquals(0f, tel.pressureHpa, 0.01f)
  }

  @Test
  fun decode89ByteTelemetryDecodesMagTareAndBaro() {
    val b = ByteBuffer.allocate(RoverProtocol.TELEM_PAYLOAD_LEN).order(ByteOrder.LITTLE_ENDIAN)
    b.putInt(12345)                // uptimeMs
    b.putDouble(42.3601)
    b.putDouble(-71.0942)
    b.putDouble(42.3602)
    b.putDouble(-71.0943)
    b.putShort(1)
    b.putInt(10000)
    b.putInt(2450)                 // baroRelMm -> 2.45m
    b.put(100.toByte())            // magCalPct
    b.put(0x3F.toByte())           // extFlags (TN|baroBias|10dof|i2c1|foc|magPresent)
    b.put(4.toByte())              // fixType
    b.put(4.toByte())              // slaveFixType
    b.put(7.toByte())              // hdgSrc = CMP
    b.put(20.toByte())             // sv1
    b.put(15.toByte())             // sv2
    b.putShort(23860.toShort())    // trueHdg = 238.60 deg
    b.putShort(555.toShort())      // blLen = 0.555m
    b.putShort((-40).toShort())    // tared pitch = -0.40 deg
    b.putShort(40.toShort())       // tared pitch = +0.40 deg
    b.putShort(180.toShort())      // tared roll = +1.80 deg
    b.put(0x90.toByte())           // flags (hdgValid | magCalValid)
    b.putShort(12.toShort())
    b.putShort(18.toShort())
    b.putShort(10.toShort())
    b.put(1.toByte())
    b.put(0.toByte())
    b.put(48.toByte())
    b.put((-42).toByte())
    b.put((-95).toByte())
    b.putShort(4200.toShort())
    b.put(100.toByte())
    b.put(0x03.toByte())
    b.putShort(0.toShort())
    b.put(0.toByte())
    b.put(0x01.toByte())
    b.putShort(514.toShort())      // magTotalUt = 51.4 uT
    b.putShort((-145).toShort())   // magTareOffsetDeg = -14.5 deg
    b.putShort(10132.toShort())    // pressureHpa = 1013.2 hPa

    val tel = RoverTelemetry.decode(b.array())
    assertNotNull(tel)
    tel!!
    assertTrue(tel.magTrueNorthValid)
    assertTrue(tel.baroBiasValid)
    assertTrue(tel.beam10DofValid)
    assertTrue(tel.beam10DofBusI2c1)
    assertTrue(tel.beamGyroFocLocked)
    assertTrue(tel.magPresent)
    assertEquals(51.4f, tel.magTotalUt, 0.05f)
    assertEquals(-14.5f, tel.magTareOffsetDeg, 0.05f)
    assertEquals(1013.2f, tel.pressureHpa, 0.05f)
    assertEquals("TN", tel.northReferenceLabel)
  }

  @Test
  fun northReferenceLabelReflectsTrueVsUntaredMagneticNorth() {
    fun sample(hdgValid: Boolean, hdgSrc: Int, extFlags: Int): RoverTelemetry {
      val flags = if (hdgValid) (1 shl 4) else 0
      return RoverTelemetry(
        uptimeMs = 1L,
        tipLat = 0.0,
        tipLon = 0.0,
        baseLat = 0.0,
        baseLon = 0.0,
        baseId = 0,
        tipHeightM = 0.0,
        baroRelM = 0f,
        fixType = 4,
        slaveFixType = 0,
        hdgSrc = hdgSrc,
        sv1 = 12,
        sv2 = 0,
        trueHdgDeg = 45f,
        blLenM = 0.555f,
        blPitchDeg = 0f,
        beamPitchDeg = 0f,
        beamRollDeg = 0f,
        flags = flags,
        hAccM = 0.02f,
        vAccM = 0.03f,
        diffAgeS = 1f,
        rtcmActiveSrc = 1,
        rtcmMode = 0,
        airRateKbps = 4.8f,
        rssiDbm = -70,
        noiseDbm = -100,
        vbatMv = 4000,
        battPct = 80,
        pwrFlags = 0,
        activeWpIdx = -1,
        surveyPct = 0,
        sdFlags = 0,
        magCalPct = 0,
        extFlags = extFlags
      )
    }

    assertEquals("--", sample(hdgValid = false, hdgSrc = 1, extFlags = 1).northReferenceLabel)
    assertEquals("--", sample(hdgValid = true, hdgSrc = 0, extFlags = 1).northReferenceLabel)
    assertEquals("TN", sample(hdgValid = true, hdgSrc = 1, extFlags = 0).northReferenceLabel)
    assertEquals("TN", sample(hdgValid = true, hdgSrc = 2, extFlags = 0).northReferenceLabel)
    assertEquals("TN", sample(hdgValid = true, hdgSrc = 3, extFlags = 0).northReferenceLabel)
    assertEquals("TN", sample(hdgValid = true, hdgSrc = 5, extFlags = 0).northReferenceLabel)
    assertEquals("TN", sample(hdgValid = true, hdgSrc = 7, extFlags = 1).northReferenceLabel)
    assertEquals("MN", sample(hdgValid = true, hdgSrc = 7, extFlags = 0).northReferenceLabel)
    assertEquals("MN", sample(hdgValid = true, hdgSrc = 4, extFlags = 0).northReferenceLabel)
    assertEquals("MN", sample(hdgValid = true, hdgSrc = 6, extFlags = 0).northReferenceLabel)
  }

  private fun buildRtcmFrame(msgType: Int, extraPayload: ByteArray = byteArrayOf(0x11, 0x22)): ByteArray {
    val payloadLen = 2 + extraPayload.size
    val out = ByteArray(3 + payloadLen + 3)
    out[0] = 0xD3.toByte()
    out[1] = ((payloadLen ushr 8) and 0x03).toByte()
    out[2] = (payloadLen and 0xFF).toByte()
    out[3] = ((msgType ushr 4) and 0xFF).toByte()
    out[4] = ((msgType and 0x0F) shl 4).toByte()
    System.arraycopy(extraPayload, 0, out, 5, extraPayload.size)
    val crc = Rtcm3Framer.crc24q(out, 0, 3 + payloadLen)
    out[3 + payloadLen] = ((crc ushr 16) and 0xFF).toByte()
    out[3 + payloadLen + 1] = ((crc ushr 8) and 0xFF).toByte()
    out[3 + payloadLen + 2] = (crc and 0xFF).toByte()
    return out
  }

  @Test
  fun rtcm3FramerValidatesCrc24QAndAppliesWhitelist() {
    val allowed = buildRtcmFrame(1074)
    val blocked = buildRtcmFrame(1033)
    val corrupted = allowed.copyOf().also { it[5] = (it[5].toInt() xor 0x01).toByte() }

    val framer = Rtcm3Framer()
    val res = framer.feed(byteArrayOf(0x00, 0x55) + corrupted + blocked + allowed)

    assertEquals(1, res.size)
    assertEquals(1074, res[0].msgType)
    assertEquals(2L, framer.validFrames)
    assertEquals(1L, framer.filteredFrames)
    assertEquals(1L, framer.crcErrors)
  }
}

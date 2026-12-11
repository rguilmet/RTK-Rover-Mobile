package com.rtkrover.mobile

import com.rtkrover.mobile.gis.SurveyDataset
import com.rtkrover.mobile.gis.SurveyFileInterop
import com.rtkrover.mobile.rover.PositionSource
import com.rtkrover.mobile.rover.RoverProtocol
import com.rtkrover.mobile.rover.RoverTelemetry
import com.rtkrover.mobile.service.buildDraftWaypointFromTelemetry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class PhoneTelemetryMappingTest {

  private fun basePhoneTelemetry(
    fixType: Int = 1,
    hdgSrc: Int = 7,
    flags: Int = (1 shl 4),
    extFlags: Int = (1 shl 0),
    phoneMagAccuracy: Int = 3
  ): RoverTelemetry = RoverTelemetry(
    uptimeMs = 1000L,
    tipLat = 42.3601,
    tipLon = -71.0940,
    baseLat = 0.0,
    baseLon = 0.0,
    baseId = 0,
    tipHeightM = 18.5,
    baroRelM = 0f,
    fixType = fixType,
    slaveFixType = 0,
    hdgSrc = hdgSrc,
    sv1 = 11,
    sv2 = 0,
    trueHdgDeg = 135.0f,
    blLenM = 0f,
    blPitchDeg = 0f,
    beamPitchDeg = 1.5f,
    beamRollDeg = -0.8f,
    flags = flags,
    hAccM = 3.6f,
    vAccM = 5.2f,
    diffAgeS = 0f,
    rtcmActiveSrc = 0,
    rtcmMode = 0,
    airRateKbps = 0f,
    rssiDbm = 0,
    noiseDbm = 0,
    vbatMv = 0,
    battPct = 0,
    pwrFlags = 0,
    activeWpIdx = -1,
    surveyPct = 0,
    sdFlags = 0,
    extFlags = extFlags,
    isPhoneSource = true,
    phoneMagAccuracy = phoneMagAccuracy,
    phoneDeclinationDeg = -14.2f,
    phoneProviderLabel = "GPS"
  )

  @Test
  fun phoneSourceLabelsDistinguishFixAndHeadingSources() {
    val cmp = basePhoneTelemetry(fixType = 1, hdgSrc = 7, phoneMagAccuracy = 3)
    assertTrue(cmp.isPhoneSource)
    assertEquals("PHONE GPS", cmp.fixLabel)
    assertEquals("P-CMP", cmp.hdgSrcTag)
    assertEquals("PHN CMP", cmp.headingStatusLabel)
    assertEquals("TN", cmp.northReferenceLabel)
    assertEquals("HIGH", cmp.phoneMagAccuracyLabel)
    assertFalse(cmp.magAnomaly)

    val cog = basePhoneTelemetry(fixType = 1, hdgSrc = 5, phoneMagAccuracy = 1, flags = (1 shl 4) or (1 shl 0))
    assertEquals("P-COG", cog.hdgSrcTag)
    assertEquals("PHN COG", cog.headingStatusLabel)
    assertEquals("LOW", cog.phoneMagAccuracyLabel)
    assertTrue(cog.magAnomaly)

    val noFix = basePhoneTelemetry(fixType = 0, hdgSrc = 0, flags = 0, extFlags = 0, phoneMagAccuracy = 0)
    assertEquals("PHONE NO FIX", noFix.fixLabel)
    assertEquals("---", noFix.hdgSrcTag)
    assertEquals("PHN HDG ---", noFix.headingStatusLabel)
    assertEquals("--", noFix.northReferenceLabel)
    assertEquals("UNREL", noFix.phoneMagAccuracyLabel)

    assertEquals(3, PositionSource.entries.size)
  }

  @Test
  fun decodedRoverTelemetryRemainsNonPhoneSourceWithOriginalLabels() {
    val b = ByteBuffer.allocate(RoverProtocol.TELEM_MIN_PAYLOAD_LEN).order(ByteOrder.LITTLE_ENDIAN)
    b.putInt(1234)
    b.putDouble(42.3601)
    b.putDouble(-71.0940)
    b.putDouble(42.3602)
    b.putDouble(-71.0941)
    b.putShort(1)
    b.putInt(15000)
    b.putInt(0)
    b.put(100.toByte())
    b.put(1.toByte())
    b.put(4.toByte()) // RTK FIX
    b.put(4.toByte())
    b.put(1.toByte()) // DUAL
    b.put(18.toByte())
    b.put(14.toByte())
    b.putShort(9000.toShort())
    b.putShort(650.toShort())
    b.putShort(0)
    b.putShort(0)
    b.putShort(0)
    b.put(0x10.toByte()) // hdgValid
    b.putShort(14.toShort())
    b.putShort(20.toShort())
    b.putShort(10.toShort())
    b.put(1.toByte())
    b.put(0.toByte())
    b.put(192.toByte())
    b.put((-80).toByte())
    b.put((-110).toByte())
    b.putShort(4100.toShort())
    b.put(92.toByte())
    b.put(0.toByte())
    b.putShort(0)
    b.put(0.toByte())
    b.put(1.toByte())

    val decoded = RoverTelemetry.decode(b.array())
    assertNotNull(decoded)
    decoded!!
    assertFalse(decoded.isPhoneSource)
    assertEquals("RTK FIX", decoded.fixLabel)
    assertEquals("DUAL", decoded.hdgSrcTag)
    assertEquals("SLV FIX", decoded.headingStatusLabel)
  }

  @Test
  fun draftWaypointTagsPhoneGpsAndRoundTripsPrecisionViaCsv() {
    val phnTel = basePhoneTelemetry(fixType = 1, hdgSrc = 7)
    val autoNoteWp = buildDraftWaypointFromTelemetry(
      t = phnTel,
      nextIdx = 0,
      polyOrder = 1,
      label = "P1",
      note = ""
    )
    assertEquals("PHONE_GPS", autoNoteWp.posFix)
    assertEquals("Phone GPS +/-3.6m", autoNoteWp.notes)
    assertEquals(3.6f, autoNoteWp.hAccM, 0.001f)
    assertEquals(5.2f, autoNoteWp.vAccM, 0.001f)
    assertEquals("P-CMP", autoNoteWp.hdgFix)
    assertEquals(11, autoNoteWp.sats)
    assertTrue(autoNoteWp.timestamp.endsWith("Z"))
    assertTrue(autoNoteWp.isBoundary)

    val customNoteWp = buildDraftWaypointFromTelemetry(
      t = phnTel,
      nextIdx = 1,
      polyOrder = 0,
      label = "",
      note = "Stone corner"
    )
    assertEquals("PHONE_GPS", customNoteWp.posFix)
    assertEquals("WP02", customNoteWp.label)
    assertEquals("Stone corner (Phone GPS +/-3.6m)", customNoteWp.notes)
    assertFalse(customNoteWp.isBoundary)

    // Verify 20-column CSV round-trip retains PHONE_GPS source and live precision radius
    val csv = SurveyFileInterop.exportRoverCsv(SurveyDataset("phone_recon.csv", listOf(autoNoteWp, customNoteWp)))
    val parsed = SurveyFileInterop.parseCsv(csv, "phone_recon.csv")
    assertEquals(2, parsed.waypoints.size)
    assertEquals("PHONE_GPS", parsed.waypoints[0].posFix)
    assertEquals(3.6f, parsed.waypoints[0].hAccM, 0.001f)
    assertEquals(5.2f, parsed.waypoints[0].vAccM, 0.001f)
    assertEquals("P-CMP", parsed.waypoints[0].hdgFix)
    assertEquals(11, parsed.waypoints[0].sats)

    val roverTel = basePhoneTelemetry(fixType = 4, hdgSrc = 1).copy(
      isPhoneSource = false,
      hAccM = 0.014f
    )
    val roverWp = buildDraftWaypointFromTelemetry(
      t = roverTel,
      nextIdx = 2,
      polyOrder = 1,
      label = "C3",
      note = ""
    )
    assertEquals("RTK FIX", roverWp.posFix)
    assertEquals("", roverWp.notes)
    assertEquals(0.014f, roverWp.hAccM, 0.0001f)
  }
}

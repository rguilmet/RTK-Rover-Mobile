package com.rtkrover.mobile

import com.rtkrover.mobile.fieldbook.FieldBookInterop
import com.rtkrover.mobile.fieldbook.SurveyResultEvent
import com.rtkrover.mobile.fieldbook.SurveyedPinRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FieldBookAndPhase28Test {
  @Test
  fun surveyResultEventJsonParsesProgressLoggedAndAborted() {
    val prog = FieldBookInterop.parseSurveyResultEventJson("""{"status":"in_progress","pct":60}""")
    assertTrue(prog is SurveyResultEvent.InProgress)
    assertEquals(60, (prog as SurveyResultEvent.InProgress).pct)

    val logged = FieldBookInterop.parseSurveyResultEventJson(
      """{"status":"logged","ok":true,"reason":"OK","label":"P007","lat":42.36012345,"lon":-71.09412345,"h_sigma_m":0.014,"max_tilt_deg":1.8,"samples":10}"""
    )
    assertTrue(logged is SurveyResultEvent.Logged)
    logged as SurveyResultEvent.Logged
    assertEquals("P007", logged.label)
    assertEquals(42.36012345, logged.latitude, 1e-8)
    assertEquals(0.014f, logged.hSigmaM, 1e-4f)
    assertEquals(10, logged.samples)

    val aborted = FieldBookInterop.parseSurveyResultEventJson(
      """{"status":"aborted","ok":false,"reason":"ABORT: TILT","label":"P008"}"""
    )
    assertTrue(aborted is SurveyResultEvent.Aborted)
    assertEquals("ABORT: TILT", (aborted as SurveyResultEvent.Aborted).reason)
  }

  @Test
  fun fieldBookCsvAndGeoJsonExportAndRoverCsvImportWork() {
    val sample = listOf(
      SurveyedPinRecord(
        id = 1L,
        timestampMs = 1700000000000L,
        label = "CORNER_NW",
        note = "IRON PIN",
        latitude = 42.36010000,
        longitude = -71.09420000,
        heightM = 12.345,
        hSigmaM = 0.012f,
        maxTiltDeg = 1.4f,
        samples = 10,
        fixLabel = "RTK FIX",
        rtcmSource = "BLE NTRIP",
        hdgDeg = 123.4f,
        hdgSrc = "DUAL",
        origin = "PHONE_LOG"
      )
    )
    val csv = FieldBookInterop.exportCsv(sample)
    assertTrue(csv.contains("CORNER_NW"))
    assertTrue(csv.contains("42.36010000"))

    val back = FieldBookInterop.parseRoverLoggedPinsCsv(csv)
    assertEquals(1, back.size)
    assertEquals("CORNER_NW", back.first().label)
    assertEquals(42.36010000, back.first().latitude, 1e-8)

    val geo = FieldBookInterop.exportGeoJson(sample)
    assertTrue(geo.contains("\"FeatureCollection\""))
    assertTrue(geo.contains("\"CORNER_NW\""))
    assertTrue(geo.contains("\"IRON PIN\""))
  }
}

package com.rtkrover.mobile

import com.rtkrover.mobile.fieldbook.FieldBookInterop
import com.rtkrover.mobile.fieldbook.RoverSurveyPresets
import com.rtkrover.mobile.fieldbook.SurveyResultEvent
import com.rtkrover.mobile.fieldbook.SurveyedPinRecord
import com.rtkrover.mobile.gis.SurveyDataset
import com.rtkrover.mobile.gis.SurveyFileInterop
import com.rtkrover.mobile.gis.SurveyWaypoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

  @Test
  fun selectableWaypointCsvFilterAndDraftAuthoringRoundTripWork() {
    assertTrue(SurveyFileInterop.isSelectableWaypointCsv("/waypoints.csv"))
    assertTrue(SurveyFileInterop.isSelectableWaypointCsv("north_lot.csv"))
    assertFalse(SurveyFileInterop.isSelectableWaypointCsv("/survey_logged_pins.csv"))
    assertFalse(SurveyFileInterop.isSelectableWaypointCsv("route_20261203.csv"))
    assertFalse(SurveyFileInterop.isSelectableWaypointCsv("settings.json"))

    val draftPts = listOf(
      SurveyWaypoint(0, "WP01", 43.10000000, -70.50000000, 15.2f, "Corner 1", polyOrder = 1, isBoundary = true),
      SurveyWaypoint(1, "WP02", 43.10050000, -70.49950000, 16.0f, "Corner 2", polyOrder = 2, isBoundary = true),
      SurveyWaypoint(2, "CTRL_OAK", 43.10020000, -70.50020000, 15.5f, "Witness", polyOrder = 0, isBoundary = false)
    )
    val csv = SurveyFileInterop.exportRoverCsv(SurveyDataset("field_parcel.csv", draftPts))
    val parsed = SurveyFileInterop.parseCsv(csv, "field_parcel.csv", fromRoverSd = true)
    assertEquals(3, parsed.waypoints.size)
    assertEquals(2, parsed.boundaryVertices.size)
    assertEquals(0, parsed.waypoints[2].polyOrder)
    assertEquals("Corner 1", parsed.waypoints[0].notes)
  }

  @Test
  fun roverSurveyPresetsMatchTile1AndOptionAPrefixRule() {
    assertEquals(10, RoverSurveyPresets.PREFIXES.size)
    assertEquals("<DERIVED>", RoverSurveyPresets.PREFIXES.first())
    assertEquals("WP", RoverSurveyPresets.PREFIXES.last())
    assertEquals(12, RoverSurveyPresets.NOTE_TAGS.size)
    assertEquals("(No Tag)", RoverSurveyPresets.NOTE_TAGS.first())

    // Option A: <DERIVED> stays sticky when Note Tag changes
    assertEquals("<DERIVED>", RoverSurveyPresets.resolvePrefixForNoteTag("<DERIVED>", "Found Iron Pipe"))
    // Non-derived prefix updates to match Pin/Note tag
    assertEquals("PIPE", RoverSurveyPresets.resolvePrefixForNoteTag("PIN", "Found Iron Pipe"))
    assertEquals("MONUMENT", RoverSurveyPresets.resolvePrefixForNoteTag("PIPE", "Found Stone Mon"))
    assertEquals("STAKE", RoverSurveyPresets.resolvePrefixForNoteTag("MONUMENT", "Set Temp Flag"))
    assertEquals("WP", RoverSurveyPresets.resolvePrefixForNoteTag("STAKE", "NO PIN - Search Pt"))
    assertEquals("", RoverSurveyPresets.wireNoteForTag("(No Tag)", ""))
    assertEquals("Found Iron Pipe", RoverSurveyPresets.wireNoteForTag("Found Iron Pipe", ""))
  }
}

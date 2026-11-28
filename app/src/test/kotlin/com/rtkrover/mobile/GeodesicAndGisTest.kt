package com.rtkrover.mobile

import com.rtkrover.mobile.gis.SurveyFileInterop
import com.rtkrover.mobile.map.WebMercator
import com.rtkrover.mobile.nav.BullseyeHysteresis
import com.rtkrover.mobile.nav.GeodesicNavEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GeodesicAndGisTest {

  @Test
  fun targetAndLineStakeoutMatchWgs84Ellipsoid() {
    val latA = 42.36000000
    val lonA = -71.09400000
    // ~100 m north
    val (latB, lonB) = GeodesicNavEngine.localEnuMetersToLatLon(latA, lonA, 0.0, 100.0)
    // Rover 40m north, 3m east of A->B (right of line => offsetM > 0)
    val (rLat, rLon) = GeodesicNavEngine.localEnuMetersToLatLon(latA, lonA, 3.0, 40.0)

    val line = GeodesicNavEngine.computeLineStakeout(rLat, rLon, latA, lonA, latB, lonB)
    assertTrue(line.valid)
    assertEquals(100.0, line.totalLengthM, 0.02)
    assertEquals(40.0, line.stationM, 0.02)
    assertEquals(3.0, line.offsetM, 0.02)
    assertEquals(60.0, line.remainingM, 0.02)
    assertEquals(40.0f, line.pctComplete, 0.2f)

    val guide = GeodesicNavEngine.computeTargetGuidance(rLat, rLon, 0f, latB, lonB)
    // sqrt(60^2 + 3^2) = 60.07495
    assertEquals(60.075, guide.distanceM, 0.05)
    assertEquals(60.0f, guide.dNorthM, 0.05f)
    assertEquals(-3.0f, guide.dEastM, 0.05f)
  }

  @Test
  fun bullseyeHysteresisAndLogScaleBehaveCorrectly() {
    val h = BullseyeHysteresis(enterThresholdM = 4.8, exitThresholdM = 5.3)
    assertFalse(h.update(5.0))
    assertTrue(h.update(4.7))
    assertTrue(h.update(5.1))  // stays inside deadband
    assertFalse(h.update(5.4)) // exits > 5.3 m

    val norm = GeodesicNavEngine.logScaleXteNorm(-3.0, logMaxM = 30.0)
    assertTrue(norm < -0.5f && norm > -1.0f)
    assertEquals("| ON LINE |", GeodesicNavEngine.steeringChevronTier(0.01))
  }

  @Test
  fun surveyFileInteropRoundTripsCsvGeoJsonKmlAndDxf() {
    val demo = SurveyFileInterop.demoSampleDataset()
    assertEquals(4, demo.boundaryVertices.size)
    assertEquals(1, demo.tiePoints.size)

    val csvOut = SurveyFileInterop.exportRoverCsv(demo)
    val csvBack = SurveyFileInterop.parseCsv(csvOut, "roundtrip.csv")
    assertEquals(demo.waypoints.size, csvBack.waypoints.size)
    assertEquals(-1, csvBack.waypoints[4].polyOrder)
    assertEquals(demo.waypoints[0].latitude, csvBack.waypoints[0].latitude, 1e-7)

    val geoOut = SurveyFileInterop.exportGeoJson(demo)
    val geoBack = SurveyFileInterop.parseGeoJson(geoOut)
    assertEquals(demo.waypoints.size, geoBack.waypoints.size)
    assertEquals(demo.waypoints[2].label, geoBack.waypoints[2].label)

    val kmlOut = SurveyFileInterop.exportKml(demo)
    val kmlBack = SurveyFileInterop.parseKml(kmlOut)
    assertEquals(demo.waypoints.size, kmlBack.waypoints.size)
    assertEquals(demo.waypoints[1].longitude, kmlBack.waypoints[1].longitude, 1e-7)

    val dxfOut = SurveyFileInterop.exportDxf(demo)
    val dxfBack = SurveyFileInterop.parseDxf(dxfOut)
    assertEquals(demo.waypoints.size, dxfBack.waypoints.size)
    assertEquals(demo.waypoints[0].latitude, dxfBack.waypoints[0].latitude, 1e-6)
    assertEquals(demo.waypoints[0].longitude, dxfBack.waypoints[0].longitude, 1e-6)
  }

  @Test
  fun webMercatorWorldPxRoundTripsAtSubCmZoom() {
    val lat = 42.36012345
    val lon = -71.09423456
    val z = 22.5
    val (wx, wy) = WebMercator.latLonToWorldPx(lat, lon, z)
    val (lat2, lon2) = WebMercator.worldPxToLatLon(wx, wy, z)
    assertEquals(lat, lat2, 1e-9)
    assertEquals(lon, lon2, 1e-9)
  }

  @Test
  fun polishMathQuadrantBearingSegmentHitTestAndLogAnchorWorkCorrectly() {
    assertEquals("N 02.4 E", GeodesicNavEngine.formatQuadrantBearing(2.4f))
    assertEquals("S 45.0 E", GeodesicNavEngine.formatQuadrantBearing(135.0f))
    assertEquals("S 45.0 W", GeodesicNavEngine.formatQuadrantBearing(225.0f))
    assertEquals("N 15.0 W", GeodesicNavEngine.formatQuadrantBearing(345.0f))

    // Log scale anchored to 0.25m: at dMax=30m, 1.0m should be log(1+4)/log(1+120) ~ 0.3358
    val norm1m = GeodesicNavEngine.logScaleXteNorm(1.0, 30.0)
    assertTrue("Expected ~0.336, got $norm1m", norm1m in 0.33f..0.345f)
    assertEquals(-norm1m, GeodesicNavEngine.logScaleXteNorm(-1.0, 30.0), 1e-5f)

    // Segment distance: point (50, 12) perpendicular to horizontal segment (0,0)-(100,0) -> 12px
    assertEquals(12.0f, GeodesicNavEngine.pointToSegmentDistancePx(50f, 12f, 0f, 0f, 100f, 0f), 1e-4f)
    // Point beyond endpoint (103, 4) -> distance 5px to (100, 0)
    assertEquals(5.0f, GeodesicNavEngine.pointToSegmentDistancePx(103f, 4f, 0f, 0f, 100f, 0f), 1e-4f)

    val tel = com.rtkrover.mobile.rover.RoverTelemetry(
      uptimeMs = 1L, tipLat = 0.0, tipLon = 0.0, baseLat = 0.0, baseLon = 0.0, baseId = 0,
      tipHeightM = 0.0, baroRelM = 0f, fixType = 4, slaveFixType = 5, hdgSrc = 1,
      sv1 = 18, sv2 = 14, trueHdgDeg = 90f, blLenM = 0.65f, blPitchDeg = 0f,
      beamPitchDeg = 0f, beamRollDeg = 0f, flags = 0x10, hAccM = 0.01f, vAccM = 0.02f,
      diffAgeS = 1.0f, rtcmActiveSrc = 3, rtcmMode = 0, airRateKbps = 9.6f,
      rssiDbm = -70, noiseDbm = -110, vbatMv = 4100, battPct = 90, pwrFlags = 0,
      activeWpIdx = 0, surveyPct = 0, sdFlags = 1
    )
    assertEquals("RTK FIX", tel.fixLabel)
    assertEquals("SLV FLT", tel.slaveFixLabel)
    assertEquals("DUAL", tel.hdgSrcTag)
  }
}

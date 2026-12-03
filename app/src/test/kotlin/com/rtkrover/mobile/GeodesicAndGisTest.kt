package com.rtkrover.mobile

import com.rtkrover.mobile.gis.SurveyDataset
import com.rtkrover.mobile.gis.SurveyFileInterop
import com.rtkrover.mobile.gis.SurveyWaypoint
import com.rtkrover.mobile.map.BaseMapLayer
import com.rtkrover.mobile.map.WebMercator
import com.rtkrover.mobile.nav.BullseyeHysteresis
import com.rtkrover.mobile.nav.GeodesicNavEngine
import com.rtkrover.mobile.ntrip.NtripPhase
import com.rtkrover.mobile.rover.RoverTelemetry
import com.rtkrover.mobile.service.NtripControlMode
import com.rtkrover.mobile.service.resolveDeedAnchorPoint
import com.rtkrover.mobile.service.resolveNextWaypointIndex
import com.rtkrover.mobile.service.shouldAutoStartNtrip
import com.rtkrover.mobile.ui.NavMapCameraStabilizer
import com.rtkrover.mobile.ui.NavPositionSmoother
import com.rtkrover.mobile.ui.VerticalLegKind
import com.rtkrover.mobile.ui.computeNavTrueScaleFrame
import com.rtkrover.mobile.ui.formatAccuracyHeader
import com.rtkrover.mobile.ui.formatBaselineHeader
import com.rtkrover.mobile.ui.formatCorrectionHeader
import com.rtkrover.mobile.ui.planLineSegmentLabels
import com.rtkrover.mobile.ui.zoomForMetersPerPixel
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

  @Test
  fun lineSegmentLabelPlanHandlesThreeCasesWithoutDuplicates() {
    val minSeg = 48f
    val minDiag = 72f
    val nearLine = 32f

    // 1. Between A & B, off-line: show XTE, R->B diag, Foot->B vertical, and total A<->B
    val case1 = planLineSegmentLabels(
      lenM = 100.0, stationM = 40.0, remainingM = 60.0, offsetM = 4.0,
      xtePx = 90f, diagLenPx = 150f, footToBPx = 120f, footToAPx = 80f, aToBPx = 200f,
      minSegPx = minSeg, minDiagPx = minDiag, nearLinePx = nearLine
    )
    assertTrue(case1.showXte)
    assertTrue(case1.showDiagRB)
    assertEquals(VerticalLegKind.FOOT_TO_B, case1.verticalLegKind)
    assertEquals(60.0, case1.verticalLegDistM, 1e-6)
    assertTrue(case1.showTotalAB)

    // 1b. Between A & B, Foot ~= A: suppress duplicate Foot->B, keep A<->B
    val footNearA = planLineSegmentLabels(
      lenM = 100.0, stationM = 1.0, remainingM = 99.0, offsetM = 5.0,
      xtePx = 90f, diagLenPx = 220f, footToBPx = 198f, footToAPx = 2f, aToBPx = 200f,
      minSegPx = minSeg, minDiagPx = minDiag, nearLinePx = nearLine
    )
    assertEquals(VerticalLegKind.NONE, footNearA.verticalLegKind)
    assertTrue(footNearA.showTotalAB)

    // 1c. Between A & B, R on-line: suppress XTE & diagonal R->B (avoid duplicating Foot->B)
    val rOnLine = planLineSegmentLabels(
      lenM = 100.0, stationM = 40.0, remainingM = 60.0, offsetM = 0.03,
      xtePx = 2f, diagLenPx = 120f, footToBPx = 120f, footToAPx = 80f, aToBPx = 200f,
      minSegPx = minSeg, minDiagPx = minDiag, nearLinePx = nearLine
    )
    assertFalse(rOnLine.showXte)
    assertFalse(rOnLine.showDiagRB)
    assertEquals(VerticalLegKind.FOOT_TO_B, rOnLine.verticalLegKind)
    assertTrue(rOnLine.showTotalAB)

    // 2. Behind A (stationM < 0): vertical leg is dashed Foot->A underrun
    val case2 = planLineSegmentLabels(
      lenM = 100.0, stationM = -25.0, remainingM = 125.0, offsetM = -6.0,
      xtePx = 95f, diagLenPx = 240f, footToBPx = 220f, footToAPx = 60f, aToBPx = 160f,
      minSegPx = minSeg, minDiagPx = minDiag, nearLinePx = nearLine
    )
    assertTrue(case2.showXte)
    assertTrue(case2.showDiagRB)
    assertEquals(VerticalLegKind.FOOT_TO_A_UNDERRUN, case2.verticalLegKind)
    assertEquals(25.0, case2.verticalLegDistM, 1e-6)
    assertTrue(case2.showTotalAB)

    // 3. Past B (stationM > lenM): vertical leg is dashed B->Foot overrun
    val case3 = planLineSegmentLabels(
      lenM = 100.0, stationM = 130.0, remainingM = -30.0, offsetM = 5.0,
      xtePx = 85f, diagLenPx = 110f, footToBPx = 65f, footToAPx = 225f, aToBPx = 160f,
      minSegPx = minSeg, minDiagPx = minDiag, nearLinePx = nearLine
    )
    assertTrue(case3.showXte)
    assertTrue(case3.showDiagRB)
    assertEquals(VerticalLegKind.B_TO_FOOT_OVERRUN, case3.verticalLegKind)
    assertEquals(30.0, case3.verticalLegDistM, 1e-6)
    assertTrue(case3.showTotalAB)
  }

  @Test
  fun zoomAndTrueScaleFramePreserveIsotropicScaleAndBounds() {
    // Verify zoomForMetersPerPixel inverts WebMercator.metersPerPixel across scales
    for ((lat, mpp) in listOf(42.36 to 0.015, 42.36 to 0.5, 0.0 to 1.25)) {
      val z = zoomForMetersPerPixel(lat, mpp)
      val back = WebMercator.metersPerPixel(lat, z)
      assertEquals(mpp, back, mpp * 1e-4)
    }

    val w = 1000f
    val padSide = 80f
    val padTop = 90f
    val padBot = 780f
    val cases = listOf(
      Triple(100.0, 40.0, 12.0),   // Case 1: between A and B
      Triple(100.0, -25.0, -15.0), // Case 2: behind A
      Triple(100.0, 130.0, 20.0),  // Case 3: past B
      Triple(40.0, 20.0, 80.0)     // Large cross-track offset constraining horizontal width
    )
    for ((lenM, stationM, offsetM) in cases) {
      val f = computeNavTrueScaleFrame(
        lenM = lenM,
        stationM = stationM,
        offsetM = offsetM,
        canvasW = w,
        padSideX = padSide,
        padTopY = padTop,
        padBotY = padBot
      )
      assertTrue(f.pxPerM > 0f)
      // Isotropic X/Y scaling: R->Foot px and A->B px use the same pxPerM
      assertEquals(kotlin.math.abs(offsetM) * f.pxPerM, kotlin.math.abs(f.rx - f.lineX).toDouble(), 1e-2)
      assertEquals(lenM * f.pxPerM, kotlin.math.abs(f.yA - f.yB).toDouble(), 1e-2)
      // All three markers A, B, R stay inside the padded viewport
      for (x in listOf(f.lineX, f.rx)) {
        assertTrue("X=$x out of bounds [$padSide, ${w - padSide}]", x >= padSide - 0.5f && x <= w - padSide + 0.5f)
      }
      for (y in listOf(f.yA, f.yB, f.ry)) {
        assertTrue("Y=$y out of bounds [$padTop, $padBot]", y >= padTop - 0.5f && y <= padBot + 0.5f)
      }
    }
  }

  @Test
  fun navPositionSmootherSuppressesMicroJitterAndTracksWalking() {
    val smoother = NavPositionSmoother()
    val s0 = smoother.update(
      targetKey = "P1->P2",
      rawStationM = 20.0,
      rawOffsetM = 1.0,
      rawDNorthM = 40.0f,
      rawDEastM = -1.0f,
      rawHdgDeg = 359.0f,
      fixType = 4
    )
    assertEquals(20.0, s0.stationM, 1e-6)
    assertEquals(1.0, s0.offsetM, 1e-6)
    assertEquals(359.0f, s0.hdgDeg, 1e-4f)

    // +-2 cm RTK Fix wobble: step is inside 3.5 cm deadband -> damped to <= 0.3 cm
    val sWobble = smoother.update(
      targetKey = "P1->P2",
      rawStationM = 20.02,
      rawOffsetM = 1.02,
      rawDNorthM = 39.98f,
      rawDEastM = -1.02f,
      rawHdgDeg = 0.5f,
      fixType = 4
    )
    assertTrue(kotlin.math.abs(sWobble.stationM - 20.0) < 0.003)
    assertTrue(kotlin.math.abs(sWobble.offsetM - 1.0) < 0.003)

    // Walking step (0.8 m forward): passes cleanly > 80% immediately
    val sWalk = smoother.update(
      targetKey = "P1->P2",
      rawStationM = sWobble.stationM + 0.80,
      rawOffsetM = sWobble.offsetM,
      rawDNorthM = 39.2f,
      rawDEastM = -1.0f,
      rawHdgDeg = 2.0f,
      fixType = 4
    )
    assertTrue(sWalk.stationM - sWobble.stationM > 0.64)
    // Heading wrap 359 -> 2 moves through 0, never backwards through 180
    assertTrue("Wrapped heading ${sWalk.hdgDeg} should stay near 0/360", sWalk.hdgDeg < 10f || sWalk.hdgDeg > 350f)

    // Target change snaps immediately
    val sSnap = smoother.update(
      targetKey = "P2->P3",
      rawStationM = 5.0,
      rawOffsetM = -3.0,
      rawDNorthM = 10.0f,
      rawDEastM = 3.0f,
      rawHdgDeg = 90.0f,
      fixType = 4
    )
    assertEquals(5.0, sSnap.stationM, 1e-6)
    assertEquals(-3.0, sSnap.offsetM, 1e-6)
    assertEquals(90.0f, sSnap.hdgDeg, 1e-4f)
  }

  @Test
  fun navMapCameraStabilizerLocksMapUnderStandingWobbleAndReframesOnWalk() {
    val stabilizer = NavMapCameraStabilizer()
    val w = 1000f
    val padSide = 80f
    val padTop = 90f
    val padBot = 780f

    val f0 = stabilizer.resolveFrame(
      cameraKey = "P1->P2|1000x780|true",
      lenM = 61.0,
      stationM = 20.0,
      offsetM = 8.0,
      canvasW = w,
      padSideX = padSide,
      padTopY = padTop,
      padBotY = padBot
    )

    // Standing +-5 cm wobble keeps camera zoom, lineX, yA, and yB bit-for-bit frozen
    val fWobble = stabilizer.resolveFrame(
      cameraKey = "P1->P2|1000x780|true",
      lenM = 61.0,
      stationM = 20.05,
      offsetM = 8.05,
      canvasW = w,
      padSideX = padSide,
      padTopY = padTop,
      padBotY = padBot
    )
    assertEquals(f0.pxPerM, fWobble.pxPerM, 0f)
    assertEquals(f0.lineX, fWobble.lineX, 0f)
    assertEquals(f0.yA, fWobble.yA, 0f)
    assertEquals(f0.yB, fWobble.yB, 0f)
    assertTrue(fWobble.rx != f0.rx && fWobble.ry != f0.ry)

    // Walking far off-line triggers smooth zoom-out ease while keeping R in view
    var fWalk = fWobble
    repeat(20) {
      fWalk = stabilizer.resolveFrame(
        cameraKey = "P1->P2|1000x780|true",
        lenM = 61.0,
        stationM = 20.0,
        offsetM = 95.0,
        canvasW = w,
        padSideX = padSide,
        padTopY = padTop,
        padBotY = padBot
      )
    }
    assertTrue(fWalk.pxPerM < f0.pxPerM)
    assertTrue(fWalk.rx >= 0f && fWalk.rx <= w)

    // Target change snaps immediately
    val fNew = stabilizer.resolveFrame(
      cameraKey = "P2->P3|1000x780|true",
      lenM = 90.0,
      stationM = 45.0,
      offsetM = 2.0,
      canvasW = w,
      padSideX = padSide,
      padTopY = padTop,
      padBotY = padBot
    )
    assertTrue(fNew.pxPerM != fWalk.pxPerM)

    // BaseMapLayer cycles cleanly CAD -> SAT -> OSM -> MBTILE -> CAD
    val c0 = BaseMapLayer.DARK_CAD
    assertEquals("CAD", c0.label)
    val c1 = c0.nextLayer()
    assertEquals("SAT", c1.label)
    val c2 = c1.nextLayer()
    assertEquals("OSM", c2.label)
    val c3 = c2.nextLayer()
    assertEquals("MBTILE", c3.label)
    assertEquals(BaseMapLayer.DARK_CAD, c3.nextLayer())
  }

  @Test
  fun resolveNextWaypointIndexWrapsCleanly() {
    assertEquals(-1, resolveNextWaypointIndex(0, 0, +1))
    assertEquals(0, resolveNextWaypointIndex(-1, 5, +1))
    assertEquals(4, resolveNextWaypointIndex(-1, 5, -1))
    assertEquals(1, resolveNextWaypointIndex(0, 5, +1))
    assertEquals(0, resolveNextWaypointIndex(4, 5, +1))
    assertEquals(4, resolveNextWaypointIndex(0, 5, -1))
    assertEquals(3, resolveNextWaypointIndex(4, 5, -1))
  }

  @Test
  fun resolveDeedAnchorPointPreservesDeedAcrossWrapTieControlAndClosingDup() {
    val sample = SurveyFileInterop.demoSampleDataset()
    val nw = sample.waypoints.first { it.label == "PIN_NW_01" }
    val sw = sample.waypoints.first { it.label == "PIN_SW_04" }
    val tie = sample.waypoints.first { it.label == "TIE_OAK" }

    // Boundary wrap-around: PIN_NW_01 -> precedes from PIN_SW_04
    assertEquals("PIN_SW_04", resolveDeedAnchorPoint(sample, nw)?.label)
    assertEquals("PIN_SE_03", resolveDeedAnchorPoint(sample, sw)?.label)

    // Witness tie point (polyOrder = -1) anchors from its linked corner PIN_NW_01
    assertEquals("PIN_NW_01", resolveDeedAnchorPoint(sample, tie)?.label)

    // Control point (polyOrder = 0) falls back cleanly to previous distinct waypoint
    val ctrl = SurveyWaypoint(csvIndex = 5, label = "CTRL_1", latitude = 42.3609, longitude = -71.0931, polyOrder = 0, isBoundary = false)
    val withCtrl = SurveyDataset("with_ctrl.csv", sample.waypoints + ctrl)
    assertEquals("TIE_OAK", resolveDeedAnchorPoint(withCtrl, ctrl)?.label)

    // Duplicate closing vertex at end of polygon is skipped on backward wrap
    val dupClose = SurveyWaypoint(csvIndex = 4, label = "CLOSE", latitude = nw.latitude, longitude = nw.longitude, polyOrder = 5, isBoundary = true)
    val closedLoop = SurveyDataset("closed.csv", listOf(nw, sample.waypoints[1], sw, dupClose))
    assertEquals("PIN_SW_04", resolveDeedAnchorPoint(closedLoop, nw)?.label)
  }

  @Test
  fun headerFormattingAndHeadingPillMatchRoverSpec() {
    // Accuracy sub-unit (< 1 ft -> in, < 1 m -> cm) and primary unit (>= 1 ft / >= 1 m)
    assertEquals("+/-0.79in", formatAccuracyHeader(0.02, useImperial = true))
    assertEquals("+/-4.92ft", formatAccuracyHeader(1.50, useImperial = true))
    assertEquals("+/-2.00cm", formatAccuracyHeader(0.02, useImperial = false))
    assertEquals("+/-1.50m", formatAccuracyHeader(1.50, useImperial = false))

    // Baseline sub-unit (< 1 ft / < 1 m) & >= 1 unit formatting
    assertEquals("--", formatBaselineHeader(0.0, useImperial = true))
    assertEquals("9.8in", formatBaselineHeader(0.25, useImperial = true))
    assertEquals("1.82ft", formatBaselineHeader(0.555, useImperial = true))
    assertEquals("55.5cm", formatBaselineHeader(0.555, useImperial = false))
    assertEquals("4.10ft", formatBaselineHeader(1.25, useImperial = true))
    assertEquals("1.25m", formatBaselineHeader(1.25, useImperial = false))

    // Correction source label
    assertEquals("LoRa:-68dB", formatCorrectionHeader(1, -68))
    assertEquals("LoRa:--dB", formatCorrectionHeader(1, 0))
    assertEquals("NTRIP", formatCorrectionHeader(2, -90))
    assertEquals("NO CORR", formatCorrectionHeader(0, 0))

    // Heading status pill mirrors Rover ui_header_nav.c
    fun dummyTelem(hdgValid: Boolean, hdgSrc: Int) = RoverTelemetry(
      uptimeMs = 1L, tipLat = 0.0, tipLon = 0.0, baseLat = 0.0, baseLon = 0.0,
      baseId = 0, tipHeightM = 0.0, baroRelM = 0f, fixType = 4, slaveFixType = 0,
      hdgSrc = hdgSrc, sv1 = 20, sv2 = 0, trueHdgDeg = 45f, blLenM = 0.55f,
      blPitchDeg = 0f, beamPitchDeg = 0f, beamRollDeg = 0f, flags = if (hdgValid) 16 else 0,
      hAccM = 0.01f, vAccM = 0.02f, diffAgeS = 1.0f, rtcmActiveSrc = 1, rtcmMode = 0,
      airRateKbps = 19.2f, rssiDbm = -50, noiseDbm = -110, vbatMv = 4000, battPct = 80,
      pwrFlags = 0, activeWpIdx = 0, surveyPct = 0, sdFlags = 1
    )
    assertEquals("HDG ---", dummyTelem(false, 7).headingStatusLabel)
    assertEquals("SLV FIX", dummyTelem(true, 1).headingStatusLabel)
    assertEquals("SLV FLT", dummyTelem(true, 2).headingStatusLabel)
    assertEquals("HDG WALK", dummyTelem(true, 3).headingStatusLabel)
    assertEquals("HDG GYRO", dummyTelem(true, 4).headingStatusLabel)
    assertEquals("HDG COG", dummyTelem(true, 5).headingStatusLabel)
    assertEquals("HDG HLD", dummyTelem(true, 6).headingStatusLabel)
    assertEquals("HDG CMP", dummyTelem(true, 7).headingStatusLabel)
  }

  @Test
  fun shouldAutoStartNtripRespectsModeAndSessionSnapshotState() {
    assertEquals(NtripControlMode.START, NtripControlMode.AUTO.nextMode())
    assertEquals(NtripControlMode.STOP, NtripControlMode.START.nextMode())
    assertEquals(NtripControlMode.AUTO, NtripControlMode.STOP.nextMode())
    assertTrue(
      shouldAutoStartNtrip(
        mode = NtripControlMode.AUTO,
        isBleConnected = true,
        hasRoverSettings = true,
        host = "rtk2go.com",
        mountpoint = "TEST_MOUNT",
        alreadyStartedForSession = false,
        currentPhase = NtripPhase.IDLE
      )
    )
    assertFalse(
      shouldAutoStartNtrip(
        mode = NtripControlMode.AUTO,
        isBleConnected = true,
        hasRoverSettings = false,
        host = "rtk2go.com",
        mountpoint = "TEST_MOUNT",
        alreadyStartedForSession = false,
        currentPhase = NtripPhase.IDLE
      )
    )
    assertFalse(
      shouldAutoStartNtrip(
        mode = NtripControlMode.AUTO,
        isBleConnected = true,
        hasRoverSettings = true,
        host = "rtk2go.com",
        mountpoint = "",
        alreadyStartedForSession = false,
        currentPhase = NtripPhase.IDLE
      )
    )
    assertFalse(
      shouldAutoStartNtrip(
        mode = NtripControlMode.AUTO,
        isBleConnected = true,
        hasRoverSettings = true,
        host = "rtk2go.com",
        mountpoint = "TEST_MOUNT",
        alreadyStartedForSession = true,
        currentPhase = NtripPhase.IDLE
      )
    )
    assertFalse(
      shouldAutoStartNtrip(
        mode = NtripControlMode.STOP,
        isBleConnected = true,
        hasRoverSettings = true,
        host = "rtk2go.com",
        mountpoint = "TEST_MOUNT",
        alreadyStartedForSession = false,
        currentPhase = NtripPhase.IDLE
      )
    )
    assertFalse(
      shouldAutoStartNtrip(
        mode = NtripControlMode.AUTO,
        isBleConnected = true,
        hasRoverSettings = true,
        host = "rtk2go.com",
        mountpoint = "TEST_MOUNT",
        alreadyStartedForSession = false,
        currentPhase = NtripPhase.STREAMING
      )
    )
  }
}

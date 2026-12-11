package com.rtkrover.mobile

import android.view.Surface
import com.rtkrover.mobile.location.CircularHeadingSmoother
import com.rtkrover.mobile.location.PhoneCogHysteresis
import com.rtkrover.mobile.location.applyMagneticDeclination
import com.rtkrover.mobile.location.computeOrientationFromRotationMatrix
import com.rtkrover.mobile.location.shouldAcceptLocationFix
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

class PhoneHeadingMathTest {

  /**
   * Builds a 3x3 row-major device-to-ENU rotation matrix where device `+Y` faces [yawDeg] CW from
   * North and pitches upward by [pitchDeg] around device `+X`.
   */
  private fun rotationMatrixYawPitch(yawDeg: Double, pitchDeg: Double): FloatArray {
    val psi = Math.toRadians(yawDeg)
    val theta = Math.toRadians(pitchDeg)
    val cp = cos(psi).toFloat()
    val sp = sin(psi).toFloat()
    val ct = cos(theta).toFloat()
    val st = sin(theta).toFloat()
    return floatArrayOf(
      cp, sp * ct, -sp * st,
      -sp, cp * ct, -cp * st,
      0f, st, ct
    )
  }

  private fun angularDiffDeg(a: Float, b: Float): Float {
    var d = ((a - b) % 360f + 540f) % 360f - 180f
    if (d < 0f) d = -d
    return d
  }

  @Test
  fun circularSmootherCrossesNorthWrapCleanly() {
    val smoother = CircularHeadingSmoother(alpha = 0.25f)
    smoother.update(358.0f)
    val next = smoother.update(2.0f)
    assertTrue("Expected smooth transition near 0/360 deg, got $next", next >= 358f || next <= 2f)
    assertTrue("Must never average through 180 deg South, got $next", angularDiffDeg(next, 0f) <= 2.5f)
  }

  @Test
  fun gimbalSafeHeadingMatchesFlatAndUprightPosesAcrossCardinals() {
    val headings = listOf(0.0, 90.0, 180.0, 270.0, 315.0)
    val pitches = listOf(0.0, 45.0, 75.0, 90.0)
    for (hdg in headings) {
      for (pitch in pitches) {
        val r = rotationMatrixYawPitch(yawDeg = hdg, pitchDeg = pitch)
        val sample = computeOrientationFromRotationMatrix(r, Surface.ROTATION_0)
        assertTrue("Expected valid heading at yaw=$hdg pitch=$pitch", sample.headingValid)
        assertEquals(0f, angularDiffDeg(sample.magHeadingDeg, hdg.toFloat()), 0.5f)
        assertEquals(pitch.toFloat(), sample.pitchDeg, 0.5f)
        assertEquals(0f, sample.rollDeg, 0.5f)
      }
    }
  }

  @Test
  fun displayRotationRemappingPreservesTruePointingDirection() {
    // ROTATION_90 maps (screen +X = +devY, screen +Y = -devX):
    // when physical +Y faces East (90 deg), screen +Y (-devX) points North (0 deg).
    val rot90FacingNorth = rotationMatrixYawPitch(yawDeg = 90.0, pitchDeg = 0.0)
    val sample90 = computeOrientationFromRotationMatrix(rot90FacingNorth, Surface.ROTATION_90)
    assertTrue(sample90.headingValid)
    assertEquals(0f, angularDiffDeg(sample90.magHeadingDeg, 0f), 0.5f)

    // ROTATION_180 maps (screen +X = -devX, screen +Y = -devY):
    // when physical +Y faces North (0 deg), screen +Y (-devY) points South (180 deg).
    val rot180FacingSouth = rotationMatrixYawPitch(yawDeg = 0.0, pitchDeg = 0.0)
    val sample180 = computeOrientationFromRotationMatrix(rot180FacingSouth, Surface.ROTATION_180)
    assertTrue(sample180.headingValid)
    assertEquals(0f, angularDiffDeg(sample180.magHeadingDeg, 180f), 0.5f)

    // ROTATION_270 maps (screen +X = -devY, screen +Y = +devX):
    // when physical +Y faces West (270 deg), screen +Y (+devX) points North (0 deg).
    val rot270FacingNorth = rotationMatrixYawPitch(yawDeg = 270.0, pitchDeg = 0.0)
    val sample270 = computeOrientationFromRotationMatrix(rot270FacingNorth, Surface.ROTATION_270)
    assertTrue(sample270.headingValid)
    assertEquals(0f, angularDiffDeg(sample270.magHeadingDeg, 0f), 0.5f)
  }

  @Test
  fun magneticDeclinationWrapsAround360() {
    assertEquals(10.0f, applyMagneticDeclination(355.5f, 14.5f), 0.01f)
    assertEquals(350.0f, applyMagneticDeclination(4.5f, -14.5f), 0.01f)
  }

  @Test
  fun cogHysteresisEngagesAtWalkingSpeedAndReleasesWhenStopped() {
    val h = PhoneCogHysteresis()

    // Stationary low mag -> still holds compass if valid
    val (hdg0, src0) = h.resolveHeading(
      compassDeg = 42f, compassValid = true, magAccuracy = 3,
      speedMps = 0.2f, hasSpeed = true, bearingDeg = 90f, hasBearing = true,
      bearingAccDeg = 8f, fixAgeMs = 400L
    )
    assertEquals(7, src0)
    assertEquals(42f, hdg0, 0.01f)

    // Brisk walking >= 1.2 m/s -> engages P-COG (5)
    val (hdg1, src1) = h.resolveHeading(
      compassDeg = 42f, compassValid = true, magAccuracy = 3,
      speedMps = 1.4f, hasSpeed = true, bearingDeg = 123f, hasBearing = true,
      bearingAccDeg = 10f, fixAgeMs = 500L
    )
    assertEquals(5, src1)
    assertEquals(123f, hdg1, 0.01f)

    // Slowing to 0.7 m/s holds P-COG due to hysteresis (>= 0.5 m/s)
    val (_, src2) = h.resolveHeading(
      compassDeg = 42f, compassValid = true, magAccuracy = 3,
      speedMps = 0.7f, hasSpeed = true, bearingDeg = 125f, hasBearing = true,
      bearingAccDeg = 10f, fixAgeMs = 800L
    )
    assertEquals(5, src2)

    // Stopping (< 0.5 m/s) releases back to P-CMP (7)
    val (_, src3) = h.resolveHeading(
      compassDeg = 42f, compassValid = true, magAccuracy = 3,
      speedMps = 0.3f, hasSpeed = true, bearingDeg = 125f, hasBearing = true,
      bearingAccDeg = 10f, fixAgeMs = 900L
    )
    assertEquals(7, src3)

    // Stale fix (> 3000 ms) releases back to P-CMP
    h.resolveHeading(42f, true, 1, 1.5f, true, 100f, true, 8f, 300L)
    val (_, srcStale) = h.resolveHeading(
      compassDeg = 42f, compassValid = true, magAccuracy = 1,
      speedMps = 1.5f, hasSpeed = true, bearingDeg = 100f, hasBearing = true,
      bearingAccDeg = 8f, fixAgeMs = 3500L
    )
    assertEquals(7, srcStale)
  }

  @Test
  fun locationFilterRejectsStaleNetworkFixesOverFreshGpsAndCoarseOutliers() {
    assertFalse(
      shouldAcceptLocationFix(
        provider = "fused",
        lat = 42.3601,
        lon = -71.0940,
        accuracyM = 12f,
        nowMs = 10_000L,
        lastGpsFixMs = 8_000L,
        lastGpsAccM = 4.5f,
        lastAnyFixMs = 8_000L
      )
    )
    assertFalse(
      shouldAcceptLocationFix(
        provider = "gps",
        lat = 42.3601,
        lon = -71.0940,
        accuracyM = 150f,
        nowMs = 12_000L,
        lastGpsFixMs = 8_000L,
        lastGpsAccM = 4.5f,
        lastAnyFixMs = 8_000L
      )
    )
    assertTrue(
      shouldAcceptLocationFix(
        provider = "gps",
        lat = 42.3601,
        lon = -71.0940,
        accuracyM = 3.8f,
        nowMs = 12_000L,
        lastGpsFixMs = 8_000L,
        lastGpsAccM = 4.5f,
        lastAnyFixMs = 8_000L
      )
    )
  }
}

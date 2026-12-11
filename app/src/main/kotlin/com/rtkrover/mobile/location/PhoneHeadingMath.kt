package com.rtkrover.mobile.location

import android.view.Surface
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

internal data class PhoneOrientationSample(
  val magHeadingDeg: Float,
  val pitchDeg: Float,
  val rollDeg: Float,
  val headingValid: Boolean
)

internal fun normalizeDegrees360(deg: Float): Float {
  if (!deg.isFinite()) return 0f
  val mod = deg % 360f
  return if (mod < 0f) mod + 360f else mod
}

internal fun applyMagneticDeclination(magHeadingDeg: Float, declinationDeg: Float): Float =
  normalizeDegrees360(magHeadingDeg + declinationDeg)

/**
 * Remaps the columns of a 3x3 row-major device-to-ENU rotation matrix [r] for the active
 * [displayRotation] (`Surface.ROTATION_0/90/180/270`) so `+Y` is always screen-up and
 * `+X` is always screen-right regardless of portrait or landscape orientation.
 */
internal fun remapRotationMatrixForDisplay(r: FloatArray, displayRotation: Int): FloatArray {
  require(r.size >= 9) { "Rotation matrix must have at least 9 elements" }
  return when (displayRotation) {
    Surface.ROTATION_90 -> floatArrayOf(
      r[1], -r[0], r[2],
      r[4], -r[3], r[5],
      r[7], -r[6], r[8]
    )
    Surface.ROTATION_180 -> floatArrayOf(
      -r[0], -r[1], r[2],
      -r[3], -r[4], r[5],
      -r[6], -r[7], r[8]
    )
    Surface.ROTATION_270 -> floatArrayOf(
      -r[1], r[0], r[2],
      -r[4], r[3], r[5],
      -r[7], r[6], r[8]
    )
    else -> floatArrayOf(
      r[0], r[1], r[2],
      r[3], r[4], r[5],
      r[6], r[7], r[8]
    )
  }
}

/**
 * Computes gimbal-safe magnetic azimuth (`[0, 360)` deg) and screen tilt pitch/roll (`deg`)
 * from a 3x3 row-major device-to-ENU rotation matrix [rDeviceToEnu].
 *
 * Uses `Up x screenX = (-r[3], r[0], 0)` so pointing direction stays continuous from flat
 * (`0 deg` pitch) through upright (`75-90 deg` pitch) without the classic Euler gimbal flip.
 */
internal fun computeOrientationFromRotationMatrix(
  rDeviceToEnu: FloatArray,
  displayRotation: Int = Surface.ROTATION_0
): PhoneOrientationSample {
  val r = remapRotationMatrixForDisplay(rDeviceToEnu, displayRotation)

  var fE = -r[3]
  var fN = r[0]
  var horizNorm = hypot(fE.toDouble(), fN.toDouble()).toFloat()

  // Fallback only if screen X is nearly vertical (device rolled ~90 deg onto its side edge).
  if (horizNorm < 0.15f) {
    val altE = r[1]
    val altN = r[4]
    val altNorm = hypot(altE.toDouble(), altN.toDouble()).toFloat()
    if (altNorm >= horizNorm) {
      fE = altE
      fN = altN
      horizNorm = altNorm
    } else {
      val camE = -r[2]
      val camN = -r[5]
      val camNorm = hypot(camE.toDouble(), camN.toDouble()).toFloat()
      if (camNorm > horizNorm) {
        fE = camE
        fN = camN
        horizNorm = camNorm
      }
    }
  }

  val headingValid = horizNorm >= 0.05f
  val magHeadingDeg = if (headingValid) {
    normalizeDegrees360(Math.toDegrees(atan2(fE.toDouble(), fN.toDouble())).toFloat())
  } else {
    0f
  }

  val gX = r[6].toDouble()
  val gY = r[7].toDouble()
  val gZ = r[8].toDouble()
  val pitchDeg = Math.toDegrees(atan2(gY, hypot(gX, gZ))).toFloat()
  val rollDeg = Math.toDegrees(atan2(-gX, gZ)).toFloat()

  return PhoneOrientationSample(
    magHeadingDeg = magHeadingDeg,
    pitchDeg = pitchDeg,
    rollDeg = rollDeg,
    headingValid = headingValid
  )
}

/**
 * Circular exponential moving average over unit `(sin, cos)` components so headings smooth
 * cleanly across `359 deg <-> 1 deg` without wrap-around discontinuities.
 */
internal class CircularHeadingSmoother(alpha: Float = 0.25f) {
  private val k = alpha.coerceIn(0.01f, 1.0f).toDouble()
  private var seeded = false
  private var sinAcc = 0.0
  private var cosAcc = 1.0

  fun update(deg: Float): Float {
    val normDeg = normalizeDegrees360(deg)
    val rad = Math.toRadians(normDeg.toDouble())
    val s = sin(rad)
    val c = cos(rad)
    if (!seeded) {
      sinAcc = s
      cosAcc = c
      seeded = true
      return normDeg
    }
    sinAcc += k * (s - sinAcc)
    cosAcc += k * (c - cosAcc)
    val len = hypot(sinAcc, cosAcc)
    if (len < 1e-6) {
      sinAcc = s
      cosAcc = c
    } else {
      sinAcc /= len
      cosAcc /= len
    }
    return normalizeDegrees360(Math.toDegrees(atan2(sinAcc, cosAcc)).toFloat())
  }

  fun reset() {
    seeded = false
    sinAcc = 0.0
    cosAcc = 1.0
  }
}

/**
 * Selects between smoothed phone True North compass (`hdgSrc = 7`, `P-CMP`) and walking-speed
 * GNSS Course-Over-Ground (`hdgSrc = 5`, `P-COG`) with speed hysteresis.
 */
internal class PhoneCogHysteresis {
  private var cogActive = false

  fun resolveHeading(
    compassDeg: Float,
    compassValid: Boolean,
    magAccuracy: Int,
    speedMps: Float,
    hasSpeed: Boolean,
    bearingDeg: Float,
    hasBearing: Boolean,
    bearingAccDeg: Float?,
    fixAgeMs: Long
  ): Pair<Float, Int> {
    val cogEligible = fixAgeMs in 0L..3000L &&
      hasSpeed &&
      hasBearing &&
      (bearingAccDeg == null || bearingAccDeg <= 25f)

    if (!cogEligible) {
      cogActive = false
    } else if (cogActive) {
      if (speedMps < 0.5f) cogActive = false
    } else {
      val lowMagAndMoving = magAccuracy <= 1 && speedMps >= 0.8f
      val briskWalk = speedMps >= 1.2f
      if (lowMagAndMoving || briskWalk || !compassValid && speedMps >= 0.8f) {
        cogActive = true
      }
    }

    if (cogActive) {
      return normalizeDegrees360(bearingDeg) to 5
    }
    return if (compassValid) {
      normalizeDegrees360(compassDeg) to 7
    } else {
      0f to 0
    }
  }

  fun reset() {
    cogActive = false
  }
}

/**
 * Filters incoming Android Location fixes so stale network/fused fixes never overwrite a fresh
 * GPS fix and gross outliers (`> 100 m`) do not bounce a live track.
 */
internal fun shouldAcceptLocationFix(
  provider: String,
  lat: Double,
  lon: Double,
  accuracyM: Float,
  nowMs: Long,
  lastGpsFixMs: Long,
  lastGpsAccM: Float,
  lastAnyFixMs: Long
): Boolean {
  if (!lat.isFinite() || !lon.isFinite()) return false
  if (abs(lat) < 0.0001 && abs(lon) < 0.0001) return false
  if (accuracyM > 100f && lastAnyFixMs > 0L && (nowMs - lastAnyFixMs) < 15_000L) return false
  if (provider != "gps" &&
    lastGpsFixMs > 0L &&
    (nowMs - lastGpsFixMs) in 0L..5_000L &&
    lastGpsAccM <= 25f
  ) {
    return false
  }
  return true
}

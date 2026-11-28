package com.rtkrover.mobile.nav

import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt

data class TargetGuidanceResult(
  val distanceM: Double,
  val bearingDeg: Float,
  val relBearingDeg: Float,
  val dNorthM: Float,
  val dEastM: Float
)

data class LineStakeoutResult(
  val valid: Boolean,
  val stationM: Double,
  val offsetM: Double, // < 0 = Left of A->B, > 0 = Right of A->B
  val totalLengthM: Double,
  val remainingM: Double,
  val lineBearingDeg: Float,
  val pctComplete: Float
)

/**
 * Hysteresis controller matching Rover v0.10.7 (< 4.8 m enter Bullseye, > 5.3 m exit).
 */
class BullseyeHysteresis(
  private val enterThresholdM: Double = 4.8,
  private val exitThresholdM: Double = 5.3
) {
  var inBullseye: Boolean = false
    private set

  fun reset() {
    inBullseye = false
  }

  fun update(distanceM: Double): Boolean {
    inBullseye = if (inBullseye) {
      distanceM <= exitThresholdM
    } else {
      distanceM < enterThresholdM
    }
    return inBullseye
  }
}

/**
 * 64-bit Double WGS84 geodesic engine matching `RTK_Rover/src/nav_engine/nav_engine.cpp`.
 */
object GeodesicNavEngine {
  const val WGS84_A: Double = 6378137.0
  const val WGS84_E2: Double = 0.00669437999014
  const val METERS_TO_FEET: Double = 3.280839895

  private const val DEG_TO_RAD: Double = PI / 180.0
  private const val RAD_TO_DEG: Double = 180.0 / PI

  fun wgs84Radii(latRad: Double): Pair<Double, Double> {
    val sinLat = sin(latRad)
    val denom = sqrt(1.0 - WGS84_E2 * sinLat * sinLat)
    val rMeridian = WGS84_A * (1.0 - WGS84_E2) / (denom * denom * denom)
    val rPrimeVertical = WGS84_A / denom
    return rMeridian to rPrimeVertical
  }

  fun latLonToLocalEnuMeters(
    refLat: Double,
    refLon: Double,
    lat: Double,
    lon: Double
  ): Pair<Double, Double> {
    val midLatRad = ((refLat + lat) * 0.5) * DEG_TO_RAD
    val (rM, rN) = wgs84Radii(midLatRad)
    val north = (lat - refLat) * DEG_TO_RAD * rM
    val east = (lon - refLon) * DEG_TO_RAD * rN * cos(midLatRad)
    return east to north
  }

  fun localEnuMetersToLatLon(
    refLat: Double,
    refLon: Double,
    eastM: Double,
    northM: Double
  ): Pair<Double, Double> {
    val refLatRad = refLat * DEG_TO_RAD
    val (rM, rN) = wgs84Radii(refLatRad)
    val lat = refLat + (northM / rM) * RAD_TO_DEG
    val cosLat = cos(((refLat + lat) * 0.5) * DEG_TO_RAD)
    val lon = if (abs(cosLat) > 1e-6) {
      refLon + (eastM / (rN * cosLat)) * RAD_TO_DEG
    } else {
      refLon
    }
    return lat to lon
  }

  fun computeTargetGuidance(
    tipLat: Double,
    tipLon: Double,
    roverHeadingDeg: Float,
    targetLat: Double,
    targetLon: Double
  ): TargetGuidanceResult {
    val lat1 = tipLat * DEG_TO_RAD
    val lon1 = tipLon * DEG_TO_RAD
    val lat2 = targetLat * DEG_TO_RAD
    val lon2 = targetLon * DEG_TO_RAD
    val latMid = (lat1 + lat2) * 0.5
    val (rM, rN) = wgs84Radii(latMid)

    val dNorth = (lat2 - lat1) * rM
    val dEast = (lon2 - lon1) * rN * cos(latMid)
    val distM = sqrt(dNorth * dNorth + dEast * dEast)

    var brgDeg = atan2(dEast, dNorth) * RAD_TO_DEG
    if (brgDeg < 0.0) brgDeg += 360.0

    var relBrg = brgDeg.toFloat() - roverHeadingDeg
    while (relBrg > 180.0f) relBrg -= 360.0f
    while (relBrg < -180.0f) relBrg += 360.0f

    return TargetGuidanceResult(
      distanceM = distM,
      bearingDeg = brgDeg.toFloat(),
      relBearingDeg = relBrg,
      dNorthM = dNorth.toFloat(),
      dEastM = dEast.toFloat()
    )
  }

  fun computeLineStakeout(
    tipLat: Double,
    tipLon: Double,
    latA: Double,
    lonA: Double,
    latB: Double,
    lonB: Double
  ): LineStakeoutResult {
    val latMid = ((latA + latB) * 0.5) * DEG_TO_RAD
    val (rM, rN) = wgs84Radii(latMid)

    val dnAb = (latB - latA) * DEG_TO_RAD * rM
    val deAb = (lonB - lonA) * DEG_TO_RAD * rN * cos(latMid)
    val totalLen = sqrt(dnAb * dnAb + deAb * deAb)
    if (totalLen < 0.001) {
      return LineStakeoutResult(false, 0.0, 0.0, 0.0, 0.0, 0f, 0f)
    }

    val uN = dnAb / totalLen
    val uE = deAb / totalLen
    var brg = atan2(deAb, dnAb) * RAD_TO_DEG
    if (brg < 0.0) brg += 360.0

    val dnAr = (tipLat - latA) * DEG_TO_RAD * rM
    val deAr = (tipLon - lonA) * DEG_TO_RAD * rN * cos(latMid)
    val station = dnAr * uN + deAr * uE
    val offset = deAr * uN - dnAr * uE
    val remaining = totalLen - station
    val pct = ((station / totalLen) * 100.0).toFloat()

    return LineStakeoutResult(
      valid = true,
      stationM = station,
      offsetM = offset,
      totalLengthM = totalLen,
      remainingM = remaining,
      lineBearingDeg = brg.toFloat(),
      pctComplete = pct
    )
  }

  /**
   * Maps signed cross-track error (`offsetM`) onto `[-1.0, +1.0]` using a logarithmic
   * response anchored to Rover Tile 0 (`calc_log_x_px`: `log(1 + |x| / 0.25) / log(1 + dMax / 0.25)`).
   */
  fun logScaleXteNorm(offsetM: Double, logMaxM: Double = 30.0): Float {
    val absOff = abs(offsetM)
    if (absOff < 0.005) return 0f
    val clampedMax = maxOf(logMaxM, 2.0)
    val num = ln(1.0 + absOff / 0.25)
    val den = ln(1.0 + clampedMax / 0.25)
    val norm = (num / den).coerceIn(0.0, 1.0)
    return (offsetM.sign * norm).toFloat()
  }

  /**
   * Formats a true azimuth (`0..360 deg`) into standard US surveyor quadrant bearing notation
   * (e.g., `N 02.4 E`, `S 45.0 W`).
   */
  fun formatQuadrantBearing(azimuthDeg: Float): String {
    val az = ((azimuthDeg.toDouble() % 360.0) + 360.0) % 360.0
    return when {
      az <= 90.0 -> String.format(Locale.US, "N %04.1f E", az)
      az <= 180.0 -> String.format(Locale.US, "S %04.1f E", 180.0 - az)
      az <= 270.0 -> String.format(Locale.US, "S %04.1f W", az - 180.0)
      else -> String.format(Locale.US, "N %04.1f W", 360.0 - az)
    }
  }

  /**
   * Shortest Euclidean distance in pixels from tap `(px, py)` to segment `(ax, ay)-(bx, by)`.
   */
  fun pointToSegmentDistancePx(
    px: Float,
    py: Float,
    ax: Float,
    ay: Float,
    bx: Float,
    by: Float,
  ): Float {
    val dx = bx - ax
    val dy = by - ay
    val lenSq = dx * dx + dy * dy
    if (lenSq <= 1e-6f) {
      return kotlin.math.hypot(px - ax, py - ay)
    }
    val t = (((px - ax) * dx + (py - ay) * dy) / lenSq).coerceIn(0f, 1f)
    val projX = ax + t * dx
    val projY = ay + t * dy
    return kotlin.math.hypot(px - projX, py - projY)
  }

  /** 3-tier steering cue matching Rover Line-Up display. */
  fun steeringChevronTier(offsetM: Double): String = when {
    offsetM <= -2.0 -> ">>> GO RIGHT >>>"
    offsetM <= -0.3 -> ">> RIGHT >>"
    offsetM <= -0.05 -> "> RIGHT >"
    offsetM < 0.05 -> "| ON LINE |"
    offsetM < 0.3 -> "< LEFT <"
    offsetM < 2.0 -> "<< LEFT <<"
    else -> "<<< GO LEFT <<<"
  }

  fun formatDistance(meters: Double, useImperial: Boolean): String {
    val absM = abs(meters)
    return if (useImperial) {
      val feet = absM * METERS_TO_FEET
      when {
        feet < 3.0 -> String.format(Locale.US, "%.2f ft", feet)
        feet < 100.0 -> String.format(Locale.US, "%.1f ft", feet)
        else -> String.format(Locale.US, "%.0f ft", feet)
      }
    } else {
      when {
        absM < 1.0 -> String.format(Locale.US, "%.1f cm", absM * 100.0)
        absM < 10.0 -> String.format(Locale.US, "%.2f m", absM)
        absM < 100.0 -> String.format(Locale.US, "%.1f m", absM)
        else -> String.format(Locale.US, "%.0f m", absM)
      }
    }
  }
}

package com.rtkrover.mobile.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rtkrover.mobile.map.BaseMapLayer
import com.rtkrover.mobile.map.WebMercator
import com.rtkrover.mobile.nav.GeodesicNavEngine
import com.rtkrover.mobile.service.RoverSessionRepository
import com.rtkrover.mobile.service.StakeoutKind
import com.rtkrover.mobile.ui.theme.RoverButtonShape
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

internal fun zoomForMetersPerPixel(lat: Double, metersPerPx: Double): Double {
  val clampedLat = lat.coerceIn(-85.05112878, 85.05112878)
  val mpp = metersPerPx.coerceAtLeast(1e-5)
  val latRad = clampedLat * PI / 180.0
  return (ln(156543.03392 * cos(latRad) / mpp) / ln(2.0)).coerceIn(1.0, 25.0)
}

internal data class NavTrueScaleFrame(
  val pxPerM: Float,
  val lineX: Float,
  val yA: Float,
  val yB: Float,
  val yFoot: Float,
  val rx: Float,
  val ry: Float
)

internal fun computeNavTrueScaleFrame(
  lenM: Double,
  stationM: Double,
  offsetM: Double,
  canvasW: Float,
  padSideX: Float,
  padTopY: Float,
  padBotY: Float
): NavTrueScaleFrame {
  val yMin = minOf(0.0, minOf(lenM, stationM))
  val yMax = maxOf(lenM, stationM)
  val ySpan = maxOf(yMax - yMin, 1.0)

  val xMin = minOf(0.0, offsetM)
  val xMax = maxOf(0.0, offsetM)
  val xSpan = maxOf(xMax - xMin, 1.0)

  val usableH = (padBotY - padTopY).coerceAtLeast(10f)
  val usableW = (canvasW - 2f * padSideX).coerceAtLeast(10f)
  val pxPerM = minOf(usableH / ySpan, usableW / xSpan).toFloat()

  val centerX = canvasW * 0.5f
  val centerY = (padTopY + padBotY) * 0.5f
  val xMidM = (xMin + xMax) * 0.5
  val yMidM = (yMin + yMax) * 0.5

  val lineX = (centerX - xMidM * pxPerM).toFloat()
  val yA = (centerY + (yMidM - 0.0) * pxPerM).toFloat()
  val yB = (centerY + (yMidM - lenM) * pxPerM).toFloat()
  val yFoot = (centerY + (yMidM - stationM) * pxPerM).toFloat()
  val rx = (lineX + offsetM * pxPerM).toFloat()
  val ry = yFoot

  return NavTrueScaleFrame(
    pxPerM = pxPerM,
    lineX = lineX,
    yA = yA,
    yB = yB,
    yFoot = yFoot,
    rx = rx,
    ry = ry
  )
}

private fun DrawScope.drawOrientedMapBackdrop(
  layer: BaseMapLayer,
  pivotLat: Double,
  pivotLon: Double,
  pivotScreen: Offset,
  pxPerM: Double,
  upBearingDeg: Float
) {
  val zoom = zoomForMetersPerPixel(pivotLat, 1.0 / pxPerM.coerceAtLeast(1e-4))
  val maxNative = if (layer == BaseMapLayer.OFFLINE_MBTILES) {
    RoverSessionRepository.tileManager.mbTilesMaxZoom
  } else {
    layer.maxNativeZoom
  }
  val tileZ = floor(zoom).toInt().coerceIn(1, maxNative)
  val tileScale = 2.0.pow(zoom - tileZ)
  val tileDrawPx = (WebMercator.TILE_SIZE_PX * tileScale).toFloat()
  val (cwx, cwy) = WebMercator.latLonToWorldPx(pivotLat, pivotLon, zoom)

  val maxDx = maxOf(pivotScreen.x, size.width - pivotScreen.x)
  val maxDy = maxOf(pivotScreen.y, size.height - pivotScreen.y)
  val coverR = hypot(maxDx, maxDy).toDouble()

  val maxIdx = (1 shl tileZ) - 1
  val minTx = floor((cwx - coverR) / tileDrawPx).toInt().coerceIn(0, maxIdx)
  val maxTx = ceil((cwx + coverR) / tileDrawPx).toInt().coerceIn(0, maxIdx)
  val minTy = floor((cwy - coverR) / tileDrawPx).toInt().coerceIn(0, maxIdx)
  val maxTy = ceil((cwy + coverR) / tileDrawPx).toInt().coerceIn(0, maxIdx)

  clipRect {
    withTransform({
      rotate(degrees = -upBearingDeg, pivot = pivotScreen)
    }) {
      val drawSize = IntSize(ceil(tileDrawPx).toInt() + 1, ceil(tileDrawPx).toInt() + 1)
      for (ty in minTy..maxTy) {
        for (tx in minTx..maxTx) {
          val bmp = RoverSessionRepository.tileManager.getTileOrLoad(layer, tileZ, tx, ty)
          if (bmp != null) {
            val sx = (pivotScreen.x + (tx * tileDrawPx - cwx)).roundToInt()
            val sy = (pivotScreen.y + (ty * tileDrawPx - cwy)).roundToInt()
            drawImage(
              image = bmp.asImageBitmap(),
              dstOffset = IntOffset(sx, sy),
              dstSize = drawSize
            )
          }
        }
      }
    }
    drawRect(Color(0x780B1016))
  }
}

private fun DrawScope.drawMapScaleBarAndNorth(
  pxPerM: Float,
  upBearingDeg: Float,
  useImperial: Boolean
) {
  // Compact top-left North badge pointing toward true north (-upBearingDeg from UP)
  val nCenter = Offset(22.dp.toPx(), 22.dp.toPx())
  val badgeR = 14.dp.toPx()
  drawCircle(Color(0xBB0B1016), radius = badgeR, center = nCenter)
  drawCircle(Color(0xFF475569), radius = badgeR, center = nCenter, style = Stroke(width = 1.dp.toPx()))
  val northRad = (-upBearingDeg) * PI / 180.0
  drawBarbedArrow(
    start = nCenter,
    angleRadCwFromUp = northRad,
    lengthPx = 10.dp.toPx(),
    color = Color(0xFFFF5252),
    strokeWidth = 2.dp.toPx(),
    headLen = 5.dp.toPx()
  )
  val nPaint = android.graphics.Paint().apply {
    color = android.graphics.Color.WHITE
    textSize = 9.5.sp.toPx()
    isFakeBoldText = true
    textAlign = android.graphics.Paint.Align.CENTER
    isAntiAlias = true
    setShadowLayer(3f, 1f, 1f, android.graphics.Color.BLACK)
  }
  drawContext.canvas.nativeCanvas.drawText("N", nCenter.x, nCenter.y + badgeR + 10.dp.toPx(), nPaint)

  // Bottom-left 1:1 ground scale bar
  val targetPx = 55.dp.toPx().toDouble()
  val candidatesM: List<Pair<Double, String>> = if (useImperial) {
    listOf(
      1.524 to "5ft",
      3.048 to "10ft",
      6.096 to "20ft",
      15.24 to "50ft",
      30.48 to "100ft",
      60.96 to "200ft",
      152.4 to "500ft",
      304.8 to "1000ft"
    )
  } else {
    listOf(
      1.0 to "1m",
      2.0 to "2m",
      5.0 to "5m",
      10.0 to "10m",
      20.0 to "20m",
      50.0 to "50m",
      100.0 to "100m",
      200.0 to "200m",
      500.0 to "500m"
    )
  }
  val safePxPerM = pxPerM.coerceAtLeast(1e-4f).toDouble()
  val chosen = candidatesM.minByOrNull { (distM, _) -> abs(distM * safePxPerM - targetPx) } ?: (10.0 to "10m")
  val barW = (chosen.first * safePxPerM).toFloat().coerceIn(24.dp.toPx(), size.width * 0.35f)
  val barX = 12.dp.toPx()
  val barY = size.height - 10.dp.toPx()
  val tickH = 4.dp.toPx()
  val strokeW = 2.dp.toPx()
  drawLine(Color(0xFFE2E8F0), Offset(barX, barY), Offset(barX + barW, barY), strokeW)
  drawLine(Color(0xFFE2E8F0), Offset(barX, barY - tickH), Offset(barX, barY + 1.dp.toPx()), strokeW)
  drawLine(Color(0xFFE2E8F0), Offset(barX + barW, barY - tickH), Offset(barX + barW, barY + 1.dp.toPx()), strokeW)
  val scalePaint = android.graphics.Paint().apply {
    color = 0xFFE2E8F0.toInt()
    textSize = 10.5.sp.toPx()
    isFakeBoldText = true
    textAlign = android.graphics.Paint.Align.LEFT
    isAntiAlias = true
    setShadowLayer(3f, 1f, 1f, android.graphics.Color.BLACK)
  }
  drawContext.canvas.nativeCanvas.drawText(chosen.second, barX, barY - 6.dp.toPx(), scalePaint)
}

internal enum class VerticalLegKind {
  NONE,
  FOOT_TO_B,
  FOOT_TO_A_UNDERRUN,
  B_TO_FOOT_OVERRUN
}

internal data class SegmentLabelPlan(
  val showXte: Boolean,
  val showDiagRB: Boolean,
  val verticalLegKind: VerticalLegKind,
  val verticalLegDistM: Double,
  val showTotalAB: Boolean
)

internal fun planLineSegmentLabels(
  lenM: Double,
  stationM: Double,
  remainingM: Double,
  offsetM: Double,
  xtePx: Float,
  diagLenPx: Float,
  footToBPx: Float,
  footToAPx: Float,
  aToBPx: Float,
  minSegPx: Float,
  minDiagPx: Float,
  nearLinePx: Float
): SegmentLabelPlan {
  val showXte = xtePx >= minSegPx && abs(offsetM) >= 0.01
  val rNearLine = xtePx < nearLinePx || abs(offsetM) < 0.15
  val rNearBHoriz = footToBPx < nearLinePx
  val showDiagRB = diagLenPx >= minDiagPx && !rNearLine && !rNearBHoriz

  val showTotalAB = aToBPx >= minSegPx && lenM >= 0.01
  val verticalLegKind: VerticalLegKind
  val verticalLegDistM: Double
  when {
    stationM < 0.0 -> {
      verticalLegKind = if (footToAPx >= minSegPx && abs(stationM) >= 0.01) {
        VerticalLegKind.FOOT_TO_A_UNDERRUN
      } else {
        VerticalLegKind.NONE
      }
      verticalLegDistM = abs(stationM)
    }
    stationM > lenM -> {
      verticalLegKind = if (footToBPx >= minSegPx && abs(remainingM) >= 0.01) {
        VerticalLegKind.B_TO_FOOT_OVERRUN
      } else {
        VerticalLegKind.NONE
      }
      verticalLegDistM = abs(remainingM)
    }
    else -> {
      val footNearA = abs(stationM) < maxOf(0.05, lenM * 0.03)
      if (footNearA) {
        verticalLegKind = VerticalLegKind.NONE
        verticalLegDistM = 0.0
      } else {
        verticalLegKind = if (footToBPx >= minSegPx && abs(remainingM) >= 0.01) {
          VerticalLegKind.FOOT_TO_B
        } else {
          VerticalLegKind.NONE
        }
        verticalLegDistM = abs(remainingM)
      }
    }
  }

  return SegmentLabelPlan(
    showXte = showXte,
    showDiagRB = showDiagRB,
    verticalLegKind = verticalLegKind,
    verticalLegDistM = verticalLegDistM,
    showTotalAB = showTotalAB
  )
}

private fun DrawScope.drawFramedSegmentLabel(
  text: String,
  candidates: List<Offset>,
  textColor: Int,
  paint: android.graphics.Paint,
  placedRects: MutableList<Rect>,
  boundsMinY: Float,
  boundsMaxY: Float
): Boolean {
  val tw = paint.measureText(text)
  val fm = paint.fontMetrics
  val th = fm.descent - fm.ascent
  val padX = 4.dp.toPx()
  val padY = 2.dp.toPx()
  val boxW = tw + padX * 2f
  val boxH = th + padY * 2f
  val marginX = 4.dp.toPx()
  val gap = 2.dp.toPx()
  val halfW = boxW * 0.5f
  val halfH = boxH * 0.5f

  for (cand in candidates) {
    val minCx = marginX + halfW
    val maxCx = (size.width - marginX - halfW).coerceAtLeast(minCx)
    val minCy = boundsMinY + halfH
    val maxCy = (boundsMaxY - halfH).coerceAtLeast(minCy)
    val cx = cand.x.coerceIn(minCx, maxCx)
    val cy = cand.y.coerceIn(minCy, maxCy)
    val rect = Rect(cx - halfW, cy - halfH, cx + halfW, cy + halfH)
    val testRect = Rect(rect.left - gap, rect.top - gap, rect.right + gap, rect.bottom + gap)
    if (placedRects.none { it.overlaps(testRect) }) {
      val cr = 4.dp.toPx()
      drawRoundRect(
        color = Color(0xDD0B1016),
        topLeft = Offset(rect.left, rect.top),
        size = Size(boxW, boxH),
        cornerRadius = CornerRadius(cr, cr)
      )
      drawRoundRect(
        color = Color(0xFF334155),
        topLeft = Offset(rect.left, rect.top),
        size = Size(boxW, boxH),
        cornerRadius = CornerRadius(cr, cr),
        style = Stroke(width = 1.dp.toPx())
      )
      paint.color = textColor
      val baseline = cy - (fm.ascent + fm.descent) * 0.5f
      drawContext.canvas.nativeCanvas.drawText(text, cx, baseline, paint)
      placedRects.add(rect)
      return true
    }
  }
  return false
}

private fun normalizeSignedDeg(deg: Double): Double {
  var d = ((deg % 360.0) + 360.0) % 360.0
  if (d > 180.0) d -= 360.0
  return d
}

private fun headingAlignColor(hdgDeg: Float, targetBrgDeg: Float, valid: Boolean): Color {
  if (!valid) return Color(0xFFFFB300)
  val diff = abs(normalizeSignedDeg((hdgDeg - targetBrgDeg).toDouble()))
  return when {
    diff <= 15.0 -> Color(0xFF00FF7F)
    diff <= 45.0 -> Color(0xFFFFB300)
    else -> Color(0xFFFF5252)
  }
}

private fun DrawScope.drawBarbedArrow(
  start: Offset,
  angleRadCwFromUp: Double,
  lengthPx: Float,
  color: Color,
  strokeWidth: Float = 5f,
  headLen: Float = 18f
) {
  val ux = sin(angleRadCwFromUp).toFloat()
  val uy = -cos(angleRadCwFromUp).toFloat()
  val tip = Offset(start.x + ux * lengthPx, start.y + uy * lengthPx)
  drawLine(color = color, start = start, end = tip, strokeWidth = strokeWidth)

  val wingAngle = 0.52 // ~30 deg
  val backAngleL = angleRadCwFromUp + PI - wingAngle
  val backAngleR = angleRadCwFromUp + PI + wingAngle
  val wingL = Offset(
    tip.x + (sin(backAngleL) * headLen).toFloat(),
    tip.y + (-cos(backAngleL) * headLen).toFloat()
  )
  val wingR = Offset(
    tip.x + (sin(backAngleR) * headLen).toFloat(),
    tip.y + (-cos(backAngleR) * headLen).toFloat()
  )
  drawLine(color = color, start = tip, end = wingL, strokeWidth = strokeWidth)
  drawLine(color = color, start = tip, end = wingR, strokeWidth = strokeWidth)
}

internal data class SmoothedNavSample(
  val stationM: Double,
  val offsetM: Double,
  val dNorthM: Float,
  val dEastM: Float,
  val hdgDeg: Float
)

/**
 * Adaptive RTK display smoother: damps sub-decimeter stationary GNSS/compass wobble
 * so close-in map tiles and R markers stay rock-steady, while passing walking motion
 * (~> 0.4 m steps) through cleanly with minimal lag.
 */
internal class NavPositionSmoother {
  private var initialized = false
  private var lastTargetKey = ""
  private var stationM = 0.0
  private var offsetM = 0.0
  private var dNorthM = 0f
  private var dEastM = 0f
  private var hdgDeg = 0f

  fun update(
    targetKey: String,
    rawStationM: Double,
    rawOffsetM: Double,
    rawDNorthM: Float,
    rawDEastM: Float,
    rawHdgDeg: Float,
    fixType: Int
  ): SmoothedNavSample {
    if (!initialized || targetKey != lastTargetKey) {
      stationM = rawStationM
      offsetM = rawOffsetM
      dNorthM = rawDNorthM
      dEastM = rawDEastM
      hdgDeg = ((rawHdgDeg % 360f) + 360f) % 360f
      lastTargetKey = targetKey
      initialized = true
    } else {
      val deadbandM = when (fixType) {
        4 -> 0.035
        5 -> 0.12
        else -> 0.25
      }
      val stepM = hypot(rawStationM - stationM, rawOffsetM - offsetM)
      val alphaPos = when {
        stepM <= deadbandM -> 0.05
        stepM < 0.40 -> 0.20 + ((stepM - deadbandM) / (0.40 - deadbandM)).coerceIn(0.0, 1.0) * 0.50
        else -> 0.85
      }
      stationM += (rawStationM - stationM) * alphaPos
      offsetM += (rawOffsetM - offsetM) * alphaPos
      dNorthM += ((rawDNorthM - dNorthM) * alphaPos).toFloat()
      dEastM += ((rawDEastM - dEastM) * alphaPos).toFloat()

      val dHdg = normalizeSignedDeg((rawHdgDeg - hdgDeg).toDouble())
      val alphaHdg = when {
        abs(dHdg) <= 2.0 -> 0.08
        abs(dHdg) < 12.0 -> 0.35
        else -> 0.80
      }
      hdgDeg = ((((hdgDeg + dHdg * alphaHdg) % 360.0) + 360.0) % 360.0).toFloat()
    }
    return SmoothedNavSample(
      stationM = stationM,
      offsetM = offsetM,
      dNorthM = dNorthM,
      dEastM = dEastM,
      hdgDeg = hdgDeg
    )
  }
}

/**
 * Hysteresis-locked 1:1 NAV MAP camera framing. Freezes pan & zoom (100% static map tiles
 * and line position) while A, B, and R remain comfortably inside padded viewport bounds,
 * and eases smoothly only when R walks near the edge or ideal zoom drifts outside [0.80, 1.25].
 */
internal class NavMapCameraStabilizer {
  private var locked = false
  private var lastKey = ""
  private var camPxPerM = 1.0
  private var camXMidM = 0.0
  private var camYMidM = 0.0

  fun resolveFrame(
    cameraKey: String,
    lenM: Double,
    stationM: Double,
    offsetM: Double,
    canvasW: Float,
    padSideX: Float,
    padTopY: Float,
    padBotY: Float
  ): NavTrueScaleFrame {
    val usableH = (padBotY - padTopY).coerceAtLeast(10f)
    val usableW = (canvasW - 2f * padSideX).coerceAtLeast(10f)

    val yMin = minOf(0.0, minOf(lenM, stationM))
    val yMax = maxOf(lenM, stationM)
    val xMin = minOf(0.0, offsetM)
    val xMax = maxOf(0.0, offsetM)

    val idealYMidM = (yMin + yMax) * 0.5
    val idealXMidM = (xMin + xMax) * 0.5
    val idealPxPerM = minOf(
      usableH / maxOf((yMax - yMin) * 1.12, 1.0),
      usableW / maxOf((xMax - xMin) * 1.12, 1.0)
    )

    if (!locked || cameraKey != lastKey) {
      camPxPerM = idealPxPerM
      camXMidM = idealXMidM
      camYMidM = idealYMidM
      lastKey = cameraKey
      locked = true
    } else {
      val centerX = canvasW * 0.5f
      val centerY = (padTopY + padBotY) * 0.5f
      val projLineX = (centerX - camXMidM * camPxPerM).toFloat()
      val projRx = (projLineX + offsetM * camPxPerM).toFloat()
      val projYA = (centerY + (camYMidM - 0.0) * camPxPerM).toFloat()
      val projYB = (centerY + (camYMidM - lenM) * camPxPerM).toFloat()
      val projRy = (centerY + (camYMidM - stationM) * camPxPerM).toFloat()

      val minXBound = padSideX * 0.65f
      val maxXBound = canvasW - padSideX * 0.65f
      val minYBound = padTopY * 0.70f
      val maxYBound = padBotY + 12f

      val outOfBounds = projLineX < minXBound || projLineX > maxXBound ||
        projRx < minXBound || projRx > maxXBound ||
        projYA < minYBound || projYA > maxYBound ||
        projYB < minYBound || projYB > maxYBound ||
        projRy < minYBound || projRy > maxYBound

      val ratio = idealPxPerM / camPxPerM.coerceAtLeast(1e-6)
      val zoomDrift = ratio < 0.80 || ratio > 1.25

      if (outOfBounds || zoomDrift) {
        val ease = 0.18
        camPxPerM += (idealPxPerM - camPxPerM) * ease
        camXMidM += (idealXMidM - camXMidM) * ease
        camYMidM += (idealYMidM - camYMidM) * ease
      }
    }

    val pxPerM = camPxPerM.toFloat()
    val centerX = canvasW * 0.5f
    val centerY = (padTopY + padBotY) * 0.5f
    val lineX = (centerX - camXMidM * camPxPerM).toFloat()
    val yA = (centerY + (camYMidM - 0.0) * camPxPerM).toFloat()
    val yB = (centerY + (camYMidM - lenM) * camPxPerM).toFloat()
    val yFoot = (centerY + (camYMidM - stationM) * camPxPerM).toFloat()
    val rx = (lineX + offsetM * camPxPerM).toFloat()
    val ry = yFoot

    return NavTrueScaleFrame(
      pxPerM = pxPerM,
      lineX = lineX,
      yA = yA,
      yB = yB,
      yFoot = yFoot,
      rx = rx,
      ry = ry
    )
  }
}

@Composable
fun GuidanceScreen() {
  val context = LocalContext.current
  RoverSessionRepository.ensureInitialized(context)

  val telem by RoverSessionRepository.telemetry.collectAsState()
  val guidance by RoverSessionRepository.activeGuidance.collectAsState()
  val useImperial by RoverSessionRepository.useImperialUnits.collectAsState()
  val phoneAudio by RoverSessionRepository.phoneAudioEnabled.collectAsState()
  val ttsOn by RoverSessionRepository.ttsEnabled.collectAsState()
  val geigerOn by RoverSessionRepository.geigerEnabled.collectAsState()
  val baseLayer by RoverSessionRepository.baseMapLayer.collectAsState()
  val navMapBg by RoverSessionRepository.navMapBgEnabled.collectAsState()
  val tileVer by RoverSessionRepository.tileManager.tileVersion.collectAsState()

  val effectiveMapLayer = if (baseLayer == BaseMapLayer.DARK_CAD) BaseMapLayer.SATELLITE else baseLayer

  var audioExpanded by remember { mutableStateOf(false) }

  val target = guidance.activeTarget
  val tgtGuide = guidance.targetGuidance
  val lineGuide = guidance.lineStakeout

  val smoother = remember { NavPositionSmoother() }
  val camStabilizer = remember { NavMapCameraStabilizer() }
  val targetKey = "${target.labelA}|${target.labelB}|${target.fromHere}|${target.pointA?.latitude}|${target.pointA?.longitude}|${target.pointB?.latitude}|${target.pointB?.longitude}"
  val smoothed = smoother.update(
    targetKey = targetKey,
    rawStationM = lineGuide?.stationM ?: ((lineGuide?.totalLengthM ?: 10.0) * 0.5),
    rawOffsetM = lineGuide?.offsetM ?: 0.0,
    rawDNorthM = tgtGuide?.dNorthM ?: 0f,
    rawDEastM = tgtGuide?.dEastM ?: 0f,
    rawHdgDeg = telem?.trueHdgDeg ?: 0f,
    fixType = telem?.fixType ?: 0
  )

  val btnPad = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
  val tonalColors = ButtonDefaults.filledTonalButtonColors(
    containerColor = Color(0xFF1E3A5F),
    contentColor = Color.White,
    disabledContainerColor = Color(0xFF1B2636),
    disabledContentColor = Color(0xFF94A3B8)
  )
  val outlinedColors = ButtonDefaults.outlinedButtonColors(
    contentColor = Color(0xFFF8FAFC),
    disabledContentColor = Color(0xFF94A3B8)
  )
  val btnBorder = BorderStroke(1.dp, Color(0xFF64748B))

  Column(
    modifier = Modifier
      .fillMaxSize()
      .background(Color(0xFF0B1016))
      .padding(8.dp)
      .verticalScroll(rememberScrollState()),
    verticalArrangement = Arrangement.spacedBy(8.dp)
  ) {
    // 1. TOP CARD (Directly below persistent header): Unified Nav Guidance Canvas
    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF101720))) {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .padding(10.dp),
        horizontalAlignment = Alignment.CenterHorizontally
      ) {
        if (guidance.inBullseye && tgtGuide != null) {
          val inCenter = tgtGuide.distanceM < 0.05
          Text(
            text = "BULLSEYE  ${GeodesicNavEngine.formatDistance(tgtGuide.distanceM, useImperial)}",
            color = if (inCenter) Color(0xFF00FF7F) else Color(0xFFFFEA00),
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            softWrap = false,
            style = MaterialTheme.typography.titleLarge
          )
          Spacer(Modifier.height(6.dp))
          Canvas(
            modifier = Modifier
              .fillMaxWidth()
              .height(300.dp)
          ) {
            @Suppress("UNUSED_EXPRESSION")
            tileVer

            val c = Offset(size.width * 0.5f, size.height * 0.5f)
            val maxR = minOf(size.width, size.height) * 0.44f
            val pxPerM = maxR / 5.0f

            if (navMapBg && target.pointB != null) {
              drawOrientedMapBackdrop(
                layer = effectiveMapLayer,
                pivotLat = target.pointB.latitude,
                pivotLon = target.pointB.longitude,
                pivotScreen = c,
                pxPerM = pxPerM.toDouble(),
                upBearingDeg = 0f
              )
            }

            val rings = listOf(5.0f, 1.0f, 0.2f, 0.05f)
            val ringLabels = if (useImperial) listOf("16ft", "3ft", "0.7ft", "2in") else listOf("5m", "1m", "20cm", "5cm")
            val colors = listOf(Color(0xFF475569), Color(0xFF64748B), Color(0xFF0EA5E9), Color(0xFF00FF7F))
            val tickPaint = android.graphics.Paint().apply {
              color = 0xFFCBD5E1.toInt()
              textSize = 11.sp.toPx()
              isAntiAlias = true
            }
            val markerPaint = android.graphics.Paint().apply {
              color = android.graphics.Color.WHITE
              textSize = 15.sp.toPx()
              isFakeBoldText = true
              isAntiAlias = true
              setShadowLayer(4f, 1f, 1f, android.graphics.Color.BLACK)
            }
            val gridStroke = 1.25.dp.toPx()
            rings.forEachIndexed { i, ringM ->
              val rPx = maxR * (ringM / 5.0f).coerceAtLeast(0.10f)
              drawCircle(colors[i], radius = rPx, center = c, style = Stroke(width = gridStroke))
              drawContext.canvas.nativeCanvas.drawText(ringLabels[i], c.x + 4.dp.toPx(), c.y - rPx + 12.dp.toPx(), tickPaint)
            }
            drawLine(Color(0xFF3B4C63), Offset(c.x - maxR, c.y), Offset(c.x + maxR, c.y), gridStroke)
            drawLine(Color(0xFF3B4C63), Offset(c.x, c.y - maxR), Offset(c.x, c.y + maxR), gridStroke)

            // Deed incoming A -> B chord in Bullseye view
            if (!target.fromHere && lineGuide != null && lineGuide.valid && lineGuide.totalLengthM > 0.1) {
              val brgToA = ((lineGuide.lineBearingDeg + 180f) % 360f) * PI / 180.0
              val distToAM = minOf(lineGuide.totalLengthM, 5.0).toFloat() * pxPerM
              val ax = c.x + (sin(brgToA) * distToAM).toFloat()
              val ay = c.y - (cos(brgToA) * distToAM).toFloat()
              drawLine(
                color = Color(0xFF00E5FF),
                start = Offset(ax, ay),
                end = c,
                strokeWidth = 2.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f)
              )
              drawCircle(Color.Black, radius = 7.5.dp.toPx(), center = Offset(ax, ay))
              drawCircle(Color(0xFF00E5FF), radius = 5.5.dp.toPx(), center = Offset(ax, ay))
              drawContext.canvas.nativeCanvas.drawText("A", ax + 9.dp.toPx(), ay + 4.dp.toPx(), markerPaint)
            }

            // Plot rover R relative to target B at center (north-up, display-smoothed)
            val dE = -smoothed.dEastM
            val dN = -smoothed.dNorthM
            val rx = (c.x + dE * pxPerM).coerceIn(c.x - maxR, c.x + maxR)
            val ry = (c.y - dN * pxPerM).coerceIn(c.y - maxR, c.y + maxR)
            drawLine(Color(0xFF00E5FF), Offset(rx, ry), c, strokeWidth = 2.dp.toPx())

            // Barbed heading arrow aligned to true north
            val hdgDeg = smoothed.hdgDeg
            val hdgValid = telem?.hdgValid ?: false
            val arrowColor = headingAlignColor(hdgDeg, tgtGuide.bearingDeg, hdgValid)
            drawBarbedArrow(
              start = Offset(rx, ry),
              angleRadCwFromUp = hdgDeg * PI / 180.0,
              lengthPx = 24.dp.toPx(),
              color = arrowColor,
              strokeWidth = 2.5.dp.toPx(),
              headLen = 8.dp.toPx()
            )

            drawCircle(Color.Black, radius = 8.5.dp.toPx(), center = c)
            drawCircle(Color(0xFF00FF7F), radius = 6.5.dp.toPx(), center = c)
            drawCircle(Color.Black, radius = 10.dp.toPx(), center = Offset(rx, ry))
            drawCircle(Color(0xFFFFEA00), radius = 7.5.dp.toPx(), center = Offset(rx, ry))
            drawContext.canvas.nativeCanvas.drawText("B", c.x + 10.dp.toPx(), c.y - 6.dp.toPx(), markerPaint)
            drawContext.canvas.nativeCanvas.drawText("R", rx + 11.dp.toPx(), ry + 12.dp.toPx(), markerPaint)
          }
          Text(
            text = String.format(
              Locale.US,
              "Move: %s %s, %s %s  |  Brg %.0f / Hdg %.0f",
              GeodesicNavEngine.formatDistance(abs(tgtGuide.dNorthM.toDouble()), useImperial),
              if (tgtGuide.dNorthM >= 0) "N" else "S",
              GeodesicNavEngine.formatDistance(abs(tgtGuide.dEastM.toDouble()), useImperial),
              if (tgtGuide.dEastM >= 0) "E" else "W",
              tgtGuide.bearingDeg,
              telem?.trueHdgDeg ?: 0f
            ),
            color = Color.White,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Medium,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
          )
        } else {
          val offsetM = lineGuide?.offsetM ?: 0.0
          val cue = GeodesicNavEngine.steeringChevronTier(offsetM)
          Text(
            text = cue,
            color = if (abs(offsetM) < 0.05) Color(0xFF00FF7F) else Color(0xFFFFB300),
            fontWeight = FontWeight.ExtraBold,
            maxLines = 1,
            softWrap = false,
            style = MaterialTheme.typography.titleLarge
          )
          Spacer(Modifier.height(6.dp))
          Canvas(
            modifier = Modifier
              .fillMaxWidth()
              .height(320.dp)
          ) {
            @Suppress("UNUSED_EXPRESSION")
            tileVer

            val midX = size.width * 0.5f
            val padTopY = 34.dp.toPx()
            val padBotY = size.height - 42.dp.toPx()
            val usableH = (padBotY - padTopY).coerceAtLeast(10f)
            val maxHalfW = (size.width * 0.44f).coerceAtLeast(10f)
            val dMax = maxOf(guidance.lineLogMaxM, 2.0)

            val tickPaint = android.graphics.Paint().apply {
              color = 0xFFCBD5E1.toInt()
              textSize = 11.sp.toPx()
              textAlign = android.graphics.Paint.Align.CENTER
              isAntiAlias = true
            }
            val labelPaint = android.graphics.Paint().apply {
              color = android.graphics.Color.WHITE
              textSize = 14.5.sp.toPx()
              isFakeBoldText = true
              isAntiAlias = true
              setShadowLayer(4f, 1f, 1f, android.graphics.Color.BLACK)
            }
            val segPaint = android.graphics.Paint().apply {
              color = android.graphics.Color.WHITE
              textSize = 11.5.sp.toPx()
              isFakeBoldText = true
              textAlign = android.graphics.Paint.Align.CENTER
              isAntiAlias = true
            }

            // 1. Frame A-B-R geometry (1:1 linear true-scale in MAP mode vs. log-X in LOG mode)
            val lenM = maxOf(lineGuide?.totalLengthM ?: 10.0, 0.1)
            val stationM = lineGuide?.stationM ?: (lenM * 0.5)
            val remainingM = lineGuide?.remainingM ?: (lenM - stationM)
            val dispStationM = if (lineGuide != null && lineGuide.valid) smoothed.stationM else lenM * 0.5
            val dispOffsetM = if (lineGuide != null && lineGuide.valid) smoothed.offsetM else 0.0
            val mapPivotPt = target.pointA ?: target.pointB
            val useTrueScaleMap = navMapBg && mapPivotPt != null && lineGuide != null && lineGuide.valid

            val lineX: Float
            val yA: Float
            val yB: Float
            val yFoot: Float
            val rx: Float
            val ry: Float
            if (useTrueScaleMap) {
              val camKey = "$targetKey|${size.width.roundToInt()}x${padBotY.roundToInt()}|$navMapBg"
              val frame = camStabilizer.resolveFrame(
                cameraKey = camKey,
                lenM = lenM,
                stationM = dispStationM,
                offsetM = dispOffsetM,
                canvasW = size.width,
                padSideX = 32.dp.toPx(),
                padTopY = padTopY,
                padBotY = padBotY
              )
              lineX = frame.lineX
              yA = frame.yA
              yB = frame.yB
              yFoot = frame.yFoot
              rx = frame.rx
              ry = frame.ry

              val pivotPt = target.pointA ?: target.pointB!!
              val pivotScreen = if (target.pointA != null) Offset(lineX, yA) else Offset(lineX, yB)
              drawOrientedMapBackdrop(
                layer = effectiveMapLayer,
                pivotLat = pivotPt.latitude,
                pivotLon = pivotPt.longitude,
                pivotScreen = pivotScreen,
                pxPerM = frame.pxPerM.toDouble(),
                upBearingDeg = lineGuide.lineBearingDeg
              )
              drawMapScaleBarAndNorth(
                pxPerM = frame.pxPerM,
                upBearingDeg = lineGuide.lineBearingDeg,
                useImperial = useImperial
              )
            } else {
              // Visible background grid + symmetric logarithmic reference ticks (matching Rover Tile 0)
              val horizGridStroke = 1.dp.toPx()
              for (fracY in listOf(0.25f, 0.50f, 0.75f)) {
                val gy = padTopY + usableH * fracY
                drawLine(Color(0xFF263447), Offset(midX - maxHalfW, gy), Offset(midX + maxHalfW, gy), horizGridStroke)
              }
              val ticksM = if (useImperial) listOf(0.9144 to "3ft", 9.144 to "30ft") else listOf(1.0 to "1m", 10.0 to "10m")
              val tickStroke = 1.3.dp.toPx()
              val tickLabelY = size.height - 6.dp.toPx()
              for ((tickDist, tickLbl) in ticksM) {
                if (tickDist <= dMax) {
                  val frac = GeodesicNavEngine.logScaleXteNorm(tickDist, dMax)
                  val dx = frac * maxHalfW
                  drawLine(Color(0xFF475569), Offset(midX - dx, padTopY), Offset(midX - dx, padBotY), tickStroke)
                  drawLine(Color(0xFF475569), Offset(midX + dx, padTopY), Offset(midX + dx, padBotY), tickStroke)
                  drawContext.canvas.nativeCanvas.drawText(tickLbl, midX - dx, tickLabelY, tickPaint)
                  drawContext.canvas.nativeCanvas.drawText(tickLbl, midX + dx, tickLabelY, tickPaint)
                }
              }
              drawLine(Color(0xFF334155), Offset(midX - maxHalfW, padTopY), Offset(midX - maxHalfW, padBotY), 1.2.dp.toPx())
              drawLine(Color(0xFF334155), Offset(midX + maxHalfW, padTopY), Offset(midX + maxHalfW, padBotY), 1.2.dp.toPx())

              val yMin = minOf(0.0, minOf(lenM, dispStationM))
              val yMax = maxOf(lenM, dispStationM)
              val ySpan = (yMax - yMin).coerceAtLeast(0.1)
              fun yForAlong(s: Double): Float = padBotY - ((s - yMin) / ySpan).toFloat() * usableH

              lineX = midX
              yA = yForAlong(0.0)
              yB = yForAlong(lenM)
              yFoot = yForAlong(dispStationM)
              val xteNorm = GeodesicNavEngine.logScaleXteNorm(dispOffsetM, dMax)
              rx = lineX + xteNorm * maxHalfW
              ry = yFoot
            }

            // Solid deed line A <-> B
            drawLine(
              color = Color(0xFF00E5FF),
              start = Offset(lineX, yA),
              end = Offset(lineX, yB),
              strokeWidth = 3.dp.toPx()
            )
            // Dashed overrun/underrun centerline extension when R is behind A or past B
            val dashExt = PathEffect.dashPathEffect(floatArrayOf(12f, 8f), 0f)
            if (dispStationM < 0.0) {
              drawLine(
                color = Color(0xFF38BDF8),
                start = Offset(lineX, yA),
                end = Offset(lineX, yFoot),
                strokeWidth = 2.dp.toPx(),
                pathEffect = dashExt
              )
            } else if (dispStationM > lenM) {
              drawLine(
                color = Color(0xFF38BDF8),
                start = Offset(lineX, yB),
                end = Offset(lineX, yFoot),
                strokeWidth = 2.dp.toPx(),
                pathEffect = dashExt
              )
            }

            // 3. Plot Rover R + Perpendicular Tie R->Foot + Hypotenuse R->B
            val onLine = abs(dispOffsetM) < 0.05
            val tieColor = if (onLine) Color(0xFF00FF7F) else Color(0xFFFFB300)

            drawLine(tieColor, Offset(rx, ry), Offset(lineX, yFoot), strokeWidth = 2.2.dp.toPx())
            drawCircle(tieColor, radius = 4.dp.toPx(), center = Offset(lineX, yFoot))

            drawLine(
              color = Color(0xAAFFEA00),
              start = Offset(rx, ry),
              end = Offset(lineX, yB),
              strokeWidth = 1.6.dp.toPx(),
              pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f)
            )

            // Color-coded barbed heading vector rotated into line frame (A->B = UP)
            val hdgDeg = smoothed.hdgDeg
            val lineBrg = lineGuide?.lineBearingDeg ?: 0f
            val relHdgRad = ((hdgDeg - lineBrg) * PI / 180.0)
            val arrowCol = headingAlignColor(hdgDeg, tgtGuide?.bearingDeg ?: lineBrg, telem?.hdgValid ?: false)
            drawBarbedArrow(
              start = Offset(rx, ry),
              angleRadCwFromUp = relHdgRad,
              lengthPx = 26.dp.toPx(),
              color = arrowCol,
              strokeWidth = 2.5.dp.toPx(),
              headLen = 8.dp.toPx()
            )

            // Reserve dot bounding boxes + draw enlarged A, B, R markers and plain A/B/R labels
            val placedRects = mutableListOf<Rect>()
            val dotPad = 4.dp.toPx()
            fun reserveDot(cx: Float, cy: Float, radius: Float) {
              val r = radius + dotPad
              placedRects.add(Rect(cx - r, cy - r, cx + r, cy + r))
            }

            val aOuter = 8.5.dp.toPx()
            val bOuter = 9.5.dp.toPx()
            val rOuter = 10.5.dp.toPx()
            val aFill = if (target.fromHere) Color(0xFFFF9800) else Color(0xFF00E5FF)

            drawCircle(Color.Black, radius = aOuter, center = Offset(lineX, yA))
            drawCircle(aFill, radius = 6.dp.toPx(), center = Offset(lineX, yA))
            reserveDot(lineX, yA, aOuter)

            drawCircle(Color.Black, radius = bOuter, center = Offset(lineX, yB))
            drawCircle(Color(0xFF00FF7F), radius = 7.dp.toPx(), center = Offset(lineX, yB))
            reserveDot(lineX, yB, bOuter)

            drawCircle(Color.Black, radius = rOuter, center = Offset(rx, ry))
            drawCircle(Color(0xFFFFEA00), radius = 8.dp.toPx(), center = Offset(rx, ry))
            reserveDot(rx, ry, rOuter)
            reserveDot(lineX, yFoot, 4.dp.toPx())

            val rSign = if (rx >= lineX) 1f else -1f
            val sideSign = -rSign
            val labelFm = labelPaint.fontMetrics
            val labelH = labelFm.descent - labelFm.ascent
            val marginX = 4.dp.toPx()
            val boundsMinY = 6.dp.toPx()
            val boundsMaxY = size.height - 22.dp.toPx()

            fun drawAnchorLabel(text: String, anchorX: Float, anchorY: Float, radius: Float, preferSide: Float) {
              val w = labelPaint.measureText(text)
              val offset = radius + 6.dp.toPx()
              var xStart = if (preferSide >= 0f) anchorX + offset else anchorX - offset - w
              if (xStart < marginX || xStart + w > size.width - marginX) {
                val flipSide = -preferSide
                val alt = if (flipSide >= 0f) anchorX + offset else anchorX - offset - w
                xStart = alt.coerceIn(marginX, (size.width - marginX - w).coerceAtLeast(marginX))
              }
              val cy = anchorY.coerceIn(boundsMinY + labelH * 0.5f, boundsMaxY - labelH * 0.5f)
              val baseline = cy - (labelFm.ascent + labelFm.descent) * 0.5f
              drawContext.canvas.nativeCanvas.drawText(text, xStart, baseline, labelPaint)
              placedRects.add(Rect(xStart, cy - labelH * 0.5f, xStart + w, cy + labelH * 0.5f))
            }

            drawAnchorLabel("A", lineX, yA, aOuter, sideSign)
            drawAnchorLabel("B", lineX, yB, bOuter, sideSign)
            drawAnchorLabel("R", rx, ry, rOuter, rSign)

            // 4. Non-overlapping segment distance labels (XTE, R->B diag, Foot leg, A<->B)
            if (lineGuide != null && lineGuide.valid) {
              val xtePx = abs(rx - lineX)
              val diagLenPx = hypot(rx - lineX, ry - yB)
              val footToBPx = abs(yFoot - yB)
              val footToAPx = abs(yFoot - yA)
              val aToBPx = abs(yA - yB)

              val segPlan = planLineSegmentLabels(
                lenM = lenM,
                stationM = stationM,
                remainingM = remainingM,
                offsetM = offsetM,
                xtePx = xtePx,
                diagLenPx = diagLenPx,
                footToBPx = footToBPx,
                footToAPx = footToAPx,
                aToBPx = aToBPx,
                minSegPx = 24.dp.toPx(),
                minDiagPx = 36.dp.toPx(),
                nearLinePx = 16.dp.toPx()
              )

              val segPad = 4.dp.toPx()
              fun labelHalfW(txt: String): Float = segPaint.measureText(txt) * 0.5f + segPad

              if (segPlan.showXte) {
                val xteStr = GeodesicNavEngine.formatDistance(abs(offsetM), useImperial)
                val xteCol = if (onLine) 0xFF00FF7F.toInt() else 0xFFFFB300.toInt()
                val awayFromB = if (yFoot >= yB) 1f else -1f
                val midXte = (rx + lineX) * 0.5f
                val dY = 14.dp.toPx()
                drawFramedSegmentLabel(
                  text = xteStr,
                  candidates = listOf(
                    Offset(midXte, yFoot + awayFromB * dY),
                    Offset(midXte, yFoot - awayFromB * dY)
                  ),
                  textColor = xteCol,
                  paint = segPaint,
                  placedRects = placedRects,
                  boundsMinY = boundsMinY,
                  boundsMaxY = boundsMaxY
                )
              }

              if (segPlan.showDiagRB && tgtGuide != null) {
                val rbStr = GeodesicNavEngine.formatDistance(tgtGuide.distanceM, useImperial)
                val mx = (rx + lineX) * 0.5f
                val my = (ry + yB) * 0.5f
                val vx = lineX - rx
                val vy = yB - ry
                val lenV = hypot(vx, vy).coerceAtLeast(1f)
                var nx = -vy / lenV
                var ny = vx / lenV
                val toFootX = lineX - mx
                val toFootY = yFoot - my
                if (nx * toFootX + ny * toFootY > 0f) {
                  nx = -nx
                  ny = -ny
                }
                drawFramedSegmentLabel(
                  text = rbStr,
                  candidates = listOf(
                    Offset(mx + nx * 16.dp.toPx(), my + ny * 16.dp.toPx()),
                    Offset(mx + nx * 24.dp.toPx(), my + ny * 24.dp.toPx()),
                    Offset(mx, my)
                  ),
                  textColor = 0xFFFFEA00.toInt(),
                  paint = segPaint,
                  placedRects = placedRects,
                  boundsMinY = boundsMinY,
                  boundsMaxY = boundsMaxY
                )
              }

              if (segPlan.verticalLegKind != VerticalLegKind.NONE) {
                val legStr = GeodesicNavEngine.formatDistance(segPlan.verticalLegDistM, useImperial)
                val (y0, y1) = when (segPlan.verticalLegKind) {
                  VerticalLegKind.FOOT_TO_B -> yFoot to yB
                  VerticalLegKind.FOOT_TO_A_UNDERRUN -> yFoot to yA
                  VerticalLegKind.B_TO_FOOT_OVERRUN -> yB to yFoot
                  VerticalLegKind.NONE -> yFoot to yB
                }
                val ym = (y0 + y1) * 0.5f
                val hw = labelHalfW(legStr)
                val shiftX = hw + 10.dp.toPx()
                val shiftY = 14.dp.toPx()
                drawFramedSegmentLabel(
                  text = legStr,
                  candidates = listOf(
                    Offset(lineX + rSign * shiftX, ym),
                    Offset(lineX - rSign * shiftX, ym),
                    Offset(lineX + rSign * shiftX, ym - shiftY),
                    Offset(lineX + rSign * shiftX, ym + shiftY)
                  ),
                  textColor = 0xFF7DD3FC.toInt(),
                  paint = segPaint,
                  placedRects = placedRects,
                  boundsMinY = boundsMinY,
                  boundsMaxY = boundsMaxY
                )
              }

              if (segPlan.showTotalAB) {
                val abStr = GeodesicNavEngine.formatDistance(lenM, useImperial)
                val hw = labelHalfW(abStr)
                val shiftX = hw + 10.dp.toPx()
                val ym = (yA + yB) * 0.5f
                drawFramedSegmentLabel(
                  text = abStr,
                  candidates = listOf(
                    Offset(lineX - rSign * shiftX, ym),
                    Offset(lineX - rSign * shiftX, yA + (yB - yA) * 0.32f),
                    Offset(lineX - rSign * shiftX, yA + (yB - yA) * 0.68f),
                    Offset(lineX + rSign * shiftX, ym)
                  ),
                  textColor = 0xFF00E5FF.toInt(),
                  paint = segPaint,
                  placedRects = placedRects,
                  boundsMinY = boundsMinY,
                  boundsMaxY = boundsMaxY
                )
              }
            }
          }
          Text(
            text = if (tgtGuide != null) {
              "Brg ${String.format(Locale.US, "%.1f", tgtGuide.bearingDeg)} deg | Hdg ${String.format(Locale.US, "%.1f", telem?.trueHdgDeg ?: 0f)} deg"
            } else {
              "Tap a corner or boundary segment on Map to start stakeout"
            },
            color = Color(0xFFF1F5F9),
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Medium,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
          )
        }
      }
    }

    // 2. BOTTOM METRICS & CONTROLS (Directly below Nav screen, above bottom tab bar)
    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF151E29))) {
      Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          val targetHeader = if (target.fromHere) {
            "A: HERE  ->  B: ${target.labelB}"
          } else {
            "A: ${target.labelA}  ->  B: ${target.labelB}"
          }
          Text(
            text = targetHeader,
            color = Color.White,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            softWrap = false,
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier
              .weight(1f)
              .padding(end = 8.dp)
              .basicMarquee(iterations = Int.MAX_VALUE)
          )
          Surface(
            color = if (guidance.inBullseye) Color(0xFF0E6E3E) else Color(0xFF1E3A8A),
            shape = MaterialTheme.shapes.small
          ) {
            Text(
              text = if (guidance.inBullseye) "BULLSEYE" else "LINE-UP",
              color = Color.White,
              fontWeight = FontWeight.Bold,
              maxLines = 1,
              softWrap = false,
              modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
              style = MaterialTheme.typography.labelSmall
            )
          }
        }

        val distTxt = tgtGuide?.let { GeodesicNavEngine.formatDistance(it.distanceM, useImperial) } ?: "--"
        val lenTxt = lineGuide?.takeIf { it.valid }
          ?.let { GeodesicNavEngine.formatDistance(it.totalLengthM, useImperial) } ?: "--"
        val qBrg = lineGuide?.takeIf { it.valid }
          ?.let { GeodesicNavEngine.formatQuadrantBearing(it.lineBearingDeg) } ?: "--"

        Text(
          text = "Dist->B: $distTxt  |  Line: $lenTxt  |  $qBrg",
          color = Color(0xFF93C5FD),
          fontFamily = FontFamily.Monospace,
          style = MaterialTheme.typography.bodySmall,
          maxLines = 1,
          softWrap = false,
          overflow = TextOverflow.Ellipsis
        )

        if (lineGuide != null && lineGuide.valid) {
          val stStr = GeodesicNavEngine.formatDistance(lineGuide.stationM, useImperial)
          val remStr = GeodesicNavEngine.formatDistance(lineGuide.remainingM, useImperial)
          val xteStr = GeodesicNavEngine.formatDistance(abs(lineGuide.offsetM), useImperial)
          val side = when {
            abs(lineGuide.offsetM) < 0.05 -> "ON LINE"
            lineGuide.offsetM < 0 -> "GO RIGHT"
            else -> "GO LEFT"
          }
          Text(
            text = String.format(
              Locale.US,
              "Sta: %s (%+.0f%%)  |  Rem: %s",
              stStr,
              lineGuide.pctComplete,
              remStr
            ),
            color = Color(0xFFE2E8F0),
            fontFamily = FontFamily.Monospace,
            style = MaterialTheme.typography.bodySmall,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
          )
          Text(
            text = "XTE: $xteStr  $side",
            color = if (abs(lineGuide.offsetM) < 0.05) Color(0xFF6EE7B7) else Color(0xFFFDE68A),
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.SemiBold,
            style = MaterialTheme.typography.bodySmall,
            maxLines = 1,
            softWrap = false
          )
        }

        ScrollableActionRow(
          edgeBgColor = Color(0xFF151E29),
          horizontalSpacing = 6.dp
        ) {
          if (navMapBg) {
            Button(
              onClick = { RoverSessionRepository.setNavMapBgEnabled(false) },
              shape = RoverButtonShape,
              colors = ButtonDefaults.buttonColors(
                containerColor = Color(0xFF0284C7),
                contentColor = Color.White
              ),
              contentPadding = btnPad
            ) {
              Text("BG: ${effectiveMapLayer.label}", maxLines = 1, softWrap = false)
            }
          } else {
            OutlinedButton(
              onClick = { RoverSessionRepository.setNavMapBgEnabled(true) },
              shape = RoverButtonShape,
              colors = outlinedColors,
              border = btnBorder,
              contentPadding = btnPad
            ) {
              Text("BG: LOG", maxLines = 1, softWrap = false)
            }
          }

          FilledTonalButton(
            onClick = { RoverSessionRepository.toggleAnchorMode() },
            enabled = target.pointB != null,
            shape = RoverButtonShape,
            colors = tonalColors,
            contentPadding = btnPad
          ) {
            Text(
              text = if (target.fromHere) "Switch A:DEED" else "Switch A:HERE",
              maxLines = 1,
              softWrap = false
            )
          }

          OutlinedButton(
            onClick = { RoverSessionRepository.reanchorHereNow() },
            enabled = target.pointB != null,
            shape = RoverButtonShape,
            colors = outlinedColors,
            border = btnBorder,
            contentPadding = btnPad
          ) {
            Text("SET A", maxLines = 1, softWrap = false)
          }

          if (target.pointA != null && target.pointB != null &&
            (target.pointA.latitude != target.pointB.latitude || target.pointA.longitude != target.pointB.longitude)
          ) {
            FilledTonalButton(
              onClick = { RoverSessionRepository.swapLineEnds() },
              shape = RoverButtonShape,
              colors = tonalColors,
              contentPadding = btnPad
            ) {
              Text("SWAP A<->B", maxLines = 1, softWrap = false)
            }
          }

          if (target.kind == StakeoutKind.REMOTE_POINT || target.kind == StakeoutKind.REMOTE_LINE) {
            OutlinedButton(
              onClick = { RoverSessionRepository.clearRemoteGuidance() },
              shape = RoverButtonShape,
              colors = outlinedColors,
              border = btnBorder,
              contentPadding = btnPad
            ) {
              Text("Restore CSV", maxLines = 1, softWrap = false)
            }
          }
        }
      }
    }

    // 3. Collapsible Phone Stakeout Audio & Units Card
    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF151E29))) {
      Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .clickable { audioExpanded = !audioExpanded },
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Text(
            text = "Phone Stakeout Audio & Units (${if (useImperial) "ft" else "m"})",
            color = Color(0xFFF8FAFC),
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            softWrap = false
          )
          Text(
            text = if (audioExpanded) "[-]" else "[+]",
            color = Color(0xFF38BDF8),
            fontWeight = FontWeight.Bold
          )
        }
        if (audioExpanded) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
          ) {
            Button(
              onClick = { RoverSessionRepository.setPhoneAudioEnabled(!phoneAudio) },
              shape = RoverButtonShape,
              colors = ButtonDefaults.buttonColors(
                containerColor = if (phoneAudio) Color(0xFF0E8A4E) else Color(0xFF334155),
                contentColor = Color.White
              ),
              contentPadding = btnPad
            ) {
              Text(
                text = if (phoneAudio) "Phone Audio ON (Rover Muted)" else "Phone Audio OFF",
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
              )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
              Text(if (useImperial) "ft" else "m", color = Color.White, fontWeight = FontWeight.Bold)
              Switch(
                checked = useImperial,
                onCheckedChange = { RoverSessionRepository.setUseImperialUnits(it) }
              )
            }
          }
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
          ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
              Text("TTS Voice ", color = Color(0xFFE2E8F0), style = MaterialTheme.typography.bodySmall)
              Switch(checked = ttsOn, onCheckedChange = { RoverSessionRepository.setTtsEnabled(it) })
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
              Text("Geiger L/R ", color = Color(0xFFE2E8F0), style = MaterialTheme.typography.bodySmall)
              Switch(checked = geigerOn, onCheckedChange = { RoverSessionRepository.setGeigerEnabled(it) })
            }
          }
        }
      }
    }
  }
}

package com.rtkrover.mobile.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fic.ble.sdk.FicConnectionPhase
import com.rtkrover.mobile.gis.SurveyWaypoint
import com.rtkrover.mobile.map.BaseMapLayer
import com.rtkrover.mobile.map.WebMercator
import com.rtkrover.mobile.nav.GeodesicNavEngine
import com.rtkrover.mobile.service.RoverSessionRepository
import com.rtkrover.mobile.ui.theme.RoverButtonShape
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

@Composable
fun MapParcelScreen(onOpenGuideTab: () -> Unit) {
  val context = LocalContext.current
  RoverSessionRepository.ensureInitialized(context)

  val conn by RoverSessionRepository.bleClient.connectionState.collectAsState()
  val inst by RoverSessionRepository.bleClient.instrumentState.collectAsState()
  val telem by RoverSessionRepository.telemetry.collectAsState()
  val dataset by RoverSessionRepository.dataset.collectAsState()
  val guidance by RoverSessionRepository.activeGuidance.collectAsState()
  val breadcrumbs by RoverSessionRepository.breadcrumbs.collectAsState()
  val layer by RoverSessionRepository.baseMapLayer.collectAsState()
  val mbTilesName by RoverSessionRepository.mbTilesName.collectAsState()
  val useImperial by RoverSessionRepository.useImperialUnits.collectAsState()
  val tileVer by RoverSessionRepository.tileManager.tileVersion.collectAsState()

  var centerLat by remember { mutableDoubleStateOf(42.3601) }
  var centerLon by remember { mutableDoubleStateOf(-71.0940) }
  var zoom by remember { mutableDoubleStateOf(18.0) }
  var followRover by remember { mutableStateOf(true) }
  var selectedWp by remember { mutableStateOf<SurveyWaypoint?>(null) }
  var selectedEdge by remember { mutableStateOf<Pair<SurveyWaypoint, SurveyWaypoint>?>(null) }
  var linePointA by remember { mutableStateOf<SurveyWaypoint?>(null) }
  var canvasSize by remember { mutableStateOf(IntSize(1, 1)) }

  // Follow ground tip when Follow Rover is toggled on
  LaunchedEffect(telem, followRover) {
    val t = telem
    if (followRover && t != null && abs(t.tipLat) > 0.0001) {
      centerLat = t.tipLat
      centerLon = t.tipLon
    }
  }

  // Fit map when dataset changes cleanly while disconnected / not following
  LaunchedEffect(dataset) {
    if (!followRover || telem == null) {
      val pts = dataset.waypoints
      if (pts.isNotEmpty()) {
        centerLat = pts.map { it.latitude }.average()
        centerLon = pts.map { it.longitude }.average()
      }
    }
  }

  Column(modifier = Modifier.fillMaxSize()) {
    // Main Interactive Map Canvas starts directly below the persistent header
    Box(
      modifier = Modifier
        .weight(1f)
        .fillMaxWidth()
        .background(Color(0xFF0E141B))
        .clipToBounds()
        .onSizeChanged { canvasSize = it }
        .pointerInput(Unit) {
          detectTransformGestures { _, pan, zoomChange, _ ->
            followRover = false
            val newZoom = (zoom + ln(zoomChange.toDouble()) / ln(2.0)).coerceIn(2.0, 23.0)
            val (cx, cy) = WebMercator.latLonToWorldPx(centerLat, centerLon, newZoom)
            val (nextLat, nextLon) = WebMercator.worldPxToLatLon(
              cx - pan.x.toDouble(),
              cy - pan.y.toDouble(),
              newZoom
            )
            centerLat = nextLat
            centerLon = nextLon
            zoom = newZoom
          }
        }
        .pointerInput(dataset, centerLat, centerLon, zoom, canvasSize) {
          detectTapGestures { tapOffset ->
            val halfW = canvasSize.width * 0.5
            val halfH = canvasSize.height * 0.5
            val (cwx, cwy) = WebMercator.latLonToWorldPx(centerLat, centerLon, zoom)
            var bestWp: SurveyWaypoint? = null
            var bestDistSq = 42.dp.toPx().let { it * it }
            for (wp in dataset.waypoints) {
              val (wx, wy) = WebMercator.latLonToWorldPx(wp.latitude, wp.longitude, zoom)
              val sx = (halfW + (wx - cwx)).toFloat()
              val sy = (halfH + (wy - cwy)).toFloat()
              val dx = tapOffset.x - sx
              val dy = tapOffset.y - sy
              val d2 = dx * dx + dy * dy
              if (d2 <= bestDistSq) {
                bestDistSq = d2
                bestWp = wp
              }
            }
            if (bestWp != null) {
              selectedWp = bestWp
              selectedEdge = null
            } else {
              // Hit-test closed boundary line segments (Deed A -> B pick)
              val verts = dataset.boundaryVertices
              var bestEdge: Pair<SurveyWaypoint, SurveyWaypoint>? = null
              var bestEdgePx = 24.dp.toPx()
              if (verts.size >= 2) {
                val edgeCount = if (verts.size >= 3) verts.size else verts.size - 1
                for (i in 0 until edgeCount) {
                  val va = verts[i]
                  val vb = verts[(i + 1) % verts.size]
                  val (wax, way) = WebMercator.latLonToWorldPx(va.latitude, va.longitude, zoom)
                  val (wbx, wby) = WebMercator.latLonToWorldPx(vb.latitude, vb.longitude, zoom)
                  val distPx = GeodesicNavEngine.pointToSegmentDistancePx(
                    px = tapOffset.x,
                    py = tapOffset.y,
                    ax = (halfW + (wax - cwx)).toFloat(),
                    ay = (halfH + (way - cwy)).toFloat(),
                    bx = (halfW + (wbx - cwx)).toFloat(),
                    by = (halfH + (wby - cwy)).toFloat()
                  )
                  if (distPx <= bestEdgePx) {
                    bestEdgePx = distPx
                    bestEdge = va to vb
                  }
                }
              }
              selectedWp = null
              selectedEdge = bestEdge
            }
          }
        }
    ) {
      Canvas(modifier = Modifier.fillMaxSize()) {
        // Trigger recomposition cleanly when async tiles finish loading
        @Suppress("UNUSED_EXPRESSION")
        tileVer

        val halfW = size.width * 0.5
        val halfH = size.height * 0.5
        val (cwx, cwy) = WebMercator.latLonToWorldPx(centerLat, centerLon, zoom)

        // 1. Raster base tiles (clamped to layer native zoom and crisp-scaled beyond zoom 19..23)
        if (layer != BaseMapLayer.DARK_CAD) {
          val maxNative = if (layer == BaseMapLayer.OFFLINE_MBTILES) {
            RoverSessionRepository.tileManager.mbTilesMaxZoom
          } else {
            layer.maxNativeZoom
          }
          val tileZ = floor(zoom).toInt().coerceIn(1, maxNative)
          val tileScale = 2.0.pow(zoom - tileZ)
          val tileDrawPx = (WebMercator.TILE_SIZE_PX * tileScale).toFloat()

          val minWorldX = cwx - halfW
          val maxWorldX = cwx + halfW
          val minWorldY = cwy - halfH
          val maxWorldY = cwy + halfH

          val maxIdx = (1 shl tileZ) - 1
          val minTx = floor(minWorldX / tileDrawPx).toInt().coerceIn(0, maxIdx)
          val maxTx = ceil(maxWorldX / tileDrawPx).toInt().coerceIn(0, maxIdx)
          val minTy = floor(minWorldY / tileDrawPx).toInt().coerceIn(0, maxIdx)
          val maxTy = ceil(maxWorldY / tileDrawPx).toInt().coerceIn(0, maxIdx)

          for (ty in minTy..maxTy) {
            for (tx in minTx..maxTx) {
              val bmp = RoverSessionRepository.tileManager.getTileOrLoad(layer, tileZ, tx, ty)
              val screenX = (halfW + (tx * tileDrawPx - cwx)).roundToInt()
              val screenY = (halfH + (ty * tileDrawPx - cwy)).roundToInt()
              val drawW = ceil(tileDrawPx).toInt() + 1
              if (bmp != null) {
                drawImage(
                  image = bmp.asImageBitmap(),
                  dstOffset = IntOffset(screenX, screenY),
                  dstSize = IntSize(drawW, drawW)
                )
              }
            }
          }
        } else {
          drawCadGrid()
        }

        fun toScreen(lat: Double, lon: Double): Offset {
          val (wx, wy) = WebMercator.latLonToWorldPx(lat, lon, zoom)
          return Offset((halfW + (wx - cwx)).toFloat(), (halfH + (wy - cwy)).toFloat())
        }

        // 2. Closed boundary polygon (poly_order > 0)
        val boundary = dataset.boundaryVertices
        if (boundary.size >= 2) {
          val polyPath = Path()
          boundary.forEachIndexed { idx, wp ->
            val p = toScreen(wp.latitude, wp.longitude)
            if (idx == 0) polyPath.moveTo(p.x, p.y) else polyPath.lineTo(p.x, p.y)
          }
          if (boundary.size >= 3) polyPath.close()
          drawPath(polyPath, color = Color(0x2800E5FF))
          drawPath(polyPath, color = Color(0xFF00E5FF), style = Stroke(width = 3.5f))
        }

        // Highlight tapped boundary segment
        val edgeHi = selectedEdge
        if (edgeHi != null) {
          drawLine(
            color = Color(0xFFFFEA00),
            start = toScreen(edgeHi.first.latitude, edgeHi.first.longitude),
            end = toScreen(edgeHi.second.latitude, edgeHi.second.longitude),
            strokeWidth = 9f
          )
        }

        // 3. Dashed witness tie lines (poly_order < 0)
        val dash = PathEffect.dashPathEffect(floatArrayOf(14f, 10f), 0f)
        for ((tie, target) in dataset.tiePoints) {
          drawLine(
            color = Color(0xFFFFB300),
            start = toScreen(tie.latitude, tie.longitude),
            end = toScreen(target.latitude, target.longitude),
            strokeWidth = 2.5f,
            pathEffect = dash
          )
        }

        // 4. Active A -> B stakeout line
        val ptA = guidance.activeTarget.pointA
        val ptB = guidance.activeTarget.pointB
        if (ptA != null && ptB != null && (ptA.latitude != ptB.latitude || ptA.longitude != ptB.longitude)) {
          drawLine(
            color = Color(0xFF00FF7F),
            start = toScreen(ptA.latitude, ptA.longitude),
            end = toScreen(ptB.latitude, ptB.longitude),
            strokeWidth = 5f
          )
        }

        // 5. GNSS breadcrumbs (segment-broken across PHONE_GPS <-> ROVER_RTK handovers)
        if (breadcrumbs.size >= 2) {
          for (i in 1 until breadcrumbs.size) {
            val prev = breadcrumbs[i - 1]
            val cur = breadcrumbs[i]
            if (cur.segmentBreak || cur.isPhoneSource != prev.isPhoneSource) continue
            drawLine(
              color = if (cur.isPhoneSource) Color(0xFF60A5FA) else Color(0xFF40FFD8),
              start = toScreen(prev.lat, prev.lon),
              end = toScreen(cur.lat, cur.lon),
              strokeWidth = 2.5f
            )
          }
        }

        // 6. Parcel waypoints
        val labelPaint = android.graphics.Paint().apply {
          color = android.graphics.Color.WHITE
          textSize = 28f
          isAntiAlias = true
          setShadowLayer(4f, 1f, 1f, android.graphics.Color.BLACK)
        }
        for (wp in dataset.waypoints) {
          val p = toScreen(wp.latitude, wp.longitude)
          val isTargetB = guidance.activeTarget.pointB?.label == wp.label
          val isLineA = linePointA?.label == wp.label
          val fillColor = when {
            isTargetB -> Color(0xFF00FF7F)
            isLineA -> Color(0xFFFFEA00)
            selectedWp?.label == wp.label -> Color(0xFFFF6D00)
            !wp.isBoundary -> Color(0xFFFFB300)
            else -> Color(0xFF00E5FF)
          }
          drawCircle(color = Color.Black, radius = 11f, center = p)
          drawCircle(color = fillColor, radius = 8f, center = p)
          drawContext.canvas.nativeCanvas.drawText(wp.label, p.x + 14f, p.y - 8f, labelPaint)
        }

        // 7. Base Station symbol (Magenta triangle "BS")
        val t = telem
        if (t != null && t.baseValid && abs(t.baseLat) > 0.0001) {
          val bs = toScreen(t.baseLat, t.baseLon)
          val tri = Path().apply {
            moveTo(bs.x, bs.y - 16f)
            lineTo(bs.x - 14f, bs.y + 12f)
            lineTo(bs.x + 14f, bs.y + 12f)
            close()
          }
          drawPath(tri, color = Color(0xFFFF00FF))
          drawPath(tri, color = Color.White, style = Stroke(width = 2f))
          drawContext.canvas.nativeCanvas.drawText("BS${t.baseId}", bs.x + 16f, bs.y + 6f, labelPaint)
        }

        // 8. Rover Ground Tip ("R") or Phone GPS ("P") + hAcc halo + heading indicator
        if (t != null && abs(t.tipLat) > 0.0001) {
          val rPt = toScreen(t.tipLat, t.tipLon)
          val mpp = WebMercator.metersPerPixel(t.tipLat, zoom)
          val errPx = (t.hAccM / mpp).toFloat().coerceIn(8f, 160f)
          val hdgRad = t.trueHdgDeg * PI / 180.0
          if (t.isPhoneSource) {
            drawCircle(color = Color(0x3338BDF8), radius = errPx, center = rPt)
            drawCircle(color = Color(0xFF38BDF8), radius = errPx, center = rPt, style = Stroke(width = 2f))
            if (t.hdgValid) {
              val arrowLen = 34f
              val tipX = rPt.x + (sin(hdgRad) * arrowLen).toFloat()
              val tipY = rPt.y + (-cos(hdgRad) * arrowLen).toFloat()
              drawLine(color = Color(0xFF7DD3FC), start = rPt, end = Offset(tipX, tipY), strokeWidth = 4.5f)
            }
            drawCircle(color = Color(0xFF0B1016), radius = 13f, center = rPt)
            drawCircle(color = Color(0xFF38BDF8), radius = 10f, center = rPt)
            drawCircle(color = Color.White, radius = 10f, center = rPt, style = Stroke(width = 2f))
            drawContext.canvas.nativeCanvas.drawText("P", rPt.x + 14f, rPt.y + 22f, labelPaint)
          } else {
            drawCircle(color = Color(0x3300FF66), radius = errPx, center = rPt)
            drawCircle(color = Color(0xFF00FF66), radius = errPx, center = rPt, style = Stroke(width = 2f))

            // Dual-antenna crossbar perpendicular / aligned to true heading
            val barHalfPx = maxOf((t.blLenM * 0.5 / mpp).toFloat(), 22f).coerceAtMost(70f)
            val dx = (sin(hdgRad) * barHalfPx).toFloat()
            val dy = (-cos(hdgRad) * barHalfPx).toFloat()
            drawLine(
              color = Color.White,
              start = Offset(rPt.x - dx, rPt.y - dy),
              end = Offset(rPt.x + dx, rPt.y + dy),
              strokeWidth = 4f
            )
            // Arrowhead pointing forward heading
            val tipX = rPt.x + dx * 1.4f
            val tipY = rPt.y + dy * 1.4f
            drawLine(color = Color(0xFFFFEA00), start = rPt, end = Offset(tipX, tipY), strokeWidth = 4f)
            drawCircle(color = Color(0xFF00E676), radius = 10f, center = rPt)
            drawContext.canvas.nativeCanvas.drawText("R", rPt.x + 14f, rPt.y + 22f, labelPaint)
          }
        }
      }

      // Floating Top-Start North Indicator (matching NAV MAP mode, always North-Up)
      Canvas(
        modifier = Modifier
          .align(Alignment.TopStart)
          .padding(8.dp)
          .size(width = 30.dp, height = 42.dp)
      ) {
        val badgeR = 14.dp.toPx()
        val nCenter = Offset(size.width * 0.5f, badgeR + 1.dp.toPx())
        drawCircle(Color(0xBB0B1016), radius = badgeR, center = nCenter)
        drawCircle(Color(0xFF475569), radius = badgeR, center = nCenter, style = Stroke(width = 1.dp.toPx()))
        val arrowLen = 10.dp.toPx()
        val headLen = 5.dp.toPx()
        val tip = Offset(nCenter.x, nCenter.y - arrowLen)
        val wingDx = (sin(0.52) * headLen).toFloat()
        val wingDy = (cos(0.52) * headLen).toFloat()
        val arrowSw = 2.dp.toPx()
        drawLine(Color(0xFFFF5252), nCenter, tip, strokeWidth = arrowSw)
        drawLine(Color(0xFFFF5252), tip, Offset(tip.x - wingDx, tip.y + wingDy), strokeWidth = arrowSw)
        drawLine(Color(0xFFFF5252), tip, Offset(tip.x + wingDx, tip.y + wingDy), strokeWidth = arrowSw)
        val nPaint = android.graphics.Paint().apply {
          color = android.graphics.Color.WHITE
          textSize = 9.5.sp.toPx()
          isFakeBoldText = true
          textAlign = android.graphics.Paint.Align.CENTER
          isAntiAlias = true
          setShadowLayer(3f, 1f, 1f, android.graphics.Color.BLACK)
        }
        drawContext.canvas.nativeCanvas.drawText("N", nCenter.x, nCenter.y + badgeR + 10.dp.toPx(), nPaint)
      }

      // Top-Center Banners (Offline Phone GPS Permission + Empty MBTiles Hint)
      Column(
        modifier = Modifier
          .align(Alignment.TopCenter)
          .padding(top = 46.dp, start = 8.dp, end = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)
      ) {
        OfflinePhoneGpsPermissionBanner()
        if (layer == BaseMapLayer.OFFLINE_MBTILES && mbTilesName == null) {
          Surface(
            color = Color(0xDD92400E),
            shape = MaterialTheme.shapes.small
          ) {
            Text(
              text = "No .mbtiles archive loaded - tap Import GIS/MBT",
              color = Color.White,
              style = MaterialTheme.typography.labelSmall,
              maxLines = 1,
              softWrap = false,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
            )
          }
        }
      }

      // Floating Top-Right Live Readout Pill
      Surface(
        modifier = Modifier
          .align(Alignment.TopEnd)
          .padding(8.dp),
        color = Color(0xCC111827),
        shape = MaterialTheme.shapes.small
      ) {
        val g = guidance.targetGuidance
        val distText = g?.let { GeodesicNavEngine.formatDistance(it.distanceM, useImperial) } ?: "--"
        Text(
          text = "Z${String.format(Locale.US, "%.1f", zoom)} | Target: $distText",
          color = Color.White,
          fontFamily = FontFamily.Monospace,
          style = MaterialTheme.typography.labelSmall,
          maxLines = 1,
          softWrap = false,
          modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
        )
      }

      // Tap-to-Stake Bottom Sheet Card (Waypoint or Boundary Segment)
      val wp = selectedWp
      val edge = selectedEdge
      val cardBtnPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
      if (wp != null) {
        Card(
          modifier = Modifier
            .align(Alignment.BottomCenter)
            .fillMaxWidth()
            .padding(8.dp),
          colors = CardDefaults.cardColors(containerColor = Color(0xEE18202B))
        ) {
          Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically
            ) {
              Text(
                text = "${wp.label} (poly=${wp.polyOrder})",
                color = Color.White,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
              )
              OutlinedButton(
                onClick = { selectedWp = null },
                shape = RoverButtonShape,
                contentPadding = cardBtnPadding
              ) {
                Text("Close", color = Color.White, maxLines = 1, softWrap = false)
              }
            }
            Text(
              String.format(Locale.US, "%.8f, %.8f", wp.latitude, wp.longitude),
              color = Color(0xFFB0C4DE),
              fontFamily = FontFamily.Monospace,
              style = MaterialTheme.typography.labelSmall
            )
            if (wp.notes.isNotBlank()) {
              Text(wp.notes, color = Color(0xFFD1D5DB), style = MaterialTheme.typography.bodySmall)
            }
            ScrollableActionRow(
              edgeBgColor = Color(0xFF18202B),
              horizontalSpacing = 6.dp
            ) {
              Button(
                onClick = {
                  RoverSessionRepository.stakePoint(wp)
                  selectedWp = null
                  onOpenGuideTab()
                },
                shape = RoverButtonShape,
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0E6E3E)),
                contentPadding = cardBtnPadding
              ) { Text("Stake Pt (HERE)", maxLines = 1, softWrap = false) }

              FilledTonalButton(
                onClick = { linePointA = wp },
                shape = RoverButtonShape,
                contentPadding = cardBtnPadding
              ) {
                Text(
                  text = if (linePointA?.label == wp.label) "A: Set!" else "Set Line A",
                  maxLines = 1,
                  softWrap = false
                )
              }

              if (linePointA != null && linePointA?.label != wp.label) {
                Button(
                  onClick = {
                    val a = linePointA!!
                    RoverSessionRepository.stakeLine(a, wp)
                    selectedWp = null
                    onOpenGuideTab()
                  },
                  shape = RoverButtonShape,
                  contentPadding = cardBtnPadding
                ) {
                  Text(
                    text = "Stake ${linePointA!!.label}->${wp.label}",
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                  )
                }
              }
            }
          }
        }
      } else if (edge != null) {
        val segGuide = GeodesicNavEngine.computeTargetGuidance(
          tipLat = edge.first.latitude,
          tipLon = edge.first.longitude,
          roverHeadingDeg = 0f,
          targetLat = edge.second.latitude,
          targetLon = edge.second.longitude
        )
        Card(
          modifier = Modifier
            .align(Alignment.BottomCenter)
            .fillMaxWidth()
            .padding(8.dp),
          colors = CardDefaults.cardColors(containerColor = Color(0xEE18202B))
        ) {
          Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically
            ) {
              Text(
                text = "Boundary Line  ${edge.first.label} -> ${edge.second.label}",
                color = Color(0xFFFFEA00),
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
              )
              OutlinedButton(
                onClick = { selectedEdge = null },
                shape = RoverButtonShape,
                contentPadding = cardBtnPadding
              ) {
                Text("Close", color = Color.White, maxLines = 1, softWrap = false)
              }
            }
            Text(
              text = "Len: ${GeodesicNavEngine.formatDistance(segGuide.distanceM, useImperial)}  |  ${GeodesicNavEngine.formatQuadrantBearing(segGuide.bearingDeg)} (${String.format(Locale.US, "%.1f", segGuide.bearingDeg)} deg)",
              color = Color(0xFFBAE6FD),
              fontFamily = FontFamily.Monospace,
              style = MaterialTheme.typography.labelSmall,
              maxLines = 1,
              softWrap = false,
              overflow = TextOverflow.Ellipsis
            )
            ScrollableActionRow(
              edgeBgColor = Color(0xFF18202B),
              horizontalSpacing = 6.dp
            ) {
              Button(
                onClick = {
                  RoverSessionRepository.stakeLine(edge.first, edge.second)
                  selectedEdge = null
                  onOpenGuideTab()
                },
                shape = RoverButtonShape,
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0E6E3E)),
                contentPadding = cardBtnPadding
              ) { Text("Stake Line (DEED)", maxLines = 1, softWrap = false) }

              FilledTonalButton(
                onClick = {
                  RoverSessionRepository.stakeLine(edge.second, edge.first)
                  selectedEdge = null
                  onOpenGuideTab()
                },
                shape = RoverButtonShape,
                colors = ButtonDefaults.filledTonalButtonColors(
                  containerColor = Color(0xFF1E3A5F),
                  contentColor = Color.White
                ),
                contentPadding = cardBtnPadding
              ) { Text("Swap ${edge.second.label}->${edge.first.label}", maxLines = 1, softWrap = false) }
            }
          }
        }
      }

      // Floating Bottom Map Overlays: CTR R, REC ON/OFF, FIT, CLR TRK (hidden while Tap-to-Stake card is open)
      if (wp == null && edge == null) {
        val isConnected = conn.phase == FicConnectionPhase.CONNECTED
        val recActive = (inst.runtime["rec_active"] as? Boolean) ?: (telem?.recActive ?: false)
        Row(
          modifier = Modifier
            .align(Alignment.BottomCenter)
            .padding(8.dp),
          horizontalArrangement = Arrangement.spacedBy(6.dp),
          verticalAlignment = Alignment.CenterVertically
        ) {
          val isPhone = telem?.isPhoneSource == true
          val ctrPrefix = if (isPhone) "CTR P" else "CTR R"
          Surface(
            color = when {
              followRover && isPhone -> Color(0xFF0284C7)
              followRover -> Color(0xFF0E6E3E)
              else -> Color(0xCC111827)
            },
            shape = MaterialTheme.shapes.small,
            border = BorderStroke(
              width = 1.dp,
              color = when {
                followRover && isPhone -> Color(0xFF38BDF8)
                followRover -> Color(0xFF34D399)
                else -> Color(0xFF475569)
              }
            ),
            modifier = Modifier.clickable { followRover = !followRover }
          ) {
            Text(
              text = if (followRover) "$ctrPrefix: ON" else ctrPrefix,
              color = Color.White,
              fontWeight = FontWeight.Bold,
              maxLines = 1,
              softWrap = false,
              style = MaterialTheme.typography.labelSmall,
              modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
            )
          }

          Surface(
            color = if (recActive) Color(0xFFB91C1C) else Color(0xCC111827),
            shape = MaterialTheme.shapes.small,
            border = BorderStroke(1.dp, if (recActive) Color(0xFFFCA5A5) else Color(0xFF475569)),
            modifier = Modifier.clickable(enabled = isConnected) {
              RoverSessionRepository.setRouteRecording(!recActive)
            }
          ) {
            Text(
              text = if (recActive) "REC ON" else "REC OFF",
              color = if (isConnected || recActive) Color.White else Color(0xFF94A3B8),
              fontWeight = FontWeight.Bold,
              maxLines = 1,
              softWrap = false,
              style = MaterialTheme.typography.labelSmall,
              modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
            )
          }

          Surface(
            color = Color(0xCC111827),
            shape = MaterialTheme.shapes.small,
            border = BorderStroke(1.dp, Color(0xFF475569)),
            modifier = Modifier.clickable {
              followRover = false
              val pts = dataset.waypoints
              if (pts.isNotEmpty()) {
                centerLat = pts.map { it.latitude }.average()
                centerLon = pts.map { it.longitude }.average()
                zoom = 17.5
              }
            }
          ) {
            Text(
              text = "FIT",
              color = Color.White,
              fontWeight = FontWeight.Bold,
              maxLines = 1,
              softWrap = false,
              style = MaterialTheme.typography.labelSmall,
              modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
            )
          }

          Surface(
            color = Color(0xCC111827),
            shape = MaterialTheme.shapes.small,
            border = BorderStroke(1.dp, Color(0xFF475569)),
            modifier = Modifier.clickable { RoverSessionRepository.clearBreadcrumbs() }
          ) {
            Text(
              text = "CLR TRK",
              color = Color.White,
              fontWeight = FontWeight.Bold,
              maxLines = 1,
              softWrap = false,
              style = MaterialTheme.typography.labelSmall,
              modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
            )
          }
        }
      }
    }

    // Shared Always-Visible Bottom Action Bar (consistent across GIS and NAV tabs)
    SharedNavMapActionBar(
      activeLayer = layer,
      onCycleLayer = { RoverSessionRepository.cycleBaseMapLayer() },
      bgColor = Color(0xFF111827),
      fallbackOriginLat = telem?.tipLat ?: centerLat,
      fallbackOriginLon = telem?.tipLon ?: centerLon,
      onDatasetImported = { parsed ->
        followRover = false
        if (parsed.waypoints.isNotEmpty()) {
          centerLat = parsed.waypoints.map { it.latitude }.average()
          centerLon = parsed.waypoints.map { it.longitude }.average()
          zoom = 18.0
        }
      }
    )
  }
}

private fun DrawScope.drawCadGrid() {
  val step = 64f
  val gridColor = Color(0xFF1F2937)
  var x = 0f
  while (x < size.width) {
    drawLine(gridColor, Offset(x, 0f), Offset(x, size.height), strokeWidth = 1f)
    x += step
  }
  var y = 0f
  while (y < size.height) {
    drawLine(gridColor, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
    y += step
  }
}

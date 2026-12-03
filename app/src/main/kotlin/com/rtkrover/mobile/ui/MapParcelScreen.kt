package com.rtkrover.mobile.ui

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.zIndex
import com.fic.ble.sdk.FicConnectionPhase
import com.rtkrover.mobile.gis.SurveyDataset
import com.rtkrover.mobile.gis.SurveyFileInterop
import com.rtkrover.mobile.gis.SurveyWaypoint
import com.rtkrover.mobile.map.BaseMapLayer
import com.rtkrover.mobile.map.WebMercator
import com.rtkrover.mobile.nav.GeodesicNavEngine
import com.rtkrover.mobile.service.RoverSessionRepository
import com.rtkrover.mobile.ui.theme.RoverButtonShape
import java.io.File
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

private enum class PendingExportFormat(val defaultFilename: String, val mimeType: String) {
  CSV("parcel_export.csv", "text/csv"),
  GEOJSON("parcel_export.geojson", "application/geo+json"),
  KML("parcel_export.kml", "application/vnd.google-earth.kml+xml"),
  DXF("parcel_export.dxf", "application/dxf")
}

private fun queryDisplayName(context: Context, uri: Uri): String {
  context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
    if (c.moveToFirst()) {
      return c.getString(0) ?: "import"
    }
  }
  return uri.lastPathSegment ?: "import"
}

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
  val roverSdFiles by RoverSessionRepository.roverSdWaypointFiles.collectAsState()
  val localFiles by RoverSessionRepository.localWaypointFiles.collectAsState()
  val tileVer by RoverSessionRepository.tileManager.tileVersion.collectAsState()

  var centerLat by remember { mutableDoubleStateOf(42.3601) }
  var centerLon by remember { mutableDoubleStateOf(-71.0940) }
  var zoom by remember { mutableDoubleStateOf(18.0) }
  var followRover by remember { mutableStateOf(true) }
  var selectedWp by remember { mutableStateOf<SurveyWaypoint?>(null) }
  var selectedEdge by remember { mutableStateOf<Pair<SurveyWaypoint, SurveyWaypoint>?>(null) }
  var linePointA by remember { mutableStateOf<SurveyWaypoint?>(null) }
  var canvasSize by remember { mutableStateOf(IntSize(1, 1)) }
  var controlsExpanded by remember { mutableStateOf(true) }
  var showExportMenu by remember { mutableStateOf(false) }
  var showFileSwitcher by remember { mutableStateOf(false) }
  var pendingExport by remember { mutableStateOf<PendingExportFormat?>(null) }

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

  val importLauncher = rememberLauncherForActivityResult(
    ActivityResultContracts.OpenDocument()
  ) { uri ->
    if (uri == null) return@rememberLauncherForActivityResult
    val name = queryDisplayName(context, uri)
    val low = name.lowercase(Locale.US)
    runCatching {
      if (low.endsWith(".mbtiles")) {
        val dest = File(context.cacheDir, "imported_map.mbtiles")
        context.contentResolver.openInputStream(uri)?.use { inp ->
          dest.outputStream().use { out -> inp.copyTo(out) }
        }
        RoverSessionRepository.loadMbTilesFile(dest, name)
      } else {
        val text = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }.orEmpty()
        val parsed = when {
          low.endsWith(".geojson") || low.endsWith(".json") -> SurveyFileInterop.parseGeoJson(text, name)
          low.endsWith(".kml") -> SurveyFileInterop.parseKml(text, name)
          low.endsWith(".dxf") -> SurveyFileInterop.parseDxf(
            text,
            name,
            fallbackOriginLat = telem?.tipLat ?: centerLat,
            fallbackOriginLon = telem?.tipLon ?: centerLon
          )
          else -> SurveyFileInterop.parseCsv(text, name, fromRoverSd = false)
        }
        RoverSessionRepository.loadDataset(parsed)
        followRover = false
        if (parsed.waypoints.isNotEmpty()) {
          centerLat = parsed.waypoints.map { it.latitude }.average()
          centerLon = parsed.waypoints.map { it.longitude }.average()
          zoom = 18.0
        }
      }
    }.onFailure {
      RoverSessionRepository.appendLog("GIS", "Import failed: ${it.message}")
    }
  }

  val exportLauncher = rememberLauncherForActivityResult(
    ActivityResultContracts.CreateDocument("*/*")
  ) { uri ->
    val fmt = pendingExport ?: return@rememberLauncherForActivityResult
    pendingExport = null
    if (uri == null) return@rememberLauncherForActivityResult
    runCatching {
      val payload = when (fmt) {
        PendingExportFormat.CSV -> SurveyFileInterop.exportRoverCsv(dataset)
        PendingExportFormat.GEOJSON -> SurveyFileInterop.exportGeoJson(dataset)
        PendingExportFormat.KML -> SurveyFileInterop.exportKml(dataset)
        PendingExportFormat.DXF -> SurveyFileInterop.exportDxf(dataset)
      }
      context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(payload) }
      RoverSessionRepository.appendLog("GIS", "Exported ${fmt.name} (${dataset.waypoints.size} pts)")
    }.onFailure {
      RoverSessionRepository.appendLog("GIS", "Export error: ${it.message}")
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

        // 5. GNSS breadcrumbs
        if (breadcrumbs.size >= 2) {
          val trackPath = Path()
          breadcrumbs.forEachIndexed { i, (lat, lon) ->
            val p = toScreen(lat, lon)
            if (i == 0) trackPath.moveTo(p.x, p.y) else trackPath.lineTo(p.x, p.y)
          }
          drawPath(trackPath, color = Color(0xFF40FFD8), style = Stroke(width = 2.5f))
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

        // 8. Rover Ground Tip ("R") + hAcc error circle + rotating dual-antenna crossbar
        if (t != null && abs(t.tipLat) > 0.0001) {
          val rPt = toScreen(t.tipLat, t.tipLon)
          val mpp = WebMercator.metersPerPixel(t.tipLat, zoom)
          val errPx = (t.hAccM / mpp).toFloat().coerceIn(8f, 160f)
          drawCircle(color = Color(0x3300FF66), radius = errPx, center = rPt)
          drawCircle(color = Color(0xFF00FF66), radius = errPx, center = rPt, style = Stroke(width = 2f))

          // Dual-antenna crossbar perpendicular / aligned to true heading
          val hdgRad = t.trueHdgDeg * PI / 180.0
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

      // Floating Top-Start Map Overlays: CTR R (auto-center on live Rover) + REC ON/OFF (0x86 SD route logger)
      val isConnected = conn.phase == FicConnectionPhase.CONNECTED
      val recActive = (inst.runtime["rec_active"] as? Boolean) ?: (telem?.recActive ?: false)
      Row(
        modifier = Modifier
          .align(Alignment.TopStart)
          .padding(6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
      ) {
        Surface(
          color = if (followRover) Color(0xFF0E6E3E) else Color(0xCC111827),
          shape = MaterialTheme.shapes.small,
          border = BorderStroke(1.dp, if (followRover) Color(0xFF34D399) else Color(0xFF475569)),
          modifier = Modifier.clickable { followRover = !followRover }
        ) {
          Text(
            text = if (followRover) "CTR R: ON" else "CTR R",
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
      }

      // Empty Offline MBTiles Hint Banner
      if (layer == BaseMapLayer.OFFLINE_MBTILES && mbTilesName == null) {
        Surface(
          modifier = Modifier
            .align(Alignment.TopCenter)
            .padding(top = 52.dp),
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
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
              horizontalArrangement = Arrangement.spacedBy(6.dp)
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
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
              horizontalArrangement = Arrangement.spacedBy(6.dp)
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
    }

    // Bottom Collapsible Map Controls Panel (above bottom nav bar)
    HorizontalDivider(color = Color(0xFF1E293B))
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .zIndex(1f)
        .background(Color(0xFF111827))
        .padding(horizontal = 8.dp, vertical = 4.dp),
      verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .clickable { controlsExpanded = !controlsExpanded }
          .padding(horizontal = 4.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
      ) {
        Text(
          text = "Map Controls (${layer.label} | ${dataset.name.substringAfterLast('/')})",
          color = Color(0xFFE2E8F0),
          fontWeight = FontWeight.SemiBold,
          maxLines = 1,
          softWrap = false,
          overflow = TextOverflow.Ellipsis,
          style = MaterialTheme.typography.labelSmall,
          modifier = Modifier.weight(1f)
        )
        Text(
          text = if (controlsExpanded) "[-]" else "[+]",
          color = Color(0xFF38BDF8),
          fontWeight = FontWeight.Bold,
          style = MaterialTheme.typography.labelSmall
        )
      }

      if (controlsExpanded) {
        val compactPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
        val chipColors = FilterChipDefaults.filterChipColors(
          containerColor = Color(0xFF1E293B),
          labelColor = Color(0xFFF8FAFC),
          selectedContainerColor = Color(0xFF0284C7),
          selectedLabelColor = Color.White
        )
        val outlinedColors = ButtonDefaults.outlinedButtonColors(
          contentColor = Color(0xFFF8FAFC),
          disabledContentColor = Color(0xFF94A3B8)
        )
        val tonalColors = ButtonDefaults.filledTonalButtonColors(
          containerColor = Color(0xFF1E3A5F),
          contentColor = Color.White,
          disabledContainerColor = Color(0xFF1B2636),
          disabledContentColor = Color(0xFF94A3B8)
        )
        val btnBorder = BorderStroke(1.dp, Color(0xFF64748B))

        Row(
          modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
          horizontalArrangement = Arrangement.spacedBy(6.dp),
          verticalAlignment = Alignment.CenterVertically
        ) {
          for (l in BaseMapLayer.entries) {
            val lbl = when {
              l == BaseMapLayer.OFFLINE_MBTILES && mbTilesName != null -> "MBT"
              l == BaseMapLayer.OFFLINE_MBTILES -> "MBTILES"
              else -> l.label
            }
            FilterChip(
              selected = layer == l,
              onClick = { RoverSessionRepository.setBaseMapLayer(l) },
              colors = chipColors,
              label = {
                Text(
                  text = lbl,
                  maxLines = 1,
                  softWrap = false,
                  overflow = TextOverflow.Ellipsis,
                  style = MaterialTheme.typography.labelSmall
                )
              }
            )
          }
        }

        Row(
          modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
          horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
          FilledTonalButton(
            onClick = { RoverSessionRepository.pullActiveCsvFromRover() },
            enabled = conn.phase == FicConnectionPhase.CONNECTED,
            shape = RoverButtonShape,
            colors = tonalColors,
            contentPadding = compactPadding
          ) { Text("Pull CSV", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) }

          Box {
            FilledTonalButton(
              onClick = {
                showFileSwitcher = true
                if (conn.phase == FicConnectionPhase.CONNECTED && roverSdFiles.isEmpty()) {
                  RoverSessionRepository.refreshRoverSdWaypointFiles()
                }
              },
              shape = RoverButtonShape,
              colors = tonalColors,
              contentPadding = compactPadding
            ) {
              val curShort = dataset.name.substringAfterLast('/').take(14)
              Text("WP: $curShort v", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            }
            DropdownMenu(
              expanded = showFileSwitcher,
              onDismissRequest = { showFileSwitcher = false },
              modifier = Modifier.background(Color(0xFF1E293B))
            ) {
              if (conn.phase == FicConnectionPhase.CONNECTED) {
                DropdownMenuItem(
                  text = { Text("Refresh SD File List", color = Color(0xFF38BDF8), fontWeight = FontWeight.Bold) },
                  onClick = { RoverSessionRepository.refreshRoverSdWaypointFiles() }
                )
                roverSdFiles.forEach { fname ->
                  val isActive = dataset.fromRoverSd &&
                    dataset.name.substringAfterLast('/').equals(fname, ignoreCase = true)
                  DropdownMenuItem(
                    text = {
                      Text(
                        text = "[SD] $fname${if (isActive) " *" else ""}",
                        color = if (isActive) Color(0xFF00FF7F) else Color(0xFFF8FAFC),
                        fontFamily = FontFamily.Monospace
                      )
                    },
                    onClick = {
                      showFileSwitcher = false
                      RoverSessionRepository.switchRoverWaypointFile(fname)
                    }
                  )
                }
              }
              localFiles.forEach { fname ->
                val isActive = !dataset.fromRoverSd &&
                  dataset.name.substringAfterLast('/').equals(fname, ignoreCase = true)
                DropdownMenuItem(
                  text = {
                    Text(
                      text = "[PH] $fname${if (isActive) " *" else ""}",
                      color = if (isActive) Color(0xFF00FF7F) else Color(0xFFF8FAFC),
                      fontFamily = FontFamily.Monospace
                    )
                  },
                  onClick = {
                    showFileSwitcher = false
                    RoverSessionRepository.loadLocalWaypointFile(fname)
                  }
                )
              }
              if (roverSdFiles.isEmpty() && localFiles.isEmpty()) {
                DropdownMenuItem(
                  text = { Text("No CSVs found yet", color = Color(0xFF94A3B8)) },
                  onClick = { showFileSwitcher = false }
                )
              }
            }
          }

          OutlinedButton(
            onClick = { importLauncher.launch(arrayOf("*/*")) },
            shape = RoverButtonShape,
            colors = outlinedColors,
            border = btnBorder,
            contentPadding = compactPadding
          ) { Text("Import GIS/MBT", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) }

          OutlinedButton(
            onClick = { showExportMenu = !showExportMenu },
            shape = RoverButtonShape,
            colors = outlinedColors,
            border = btnBorder,
            contentPadding = compactPadding
          ) { Text("Export", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) }

          OutlinedButton(
            onClick = {
              followRover = false
              val pts = dataset.waypoints
              if (pts.isNotEmpty()) {
                centerLat = pts.map { it.latitude }.average()
                centerLon = pts.map { it.longitude }.average()
                zoom = 17.5
              }
            },
            shape = RoverButtonShape,
            colors = outlinedColors,
            border = btnBorder,
            contentPadding = compactPadding
          ) { Text("Fit", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) }

          OutlinedButton(
            onClick = { RoverSessionRepository.clearBreadcrumbs() },
            shape = RoverButtonShape,
            colors = outlinedColors,
            border = btnBorder,
            contentPadding = compactPadding
          ) { Text("Clear Track", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) }
        }

        if (showExportMenu) {
          Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
          ) {
            for (fmt in PendingExportFormat.entries) {
              FilledTonalButton(
                onClick = {
                  showExportMenu = false
                  pendingExport = fmt
                  exportLauncher.launch(fmt.defaultFilename)
                },
                shape = RoverButtonShape,
                colors = tonalColors,
                contentPadding = compactPadding
              ) { Text(fmt.name, maxLines = 1, softWrap = false) }
            }
          }
        }
      }
    }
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

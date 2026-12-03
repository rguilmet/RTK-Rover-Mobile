package com.rtkrover.mobile.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.rtkrover.mobile.nav.GeodesicNavEngine
import com.rtkrover.mobile.service.RoverSessionRepository
import com.rtkrover.mobile.service.StakeoutKind
import com.rtkrover.mobile.ui.theme.RoverButtonShape
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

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
  strokeWidth: Float = 5f
) {
  val ux = sin(angleRadCwFromUp).toFloat()
  val uy = -cos(angleRadCwFromUp).toFloat()
  val tip = Offset(start.x + ux * lengthPx, start.y + uy * lengthPx)
  drawLine(color = color, start = start, end = tip, strokeWidth = strokeWidth)

  val headLen = 14f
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

  var audioExpanded by remember { mutableStateOf(false) }

  val target = guidance.activeTarget
  val tgtGuide = guidance.targetGuidance
  val lineGuide = guidance.lineStakeout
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
              .height(285.dp)
          ) {
            val c = Offset(size.width * 0.5f, size.height * 0.5f)
            val maxR = minOf(size.width, size.height) * 0.44f
            val rings = listOf(5.0f, 1.0f, 0.2f, 0.05f)
            val ringLabels = if (useImperial) listOf("16ft", "3ft", "0.7ft", "2in") else listOf("5m", "1m", "20cm", "5cm")
            val colors = listOf(Color(0xFF334155), Color(0xFF475569), Color(0xFF0EA5E9), Color(0xFF00FF7F))
            val tickPaint = android.graphics.Paint().apply {
              color = android.graphics.Color.LTGRAY
              textSize = 24f
              isAntiAlias = true
            }
            rings.forEachIndexed { i, ringM ->
              val rPx = maxR * (ringM / 5.0f).coerceAtLeast(0.10f)
              drawCircle(colors[i], radius = rPx, center = c, style = Stroke(width = 2.5f))
              drawContext.canvas.nativeCanvas.drawText(ringLabels[i], c.x + 6f, c.y - rPx + 20f, tickPaint)
            }
            drawLine(Color(0xFF1E293B), Offset(c.x - maxR, c.y), Offset(c.x + maxR, c.y), 2f)
            drawLine(Color(0xFF1E293B), Offset(c.x, c.y - maxR), Offset(c.x, c.y + maxR), 2f)

            val pxPerM = maxR / 5.0f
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
                strokeWidth = 3f,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f)
              )
              drawCircle(Color(0xFF00E5FF), radius = 7f, center = Offset(ax, ay))
              drawContext.canvas.nativeCanvas.drawText("A", ax + 10f, ay, tickPaint)
            }

            // Plot rover R relative to target B at center (north-up)
            val dE = -tgtGuide.dEastM
            val dN = -tgtGuide.dNorthM
            val rx = (c.x + dE * pxPerM).coerceIn(c.x - maxR, c.x + maxR)
            val ry = (c.y - dN * pxPerM).coerceIn(c.y - maxR, c.y + maxR)
            drawLine(Color(0xFF00E5FF), Offset(rx, ry), c, strokeWidth = 3f)

            // Barbed heading arrow aligned to true north
            val hdgDeg = telem?.trueHdgDeg ?: 0f
            val hdgValid = telem?.hdgValid ?: false
            val arrowColor = headingAlignColor(hdgDeg, tgtGuide.bearingDeg, hdgValid)
            drawBarbedArrow(
              start = Offset(rx, ry),
              angleRadCwFromUp = hdgDeg * PI / 180.0,
              lengthPx = 42f,
              color = arrowColor,
              strokeWidth = 4.5f
            )

            drawCircle(Color(0xFFFFEA00), radius = 11f, center = Offset(rx, ry))
            drawCircle(Color(0xFF00FF7F), radius = 8f, center = c)
            val markerPaint = android.graphics.Paint().apply {
              color = android.graphics.Color.WHITE
              textSize = 28f
              isFakeBoldText = true
              isAntiAlias = true
            }
            drawContext.canvas.nativeCanvas.drawText("B", c.x + 12f, c.y - 8f, markerPaint)
            drawContext.canvas.nativeCanvas.drawText("R", rx + 14f, ry + 18f, markerPaint)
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
            style = MaterialTheme.typography.bodySmall,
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
              .height(295.dp)
          ) {
            val midX = size.width * 0.5f
            val padTopY = 34f
            val padBotY = size.height - 34f
            val usableH = (padBotY - padTopY).coerceAtLeast(10f)
            val maxHalfW = (size.width * 0.44f).coerceAtLeast(10f)
            val dMax = maxOf(guidance.lineLogMaxM, 2.0)

            val tickPaint = android.graphics.Paint().apply {
              color = android.graphics.Color.LTGRAY
              textSize = 23f
              isAntiAlias = true
            }
            val labelPaint = android.graphics.Paint().apply {
              color = android.graphics.Color.WHITE
              textSize = 27f
              isFakeBoldText = true
              isAntiAlias = true
              setShadowLayer(4f, 1f, 1f, android.graphics.Color.BLACK)
            }

            // 1. Symmetric logarithmic reference grid ticks (matching Rover Tile 0 calc_log_x_px)
            val ticksM = if (useImperial) listOf(0.9144 to "3ft", 9.144 to "30ft") else listOf(1.0 to "1m", 10.0 to "10m")
            for ((tickDist, tickLbl) in ticksM) {
              if (tickDist <= dMax) {
                val frac = GeodesicNavEngine.logScaleXteNorm(tickDist, dMax)
                val dx = frac * maxHalfW
                drawLine(Color(0xFF1E293B), Offset(midX - dx, padTopY), Offset(midX - dx, padBotY), 2f)
                drawLine(Color(0xFF1E293B), Offset(midX + dx, padTopY), Offset(midX + dx, padBotY), 2f)
                drawContext.canvas.nativeCanvas.drawText(tickLbl, midX - dx - 14f, size.height - 8f, tickPaint)
                drawContext.canvas.nativeCanvas.drawText(tickLbl, midX + dx - 14f, size.height - 8f, tickPaint)
              }
            }
            drawLine(Color(0xFF0F172A), Offset(midX - maxHalfW, padTopY), Offset(midX - maxHalfW, padBotY), 2f)
            drawLine(Color(0xFF0F172A), Offset(midX + maxHalfW, padTopY), Offset(midX + maxHalfW, padBotY), 2f)

            // 2. Vertical A-B-R auto-framing (all 3: A, B, and R remain inside viewport)
            val lenM = maxOf(lineGuide?.totalLengthM ?: 10.0, 0.1)
            val stationM = lineGuide?.stationM ?: (lenM * 0.5)
            val yMin = minOf(0.0, minOf(lenM, stationM))
            val yMax = maxOf(lenM, stationM)
            val ySpan = (yMax - yMin).coerceAtLeast(0.1)
            fun yForAlong(s: Double): Float = padBotY - ((s - yMin) / ySpan).toFloat() * usableH

            val yA = yForAlong(0.0)
            val yB = yForAlong(lenM)
            val yFoot = yForAlong(stationM)

            // Solid deed line A <-> B
            drawLine(
              color = Color(0xFF00E5FF),
              start = Offset(midX, yA),
              end = Offset(midX, yB),
              strokeWidth = 5.5f
            )
            // Dashed overrun/underrun centerline extension when R is behind A or past B
            val dashExt = PathEffect.dashPathEffect(floatArrayOf(12f, 8f), 0f)
            if (stationM < 0.0) {
              drawLine(
                color = Color(0xFF38BDF8),
                start = Offset(midX, yA),
                end = Offset(midX, yFoot),
                strokeWidth = 3f,
                pathEffect = dashExt
              )
            } else if (stationM > lenM) {
              drawLine(
                color = Color(0xFF38BDF8),
                start = Offset(midX, yB),
                end = Offset(midX, yFoot),
                strokeWidth = 3f,
                pathEffect = dashExt
              )
            }

            // 3. Plot Rover R + Perpendicular Tie R->Foot + Hypotenuse R->B
            val xteNorm = GeodesicNavEngine.logScaleXteNorm(offsetM, dMax)
            val rx = midX + xteNorm * maxHalfW
            val ry = yFoot
            val onLine = abs(offsetM) < 0.05
            val tieColor = if (onLine) Color(0xFF00FF7F) else Color(0xFFFFB300)

            drawLine(tieColor, Offset(rx, ry), Offset(midX, yFoot), strokeWidth = 3.5f)
            drawCircle(tieColor, radius = 5.5f, center = Offset(midX, yFoot))

            drawLine(
              color = Color(0xAAFFEA00),
              start = Offset(rx, ry),
              end = Offset(midX, yB),
              strokeWidth = 2.5f,
              pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f)
            )

            // Point A marker & label
            val aFill = if (target.fromHere) Color(0xFFFF9800) else Color(0xFF00E5FF)
            drawCircle(Color.Black, radius = 10f, center = Offset(midX, yA))
            drawCircle(aFill, radius = 7f, center = Offset(midX, yA))
            drawContext.canvas.nativeCanvas.drawText(
              if (target.fromHere) "A:HERE" else "A:${target.labelA}",
              midX + 12f,
              (yA + 6f).coerceIn(24f, size.height - 10f),
              labelPaint
            )

            // Point B marker & label
            drawCircle(Color.Black, radius = 12f, center = Offset(midX, yB))
            drawCircle(Color(0xFF00FF7F), radius = 8.5f, center = Offset(midX, yB))
            drawContext.canvas.nativeCanvas.drawText(
              "B:${target.labelB}",
              midX + 12f,
              (yB - 8f).coerceIn(22f, size.height - 22f),
              labelPaint
            )

            // Color-coded barbed heading vector rotated into line frame (A->B = UP)
            val hdgDeg = telem?.trueHdgDeg ?: 0f
            val lineBrg = lineGuide?.lineBearingDeg ?: 0f
            val relHdgRad = ((hdgDeg - lineBrg) * PI / 180.0)
            val arrowCol = headingAlignColor(hdgDeg, tgtGuide?.bearingDeg ?: lineBrg, telem?.hdgValid ?: false)
            drawBarbedArrow(
              start = Offset(rx, ry),
              angleRadCwFromUp = relHdgRad,
              lengthPx = 46f,
              color = arrowCol,
              strokeWidth = 5f
            )

            // Rover tip marker & label
            drawCircle(Color.Black, radius = 13f, center = Offset(rx, ry))
            drawCircle(Color(0xFFFFEA00), radius = 9.5f, center = Offset(rx, ry))
            drawContext.canvas.nativeCanvas.drawText("R", rx + 14f, ry + 10f, labelPaint)
          }
          Text(
            text = if (tgtGuide != null) {
              "Brg ${String.format(Locale.US, "%.1f", tgtGuide.bearingDeg)} deg | Hdg ${String.format(Locale.US, "%.1f", telem?.trueHdgDeg ?: 0f)} deg"
            } else {
              "Tap a corner or boundary segment on Map to start stakeout"
            },
            color = Color(0xFFE2E8F0),
            fontFamily = FontFamily.Monospace,
            style = MaterialTheme.typography.bodySmall,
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
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.weight(1f)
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
              "Sta:%s (%+.0f%%)  Rem:%s  XTE:%s %s",
              stStr,
              lineGuide.pctComplete,
              remStr,
              xteStr,
              side
            ),
            color = if (abs(lineGuide.offsetM) < 0.05) Color(0xFF6EE7B7) else Color(0xFFFDE68A),
            fontFamily = FontFamily.Monospace,
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
          )
        }

        Row(
          modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
          horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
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

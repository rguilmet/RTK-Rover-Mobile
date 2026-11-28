package com.rtkrover.mobile.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.rtkrover.mobile.nav.GeodesicNavEngine
import com.rtkrover.mobile.service.RoverSessionRepository
import com.rtkrover.mobile.service.StakeoutKind
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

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

  val target = guidance.activeTarget
  val tgtGuide = guidance.targetGuidance
  val lineGuide = guidance.lineStakeout

  Column(
    modifier = Modifier
      .fillMaxSize()
      .background(Color(0xFF0B1016))
      .padding(12.dp)
      .verticalScroll(rememberScrollState()),
    verticalArrangement = Arrangement.spacedBy(10.dp)
  ) {
    // 1. Target & RTK Header
    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF151E29))) {
      Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          val modePrefix = if (target.fromHere) "A: HERE" else "A: DEED"
          Text(
            text = "$modePrefix  ->  ${target.labelB}",
            color = Color.White,
            fontWeight = FontWeight.Bold,
            style = MaterialTheme.typography.titleMedium
          )
          val fixBadgeColor = when (telem?.fixType) {
            4 -> Color(0xFF0E8A4E)
            5 -> Color(0xFFB06D00)
            else -> Color(0xFF4B5563)
          }
          Surface(color = fixBadgeColor, shape = MaterialTheme.shapes.small) {
            Text(
              text = telem?.fixLabel ?: "OFFLINE",
              color = Color.White,
              fontWeight = FontWeight.Bold,
              modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
              style = MaterialTheme.typography.labelMedium
            )
          }
        }

        val hAccTxt = telem?.let { GeodesicNavEngine.formatDistance(it.hAccM.toDouble(), useImperial) } ?: "--"
        val distTxt = tgtGuide?.let { GeodesicNavEngine.formatDistance(it.distanceM, useImperial) } ?: "--"
        Text(
          text = "Dist: $distTxt  |  hAcc: $hAccTxt  |  Mode: ${if (guidance.inBullseye) "BULLSEYE (<4.8m)" else "LINE-UP"}",
          color = Color(0xFF93C5FD),
          fontFamily = FontFamily.Monospace,
          style = MaterialTheme.typography.bodySmall
        )

        if (lineGuide != null && lineGuide.valid) {
          val aStr = GeodesicNavEngine.formatDistance(lineGuide.stationM, useImperial)
          val remStr = GeodesicNavEngine.formatDistance(lineGuide.remainingM, useImperial)
          val xteStr = GeodesicNavEngine.formatDistance(abs(lineGuide.offsetM), useImperial)
          val side = when {
            abs(lineGuide.offsetM) < 0.02 -> "ON"
            lineGuide.offsetM < 0 -> "R"
            else -> "L"
          }
          Text(
            text = String.format(
              Locale.US,
              "A:%+.0f%% (%s) | Line->B:%s | XTE:%s %s",
              lineGuide.pctComplete,
              aStr,
              remStr,
              xteStr,
              side
            ),
            color = Color(0xFF6EE7B7),
            fontFamily = FontFamily.Monospace,
            style = MaterialTheme.typography.labelMedium
          )
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          if (target.kind == StakeoutKind.REMOTE_LINE) {
            FilledTonalButton(onClick = { RoverSessionRepository.swapLineEnds() }) {
              Text("SWAP A<->B")
            }
          }
          if (target.kind == StakeoutKind.REMOTE_POINT || target.kind == StakeoutKind.REMOTE_LINE) {
            OutlinedButton(onClick = { RoverSessionRepository.clearRemoteGuidance() }) {
              Text("Restore CSV", color = Color.White)
            }
          }
        }
      }
    }

    // 2. Unified Canvas: Bullseye (<4.8m / >5.3m hysteresis) or Line-Up Log-Scale Triangle
    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF101720))) {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .padding(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally
      ) {
        if (guidance.inBullseye && tgtGuide != null) {
          Text(
            "BULLSEYE  ${GeodesicNavEngine.formatDistance(tgtGuide.distanceM, useImperial)}",
            color = if (tgtGuide.distanceM < 0.05) Color(0xFF00FF7F) else Color(0xFFFFEA00),
            fontWeight = FontWeight.Bold,
            style = MaterialTheme.typography.titleLarge
          )
          Spacer(Modifier.height(8.dp))
          Canvas(
            modifier = Modifier
              .fillMaxWidth()
              .height(270.dp)
          ) {
            val c = Offset(size.width * 0.5f, size.height * 0.5f)
            val maxR = minOf(size.width, size.height) * 0.45f
            val rings = listOf(5.0f, 1.0f, 0.2f, 0.05f)
            val colors = listOf(Color(0xFF334155), Color(0xFF475569), Color(0xFF0EA5E9), Color(0xFF00FF7F))
            rings.forEachIndexed { i, ringM ->
              val rPx = maxR * (ringM / 5.0f).coerceAtLeast(0.12f)
              drawCircle(colors[i], radius = rPx, center = c, style = Stroke(width = 3f))
            }
            drawLine(Color(0xFF1E293B), Offset(c.x - maxR, c.y), Offset(c.x + maxR, c.y), 2f)
            drawLine(Color(0xFF1E293B), Offset(c.x, c.y - maxR), Offset(c.x, c.y + maxR), 2f)

            // Plot rover relative to target B at center (north-up)
            val dE = -tgtGuide.dEastM
            val dN = -tgtGuide.dNorthM
            val pxPerM = maxR / 5.0f
            val rx = (c.x + dE * pxPerM).coerceIn(c.x - maxR, c.x + maxR)
            val ry = (c.y - dN * pxPerM).coerceIn(c.y - maxR, c.y + maxR)
            drawLine(Color(0xFF00E5FF), Offset(rx, ry), c, strokeWidth = 3f)
            drawCircle(Color(0xFFFFEA00), radius = 12f, center = Offset(rx, ry))
            drawCircle(Color(0xFF00FF7F), radius = 8f, center = c)
          }
          Text(
            String.format(
              Locale.US,
              "Move: %s N/S, %s E/W",
              GeodesicNavEngine.formatDistance(abs(tgtGuide.dNorthM.toDouble()), useImperial) +
                if (tgtGuide.dNorthM >= 0) " N" else " S",
              GeodesicNavEngine.formatDistance(abs(tgtGuide.dEastM.toDouble()), useImperial) +
                if (tgtGuide.dEastM >= 0) " E" else " W"
            ),
            color = Color.White,
            fontFamily = FontFamily.Monospace
          )
        } else {
          val offsetM = lineGuide?.offsetM ?: 0.0
          val cue = GeodesicNavEngine.steeringChevronTier(offsetM)
          Text(
            cue,
            color = if (abs(offsetM) < 0.05) Color(0xFF00FF7F) else Color(0xFFFFB300),
            fontWeight = FontWeight.ExtraBold,
            style = MaterialTheme.typography.titleLarge
          )
          Spacer(Modifier.height(8.dp))
          Canvas(
            modifier = Modifier
              .fillMaxWidth()
              .height(270.dp)
          ) {
            val midX = size.width * 0.5f
            val topY = 24f
            val botY = size.height - 24f
            // Centered A->B reference deed line
            drawLine(
              color = Color(0xFF00E5FF),
              start = Offset(midX, topY),
              end = Offset(midX, botY),
              strokeWidth = 5f,
              pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 8f), 0f)
            )
            // Log-scale triangle envelope widening toward bottom
            val tri = Path().apply {
              moveTo(midX, topY)
              lineTo(24f, botY)
              lineTo(size.width - 24f, botY)
              close()
            }
            drawPath(tri, Color(0xFF334155), style = Stroke(width = 2.5f))

            val xteNorm = GeodesicNavEngine.logScaleXteNorm(offsetM, logMaxM = 30.0)
            val rx = midX + xteNorm * (size.width * 0.42f)
            val pct = (lineGuide?.pctComplete ?: 50f).coerceIn(0f, 100f) / 100f
            val ry = botY - pct * (botY - topY)

            // R -> B heading vector
            val hdgDeg = telem?.trueHdgDeg ?: 0f
            val lineBrg = lineGuide?.lineBearingDeg ?: 0f
            val relHdgRad = ((hdgDeg - lineBrg) * PI / 180.0)
            val ax = rx + (sin(relHdgRad) * 48.0).toFloat()
            val ay = ry - (cos(relHdgRad) * 48.0).toFloat()
            drawLine(Color(0xFFFFEA00), Offset(rx, ry), Offset(ax, ay), strokeWidth = 5f)
            drawCircle(Color(0xFF00FF7F), radius = 14f, center = Offset(rx, ry))
          }
          Text(
            if (tgtGuide != null) {
              "Brg ${String.format(Locale.US, "%.0f", tgtGuide.bearingDeg)} deg | Hdg ${String.format(Locale.US, "%.0f", telem?.trueHdgDeg ?: 0f)} deg"
            } else {
              "Select a waypoint or line from the Map tab to start stakeout"
            },
            color = Color(0xFFCBD5E1),
            fontFamily = FontFamily.Monospace,
            style = MaterialTheme.typography.bodySmall
          )
        }
      }
    }

    // 3. Phone Audio + Unit Controls Card
    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF151E29))) {
      Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Phone Stakeout Audio & Units", color = Color.White, fontWeight = FontWeight.Bold)
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Button(
            onClick = { RoverSessionRepository.setPhoneAudioEnabled(!phoneAudio) },
            colors = ButtonDefaults.buttonColors(
              containerColor = if (phoneAudio) Color(0xFF0E8A4E) else Color(0xFF334155)
            )
          ) {
            Text(if (phoneAudio) "Phone Audio ON (Rover Muted)" else "Phone Audio OFF")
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
            Text("TTS Voice ", color = Color(0xFFD1D5DB), style = MaterialTheme.typography.bodySmall)
            Switch(checked = ttsOn, onCheckedChange = { RoverSessionRepository.setTtsEnabled(it) })
          }
          Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Geiger L/R ", color = Color(0xFFD1D5DB), style = MaterialTheme.typography.bodySmall)
            Switch(checked = geigerOn, onCheckedChange = { RoverSessionRepository.setGeigerEnabled(it) })
          }
        }
      }
    }
  }
}

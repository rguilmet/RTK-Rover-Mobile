package com.rtkrover.mobile.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.fic.ble.sdk.FicConnectionPhase
import com.rtkrover.mobile.service.RoverSessionRepository
import com.rtkrover.mobile.ui.theme.RoverButtonShape
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

private val COMPASS_LABELS = listOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")
private val COMPASS_ANGLES_DEG = listOf(0f, 45f, 90f, 135f, 180f, 225f, 270f, 315f)

/**
 * Dedicated Course-Up Dual-Antenna Compass Ring & 2D Pole Plumb Bubble Level
 * mirroring Rover `Tile 3` (`ui_tile3_compass.c`).
 */
@Composable
fun CompassLevelScreen() {
  val context = LocalContext.current
  RoverSessionRepository.ensureInitialized(context)

  val conn by RoverSessionRepository.bleClient.connectionState.collectAsState()
  val telem by RoverSessionRepository.telemetry.collectAsState()
  val isConnected = conn.phase == FicConnectionPhase.CONNECTED

  val t = telem
  val hdgDeg = t?.trueHdgDeg ?: 0f
  val hdgValid = t?.hdgValid ?: false
  val pitchDeg = t?.beamPitchDeg ?: 0f
  val rollDeg = t?.beamRollDeg ?: 0f
  val blLenM = t?.blLenM ?: 0f
  val blPitchDeg = t?.blPitchDeg ?: 0f
  val tiltMag = hypot(pitchDeg.toDouble(), rollDeg.toDouble()).toFloat()

  val bubbleCol = when {
    tiltMag < 2.0f -> Color(0xFF00FF44)
    tiltMag < 5.0f -> Color(0xFFFFB300)
    else -> Color(0xFFFF5252)
  }

  val btnPad = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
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
    // 1. Heading & Baseline Card + Course-Up Rotating Compass Ring / Bubble Level Canvas
    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF101720))) {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .padding(10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)
      ) {
        Text(
          text = if (t != null && (hdgValid || hdgDeg > 0.01f)) {
            String.format(Locale.US, "Heading: %.1f deg [%s]", hdgDeg, t.hdgSrcTag)
          } else {
            "Heading: ---.- deg [---]"
          },
          color = Color.White,
          fontWeight = FontWeight.Bold,
          style = MaterialTheme.typography.titleLarge,
          maxLines = 1,
          softWrap = false,
          overflow = TextOverflow.Ellipsis
        )

        Text(
          text = if (t != null) {
            String.format(
              Locale.US,
              "Baseline: %.3f m | BL Pitch: %+.1f deg | %s",
              blLenM,
              blPitchDeg,
              t.slaveFixLabel
            )
          } else {
            "Baseline: -- m | BL Pitch: -- deg | SLV OFF"
          },
          color = Color(0xFF00FFAA),
          fontFamily = FontFamily.Monospace,
          style = MaterialTheme.typography.bodySmall,
          maxLines = 1,
          softWrap = false,
          overflow = TextOverflow.Ellipsis
        )

        Text(
          text = "^ HDG (Course-Up)",
          color = Color(0xFF00FF88),
          fontWeight = FontWeight.Bold,
          style = MaterialTheme.typography.labelSmall
        )

        Canvas(
          modifier = Modifier
            .fillMaxWidth()
            .height(270.dp)
        ) {
          val c = Offset(size.width * 0.5f, size.height * 0.5f)
          val outerR = minOf(size.width, size.height) * 0.46f

          // Outer dark-emerald level dial matching Rover Tile 3
          drawCircle(Color(0xFF1A2421), radius = outerR, center = c)
          drawCircle(Color(0xFF3B6E5C), radius = outerR, center = c, style = Stroke(4f))

          // 5 deg intermediate ring + 2 deg inner plumb bullseye ring
          drawCircle(Color(0xFF2B4C40), radius = outerR * 0.50f, center = c, style = Stroke(2f))
          drawCircle(Color.White, radius = outerR * 0.20f, center = c, style = Stroke(3f))

          // Crosshairs
          drawLine(Color(0xFF284339), Offset(c.x - outerR, c.y), Offset(c.x + outerR, c.y), 2f)
          drawLine(Color(0xFF284339), Offset(c.x, c.y - outerR), Offset(c.x, c.y + outerR), 2f)

          // Fixed 12 o'clock course-up tick mark
          drawLine(
            color = Color(0xFF00FF88),
            start = Offset(c.x, c.y - outerR - 8f),
            end = Offset(c.x, c.y - outerR + 8f),
            strokeWidth = 5f
          )

          // Rotating 8-point Compass Ring (Course-Up: angle = cardinalDeg - hdgDeg)
          val ringR = outerR * 0.84f
          val redPaint = android.graphics.Paint().apply {
            color = android.graphics.Color.rgb(0xEF, 0x44, 0x44)
            textSize = 32f
            isFakeBoldText = true
            textAlign = android.graphics.Paint.Align.CENTER
            isAntiAlias = true
          }
          val cardPaint = android.graphics.Paint().apply {
            color = android.graphics.Color.WHITE
            textSize = 27f
            isFakeBoldText = true
            textAlign = android.graphics.Paint.Align.CENTER
            isAntiAlias = true
          }
          val interPaint = android.graphics.Paint().apply {
            color = android.graphics.Color.rgb(0x94, 0xA3, 0xB8)
            textSize = 24f
            textAlign = android.graphics.Paint.Align.CENTER
            isAntiAlias = true
          }

          for (i in COMPASS_LABELS.indices) {
            val relRad = ((COMPASS_ANGLES_DEG[i] - hdgDeg) * PI / 180.0)
            val lx = c.x + (sin(relRad) * ringR).toFloat()
            val ly = c.y - (cos(relRad) * ringR).toFloat()
            val paint = when {
              i == 0 -> redPaint
              i % 2 == 0 -> cardPaint
              else -> interPaint
            }
            val fm = paint.fontMetrics
            val baselineOffset = -(fm.ascent + fm.descent) * 0.5f
            drawContext.canvas.nativeCanvas.drawText(COMPASS_LABELS[i], lx, ly + baselineOffset, paint)
          }

          // Live Plumb Bubble Dot (10 deg full radius)
          val pxPerDeg = outerR / 10f
          val rawBx = c.x + rollDeg * pxPerDeg
          val rawBy = c.y - pitchDeg * pxPerDeg
          val dx = rawBx - c.x
          val dy = rawBy - c.y
          val magPx = hypot(dx.toDouble(), dy.toDouble()).toFloat()
          val maxTravel = outerR * 0.88f
          val bx: Float
          val by: Float
          if (magPx > maxTravel && magPx > 0.001f) {
            val scale = maxTravel / magPx
            bx = c.x + dx * scale
            by = c.y + dy * scale
          } else {
            bx = rawBx
            by = rawBy
          }
          drawCircle(Color.Black, radius = 16f, center = Offset(bx, by))
          drawCircle(bubbleCol, radius = 13f, center = Offset(bx, by))
        }

        Text(
          text = String.format(
            Locale.US,
            "Pitch: %+.1f deg  |  Roll: %+.1f deg  |  Total: %.1f deg",
            pitchDeg,
            rollDeg,
            tiltMag
          ),
          color = bubbleCol,
          fontFamily = FontFamily.Monospace,
          fontWeight = FontWeight.SemiBold,
          style = MaterialTheme.typography.bodyMedium,
          maxLines = 1,
          softWrap = false,
          overflow = TextOverflow.Ellipsis
        )
      }
    }

    // 2. Sensor Calibration Controls (0x89)
    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF151E29))) {
      Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Level & Magnetometer Calibration (0x89)", color = Color(0xFFF8FAFC), fontWeight = FontWeight.Bold)
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
          horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
          FilledTonalButton(
            onClick = { RoverSessionRepository.triggerSensorCal("tare") },
            enabled = isConnected,
            shape = RoverButtonShape,
            colors = tonalColors,
            contentPadding = btnPad
          ) { Text("TARE LEVEL", maxLines = 1, softWrap = false) }

          FilledTonalButton(
            onClick = { RoverSessionRepository.triggerSensorCal("mag_cal_start_or_finish") },
            enabled = isConnected,
            shape = RoverButtonShape,
            colors = tonalColors,
            contentPadding = btnPad
          ) { Text("CAL MAG", maxLines = 1, softWrap = false) }

          OutlinedButton(
            onClick = { RoverSessionRepository.triggerSensorCal("mag_cal_cancel") },
            enabled = isConnected,
            shape = RoverButtonShape,
            colors = outlinedColors,
            border = btnBorder,
            contentPadding = btnPad
          ) { Text("Cancel Cal", maxLines = 1, softWrap = false) }
        }
      }
    }
  }
}

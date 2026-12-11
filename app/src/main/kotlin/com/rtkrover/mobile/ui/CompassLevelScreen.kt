package com.rtkrover.mobile.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fic.ble.sdk.FicConnectionPhase
import com.rtkrover.mobile.service.RoverSessionRepository
import com.rtkrover.mobile.ui.theme.RoverButtonShape
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

private val CARDINAL_MAP = mapOf(
  0 to "N",
  90 to "E",
  180 to "S",
  270 to "W"
)

private val INTERCARDINAL_ANGLES = listOf(45 to "NE", 135 to "SE", 225 to "SW", 315 to "NW")

/**
 * Course-up dual-antenna precision compass bezel + integrated 2D pole plumb bubble level
 * with Rover-synchronized TARE LEVEL / RESET TARE and CAL MAG / CANCEL CAL + progress bar.
 */
@Composable
fun CompassLevelScreen() {
  val context = LocalContext.current
  RoverSessionRepository.ensureInitialized(context)

  val conn by RoverSessionRepository.bleClient.connectionState.collectAsState()
  val inst by RoverSessionRepository.bleClient.instrumentState.collectAsState()
  val telem by RoverSessionRepository.telemetry.collectAsState()
  val useImperial by RoverSessionRepository.useImperialUnits.collectAsState()
  val isConnected = conn.phase == FicConnectionPhase.CONNECTED

  val t = telem
  val hdgDeg = t?.trueHdgDeg ?: 0f
  val hdgValid = t?.hdgValid ?: false
  val pitchDeg = t?.beamPitchDeg ?: 0f
  val rollDeg = t?.beamRollDeg ?: 0f
  val blLenM = t?.blLenM ?: 0f
  val blPitchDeg = t?.blPitchDeg ?: 0f
  val tiltMag = hypot(pitchDeg.toDouble(), rollDeg.toDouble()).toFloat()

  val levelTareActive = t?.levelTareActive ?: (inst.runtime["level_tare_active"] as? Boolean ?: false)
  val magCalCollecting = t?.magCalCollecting ?: (inst.runtime["mag_cal_active"] as? Boolean ?: false)
  val magCalValid = t?.magCalValid ?: false
  val magCalPct = (t?.magCalPct ?: 0).coerceIn(0, 100)

  val bubbleCol = when {
    tiltMag < 2.0f -> Color(0xFF00FF44)
    tiltMag < 5.0f -> Color(0xFFFFB300)
    else -> Color(0xFFFF5252)
  }

  val btnPad = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
  val tonalColors = ButtonDefaults.filledTonalButtonColors(
    containerColor = Color(0xFF1E3A5F),
    contentColor = Color.White,
    disabledContainerColor = Color(0xFF1B2636),
    disabledContentColor = Color(0xFF94A3B8)
  )

  Column(
    modifier = Modifier
      .fillMaxSize()
      .background(Color(0xFF0B1016))
      .padding(8.dp)
      .verticalScroll(rememberScrollState()),
    verticalArrangement = Arrangement.spacedBy(8.dp)
  ) {
    // 1. Heading & Baseline Card + Precision Course-Up Surveying Compass & Bubble Level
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

        val blStr = formatBaselineHeader(blLenM.toDouble(), useImperial)
        val blMagText = when {
          t != null && t.isPhoneSource -> String.format(
            Locale.US,
            "Phone Rotation Vector | Decl:%+.1fd | Mag:%s%s",
            t.phoneDeclinationDeg,
            t.phoneMagAccuracyLabel,
            if (t.magAnomaly) " [CAL]" else ""
          )
          t != null && t.magAnomaly -> String.format(
            Locale.US,
            "BL:%s P:%+.1fd | Mag:%.1fuT [IRON]",
            blStr,
            blPitchDeg,
            t.magTotalUt
          )
          t != null && t.magPresent && t.magTotalUt > 0.1f -> String.format(
            Locale.US,
            "BL:%s P:%+.1fd | Mag:%.1fuT Tare:%+.1f%s%s",
            blStr,
            blPitchDeg,
            t.magTotalUt,
            t.magTareOffsetDeg,
            if (t.magTrueNorthValid) "*" else "",
            if (t.magCalValid) "E" else ""
          )
          t != null -> String.format(
            Locale.US,
            "BL:%s | BL Pitch:%+.1f deg | %s",
            blStr,
            blPitchDeg,
            t.slaveFixLabel
          )
          else -> "BL:-- | Mag:-- uT | Tare:--"
        }
        val blMagColor = when {
          t?.magAnomaly == true -> Color(0xFFF97316)
          t?.isPhoneSource == true -> Color(0xFF38BDF8)
          else -> Color(0xFF00FFAA)
        }

        Text(
          text = blMagText,
          color = blMagColor,
          fontFamily = FontFamily.Monospace,
          fontSize = 11.5.sp,
          lineHeight = 14.sp,
          maxLines = 1,
          softWrap = false,
          overflow = TextOverflow.Ellipsis
        )

        val baroAltStr = if (t != null) {
          if (useImperial) {
            String.format(Locale.US, "%.1fft", t.baroRelM * 3.280839895)
          } else {
            String.format(Locale.US, "%.2fm", t.baroRelM)
          }
        } else {
          "--"
        }
        val baroText = when {
          t != null && t.isPhoneSource -> if (t.fixType == 1) {
            String.format(
              Locale.US,
              "[PHONE %s] SVs:%d | %s",
              t.phoneProviderLabel.ifBlank { "GNSS" },
              t.sv1,
              formatAccuracyHeader(t.hAccM.toDouble(), useImperial)
            )
          } else {
            "[PHONE SENSORS] Acquiring GNSS fix..."
          }
          t != null && t.pressureHpa > 100f -> {
            val busTag = if (t.beam10DofValid) {
              if (t.beam10DofBusI2c1) "BEAM I2C1" else "BEAM I2C0"
            } else {
              "BARO"
            }
            val altTag = if (t.baroBiasValid) "Alt:${baroAltStr}*" else "Alt:$baroAltStr"
            val focSuffix = if (t.beam10DofValid) {
              if (t.beamGyroFocLocked) " | FOC" else " | FOC.."
            } else {
              ""
            }
            String.format(Locale.US, "[%s] %.1fhPa | %s%s", busTag, t.pressureHpa, altTag, focSuffix)
          }
          t != null -> String.format(
            Locale.US,
            "[%s] Baro: -- hPa | Alt: --",
            if (t.beam10DofValid) "BEAM 10DOF" else "LCD IMU"
          )
          else -> "[BEAM] Baro: -- hPa | Alt: --"
        }

        Text(
          text = baroText,
          color = Color(0xFF00D8FF),
          fontFamily = FontFamily.Monospace,
          fontSize = 11.5.sp,
          lineHeight = 14.sp,
          maxLines = 1,
          softWrap = false,
          overflow = TextOverflow.Ellipsis
        )

        val northRef = if ((isConnected || t?.isPhoneSource == true) && t != null) t.northReferenceLabel else "--"
        val (northBg, northBorder, northText) = when (northRef) {
          "TN" -> Triple(Color(0xFF0F5132), Color(0xFF10B981), Color(0xFF00FF88))
          "MN" -> Triple(Color(0xFF92400E), Color(0xFFF59E0B), Color(0xFFFDE68A))
          else -> Triple(Color(0xFF1E293B), Color(0xFF475569), Color(0xFF94A3B8))
        }

        Box(
          modifier = Modifier
            .fillMaxWidth()
            .height(292.dp)
        ) {
          Canvas(
            modifier = Modifier.fillMaxSize()
          ) {
          val c = Offset(size.width * 0.5f, size.height * 0.5f + 4.dp.toPx())
          val outerR = minOf(size.width, size.height) * 0.45f
          val trackR = outerR * 0.87f
          val innerR = outerR * 0.56f

          // Outer metallic compass bezel
          drawCircle(Color(0xFF0B131E), radius = outerR, center = c)
          drawCircle(Color(0xFF475569), radius = outerR, center = c, style = Stroke(width = 2.5.dp.toPx()))
          drawCircle(Color(0xFF334155), radius = trackR, center = c, style = Stroke(width = 1.dp.toPx()))

          // Fixed 12 o'clock lubber triangle (course-up index)
          val lubberTipY = c.y - outerR + 3.dp.toPx()
          val lubberBaseY = c.y - outerR - 8.dp.toPx()
          val lubberHalfW = 6.dp.toPx()
          val lubberPath = Path().apply {
            moveTo(c.x, lubberTipY)
            lineTo(c.x - lubberHalfW, lubberBaseY)
            lineTo(c.x + lubberHalfW, lubberBaseY)
            close()
          }
          drawPath(lubberPath, color = Color(0xFF00FF88))

          // Rotating 8-point compass rose rays behind inner glass well
          withTransform({
            rotate(degrees = -hdgDeg, pivot = c)
          }) {
            for (k in 0 until 8) {
              val ang = k * (PI / 4.0)
              val sideAngL = ang - 0.14
              val sideAngR = ang + 0.14
              val tipLen = if (k % 2 == 0) trackR * 0.94f else innerR * 1.24f
              val midLen = innerR * 1.05f
              val tip = Offset(c.x + (sin(ang) * tipLen).toFloat(), c.y - (cos(ang) * tipLen).toFloat())
              val shoulderL = Offset(c.x + (sin(sideAngL) * midLen).toFloat(), c.y - (cos(sideAngL) * midLen).toFloat())
              val shoulderR = Offset(c.x + (sin(sideAngR) * midLen).toFloat(), c.y - (cos(sideAngR) * midLen).toFloat())

              val leftPath = Path().apply {
                moveTo(c.x, c.y)
                lineTo(shoulderL.x, shoulderL.y)
                lineTo(tip.x, tip.y)
                close()
              }
              val rightPath = Path().apply {
                moveTo(c.x, c.y)
                lineTo(tip.x, tip.y)
                lineTo(shoulderR.x, shoulderR.y)
                close()
              }
              when {
                k == 0 -> {
                  drawPath(leftPath, color = Color(0xFFEF4444))
                  drawPath(rightPath, color = Color(0xFF991B1B))
                }
                k % 2 == 0 -> {
                  drawPath(leftPath, color = Color(0xFF64748B))
                  drawPath(rightPath, color = Color(0xFF334155))
                }
                else -> {
                  drawPath(leftPath, color = Color(0xFF334155))
                  drawPath(rightPath, color = Color(0xFF1E293B))
                }
              }
            }
          }

          // Rotating 5-deg / 15-deg / 30-deg bezel graduation ticks
          for (deg in 0 until 360 step 5) {
            val relRad = ((deg - hdgDeg) * PI / 180.0)
            val ux = sin(relRad).toFloat()
            val uy = -cos(relRad).toFloat()
            val isMajor = (deg % 30 == 0)
            val isMed = (deg % 15 == 0)
            val rIn = when {
              isMajor -> outerR * 0.88f
              isMed -> outerR * 0.91f
              else -> outerR * 0.94f
            }
            val tickCol = when {
              deg == 0 -> Color(0xFFEF4444)
              isMajor -> Color(0xFFE2E8F0)
              isMed -> Color(0xFF94A3B8)
              else -> Color(0xFF475569)
            }
            val tickSw = if (isMajor) 2.dp.toPx() else 1.1.dp.toPx()
            drawLine(
              color = tickCol,
              start = Offset(c.x + ux * rIn, c.y + uy * rIn),
              end = Offset(c.x + ux * outerR, c.y + uy * outerR),
              strokeWidth = tickSw
            )
          }

          val northPaint = android.graphics.Paint().apply {
            color = 0xFFEF4444.toInt()
            textSize = 16.sp.toPx()
            isFakeBoldText = true
            textAlign = android.graphics.Paint.Align.CENTER
            isAntiAlias = true
            setShadowLayer(4f, 1f, 1f, android.graphics.Color.BLACK)
          }
          val cardPaint = android.graphics.Paint().apply {
            color = android.graphics.Color.WHITE
            textSize = 14.sp.toPx()
            isFakeBoldText = true
            textAlign = android.graphics.Paint.Align.CENTER
            isAntiAlias = true
            setShadowLayer(4f, 1f, 1f, android.graphics.Color.BLACK)
          }
          val degNumPaint = android.graphics.Paint().apply {
            color = 0xFFCBD5E1.toInt()
            textSize = 10.sp.toPx()
            isFakeBoldText = true
            textAlign = android.graphics.Paint.Align.CENTER
            isAntiAlias = true
          }
          val interPaint = android.graphics.Paint().apply {
            color = 0xFF94A3B8.toInt()
            textSize = 9.5.sp.toPx()
            isFakeBoldText = true
            textAlign = android.graphics.Paint.Align.CENTER
            isAntiAlias = true
          }

          // Cardinals + 30 deg numeric bezel labels
          val labelR = outerR * 0.74f
          for (deg in 0 until 360 step 30) {
            val relRad = ((deg - hdgDeg) * PI / 180.0)
            val lx = c.x + (sin(relRad) * labelR).toFloat()
            val ly = c.y - (cos(relRad) * labelR).toFloat()
            val card = CARDINAL_MAP[deg]
            val paint = when {
              deg == 0 -> northPaint
              card != null -> cardPaint
              else -> degNumPaint
            }
            val text = card ?: deg.toString()
            val fm = paint.fontMetrics
            drawContext.canvas.nativeCanvas.drawText(text, lx, ly - (fm.ascent + fm.descent) * 0.5f, paint)
          }

          // Subtle intercardinals (NE, SE, SW, NW)
          val interR = outerR * 0.67f
          for ((deg, lbl) in INTERCARDINAL_ANGLES) {
            val relRad = ((deg - hdgDeg) * PI / 180.0)
            val lx = c.x + (sin(relRad) * interR).toFloat()
            val ly = c.y - (cos(relRad) * interR).toFloat()
            val fm = interPaint.fontMetrics
            drawContext.canvas.nativeCanvas.drawText(lbl, lx, ly - (fm.ascent + fm.descent) * 0.5f, interPaint)
          }

          // Inner recessed dark-emerald glass plumb bubble well (10 deg full radius)
          drawCircle(Color(0xFF16211E), radius = innerR, center = c)
          drawCircle(Color(0xFF3B6E5C), radius = innerR, center = c, style = Stroke(width = 2.dp.toPx()))
          drawCircle(Color(0xFF2B4C40), radius = innerR * 0.50f, center = c, style = Stroke(width = 1.25.dp.toPx()))
          drawCircle(Color.White, radius = innerR * 0.22f, center = c, style = Stroke(width = 2.dp.toPx()))
          drawLine(Color(0xFF284339), Offset(c.x - innerR, c.y), Offset(c.x + innerR, c.y), 1.25.dp.toPx())
          drawLine(Color(0xFF284339), Offset(c.x, c.y - innerR), Offset(c.x, c.y + innerR), 1.25.dp.toPx())

          // Live plumb bubble with highlight
          val pxPerDeg = innerR / 10f
          val rawBx = c.x + rollDeg * pxPerDeg
          val rawBy = c.y - pitchDeg * pxPerDeg
          val dx = rawBx - c.x
          val dy = rawBy - c.y
          val magPx = hypot(dx.toDouble(), dy.toDouble()).toFloat()
          val maxTravel = innerR * 0.84f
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
          val bubbleR = 8.5.dp.toPx()
          drawCircle(Color.Black, radius = bubbleR + 2.dp.toPx(), center = Offset(bx, by))
          drawCircle(bubbleCol, radius = bubbleR, center = Offset(bx, by))
          drawCircle(
            color = Color(0xAAFFFFFF),
            radius = 2.5.dp.toPx(),
            center = Offset(bx - bubbleR * 0.32f, by - bubbleR * 0.32f)
          )
        }

          Box(
            modifier = Modifier
              .align(Alignment.TopEnd)
              .padding(top = 4.dp, end = 4.dp)
              .clip(RoundedCornerShape(6.dp))
              .background(northBg)
              .border(1.dp, northBorder, RoundedCornerShape(6.dp))
              .padding(horizontal = 8.dp, vertical = 3.dp)
          ) {
            Text(
              text = northRef,
              color = northText,
              fontFamily = FontFamily.Monospace,
              fontWeight = FontWeight.Bold,
              fontSize = 12.sp,
              maxLines = 1,
              softWrap = false
            )
          }
        }

        val dxDeg = rollDeg
        val dyDeg = -pitchDeg
        val tiltSrc = when {
          t?.isPhoneSource == true -> "PHONE"
          t?.beam10DofValid == true -> "BEAM"
          else -> "LCD"
        }
        Text(
          text = String.format(
            Locale.US,
            "Tilt dX:%+.1f | dY:%+.1f | Tot:%.1f deg [%s]",
            dxDeg,
            dyDeg,
            tiltMag,
            tiltSrc
          ),
          color = bubbleCol,
          fontFamily = FontFamily.Monospace,
          fontWeight = FontWeight.SemiBold,
          fontSize = 12.sp,
          maxLines = 1,
          softWrap = false,
          overflow = TextOverflow.Ellipsis
        )
      }
    }

    // 2. Synchronized Tare & Magnetometer Calibration Controls + Live Progress Bar
    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF151E29))) {
      Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
          if (levelTareActive) {
            Button(
              onClick = { RoverSessionRepository.triggerSensorCal("tare_reset") },
              enabled = isConnected,
              shape = RoverButtonShape,
              colors = ButtonDefaults.buttonColors(
                containerColor = Color(0xFFB45309),
                contentColor = Color.White,
                disabledContainerColor = Color(0xFF243447),
                disabledContentColor = Color(0xFFCBD5E1)
              ),
              contentPadding = btnPad,
              modifier = Modifier.weight(1f)
            ) { Text("RESET TARE", maxLines = 1, softWrap = false) }
          } else {
            FilledTonalButton(
              onClick = { RoverSessionRepository.triggerSensorCal("tare") },
              enabled = isConnected,
              shape = RoverButtonShape,
              colors = tonalColors,
              contentPadding = btnPad,
              modifier = Modifier.weight(1f)
            ) { Text("TARE LEVEL", maxLines = 1, softWrap = false) }
          }

          if (magCalCollecting) {
            Button(
              onClick = { RoverSessionRepository.triggerSensorCal("mag_cal_cancel") },
              enabled = isConnected,
              shape = RoverButtonShape,
              colors = ButtonDefaults.buttonColors(
                containerColor = Color(0xFFB91C1C),
                contentColor = Color.White,
                disabledContainerColor = Color(0xFF243447),
                disabledContentColor = Color(0xFFCBD5E1)
              ),
              contentPadding = btnPad,
              modifier = Modifier.weight(1f)
            ) { Text("CANCEL CAL", maxLines = 1, softWrap = false) }
          } else {
            Button(
              onClick = { RoverSessionRepository.triggerSensorCal("mag_cal_start_or_finish") },
              enabled = isConnected,
              shape = RoverButtonShape,
              colors = ButtonDefaults.buttonColors(
                containerColor = if (magCalValid) Color(0xFF0E6E3E) else Color(0xFF1E3A5F),
                contentColor = Color.White,
                disabledContainerColor = Color(0xFF243447),
                disabledContentColor = Color(0xFFCBD5E1)
              ),
              contentPadding = btnPad,
              modifier = Modifier.weight(1f)
            ) { Text(if (magCalValid) "CAL MAG*" else "CAL MAG", maxLines = 1, softWrap = false) }
          }
        }

        if (magCalCollecting) {
          Text(
            text = "Mag Calibration: $magCalPct%  (Rotate pole 360 deg)",
            color = Color(0xFFFDE68A),
            fontFamily = FontFamily.Monospace,
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
          )
          LinearProgressIndicator(
            progress = { magCalPct / 100f },
            modifier = Modifier
              .fillMaxWidth()
              .height(8.dp),
            color = Color(0xFFF59E0B),
            trackColor = Color(0xFF1E293B)
          )
        } else {
          Text(
            text = if (magCalValid) {
              "Mag Cal: Calibrated (360 Ellipsoid)"
            } else {
              "Mag Cal: Ready - tap CAL MAG to calibrate"
            },
            color = if (magCalValid) Color(0xFF6EE7B7) else Color(0xFF94A3B8),
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
          )
        }
      }
    }
  }
}

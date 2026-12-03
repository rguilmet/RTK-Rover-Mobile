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
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.fic.ble.sdk.FicConnectionPhase
import com.fic.ble.sdk.FicControlMode
import com.rtkrover.mobile.service.RoverSessionRepository
import com.rtkrover.mobile.ui.theme.RoverButtonShape
import java.util.Locale
import kotlin.math.hypot

@Composable
private fun hwChipColors() = FilterChipDefaults.filterChipColors(
  containerColor = Color(0xFF1E293B),
  labelColor = Color(0xFFF8FAFC),
  selectedContainerColor = Color(0xFF0284C7),
  selectedLabelColor = Color.White,
  disabledContainerColor = Color(0xFF16202E),
  disabledLabelColor = Color(0xFF94A3B8)
)

@Composable
private fun hwTextFieldColors() = OutlinedTextFieldDefaults.colors(
  focusedTextColor = Color.White,
  unfocusedTextColor = Color(0xFFF1F5F9),
  focusedLabelColor = Color(0xFF7DD3FC),
  unfocusedLabelColor = Color(0xFFCBD5E1),
  focusedBorderColor = Color(0xFF38BDF8),
  unfocusedBorderColor = Color(0xFF64748B),
  cursorColor = Color(0xFF38BDF8)
)

@Composable
private fun hwTonalBtnColors() = ButtonDefaults.filledTonalButtonColors(
  containerColor = Color(0xFF1E3A5F),
  contentColor = Color.White,
  disabledContainerColor = Color(0xFF1B2636),
  disabledContentColor = Color(0xFF94A3B8)
)

@Composable
private fun hwOutlinedBtnColors(color: Color = Color(0xFFF8FAFC)) = ButtonDefaults.outlinedButtonColors(
  contentColor = color,
  disabledContentColor = Color(0xFF94A3B8)
)

@Composable
private fun hwPrimaryBtnColors(bg: Color) = ButtonDefaults.buttonColors(
  containerColor = bg,
  contentColor = Color.White,
  disabledContainerColor = Color(0xFF243447),
  disabledContentColor = Color(0xFFCBD5E1)
)

@Composable
fun ControlFieldBookScreen() {
  val context = LocalContext.current
  RoverSessionRepository.ensureInitialized(context)

  val conn by RoverSessionRepository.bleClient.connectionState.collectAsState()
  val inst by RoverSessionRepository.bleClient.instrumentState.collectAsState()
  val telem by RoverSessionRepository.telemetry.collectAsState()

  val isConnected = conn.phase == FicConnectionPhase.CONNECTED
  val btnPad = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
  val chipColors = hwChipColors()
  val fieldColors = hwTextFieldColors()
  val tonalColors = hwTonalBtnColors()
  val outlinedColors = hwOutlinedBtnColors()
  val btnBorder = BorderStroke(1.dp, Color(0xFF64748B))

  // Pole geometry fields initialized from Rover's snapshot settings
  var antHStr by remember { mutableStateOf("1.80") }
  var antSStr by remember { mutableStateOf("0.65") }
  var logMaxStr by remember { mutableStateOf("30.0") }
  var fadeStr by remember { mutableStateOf("10.0") }
  var applyLevArm by remember { mutableStateOf(true) }

  LaunchedEffect(inst.stateRev) {
    val s = inst.settings
    (s["antenna_height_m"] as? Number)?.toFloat()?.let { antHStr = String.format(Locale.US, "%.2f", it) }
    (s["antenna_spacing_m"] as? Number)?.toFloat()?.let { antSStr = String.format(Locale.US, "%.2f", it) }
    (s["line_log_max_m"] as? Number)?.toFloat()?.let { logMaxStr = String.format(Locale.US, "%.1f", it) }
    (s["line_audio_fade_m"] as? Number)?.toFloat()?.let { fadeStr = String.format(Locale.US, "%.1f", it) }
    (s["apply_lever_arm"] as? Boolean)?.let { applyLevArm = it }
  }

  Column(
    modifier = Modifier
      .fillMaxSize()
      .background(Color(0xFF0B1016))
      .padding(8.dp)
      .verticalScroll(rememberScrollState()),
    verticalArrangement = Arrangement.spacedBy(10.dp)
  ) {
    // 1. Radio, RTCM Arbiter, Route Recording & Display Control
    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF151E29))) {
      Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Radio, RTCM & Companion Control", color = Color(0xFFF8FAFC), fontWeight = FontWeight.Bold)
        val t = telem
        val recActive = (inst.runtime["rec_active"] as? Boolean) ?: (t?.recActive ?: false)
        val isDimmed = (inst.controlMode == FicControlMode.SLAVE_DIMMED) || (t?.slaveDimmed == true)
        val activeRateBps = ((t?.airRateKbps ?: 19.2f) * 1000f).toInt()
        val rtcmMode = (inst.settings["rtcm_source_mode"] as? String) ?: (t?.rtcmModeLabel ?: "AUTO")

        Text(
          text = if (t != null) {
            String.format(
              Locale.US,
              "LoRa %.1fk (%ddBm / noise %ddBm) | RTCM: %s (%s)",
              t.airRateKbps, t.rssiDbm, t.noiseDbm, t.rtcmSourceLabel, rtcmMode
            )
          } else {
            "Connect to Rover for live E220 & RTCM stats"
          },
          color = Color(0xFFBAE6FD),
          fontFamily = FontFamily.Monospace,
          style = MaterialTheme.typography.labelSmall,
          maxLines = 1,
          softWrap = false,
          overflow = TextOverflow.Ellipsis
        )

        Row(
          modifier = Modifier.horizontalScroll(rememberScrollState()),
          horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
          listOf(4800 to "4.8k", 9600 to "9.6k", 19200 to "19.2k").forEach { (bps, lbl) ->
            FilterChip(
              selected = kotlin.math.abs(activeRateBps - bps) < 500,
              enabled = isConnected,
              onClick = { RoverSessionRepository.setLoraAirRate(bps) },
              colors = chipColors,
              label = { Text(lbl, maxLines = 1, softWrap = false) }
            )
          }
          listOf("AUTO", "LORA_ONLY", "NTRIP_ONLY").forEach { mode ->
            FilterChip(
              selected = rtcmMode.equals(mode, ignoreCase = true) ||
                (mode == "LORA_ONLY" && rtcmMode == "LORA") ||
                (mode == "NTRIP_ONLY" && rtcmMode == "NTRIP"),
              enabled = isConnected,
              onClick = { RoverSessionRepository.setRtcmMode(mode) },
              colors = chipColors,
              label = { Text(mode.removeSuffix("_ONLY"), maxLines = 1, softWrap = false) }
            )
          }
        }

        Row(
          modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
          horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
          Button(
            onClick = { RoverSessionRepository.setRouteRecording(!recActive) },
            enabled = isConnected,
            shape = RoverButtonShape,
            colors = hwPrimaryBtnColors(if (recActive) Color(0xFFB91C1C) else Color(0xFF0E6E3E)),
            contentPadding = btnPad
          ) { Text(if (recActive) "REC: ON (Stop)" else "REC: OFF (Start)", maxLines = 1, softWrap = false) }

          FilledTonalButton(
            onClick = { RoverSessionRepository.setSlaveDimmedMode(!isDimmed) },
            enabled = isConnected,
            shape = RoverButtonShape,
            colors = tonalColors,
            contentPadding = btnPad
          ) { Text(if (isDimmed) "Rover Dim ON" else "Dim Rover", maxLines = 1, softWrap = false) }

          OutlinedButton(
            onClick = { RoverSessionRepository.requestScreenshot() },
            enabled = isConnected,
            shape = RoverButtonShape,
            colors = outlinedColors,
            border = btnBorder,
            contentPadding = btnPad
          ) { Text("Screenshot", maxLines = 1, softWrap = false) }
        }
      }
    }

    // 2. Live 2D Bubble Level & Sensor Calibration (0x89)
    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF151E29))) {
      Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val t = telem
        val pitch = t?.beamPitchDeg ?: 0f
        val roll = t?.beamRollDeg ?: 0f
        val tiltMag = hypot(pitch.toDouble(), roll.toDouble()).toFloat()
        val bubbleCol = when {
          tiltMag < 2.0f -> Color(0xFF00FF7F)
          tiltMag < 5.0f -> Color(0xFFFFB300)
          else -> Color(0xFFFF5252)
        }
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Text("Bubble Level & Calibration (0x89)", color = Color(0xFFF8FAFC), fontWeight = FontWeight.Bold)
          Text(
            text = String.format(Locale.US, "P:%+.1f R:%+.1f", pitch, roll),
            color = bubbleCol,
            fontFamily = FontFamily.Monospace,
            style = MaterialTheme.typography.labelMedium
          )
        }

        Canvas(
          modifier = Modifier
            .fillMaxWidth()
            .height(140.dp)
        ) {
          val c = Offset(size.width * 0.5f, size.height * 0.5f)
          val maxR = minOf(size.width, size.height) * 0.42f
          drawCircle(Color(0xFF1E293B), radius = maxR, center = c)
          drawCircle(Color(0xFF475569), radius = maxR, center = c, style = Stroke(2.5f))
          drawCircle(Color(0xFF00FF7F), radius = maxR * 0.25f, center = c, style = Stroke(2f))
          drawLine(Color(0xFF334155), Offset(c.x - maxR, c.y), Offset(c.x + maxR, c.y), 1.5f)
          drawLine(Color(0xFF334155), Offset(c.x, c.y - maxR), Offset(c.x, c.y + maxR), 1.5f)

          val scalePxPerDeg = maxR / 10f
          val bx = (c.x + roll * scalePxPerDeg).coerceIn(c.x - maxR, c.x + maxR)
          val by = (c.y - pitch * scalePxPerDeg).coerceIn(c.y - maxR, c.y + maxR)
          drawCircle(bubbleCol, radius = 12f, center = Offset(bx, by))
        }

        Row(
          modifier = Modifier.horizontalScroll(rememberScrollState()),
          horizontalArrangement = Arrangement.spacedBy(6.dp)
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

    // 3. Pole Geometry & Guidance Tuning Sync (0x8A)
    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF151E29))) {
      Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Pole Geometry & Line Scale (0x8A)", color = Color(0xFFF8FAFC), fontWeight = FontWeight.Bold)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          OutlinedTextField(
            value = antHStr,
            onValueChange = { antHStr = it },
            label = { Text("Pole Hgt (m)") },
            colors = fieldColors,
            singleLine = true,
            modifier = Modifier.weight(1f)
          )
          OutlinedTextField(
            value = antSStr,
            onValueChange = { antSStr = it },
            label = { Text("Ant Spacing (m)") },
            colors = fieldColors,
            singleLine = true,
            modifier = Modifier.weight(1f)
          )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          OutlinedTextField(
            value = logMaxStr,
            onValueChange = { logMaxStr = it },
            label = { Text("Log Max (m)") },
            colors = fieldColors,
            singleLine = true,
            modifier = Modifier.weight(1f)
          )
          OutlinedTextField(
            value = fadeStr,
            onValueChange = { fadeStr = it },
            label = { Text("Audio Fade (m)") },
            colors = fieldColors,
            singleLine = true,
            modifier = Modifier.weight(1f)
          )
        }
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Apply Lever Arm ", color = Color(0xFFE2E8F0), style = MaterialTheme.typography.bodySmall)
            Switch(
              checked = applyLevArm,
              onCheckedChange = { applyLevArm = it },
              colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = Color(0xFF0284C7),
                uncheckedThumbColor = Color(0xFFCBD5E1),
                uncheckedTrackColor = Color(0xFF334155)
              )
            )
          }
          Button(
            onClick = {
              RoverSessionRepository.updatePoleGeometry(
                antHeightM = antHStr.toFloatOrNull() ?: 1.80f,
                antSpacingM = antSStr.toFloatOrNull() ?: 0.65f,
                logMaxM = logMaxStr.toFloatOrNull() ?: 30.0f,
                audioFadeM = fadeStr.toFloatOrNull() ?: 10.0f,
                applyLeverArm = applyLevArm
              )
            },
            enabled = isConnected,
            shape = RoverButtonShape,
            colors = hwPrimaryBtnColors(Color(0xFF0284C7)),
            contentPadding = btnPad
          ) { Text("Sync to Rover", maxLines = 1, softWrap = false) }
        }
      }
    }
  }
}

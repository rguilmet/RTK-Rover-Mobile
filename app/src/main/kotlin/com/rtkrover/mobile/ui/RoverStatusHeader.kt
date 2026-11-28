package com.rtkrover.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fic.ble.sdk.FicConnectionPhase
import com.rtkrover.mobile.nav.GeodesicNavEngine
import com.rtkrover.mobile.ntrip.NtripPhase
import com.rtkrover.mobile.service.RoverSessionRepository
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Persistent 2-row hardware telemetry header matching Rover `ui_header_nav.c`,
 * displayed across `Link`, `Map`, and `Guide` tabs with ANT1 Master, ANT2 Slave,
 * baseline/heading source, RTCM, NTRIP, BLE, and battery status.
 */
@Composable
fun RoverStatusHeader(modifier: Modifier = Modifier) {
  val context = LocalContext.current
  RoverSessionRepository.ensureInitialized(context)

  val telem by RoverSessionRepository.telemetry.collectAsState()
  val bleState by RoverSessionRepository.bleClient.connectionState.collectAsState()
  val ntripState by RoverSessionRepository.ntripClient.status.collectAsState()
  val useImperial by RoverSessionRepository.useImperialUnits.collectAsState()

  var expanded by remember { mutableStateOf(true) }

  val t = telem
  val masterColor = when {
    t == null && bleState.phase != FicConnectionPhase.CONNECTED -> Color(0xFF374151)
    t?.fixType == 4 -> Color(0xFF0E8A4E)
    t?.fixType == 5 -> Color(0xFFB06D00)
    t?.fixType == 2 || t?.fixType == 1 -> Color(0xFF1D4ED8)
    else -> Color(0xFF991B1B)
  }
  val slaveColor = when {
    t == null -> Color(0xFF374151)
    t.slaveFixType == 4 -> Color(0xFF0E8A4E)
    t.slaveFixType == 5 -> Color(0xFFB06D00)
    t.slaveFixType == 2 || t.slaveFixType == 1 -> Color(0xFF1D4ED8)
    else -> Color(0xFF4B5563)
  }
  val bleColor = when (bleState.phase) {
    FicConnectionPhase.CONNECTED -> Color(0xFF0E7490)
    FicConnectionPhase.DISCONNECTED -> Color(0xFF374151)
    else -> Color(0xFF92400E)
  }

  @Suppress("DEPRECATION")
  val tightNoPad = PlatformTextStyle(includeFontPadding = false)

  Column(
    modifier = modifier
      .fillMaxWidth()
      .background(Color(0xFF0D141D))
      .padding(horizontal = 8.dp, vertical = 2.dp),
    verticalArrangement = Arrangement.spacedBy(2.dp)
  ) {
    // Row 1: ANT1 Master fix, M:SV, hAcc, RTCM/NTRIP, Battery, BLE, Collapse toggle
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(5.dp),
      verticalAlignment = Alignment.CenterVertically
    ) {
      HeaderBadge(
        text = t?.fixLabel ?: if (bleState.phase == FicConnectionPhase.CONNECTED) "NO FIX" else "OFFLINE",
        bg = masterColor
      )
      HeaderBadge(
        text = if (bleState.phase == FicConnectionPhase.CONNECTED) "BLE" else "NO BLE",
        bg = bleColor
      )
      if (ntripState.phase == NtripPhase.STREAMING || ntripState.forwardedFrames > 0L) {
        HeaderBadge(
          text = if (ntripState.phase == NtripPhase.STREAMING) "NTRIP" else "RTCM:${ntripState.forwardedFrames}",
          bg = if (ntripState.phase == NtripPhase.STREAMING) Color(0xFF065F46) else Color(0xFF334155)
        )
      }

      val hAccStr = t?.let { GeodesicNavEngine.formatDistance(it.hAccM.toDouble(), useImperial) } ?: "--"
      val masterLine = if (t != null) {
        "M:${t.sv1} h:$hAccStr ${t.rtcmSourceLabel} ${t.battPct}%${if (t.isCharging) "+" else ""}"
      } else {
        "Awaiting 0x81 telemetry"
      }
      Text(
        text = masterLine,
        color = Color(0xFFE2E8F0),
        fontFamily = FontFamily.Monospace,
        fontSize = 11.sp,
        style = TextStyle(platformStyle = tightNoPad, lineHeight = 12.sp),
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.weight(1f)
      )

      Text(
        text = if (expanded) "[-]" else "[+]",
        color = Color(0xFF93C5FD),
        fontFamily = FontFamily.Monospace,
        fontSize = 11.sp,
        fontWeight = FontWeight.Bold,
        style = TextStyle(platformStyle = tightNoPad, lineHeight = 12.sp),
        modifier = Modifier
          .clickable { expanded = !expanded }
          .padding(horizontal = 4.dp, vertical = 0.dp)
      )
    }

    // Row 2: ANT2 Slave fix, S:SV, Baseline, True Heading + Source tag, LoRa RSSI
    if (expanded) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically
      ) {
        HeaderBadge(
          text = t?.slaveFixLabel ?: "SLV OFF",
          bg = slaveColor
        )
        val slaveLine = if (t != null) {
          val hdgStr = if (t.hdgValid || t.trueHdgDeg > 0.01f) {
            String.format(Locale.US, "%05.1f", t.trueHdgDeg)
          } else {
            "---.-"
          }
          val blStr = String.format(Locale.US, "%.2fm", t.blLenM)
          val rssiStr = if (t.rssiDbm != 0) " L:${t.rssiDbm}" else ""
          val ageStr = if (t.diffAgeS in 0.0f..99.0f) {
            String.format(Locale.US, " A:%.1fs", t.diffAgeS.coerceAtLeast(0f))
          } else ""
          "S:${t.sv2} BL:$blStr HDG:$hdgStr[${t.hdgSrcTag}]$ageStr$rssiStr"
        } else {
          "S:-- BL:-- HDG:--- [---]"
        }
        Text(
          text = slaveLine,
          color = if (t?.slaveDimmed == true) Color(0xFF94A3B8) else Color(0xFFBAE6FD),
          fontFamily = FontFamily.Monospace,
          fontSize = 11.sp,
          style = TextStyle(platformStyle = tightNoPad, lineHeight = 12.sp),
          maxLines = 1,
          softWrap = false,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.weight(1f)
        )
        if (t != null && t.magAnomaly) {
          HeaderBadge(text = "MAG!", bg = Color(0xFFB45309))
        } else if (t != null) {
          val battColor = when {
            t.lowBattery || t.battPct < 20 -> Color(0xFF991B1B)
            t.battPct < 40 -> Color(0xFF92400E)
            else -> Color(0xFF1E293B)
          }
          HeaderBadge(text = "${(t.vbatMv / 100f).roundToInt() / 10f}V", bg = battColor)
        }
      }

      // Row 3: Live Ground Tip Coordinates & Height (persistent across all tabs)
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically
      ) {
        val posTel = t?.takeIf { abs(it.tipLat) > 0.0001 || abs(it.tipLon) > 0.0001 }
        HeaderBadge(text = "POS", bg = Color(0xFF1E3A8A), vPad = 1.dp)
        Text(
          text = if (posTel != null) {
            String.format(Locale.US, "%.8f, %.8f", posTel.tipLat, posTel.tipLon)
          } else {
            "---.--------, ---.--------"
          },
          color = if (posTel != null) Color(0xFFF8FAFC) else Color(0xFF94A3B8),
          fontFamily = FontFamily.Monospace,
          fontWeight = FontWeight.SemiBold,
          fontSize = 13.sp,
          style = @Suppress("DEPRECATION") TextStyle(
            platformStyle = PlatformTextStyle(includeFontPadding = false),
            lineHeight = 14.sp
          ),
          maxLines = 1,
          softWrap = false,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.weight(1f)
        )
        val hgtStr = if (posTel != null) {
          if (useImperial) {
            String.format(Locale.US, "H:%.2fft", posTel.tipHeightM * 3.280839895)
          } else {
            String.format(Locale.US, "H:%.3fm", posTel.tipHeightM)
          }
        } else {
          "H:--"
        }
        HeaderBadge(text = hgtStr, bg = Color(0xFF1E293B), fontSize = 12.sp, vPad = 1.dp)
      }
    }
  }
}

@Composable
private fun HeaderBadge(
  text: String,
  bg: Color,
  fontSize: TextUnit = 10.sp,
  vPad: Dp = 1.dp
) {
  Surface(
    color = bg,
    shape = RoundedCornerShape(4.dp)
  ) {
    Text(
      text = text,
      color = Color.White,
      fontWeight = FontWeight.Bold,
      fontFamily = FontFamily.Monospace,
      fontSize = fontSize,
      style = @Suppress("DEPRECATION") TextStyle(
        platformStyle = PlatformTextStyle(includeFontPadding = false)
      ),
      maxLines = 1,
      softWrap = false,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.padding(horizontal = 6.dp, vertical = vPad)
    )
  }
}

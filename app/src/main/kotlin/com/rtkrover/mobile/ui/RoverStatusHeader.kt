package com.rtkrover.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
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
import com.rtkrover.mobile.service.RoverSessionRepository
import java.util.Locale
import kotlin.math.abs

private const val METERS_TO_FEET = 3.280839895
private const val METERS_TO_INCHES = 39.37007874

internal fun formatAccuracyHeader(meters: Double, useImperial: Boolean): String {
  val absM = abs(meters)
  return if (useImperial) {
    val feet = absM * METERS_TO_FEET
    if (feet < 1.0) {
      String.format(Locale.US, "+/-%.2fin", feet * 12.0)
    } else {
      String.format(Locale.US, "+/-%.2fft", feet)
    }
  } else {
    if (absM < 1.0) {
      String.format(Locale.US, "+/-%.2fcm", absM * 100.0)
    } else {
      String.format(Locale.US, "+/-%.2fm", absM)
    }
  }
}

internal fun formatBaselineHeader(meters: Double, useImperial: Boolean): String {
  if (meters <= 0.01) return "--"
  return if (useImperial) {
    val feet = meters * METERS_TO_FEET
    if (feet < 1.0) {
      String.format(Locale.US, "%.1fin", meters * METERS_TO_INCHES)
    } else {
      String.format(Locale.US, "%.2fft", feet)
    }
  } else {
    if (meters < 1.0) {
      String.format(Locale.US, "%.1fcm", meters * 100.0)
    } else {
      String.format(Locale.US, "%.2fm", meters)
    }
  }
}

internal fun formatCorrectionHeader(rtcmActiveSrc: Int, rssiDbm: Int): String = when (rtcmActiveSrc) {
  2 -> "NTRIP"
  1 -> if (rssiDbm != 0) "LoRa:${rssiDbm}dB" else "LoRa:--dB"
  else -> "NO CORR"
}

/**
 * Persistent always-visible 3-row hardware telemetry header matching Rover `ui_header_nav.c`,
 * displayed across all tabs with ANT1 Master, ANT2 Slave/Heading source, RTCM/LoRa, BLE,
 * Rover battery %, voltage, and live pole-tip coordinates.
 */
@Composable
fun RoverStatusHeader(modifier: Modifier = Modifier) {
  val context = LocalContext.current
  RoverSessionRepository.ensureInitialized(context)

  val telem by RoverSessionRepository.telemetry.collectAsState()
  val bleState by RoverSessionRepository.bleClient.connectionState.collectAsState()
  val useImperial by RoverSessionRepository.useImperialUnits.collectAsState()

  val t = telem
  val isPhone = t?.isPhoneSource == true
  val masterColor = when {
    t == null && bleState.phase != FicConnectionPhase.CONNECTED -> Color(0xFF374151)
    isPhone && t.fixType == 1 -> Color(0xFF0284C7)
    isPhone -> Color(0xFF475569)
    t?.fixType == 4 -> Color(0xFF0E8A4E)
    t?.fixType == 5 -> Color(0xFFB06D00)
    t?.fixType == 2 || t?.fixType == 1 -> Color(0xFF1D4ED8)
    else -> Color(0xFF991B1B)
  }
  val slaveColor = when {
    t == null || !t.hdgValid -> Color(0xFF374151)
    isPhone -> Color(0xFF0369A1)
    t.hdgSrc == 1 -> Color(0xFF0E8A4E)
    t.hdgSrc == 2 || t.hdgSrc == 5 -> Color(0xFF0891B2)
    t.hdgSrc == 7 -> Color(0xFF0D9488)
    t.hdgSrc == 3 || t.hdgSrc == 4 || t.hdgSrc == 6 -> Color(0xFFB06D00)
    else -> Color(0xFF374151)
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
    // Row 1: ANT1 Master fix (or Phone GPS), MSV, +/-hAcc, LoRa dBm / NTRIP / OFFLINE, Rover batt / PHONE
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(5.dp),
      verticalAlignment = Alignment.CenterVertically
    ) {
      HeaderBadge(
        text = t?.fixLabel ?: if (bleState.phase == FicConnectionPhase.CONNECTED) "NO FIX" else "ROVER OFFLINE",
        bg = masterColor,
        hPad = 5.dp
      )

      val masterLine = when {
        t != null && isPhone -> if (t.fixType == 1) {
          val hAccStr = formatAccuracyHeader(t.hAccM.toDouble(), useImperial)
          "MSV:${t.sv1} $hAccStr ROVER OFFLINE"
        } else {
          "Acquiring Phone GNSS..."
        }
        t != null -> {
          val hAccStr = formatAccuracyHeader(t.hAccM.toDouble(), useImperial)
          val corrStr = formatCorrectionHeader(t.rtcmActiveSrc, t.rssiDbm)
          "MSV:${t.sv1} $hAccStr $corrStr"
        }
        else -> "Awaiting 0x81 telemetry"
      }
      Text(
        text = masterLine,
        color = Color(0xFFE2E8F0),
        fontFamily = FontFamily.Monospace,
        fontSize = 10.5.sp,
        style = TextStyle(platformStyle = tightNoPad, lineHeight = 12.sp),
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.weight(1f)
      )

      if (t != null) {
        if (isPhone) {
          HeaderBadge(
            text = "PHONE",
            bg = Color(0xFF1E3A5F),
            hPad = 5.dp
          )
        } else {
          val battColor = when {
            t.lowBattery || t.battPct < 20 -> Color(0xFF991B1B)
            t.battPct < 40 -> Color(0xFF92400E)
            else -> Color(0xFF1E293B)
          }
          val voltStr = String.format(Locale.US, "%.1fV", t.vbatMv / 1000f)
          HeaderBadge(
            text = "Rover:${t.battPct}%${if (t.isCharging) "+" else ""} $voltStr",
            bg = battColor,
            hPad = 5.dp
          )
        }
      }
    }

    // Row 2: Heading-source pill, SSV, unit-aware BL, HDG + tag, Diff Age (or Phone Compass)
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(5.dp),
      verticalAlignment = Alignment.CenterVertically
    ) {
      HeaderBadge(
        text = t?.headingStatusLabel ?: "HDG ---",
        bg = slaveColor,
        hPad = 5.dp
      )
      val slaveLine = when {
        t != null && isPhone -> {
          val hdgStr = if (t.hdgValid || t.trueHdgDeg > 0.01f) {
            String.format(Locale.US, "%05.1f", t.trueHdgDeg)
          } else {
            "---.-"
          }
          "HDG:$hdgStr[${t.hdgSrcTag}] ${t.northReferenceLabel}"
        }
        t != null -> {
          val hdgStr = if (t.hdgValid || t.trueHdgDeg > 0.01f) {
            String.format(Locale.US, "%05.1f", t.trueHdgDeg)
          } else {
            "---.-"
          }
          val blStr = formatBaselineHeader(t.blLenM.toDouble(), useImperial)
          val ageStr = if (t.diffAgeS in 0.0f..99.0f) {
            String.format(Locale.US, " A:%.1fs", t.diffAgeS.coerceAtLeast(0f))
          } else ""
          "SSV:${t.sv2} BL:$blStr HDG:$hdgStr[${t.hdgSrcTag}]$ageStr"
        }
        else -> "SSV:-- BL:-- HDG:---.- [---]"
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
        HeaderBadge(text = "MAG!", bg = Color(0xFFB45309), hPad = 5.dp)
      }
    }

    // Row 3: BLE Link badge + Live Ground Tip / Phone Coordinates & Height (persistent across all tabs)
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(5.dp),
      verticalAlignment = Alignment.CenterVertically
    ) {
      val posTel = t?.takeIf { abs(it.tipLat) > 0.0001 || abs(it.tipLon) > 0.0001 }
      HeaderBadge(
        text = if (bleState.phase == FicConnectionPhase.CONNECTED) "BLE" else "NO BLE",
        bg = bleColor,
        hPad = 5.dp,
        vPad = 1.dp
      )
      HeaderBadge(
        text = if (isPhone) "PHN POS" else "POS",
        bg = if (isPhone) Color(0xFF0284C7) else Color(0xFF1E3A8A),
        vPad = 1.dp
      )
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
      val hgtStr = if (posTel != null && (!posTel.isPhoneSource || abs(posTel.tipHeightM) > 0.001)) {
        if (useImperial) {
          String.format(Locale.US, "H:%.2fft", posTel.tipHeightM * METERS_TO_FEET)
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

@Composable
private fun HeaderBadge(
  text: String,
  bg: Color,
  fontSize: TextUnit = 10.sp,
  hPad: Dp = 6.dp,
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
      modifier = Modifier.padding(horizontal = hPad, vertical = vPad)
    )
  }
}

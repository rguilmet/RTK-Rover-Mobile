package com.rtkrover.mobile.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.rtkrover.mobile.service.RoverSessionRepository
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@Composable
private fun GearNavIcon(tint: Color, modifier: Modifier = Modifier) {
  Canvas(modifier = modifier.size(15.dp)) {
    val c = Offset(size.width * 0.5f, size.height * 0.5f)
    val outerR = size.minDimension * 0.45f
    val ringR = size.minDimension * 0.30f
    drawCircle(color = tint, radius = ringR, center = c, style = Stroke(width = 2.6f))
    drawCircle(color = tint, radius = size.minDimension * 0.11f, center = c)
    for (i in 0 until 8) {
      val a = i * (PI / 4.0)
      val x0 = c.x + (cos(a) * (ringR + 0.5f)).toFloat()
      val y0 = c.y + (sin(a) * (ringR + 0.5f)).toFloat()
      val x1 = c.x + (cos(a) * outerR).toFloat()
      val y1 = c.y + (sin(a) * outerR).toFloat()
      drawLine(color = tint, start = Offset(x0, y0), end = Offset(x1, y1), strokeWidth = 2.5f)
    }
  }
}

@Composable
fun RoverAppShell() {
  val context = LocalContext.current
  RoverSessionRepository.ensureInitialized(context)

  val appVersion = remember(context) {
    runCatching {
      context.packageManager.getPackageInfo(context.packageName, 0).versionName
    }.getOrNull() ?: "0.5.16"
  }

  val keepScreenOn by RoverSessionRepository.keepScreenOn.collectAsState()
  val view = LocalView.current
  DisposableEffect(view, keepScreenOn) {
    view.keepScreenOn = keepScreenOn
    onDispose {
      view.keepScreenOn = false
    }
  }

  val lifecycleOwner = LocalLifecycleOwner.current
  DisposableEffect(lifecycleOwner, context) {
    val observer = LifecycleEventObserver { _, event ->
      when (event) {
        Lifecycle.Event.ON_START -> {
          RoverSessionRepository.refreshLocationPermission(context)
          RoverSessionRepository.setAppInForeground(true)
        }
        Lifecycle.Event.ON_STOP -> {
          RoverSessionRepository.setAppInForeground(false)
        }
        else -> Unit
      }
    }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose {
      lifecycleOwner.lifecycle.removeObserver(observer)
    }
  }

  var selectedTab by remember { mutableIntStateOf(0) }
  val tabs = listOf(
    "GEAR" to "Setup",
    "GIS" to "Map",
    "NAV" to "Guide",
    "PIN" to "Pins",
    "WP" to "Waypoints",
    "CMP" to "Level"
  )

  val subtitle = when (selectedTab) {
    0 -> "Settings & Link"
    1 -> "Parcel GIS Map"
    2 -> "Unified Stakeout"
    3 -> "QC Pin Survey"
    4 -> "Waypoint Files"
    else -> "Compass & Level"
  }

  @Suppress("DEPRECATION")
  val tightNoPad = PlatformTextStyle(includeFontPadding = false)

  Column(
    modifier = Modifier
      .fillMaxSize()
      .background(Color(0xFF0A0F16))
  ) {
    // 1. Compact Top Bar
    Surface(
      color = Color(0xFF0A0F16),
      modifier = Modifier.fillMaxWidth()
    ) {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .statusBarsPadding()
          .padding(horizontal = 10.dp, vertical = 3.dp),
        verticalArrangement = Arrangement.spacedBy(1.dp)
      ) {
        Text(
          text = "RTK-Rover  |  $subtitle",
          fontWeight = FontWeight.Bold,
          fontSize = 16.sp,
          color = Color(0xFFF8FAFC),
          style = TextStyle(platformStyle = tightNoPad, lineHeight = 17.sp),
          maxLines = 1,
          softWrap = false,
          overflow = TextOverflow.Ellipsis
        )
        Text(
          text = "Mobile v$appVersion",
          fontSize = 10.sp,
          color = Color(0xFFCBD5E1),
          style = TextStyle(platformStyle = tightNoPad, lineHeight = 11.sp),
          maxLines = 1,
          softWrap = false
        )
      }
    }

    HorizontalDivider(color = Color(0xFF1E293B))
    RoverStatusHeader()
    HorizontalDivider(color = Color(0xFF1E293B))

    // 2. Main Screen Viewport
    Box(
      modifier = Modifier
        .weight(1f)
        .fillMaxWidth()
    ) {
      when (selectedTab) {
        0 -> SettingsScreen()
        1 -> MapParcelScreen(onOpenGuideTab = { selectedTab = 2 })
        2 -> GuidanceScreen()
        3 -> PinSurveyScreen()
        4 -> WaypointFilesScreen(onOpenMapTab = { selectedTab = 1 })
        else -> CompassLevelScreen()
      }
    }

    // 3. Compact 6-Tab Bottom Navigation Bar (Setup, Map, Guide, Pins, Waypoints, Level)
    HorizontalDivider(color = Color(0xFF1E293B))
    Surface(
      color = Color(0xFF0D141D),
      modifier = Modifier.fillMaxWidth()
    ) {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .navigationBarsPadding()
          .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
      ) {
        tabs.forEachIndexed { idx, (glyph, label) ->
          val active = selectedTab == idx
          val iconTint = if (active) Color(0xFF38BDF8) else Color(0xFF94A3B8)
          Column(
            modifier = Modifier
              .weight(1f)
              .clickable { selectedTab = idx }
              .padding(vertical = 3.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(1.dp)
          ) {
            if (idx == 0) {
              GearNavIcon(tint = iconTint)
            } else {
              Text(
                text = glyph,
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp,
                color = iconTint,
                style = TextStyle(platformStyle = tightNoPad, lineHeight = 14.sp),
                maxLines = 1,
                softWrap = false
              )
            }
            Text(
              text = label,
              fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
              fontSize = 10.sp,
              color = if (active) Color(0xFFF8FAFC) else Color(0xFF94A3B8),
              style = TextStyle(platformStyle = tightNoPad, lineHeight = 11.sp),
              maxLines = 1,
              softWrap = false
            )
          }
        }
      }
    }
  }
}

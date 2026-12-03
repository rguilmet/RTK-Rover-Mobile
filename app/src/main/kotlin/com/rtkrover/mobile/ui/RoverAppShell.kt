package com.rtkrover.mobile.ui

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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rtkrover.mobile.service.RoverSessionRepository

@Composable
fun RoverAppShell() {
  val context = LocalContext.current
  RoverSessionRepository.ensureInitialized(context)

  val appVersion = remember(context) {
    runCatching {
      context.packageManager.getPackageInfo(context.packageName, 0).versionName
    }.getOrNull() ?: "0.3.2"
  }

  val keepScreenOn by RoverSessionRepository.keepScreenOn.collectAsState()
  val view = LocalView.current
  DisposableEffect(view, keepScreenOn) {
    view.keepScreenOn = keepScreenOn
    onDispose {
      view.keepScreenOn = false
    }
  }

  var selectedTab by remember { mutableIntStateOf(0) }
  val tabs = listOf(
    "BLE" to "Link",
    "GIS" to "Map",
    "NAV" to "Guide",
    "PIN" to "Pins",
    "HW" to "Ctrl"
  )

  val subtitle = when (selectedTab) {
    0 -> "Link & NTRIP"
    1 -> "Parcel GIS Map"
    2 -> "Unified Stakeout"
    3 -> "Survey & WP Files"
    else -> "Hardware Control"
  }

  @Suppress("DEPRECATION")
  val tightNoPad = PlatformTextStyle(includeFontPadding = false)

  Column(
    modifier = Modifier
      .fillMaxSize()
      .background(Color(0xFF0A0F16))
  ) {
    // 1. Compact Top Bar (saves ~30+ dp vs Material TopAppBar)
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
        0 -> RoverCompanionScreen(embedInShell = true)
        1 -> MapParcelScreen(onOpenGuideTab = { selectedTab = 2 })
        2 -> GuidanceScreen()
        3 -> PinSurveyScreen(onOpenMapTab = { selectedTab = 1 })
        else -> ControlFieldBookScreen()
      }
    }

    // 3. Compact Bottom Navigation Bar (saves ~25+ dp vs Material NavigationBar)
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
          Column(
            modifier = Modifier
              .weight(1f)
              .clickable { selectedTab = idx }
              .padding(vertical = 3.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(1.dp)
          ) {
            Text(
              text = glyph,
              fontWeight = FontWeight.Bold,
              fontSize = 13.sp,
              color = if (active) Color(0xFF38BDF8) else Color(0xFF94A3B8),
              style = TextStyle(platformStyle = tightNoPad, lineHeight = 14.sp),
              maxLines = 1,
              softWrap = false
            )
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

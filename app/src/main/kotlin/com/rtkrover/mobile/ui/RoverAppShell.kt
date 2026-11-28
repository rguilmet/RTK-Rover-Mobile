package com.rtkrover.mobile.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RoverAppShell() {
  val context = LocalContext.current
  RoverSessionRepository.ensureInitialized(context)

  val appVersion = remember(context) {
    runCatching {
      context.packageManager.getPackageInfo(context.packageName, 0).versionName
    }.getOrNull() ?: "0.3.0"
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
  val tabs = listOf("Link", "Map", "Guide", "Ctrl")

  Scaffold(
    topBar = {
      TopAppBar(
        title = {
          val subtitle = when (selectedTab) {
            0 -> "Link & NTRIP"
            1 -> "Parcel GIS Map"
            2 -> "Unified Stakeout"
            else -> "Field Book & Ctrl"
          }
          Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(
              text = "RTK-Rover  |  $subtitle",
              fontWeight = FontWeight.Bold,
              fontSize = 17.sp,
              color = Color(0xFFF8FAFC),
              style = @Suppress("DEPRECATION") TextStyle(
                platformStyle = PlatformTextStyle(includeFontPadding = false),
                lineHeight = 19.sp
              ),
              maxLines = 1,
              softWrap = false,
              overflow = TextOverflow.Ellipsis
            )
            Text(
              text = "Mobile v$appVersion",
              fontSize = 11.sp,
              color = Color(0xFFCBD5E1),
              style = @Suppress("DEPRECATION") TextStyle(
                platformStyle = PlatformTextStyle(includeFontPadding = false),
                lineHeight = 12.sp
              ),
              maxLines = 1,
              softWrap = false
            )
          }
        }
      )
    },
    bottomBar = {
      NavigationBar {
        tabs.forEachIndexed { idx, label ->
          NavigationBarItem(
            selected = selectedTab == idx,
            onClick = { selectedTab = idx },
            icon = {
              val glyph = when (idx) {
                0 -> "BLE"
                1 -> "GIS"
                2 -> "NAV"
                else -> "HW"
              }
              Text(glyph, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
            },
            label = { Text(label, maxLines = 1, softWrap = false) }
          )
        }
      }
    }
  ) { innerPadding ->
    Column(
      modifier = Modifier
        .fillMaxSize()
        .padding(innerPadding)
    ) {
      RoverStatusHeader()
      HorizontalDivider(color = Color(0xFF1E293B))
      Box(
        modifier = Modifier
          .weight(1f)
          .fillMaxWidth()
      ) {
        when (selectedTab) {
          0 -> RoverCompanionScreen(embedInShell = true)
          1 -> MapParcelScreen(onOpenGuideTab = { selectedTab = 2 })
          2 -> GuidanceScreen()
          else -> ControlFieldBookScreen()
        }
      }
    }
  }
}

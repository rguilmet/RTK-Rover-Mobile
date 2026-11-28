package com.rtkrover.mobile.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RoverAppShell() {
  var selectedTab by remember { mutableIntStateOf(0) }
  val tabs = listOf("Link", "Map", "Guide")

  Scaffold(
    topBar = {
      TopAppBar(
        title = {
          val subtitle = when (selectedTab) {
            0 -> "Link & NTRIP"
            1 -> "Parcel GIS Map"
            else -> "Unified Stakeout"
          }
          Text("RTK-Rover  |  $subtitle", fontWeight = FontWeight.Bold)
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
                else -> "NAV"
              }
              Text(glyph, fontWeight = FontWeight.Bold)
            },
            label = { Text(label) }
          )
        }
      }
    }
  ) { innerPadding ->
    Box(
      modifier = Modifier
        .fillMaxSize()
        .padding(innerPadding)
    ) {
      when (selectedTab) {
        0 -> RoverCompanionScreen(embedInShell = true)
        1 -> MapParcelScreen(onOpenGuideTab = { selectedTab = 2 })
        else -> GuidanceScreen()
      }
    }
  }
}

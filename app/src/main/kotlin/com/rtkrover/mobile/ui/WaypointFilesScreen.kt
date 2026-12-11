package com.rtkrover.mobile.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.fic.ble.sdk.FicConnectionPhase
import com.rtkrover.mobile.nav.GeodesicNavEngine
import com.rtkrover.mobile.service.RoverSessionRepository
import com.rtkrover.mobile.ui.theme.RoverButtonShape
import java.util.Locale

@Composable
fun WaypointFilesScreen(onOpenMapTab: () -> Unit) {
  val context = LocalContext.current
  RoverSessionRepository.ensureInitialized(context)

  val conn by RoverSessionRepository.bleClient.connectionState.collectAsState()
  val telem by RoverSessionRepository.telemetry.collectAsState()
  val dataset by RoverSessionRepository.dataset.collectAsState()
  val roverSdFiles by RoverSessionRepository.roverSdWaypointFiles.collectAsState()
  val localFiles by RoverSessionRepository.localWaypointFiles.collectAsState()
  val draftWp by RoverSessionRepository.draftWpFile.collectAsState()
  val useImperial by RoverSessionRepository.useImperialUnits.collectAsState()

  val isConnected = conn.phase == FicConnectionPhase.CONNECTED
  LaunchedEffect(isConnected) {
    if (isConnected && roverSdFiles.isEmpty()) {
      RoverSessionRepository.refreshRoverSdWaypointFiles()
    }
  }

  val btnPad = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
  val fieldColors = OutlinedTextFieldDefaults.colors(
    focusedTextColor = Color.White,
    unfocusedTextColor = Color(0xFFF1F5F9),
    focusedLabelColor = Color(0xFF7DD3FC),
    unfocusedLabelColor = Color(0xFFCBD5E1),
    focusedBorderColor = Color(0xFF38BDF8),
    unfocusedBorderColor = Color(0xFF64748B),
    cursorColor = Color(0xFF38BDF8)
  )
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

  var ptLabel by remember(draftWp.points.size) {
    mutableStateOf(String.format(Locale.US, "WP%02d", draftWp.points.size + 1))
  }
  var ptBoundary by remember { mutableStateOf(true) }
  var ptNote by remember { mutableStateOf("") }

  Column(
    modifier = Modifier
      .fillMaxSize()
      .background(Color(0xFF0B1016))
      .padding(8.dp)
      .verticalScroll(rememberScrollState()),
    verticalArrangement = Arrangement.spacedBy(8.dp)
  ) {
    // 1. Scrollable Waypoint File Table (Rover SD + Local Phone Datasets)
    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF151E29))) {
      Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Column(Modifier.weight(1f)) {
            Text("Waypoint File Library", color = Color(0xFFF8FAFC), fontWeight = FontWeight.Bold)
            Text(
              text = "Active: ${dataset.name.substringAfterLast('/')} (${dataset.waypoints.size} pts)",
              color = Color(0xFF93C5FD),
              fontFamily = FontFamily.Monospace,
              style = MaterialTheme.typography.labelSmall,
              maxLines = 1,
              softWrap = false,
              overflow = TextOverflow.Ellipsis
            )
          }
          OutlinedButton(
            onClick = { RoverSessionRepository.refreshRoverSdWaypointFiles() },
            enabled = isConnected,
            shape = RoverButtonShape,
            colors = outlinedColors,
            border = btnBorder,
            contentPadding = btnPad
          ) { Text("Refresh SD", maxLines = 1, softWrap = false) }
        }

        val tableRows = buildList {
          roverSdFiles.forEach { add(Triple("SD", it, true)) }
          localFiles.forEach { add(Triple("PH", it, false)) }
        }
        if (tableRows.isEmpty()) {
          Text(
            text = "No CSV files listed yet. Connect to Rover or Import a file.",
            color = Color(0xFF94A3B8),
            style = MaterialTheme.typography.bodySmall
          )
        } else {
          Column(
            modifier = Modifier
              .fillMaxWidth()
              .heightIn(max = 220.dp)
              .background(Color(0xFF0E141D), shape = MaterialTheme.shapes.small)
              .verticalScroll(rememberScrollState())
              .padding(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
          ) {
            tableRows.forEach { (srcTag, fname, fromSd) ->
              val isActive = (fromSd == dataset.fromRoverSd) &&
                dataset.name.substringAfterLast('/').equals(fname, ignoreCase = true)
              Row(
                modifier = Modifier
                  .fillMaxWidth()
                  .background(
                    if (isActive) Color(0xFF0C4A6E) else Color(0xFF151E29),
                    shape = MaterialTheme.shapes.small
                  )
                  .clickable(enabled = !fromSd || isConnected) {
                    if (fromSd) {
                      RoverSessionRepository.switchRoverWaypointFile(fname)
                    } else {
                      RoverSessionRepository.loadLocalWaypointFile(fname)
                    }
                    onOpenMapTab()
                  }
                  .padding(horizontal = 8.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
              ) {
                Surface(
                  color = if (fromSd) Color(0xFF0284C7) else Color(0xFF0E8A4E),
                  shape = MaterialTheme.shapes.extraSmall
                ) {
                  Text(
                    text = srcTag,
                    color = Color.White,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                  )
                }
                Text(
                  text = fname,
                  color = Color(0xFFF8FAFC),
                  fontFamily = FontFamily.Monospace,
                  fontWeight = if (isActive) FontWeight.Bold else FontWeight.Normal,
                  style = MaterialTheme.typography.bodySmall,
                  maxLines = 1,
                  softWrap = false,
                  overflow = TextOverflow.Ellipsis,
                  modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 8.dp)
                )
                Text(
                  text = if (isActive) "ACTIVE" else "LOAD",
                  color = if (isActive) Color(0xFF00FF7F) else Color(0xFF7DD3FC),
                  fontFamily = FontFamily.Monospace,
                  fontWeight = FontWeight.Bold,
                  style = MaterialTheme.typography.labelSmall
                )
              }
            }
          }
        }

        if (!dataset.fromRoverSd && dataset.waypoints.isNotEmpty()) {
          Button(
            onClick = { RoverSessionRepository.pushDatasetToRoverAndActivate(dataset, dataset.name) },
            enabled = isConnected,
            shape = RoverButtonShape,
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0284C7), contentColor = Color.White),
            contentPadding = btnPad,
            modifier = Modifier.fillMaxWidth()
          ) { Text("Push Active '${dataset.name.substringAfterLast('/')}' to Rover SD", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) }
        }
      }
    }

    // 2. Build New Waypoint File Directly From Live RTK Positions
    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF151E29))) {
      Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val liveStatus = telem?.let {
          "${it.fixLabel} | ${GeodesicNavEngine.formatDistance(it.hAccM.toDouble(), useImperial)}"
        } ?: "Offline"
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Text("Build New Waypoint File", color = Color(0xFFF8FAFC), fontWeight = FontWeight.Bold)
          Text(liveStatus, color = Color(0xFF93C5FD), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall)
        }

        OutlinedTextField(
          value = draftWp.filename,
          onValueChange = { RoverSessionRepository.setDraftFilename(it) },
          label = { Text("New File Name (.csv)") },
          colors = fieldColors,
          singleLine = true,
          modifier = Modifier.fillMaxWidth()
        )

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          OutlinedTextField(
            value = ptLabel,
            onValueChange = { ptLabel = it.take(16) },
            label = { Text("Point Label") },
            colors = fieldColors,
            singleLine = true,
            modifier = Modifier.weight(0.45f)
          )
          OutlinedTextField(
            value = ptNote,
            onValueChange = { ptNote = it.take(40) },
            label = { Text("Note (opt)") },
            colors = fieldColors,
            singleLine = true,
            modifier = Modifier.weight(0.55f)
          )
        }

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalAlignment = Alignment.CenterVertically
        ) {
          PinDropdownBox(
            label = "Type",
            valueText = if (ptBoundary) "Boundary Vertex" else "Control Pt (poly=0)",
            modifier = Modifier.weight(1f)
          ) { dismiss ->
            DropdownMenuItem(
              text = { Text("Boundary Vertex (closed poly)", color = Color(0xFFF8FAFC)) },
              onClick = { ptBoundary = true; dismiss() }
            )
            DropdownMenuItem(
              text = { Text("Control Pt (poly=0)", color = Color(0xFFF8FAFC)) },
              onClick = { ptBoundary = false; dismiss() }
            )
          }

          val isPhoneLive = telem?.isPhoneSource == true
          val canCaptureLive = telem != null && (!isPhoneLive || telem?.fixType == 1)
          Button(
            onClick = { RoverSessionRepository.addDraftPointFromLiveTip(ptLabel, ptBoundary, ptNote) },
            enabled = canCaptureLive,
            shape = RoverButtonShape,
            colors = ButtonDefaults.buttonColors(
              containerColor = if (isPhoneLive) Color(0xFF0284C7) else Color(0xFF0E8A4E),
              contentColor = Color.White,
              disabledContainerColor = Color(0xFF243447),
              disabledContentColor = Color(0xFFCBD5E1)
            ),
            contentPadding = btnPad
          ) { Text(if (isPhoneLive) "+ Add Phone GPS Pt" else "+ Add Live Pt", maxLines = 1, softWrap = false) }
        }

        ScrollableActionRow(
          edgeBgColor = Color(0xFF151E29),
          horizontalSpacing = 6.dp
        ) {
          FilledTonalButton(
            onClick = {
              if (RoverSessionRepository.saveDraftToLocalAndMap()) {
                onOpenMapTab()
              }
            },
            enabled = draftWp.points.isNotEmpty(),
            shape = RoverButtonShape,
            colors = tonalColors,
            contentPadding = btnPad
          ) { Text("Save & Map (${draftWp.points.size})", maxLines = 1, softWrap = false) }

          Button(
            onClick = { RoverSessionRepository.pushDraftToRoverSd() },
            enabled = isConnected && draftWp.points.isNotEmpty(),
            shape = RoverButtonShape,
            colors = ButtonDefaults.buttonColors(
              containerColor = Color(0xFF0284C7),
              contentColor = Color.White,
              disabledContainerColor = Color(0xFF243447),
              disabledContentColor = Color(0xFFCBD5E1)
            ),
            contentPadding = btnPad
          ) { Text("Push to Rover SD", maxLines = 1, softWrap = false) }

          OutlinedButton(
            onClick = { RoverSessionRepository.clearDraftWpFile() },
            enabled = draftWp.points.isNotEmpty(),
            shape = RoverButtonShape,
            colors = outlinedColors,
            border = btnBorder,
            contentPadding = btnPad
          ) { Text("Clear", maxLines = 1, softWrap = false) }
        }

        if (draftWp.points.isNotEmpty()) {
          HorizontalDivider(color = Color(0xFF334155))
          draftWp.points.forEachIndexed { idx, wp ->
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically
            ) {
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  text = "${wp.label} (${if (wp.polyOrder > 0) "poly=${wp.polyOrder}" else "ctrl"}) ${wp.notes}".trim(),
                  color = Color(0xFFF8FAFC),
                  fontWeight = FontWeight.SemiBold,
                  maxLines = 1,
                  softWrap = false,
                  overflow = TextOverflow.Ellipsis,
                  style = MaterialTheme.typography.bodySmall
                )
                Text(
                  text = String.format(Locale.US, "%.8f, %.8f [%s]", wp.latitude, wp.longitude, wp.posFix),
                  color = Color(0xFFCBD5E1),
                  fontFamily = FontFamily.Monospace,
                  maxLines = 1,
                  softWrap = false,
                  overflow = TextOverflow.Ellipsis,
                  style = MaterialTheme.typography.labelSmall
                )
              }
              OutlinedButton(
                onClick = { RoverSessionRepository.removeDraftPoint(idx) },
                shape = RoverButtonShape,
                colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFFFCA5A5)),
                border = BorderStroke(1.dp, Color(0xFF991B1B)),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
              ) { Text("Del", maxLines = 1, softWrap = false) }
            }
          }
        }
      }
    }
  }
}

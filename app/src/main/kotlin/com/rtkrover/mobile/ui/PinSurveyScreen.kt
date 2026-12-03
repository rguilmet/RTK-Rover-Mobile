package com.rtkrover.mobile.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import com.rtkrover.mobile.fieldbook.FieldBookInterop
import com.rtkrover.mobile.nav.GeodesicNavEngine
import com.rtkrover.mobile.service.RoverSessionRepository
import java.util.Locale

@Composable
fun PinSurveyScreen(onOpenMapTab: () -> Unit) {
  val context = LocalContext.current
  RoverSessionRepository.ensureInitialized(context)

  val conn by RoverSessionRepository.bleClient.connectionState.collectAsState()
  val telem by RoverSessionRepository.telemetry.collectAsState()
  val dataset by RoverSessionRepository.dataset.collectAsState()
  val pins by RoverSessionRepository.surveyedPins.collectAsState()
  val surveyProg by RoverSessionRepository.surveyProgress.collectAsState()
  val roverSdFiles by RoverSessionRepository.roverSdWaypointFiles.collectAsState()
  val localFiles by RoverSessionRepository.localWaypointFiles.collectAsState()
  val draftWp by RoverSessionRepository.draftWpFile.collectAsState()
  val useImperial by RoverSessionRepository.useImperialUnits.collectAsState()

  val isConnected = conn.phase == FicConnectionPhase.CONNECTED
  val btnPad = PaddingValues(horizontal = 10.dp, vertical = 4.dp)

  val chipColors = FilterChipDefaults.filterChipColors(
    containerColor = Color(0xFF1E293B),
    labelColor = Color(0xFFF8FAFC),
    selectedContainerColor = Color(0xFF0284C7),
    selectedLabelColor = Color.White,
    disabledContainerColor = Color(0xFF16202E),
    disabledLabelColor = Color(0xFF94A3B8)
  )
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

  // Sub-mode: 0 = QC Monument Pins (0x85 Field Book), 1 = Quick Waypoint File Switcher & Builder
  var subMode by remember { mutableIntStateOf(0) }

  var durationS by remember { mutableIntStateOf(5) }
  var prefix by remember { mutableStateOf("P") }
  var note by remember { mutableStateOf("IRON PIN") }

  var ptLabel by remember(draftWp.points.size) {
    mutableStateOf(String.format(Locale.US, "WP%02d", draftWp.points.size + 1))
  }
  var ptBoundary by remember { mutableStateOf(true) }
  var ptNote by remember { mutableStateOf("") }

  val exportCsvLauncher = rememberLauncherForActivityResult(
    ActivityResultContracts.CreateDocument("text/csv")
  ) { uri ->
    if (uri == null) return@rememberLauncherForActivityResult
    runCatching {
      val payload = FieldBookInterop.exportCsv(pins)
      context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(payload) }
      RoverSessionRepository.appendLog("FIELDBOOK", "Exported ${pins.size} pins CSV")
    }.onFailure { RoverSessionRepository.appendLog("FIELDBOOK", "CSV export error: ${it.message}") }
  }

  val exportGeoJsonLauncher = rememberLauncherForActivityResult(
    ActivityResultContracts.CreateDocument("application/geo+json")
  ) { uri ->
    if (uri == null) return@rememberLauncherForActivityResult
    runCatching {
      val payload = FieldBookInterop.exportGeoJson(pins)
      context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(payload) }
      RoverSessionRepository.appendLog("FIELDBOOK", "Exported ${pins.size} pins GeoJSON")
    }.onFailure { RoverSessionRepository.appendLog("FIELDBOOK", "GeoJSON export error: ${it.message}") }
  }

  Column(
    modifier = Modifier
      .fillMaxSize()
      .background(Color(0xFF0B1016))
      .padding(8.dp)
      .verticalScroll(rememberScrollState()),
    verticalArrangement = Arrangement.spacedBy(8.dp)
  ) {
    // Segmented Bar: QC Pins (0x85) vs Build WP & Files
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
      FilterChip(
        selected = subMode == 0,
        onClick = { subMode = 0 },
        colors = chipColors,
        modifier = Modifier.weight(1f),
        label = { Text("QC Pins (0x85)", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) }
      )
      FilterChip(
        selected = subMode == 1,
        onClick = { subMode = 1 },
        colors = chipColors,
        modifier = Modifier.weight(1f),
        label = { Text("Build WP & Files", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) }
      )
    }

    if (subMode == 0) {
      // Mode 0: Remote QC Pin Logger & Crash-Safe SQLite Field Book
      Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF151E29))) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
          ) {
            Text("QC Pin Recovery & Field Book", color = Color(0xFFF8FAFC), fontWeight = FontWeight.Bold)
            Surface(color = Color(0xFF1E3A8A), shape = MaterialTheme.shapes.small) {
              Text(
                text = "${pins.size} PINS",
                color = Color.White,
                fontFamily = FontFamily.Monospace,
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
              )
            }
          }

          Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
          ) {
            listOf(1, 5, 10, 30).forEach { sec ->
              FilterChip(
                selected = durationS == sec,
                onClick = { durationS = sec },
                colors = chipColors,
                label = { Text("${sec}s", maxLines = 1, softWrap = false) }
              )
            }
          }

          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
              value = prefix,
              onValueChange = { prefix = it.take(8) },
              label = { Text("Prefix") },
              colors = fieldColors,
              singleLine = true,
              modifier = Modifier.weight(0.35f)
            )
            OutlinedTextField(
              value = note,
              onValueChange = { note = it.take(40) },
              label = { Text("Monument Note") },
              colors = fieldColors,
              singleLine = true,
              modifier = Modifier.weight(0.65f)
            )
          }

          Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
          ) {
            listOf("IRON PIN", "REBAR", "CORNER", "STONE", "DRILL").forEach { tag ->
              FilterChip(
                selected = note == tag,
                onClick = { note = tag },
                colors = chipColors,
                label = { Text(tag, maxLines = 1, softWrap = false, style = MaterialTheme.typography.labelSmall) }
              )
            }
          }

          if (surveyProg.active) {
            LinearProgressIndicator(
              progress = { surveyProg.pct.coerceIn(0, 100) / 100f },
              modifier = Modifier.fillMaxWidth()
            )
          }
          Text(
            text = surveyProg.statusMessage,
            color = when (surveyProg.lastOk) {
              true -> Color(0xFF6EE7B7)
              false -> Color(0xFFFCA5A5)
              else -> Color(0xFF93C5FD)
            },
            fontFamily = FontFamily.Monospace,
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
          )

          Row(
            modifier = Modifier
              .fillMaxWidth()
              .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
          ) {
            Button(
              onClick = { RoverSessionRepository.startRemoteSurvey(durationS, prefix, note) },
              enabled = isConnected && !surveyProg.active,
              colors = ButtonDefaults.buttonColors(
                containerColor = Color(0xFF0E8A4E),
                contentColor = Color.White,
                disabledContainerColor = Color(0xFF243447),
                disabledContentColor = Color(0xFFCBD5E1)
              ),
              contentPadding = btnPad
            ) { Text("LOG PIN", maxLines = 1, softWrap = false) }

            FilledTonalButton(
              onClick = { RoverSessionRepository.abortRemoteSurvey() },
              enabled = isConnected && surveyProg.active,
              colors = tonalColors,
              contentPadding = btnPad
            ) { Text("ABORT", maxLines = 1, softWrap = false) }

            OutlinedButton(
              onClick = { RoverSessionRepository.pullSurveyPinsFromRover() },
              enabled = isConnected,
              colors = outlinedColors,
              border = btnBorder,
              contentPadding = btnPad
            ) { Text("Pull SD Pins", maxLines = 1, softWrap = false) }

            OutlinedButton(
              onClick = { exportCsvLauncher.launch("field_book_pins.csv") },
              enabled = pins.isNotEmpty(),
              colors = outlinedColors,
              border = btnBorder,
              contentPadding = btnPad
            ) { Text("CSV", maxLines = 1, softWrap = false) }

            OutlinedButton(
              onClick = { exportGeoJsonLauncher.launch("field_book_pins.geojson") },
              enabled = pins.isNotEmpty(),
              colors = outlinedColors,
              border = btnBorder,
              contentPadding = btnPad
            ) { Text("GeoJSON", maxLines = 1, softWrap = false) }
          }

          if (pins.isNotEmpty()) {
            HorizontalDivider(color = Color(0xFF334155))
            pins.take(20).forEach { pin ->
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
              ) {
                Column(modifier = Modifier.weight(1f)) {
                  Text(
                    text = "${pin.label} (${pin.note.ifBlank { pin.origin }})",
                    color = Color(0xFFF8FAFC),
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall
                  )
                  Text(
                    text = String.format(
                      Locale.US,
                      "%.8f, %.8f | H:%.3fm | sig:%.3fm tilt:%.1f [%s]",
                      pin.latitude,
                      pin.longitude,
                      pin.heightM,
                      pin.hSigmaM,
                      pin.maxTiltDeg,
                      pin.fixLabel
                    ),
                    color = Color(0xFFCBD5E1),
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.labelSmall
                  )
                }
                OutlinedButton(
                  onClick = { RoverSessionRepository.deleteFieldBookPin(pin.id) },
                  colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFFFCA5A5)),
                  border = BorderStroke(1.dp, Color(0xFF991B1B)),
                  contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                ) { Text("Del", maxLines = 1, softWrap = false) }
              }
            }
          }
        }
      }
    } else {
      // Mode 1A: Quick Waypoint File Switcher (Rover SD + Local Phone Datasets)
      Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF151E29))) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
          ) {
            Text(
              text = "Active: ${dataset.name} (${dataset.waypoints.size} pts)",
              color = Color(0xFFF8FAFC),
              fontWeight = FontWeight.Bold,
              maxLines = 1,
              softWrap = false,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier.weight(1f)
            )
            OutlinedButton(
              onClick = { RoverSessionRepository.refreshRoverSdWaypointFiles() },
              enabled = isConnected,
              colors = outlinedColors,
              border = btnBorder,
              contentPadding = btnPad
            ) { Text("Refresh SD", maxLines = 1, softWrap = false) }
          }

          if (roverSdFiles.isNotEmpty()) {
            Text("Rover SD Waypoint Files (1-Tap Switch):", color = Color(0xFF7DD3FC), style = MaterialTheme.typography.labelSmall)
            Row(
              modifier = Modifier.horizontalScroll(rememberScrollState()),
              horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
              roverSdFiles.forEach { fname ->
                val isActive = dataset.fromRoverSd &&
                  dataset.name.substringAfterLast('/').equals(fname, ignoreCase = true)
                FilterChip(
                  selected = isActive,
                  enabled = isConnected,
                  onClick = {
                    RoverSessionRepository.switchRoverWaypointFile(fname)
                    onOpenMapTab()
                  },
                  colors = chipColors,
                  label = { Text(fname, maxLines = 1, softWrap = false, style = MaterialTheme.typography.labelSmall) }
                )
              }
            }
          }

          if (localFiles.isNotEmpty()) {
            Text("Phone Saved Waypoint Files:", color = Color(0xFF6EE7B7), style = MaterialTheme.typography.labelSmall)
            Row(
              modifier = Modifier.horizontalScroll(rememberScrollState()),
              horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
              localFiles.forEach { fname ->
                val isActive = !dataset.fromRoverSd &&
                  dataset.name.substringAfterLast('/').equals(fname, ignoreCase = true)
                FilterChip(
                  selected = isActive,
                  onClick = {
                    RoverSessionRepository.loadLocalWaypointFile(fname)
                    onOpenMapTab()
                  },
                  colors = chipColors,
                  label = { Text(fname, maxLines = 1, softWrap = false, style = MaterialTheme.typography.labelSmall) }
                )
              }
            }
          }

          if (!dataset.fromRoverSd && dataset.waypoints.isNotEmpty()) {
            Button(
              onClick = { RoverSessionRepository.pushDatasetToRoverAndActivate(dataset, dataset.name) },
              enabled = isConnected,
              colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0284C7), contentColor = Color.White),
              contentPadding = btnPad
            ) { Text("Push Active '${dataset.name}' to Rover SD", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) }
          }
        }
      }

      // Mode 1B: Build New Waypoint File Directly From Live RTK Positions
      Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF151E29))) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          val liveStatus = telem?.let {
            "${it.fixLabel} | hAcc ${GeodesicNavEngine.formatDistance(it.hAccM.toDouble(), useImperial)}"
          } ?: "Offline (no live RTK position)"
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
            modifier = Modifier
              .fillMaxWidth()
              .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
          ) {
            FilterChip(
              selected = ptBoundary,
              onClick = { ptBoundary = true },
              colors = chipColors,
              label = { Text("Boundary Vertex", maxLines = 1, softWrap = false) }
            )
            FilterChip(
              selected = !ptBoundary,
              onClick = { ptBoundary = false },
              colors = chipColors,
              label = { Text("Control Pt (poly=0)", maxLines = 1, softWrap = false) }
            )
            Button(
              onClick = { RoverSessionRepository.addDraftPointFromLiveTip(ptLabel, ptBoundary, ptNote) },
              enabled = telem != null,
              colors = ButtonDefaults.buttonColors(
                containerColor = Color(0xFF0E8A4E),
                contentColor = Color.White,
                disabledContainerColor = Color(0xFF243447),
                disabledContentColor = Color(0xFFCBD5E1)
              ),
              contentPadding = btnPad
            ) { Text("+ Add Live Pt", maxLines = 1, softWrap = false) }
          }

          Row(
            modifier = Modifier
              .fillMaxWidth()
              .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
          ) {
            FilledTonalButton(
              onClick = {
                if (RoverSessionRepository.saveDraftToLocalAndMap()) {
                  onOpenMapTab()
                }
              },
              enabled = draftWp.points.isNotEmpty(),
              colors = tonalColors,
              contentPadding = btnPad
            ) { Text("Save & Map (${draftWp.points.size})", maxLines = 1, softWrap = false) }

            Button(
              onClick = { RoverSessionRepository.pushDraftToRoverSd() },
              enabled = isConnected && draftWp.points.isNotEmpty(),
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
}

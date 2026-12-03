package com.rtkrover.mobile.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import com.rtkrover.mobile.fieldbook.RoverSurveyPresets
import com.rtkrover.mobile.nav.GeodesicNavEngine
import com.rtkrover.mobile.service.RoverSessionRepository
import com.rtkrover.mobile.ui.theme.RoverButtonShape
import java.util.Locale

@Composable
private fun PinDropdownBox(
  label: String,
  valueText: String,
  modifier: Modifier = Modifier,
  content: @Composable (dismiss: () -> Unit) -> Unit
) {
  var expanded by remember { mutableStateOf(false) }
  Box(modifier = modifier) {
    OutlinedButton(
      onClick = { expanded = true },
      shape = RoverButtonShape,
      colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFFF8FAFC)),
      border = BorderStroke(1.dp, Color(0xFF64748B)),
      contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
      modifier = Modifier.fillMaxWidth()
    ) {
      Text(
        text = if (label.isNotEmpty()) "$label: $valueText v" else "$valueText v",
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Ellipsis
      )
    }
    DropdownMenu(
      expanded = expanded,
      onDismissRequest = { expanded = false },
      modifier = Modifier.background(Color(0xFF1E293B))
    ) {
      content { expanded = false }
    }
  }
}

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
  val btnPad = PaddingValues(horizontal = 10.dp, vertical = 6.dp)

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

  // Sub-mode: 0 = QC Monument Pins (0x85 Field Book), 1 = Waypoint Files & Builder
  var subMode by remember { mutableIntStateOf(0) }

  // Mode 0 state matching Rover Tile 1 (waypoint_survey_log.cpp)
  var prefix by remember { mutableStateOf("<DERIVED>") }
  var noteTag by remember { mutableStateOf("(No Tag)") }
  var customNote by remember { mutableStateOf("") }
  var durationS by remember { mutableIntStateOf(5) }

  // Mode 1 state (Field Waypoint-File Authoring)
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
    // Top Segmented Switch: QC Pins (0x85) vs WP Files & Builder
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
        onClick = {
          subMode = 1
          if (isConnected && roverSdFiles.isEmpty()) {
            RoverSessionRepository.refreshRoverSdWaypointFiles()
          }
        },
        colors = chipColors,
        modifier = Modifier.weight(1f),
        label = { Text("WP Files & Builder", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) }
      )
    }

    if (subMode == 0) {
      // Mode 0: Rover-Aligned QC Pin Recovery & SQLite Field Book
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

          // Row 1: Prefix Pulldown & Avg Duration Pulldown (matching Rover Tile 1)
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
          ) {
            PinDropdownBox(
              label = "ID",
              valueText = prefix,
              modifier = Modifier.weight(1.35f)
            ) { dismiss ->
              RoverSurveyPresets.PREFIXES.forEach { p ->
                DropdownMenuItem(
                  text = { Text(p, color = Color(0xFFF8FAFC), fontWeight = if (p == prefix) FontWeight.Bold else FontWeight.Normal) },
                  onClick = {
                    prefix = p
                    dismiss()
                  }
                )
              }
            }

            PinDropdownBox(
              label = "Avg",
              valueText = "${durationS}s",
              modifier = Modifier.weight(0.65f)
            ) { dismiss ->
              RoverSurveyPresets.DURATIONS_S.forEach { sec ->
                DropdownMenuItem(
                  text = { Text("${sec}s", color = Color(0xFFF8FAFC), fontWeight = if (sec == durationS) FontWeight.Bold else FontWeight.Normal) },
                  onClick = {
                    durationS = sec
                    dismiss()
                  }
                )
              }
            }
          }

          // Row 2: Monument / Note Tag Pulldown (Option A sticky <DERIVED> sync)
          PinDropdownBox(
            label = "Pin",
            valueText = noteTag,
            modifier = Modifier.fillMaxWidth()
          ) { dismiss ->
            RoverSurveyPresets.NOTE_TAGS.forEach { tag ->
              DropdownMenuItem(
                text = { Text(tag, color = Color(0xFFF8FAFC), fontWeight = if (tag == noteTag) FontWeight.Bold else FontWeight.Normal) },
                onClick = {
                  noteTag = tag
                  prefix = RoverSurveyPresets.resolvePrefixForNoteTag(prefix, tag)
                  dismiss()
                }
              )
            }
          }

          OutlinedTextField(
            value = customNote,
            onValueChange = { customNote = it.take(44) },
            label = { Text("Custom Note Override (optional)") },
            colors = fieldColors,
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
          )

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

          // Primary LOG Action Button echoing active Note Tag (matching Rover Tile 1)
          val logBtnText = if (noteTag == "(No Tag)") "LOG PIN NOW" else "LOG: $noteTag"
          val logBtnBg = if (noteTag.startsWith("NO PIN")) Color(0xFF0284C7) else Color(0xFF0E8A4E)
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
          ) {
            Button(
              onClick = {
                val wireNote = RoverSurveyPresets.wireNoteForTag(noteTag, customNote)
                RoverSessionRepository.startRemoteSurvey(durationS, prefix, wireNote)
              },
              enabled = isConnected && !surveyProg.active,
              shape = RoverButtonShape,
              colors = ButtonDefaults.buttonColors(
                containerColor = logBtnBg,
                contentColor = Color.White,
                disabledContainerColor = Color(0xFF243447),
                disabledContentColor = Color(0xFFCBD5E1)
              ),
              contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
              modifier = Modifier.weight(1f)
            ) {
              Text(logBtnText, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            }

            if (surveyProg.active) {
              FilledTonalButton(
                onClick = { RoverSessionRepository.abortRemoteSurvey() },
                enabled = isConnected,
                shape = RoverButtonShape,
                colors = ButtonDefaults.filledTonalButtonColors(
                  containerColor = Color(0xFFB91C1C),
                  contentColor = Color.White
                ),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
              ) { Text("ABORT", maxLines = 1, softWrap = false) }
            }
          }

          Row(
            modifier = Modifier
              .fillMaxWidth()
              .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
          ) {
            OutlinedButton(
              onClick = { RoverSessionRepository.pullSurveyPinsFromRover() },
              enabled = isConnected,
              shape = RoverButtonShape,
              colors = outlinedColors,
              border = btnBorder,
              contentPadding = btnPad
            ) { Text("Pull SD Pins", maxLines = 1, softWrap = false) }

            OutlinedButton(
              onClick = { exportCsvLauncher.launch("field_book_pins.csv") },
              enabled = pins.isNotEmpty(),
              shape = RoverButtonShape,
              colors = outlinedColors,
              border = btnBorder,
              contentPadding = btnPad
            ) { Text("Export CSV", maxLines = 1, softWrap = false) }

            OutlinedButton(
              onClick = { exportGeoJsonLauncher.launch("field_book_pins.geojson") },
              enabled = pins.isNotEmpty(),
              shape = RoverButtonShape,
              colors = outlinedColors,
              border = btnBorder,
              contentPadding = btnPad
            ) { Text("Export GeoJSON", maxLines = 1, softWrap = false) }
          }

          if (pins.isNotEmpty()) {
            HorizontalDivider(color = Color(0xFF334155))
            Column(
              modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 260.dp)
                .verticalScroll(rememberScrollState()),
              verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
              pins.forEach { pin ->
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
                        "%.8f, %.8f | H:%.3fm | sig:%.3fm [%s]",
                        pin.latitude,
                        pin.longitude,
                        pin.heightM,
                        pin.hSigmaM,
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
    } else {
      // Mode 1A: Scrollable Waypoint File Table (Rover SD + Local Phone Datasets)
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
                .heightIn(max = 200.dp)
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

      // Mode 1B: Build New Waypoint File Directly From Live RTK Positions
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

            Button(
              onClick = { RoverSessionRepository.addDraftPointFromLiveTip(ptLabel, ptBoundary, ptNote) },
              enabled = telem != null,
              shape = RoverButtonShape,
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
}

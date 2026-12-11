package com.rtkrover.mobile.ui

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import com.rtkrover.mobile.gis.SurveyDataset
import com.rtkrover.mobile.gis.SurveyFileInterop
import com.rtkrover.mobile.map.BaseMapLayer
import com.rtkrover.mobile.service.RoverSessionRepository
import com.rtkrover.mobile.service.locationRequiredPermissions
import com.rtkrover.mobile.ui.theme.RoverButtonShape
import java.io.File
import java.util.Locale

private enum class SharedExportFormat(val defaultFilename: String) {
  CSV("parcel_export.csv"),
  GEOJSON("parcel_export.geojson"),
  KML("parcel_export.kml"),
  DXF("parcel_export.dxf")
}

private fun queryImportDisplayName(context: Context, uri: Uri): String {
  context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
    if (c.moveToFirst()) {
      return c.getString(0) ?: "import"
    }
  }
  return uri.lastPathSegment ?: "import"
}

/**
 * Compact non-blocking prompt shown on GIS (`Map`) and NAV (`Guide`) tabs when BLE
 * is disconnected, offline Phone GPS is enabled, and Android Location permission is not yet granted.
 */
@Composable
fun OfflinePhoneGpsPermissionBanner(modifier: Modifier = Modifier) {
  val context = LocalContext.current
  RoverSessionRepository.ensureInitialized(context)

  val conn by RoverSessionRepository.bleClient.connectionState.collectAsState()
  val offlineGpsOn by RoverSessionRepository.offlinePhoneGpsEnabled.collectAsState()
  val hasLocPerm by RoverSessionRepository.locationPermissionGranted.collectAsState()

  LaunchedEffect(Unit) {
    RoverSessionRepository.refreshLocationPermission(context)
  }

  val permLauncher = rememberLauncherForActivityResult(
    ActivityResultContracts.RequestMultiplePermissions()
  ) {
    RoverSessionRepository.refreshLocationPermission(context)
  }

  if (conn.phase == FicConnectionPhase.CONNECTED || !offlineGpsOn || hasLocPerm) return

  Surface(
    modifier = modifier,
    color = Color(0xDD0C2438),
    border = BorderStroke(1.dp, Color(0xFF38BDF8)),
    shape = MaterialTheme.shapes.small
  ) {
    Row(
      modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalAlignment = Alignment.CenterVertically
    ) {
      Text(
        text = "Offline Phone GPS needs Location",
        color = Color(0xFFE0F2FE),
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.weight(1f, fill = false)
      )
      Button(
        onClick = { permLauncher.launch(locationRequiredPermissions()) },
        shape = RoverButtonShape,
        colors = ButtonDefaults.buttonColors(
          containerColor = Color(0xFF0284C7),
          contentColor = Color.White
        ),
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp)
      ) {
        Text("Enable", style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false)
      }
    }
  }
}

/**
 * Shared always-visible bottom action bar across GIS (`Map`) and NAV (`Guide`) tabs
 * ordered by field frequency of use: Map layer cycler (per-tab), `SWAP A<->B`,
 * `A:DEED`/`A:HERE`, `SET A`, system-wide Waypoints file selector, `Import GIS/MBT`, and `Export`.
 */
@Composable
fun SharedNavMapActionBar(
  activeLayer: BaseMapLayer,
  onCycleLayer: () -> Unit,
  bgColor: Color = Color(0xFF111827),
  fallbackOriginLat: Double = 42.3601,
  fallbackOriginLon: Double = -71.0940,
  onDatasetImported: ((SurveyDataset) -> Unit)? = null
) {
  val context = LocalContext.current
  val conn by RoverSessionRepository.bleClient.connectionState.collectAsState()
  val telem by RoverSessionRepository.telemetry.collectAsState()
  val dataset by RoverSessionRepository.dataset.collectAsState()
  val guidance by RoverSessionRepository.activeGuidance.collectAsState()
  val roverSdFiles by RoverSessionRepository.roverSdWaypointFiles.collectAsState()
  val localFiles by RoverSessionRepository.localWaypointFiles.collectAsState()

  var showFileSwitcher by remember { mutableStateOf(false) }
  var showExportMenu by remember { mutableStateOf(false) }
  var pendingExport by remember { mutableStateOf<SharedExportFormat?>(null) }

  val target = guidance.activeTarget
  val hasLineEnds = target.pointA != null && target.pointB != null &&
    (target.pointA.latitude != target.pointB.latitude || target.pointA.longitude != target.pointB.longitude)

  val importLauncher = rememberLauncherForActivityResult(
    ActivityResultContracts.OpenDocument()
  ) { uri ->
    if (uri == null) return@rememberLauncherForActivityResult
    val name = queryImportDisplayName(context, uri)
    val low = name.lowercase(Locale.US)
    runCatching {
      if (low.endsWith(".mbtiles")) {
        val dest = File(context.cacheDir, "imported_map.mbtiles")
        context.contentResolver.openInputStream(uri)?.use { inp ->
          dest.outputStream().use { out -> inp.copyTo(out) }
        }
        RoverSessionRepository.loadMbTilesFile(dest, name)
      } else {
        val text = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }.orEmpty()
        val parsed = when {
          low.endsWith(".geojson") || low.endsWith(".json") -> SurveyFileInterop.parseGeoJson(text, name)
          low.endsWith(".kml") -> SurveyFileInterop.parseKml(text, name)
          low.endsWith(".dxf") -> SurveyFileInterop.parseDxf(
            text,
            name,
            fallbackOriginLat = telem?.tipLat ?: fallbackOriginLat,
            fallbackOriginLon = telem?.tipLon ?: fallbackOriginLon
          )
          else -> SurveyFileInterop.parseCsv(text, name, fromRoverSd = false)
        }
        RoverSessionRepository.loadDataset(parsed)
        onDatasetImported?.invoke(parsed)
      }
    }.onFailure {
      RoverSessionRepository.appendLog("GIS", "Import failed: ${it.message}")
    }
  }

  val exportLauncher = rememberLauncherForActivityResult(
    ActivityResultContracts.CreateDocument("*/*")
  ) { uri ->
    val fmt = pendingExport ?: return@rememberLauncherForActivityResult
    pendingExport = null
    if (uri == null) return@rememberLauncherForActivityResult
    runCatching {
      val payload = when (fmt) {
        SharedExportFormat.CSV -> SurveyFileInterop.exportRoverCsv(dataset)
        SharedExportFormat.GEOJSON -> SurveyFileInterop.exportGeoJson(dataset)
        SharedExportFormat.KML -> SurveyFileInterop.exportKml(dataset)
        SharedExportFormat.DXF -> SurveyFileInterop.exportDxf(dataset)
      }
      context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(payload) }
      RoverSessionRepository.appendLog("GIS", "Exported ${fmt.name} (${dataset.waypoints.size} pts)")
    }.onFailure {
      RoverSessionRepository.appendLog("GIS", "Export error: ${it.message}")
    }
  }

  val compactPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
  val outlinedColors = ButtonDefaults.outlinedButtonColors(
    contentColor = Color(0xFFF8FAFC),
    disabledContentColor = Color(0xFF94A3B8)
  )
  val tonalColors = ButtonDefaults.filledTonalButtonColors(
    containerColor = Color(0xFF1E3A5F),
    contentColor = Color.White,
    disabledContainerColor = Color(0xFF1B2636),
    disabledContentColor = Color(0xFF94A3B8)
  )
  val btnBorder = BorderStroke(1.dp, Color(0xFF64748B))

  HorizontalDivider(color = Color(0xFF1E293B))
  Box(
    modifier = Modifier
      .fillMaxWidth()
      .background(bgColor)
      .padding(horizontal = 8.dp, vertical = 6.dp)
  ) {
    ScrollableActionRow(
      edgeBgColor = bgColor,
      horizontalSpacing = 6.dp
    ) {
      // 1. Per-tab Map Layer Cycler (CAD -> SAT -> OSM -> MBTILE -> CAD)
      if (activeLayer == BaseMapLayer.DARK_CAD) {
        OutlinedButton(
          onClick = onCycleLayer,
          shape = RoverButtonShape,
          colors = outlinedColors,
          border = btnBorder,
          contentPadding = compactPadding
        ) { Text(activeLayer.label, maxLines = 1, softWrap = false) }
      } else {
        Button(
          onClick = onCycleLayer,
          shape = RoverButtonShape,
          colors = ButtonDefaults.buttonColors(
            containerColor = Color(0xFF0284C7),
            contentColor = Color.White
          ),
          contentPadding = compactPadding
        ) { Text(activeLayer.label, maxLines = 1, softWrap = false) }
      }

      // 2. SWAP A<->B
      FilledTonalButton(
        onClick = { RoverSessionRepository.swapLineEnds() },
        enabled = hasLineEnds,
        shape = RoverButtonShape,
        colors = tonalColors,
        contentPadding = compactPadding
      ) { Text("SWAP A<->B", maxLines = 1, softWrap = false) }

      // 3. Active Anchor Mode Toggle (A:DEED / A:HERE)
      FilledTonalButton(
        onClick = { RoverSessionRepository.toggleAnchorMode() },
        enabled = target.pointB != null,
        shape = RoverButtonShape,
        colors = ButtonDefaults.filledTonalButtonColors(
          containerColor = if (target.fromHere) Color(0xFFB45309) else Color(0xFF1E3A5F),
          contentColor = Color.White,
          disabledContainerColor = Color(0xFF1B2636),
          disabledContentColor = Color(0xFF94A3B8)
        ),
        contentPadding = compactPadding
      ) {
        Text(
          text = if (target.fromHere) "A:HERE" else "A:DEED",
          maxLines = 1,
          softWrap = false
        )
      }

      // 4. SET A (drop A:HERE anchor at current ground tip)
      OutlinedButton(
        onClick = { RoverSessionRepository.reanchorHereNow() },
        enabled = target.pointB != null,
        shape = RoverButtonShape,
        colors = outlinedColors,
        border = btnBorder,
        contentPadding = compactPadding
      ) { Text("SET A", maxLines = 1, softWrap = false) }

      // 5. System-wide Waypoint File Selector Dropdown
      Box {
        FilledTonalButton(
          onClick = {
            showFileSwitcher = true
            if (conn.phase == FicConnectionPhase.CONNECTED && roverSdFiles.isEmpty()) {
              RoverSessionRepository.refreshRoverSdWaypointFiles()
            }
          },
          shape = RoverButtonShape,
          colors = tonalColors,
          contentPadding = compactPadding
        ) {
          val curShort = dataset.name.substringAfterLast('/').take(18)
          Text("$curShort v", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
        }
        DropdownMenu(
          expanded = showFileSwitcher,
          onDismissRequest = { showFileSwitcher = false },
          modifier = Modifier.background(Color(0xFF1E293B))
        ) {
          if (conn.phase == FicConnectionPhase.CONNECTED) {
            DropdownMenuItem(
              text = { Text("Refresh SD File List", color = Color(0xFF38BDF8), fontWeight = FontWeight.Bold) },
              onClick = { RoverSessionRepository.refreshRoverSdWaypointFiles() }
            )
            DropdownMenuItem(
              text = { Text("Pull Active Rover CSV", color = Color(0xFF6EE7B7), fontWeight = FontWeight.Bold) },
              onClick = {
                showFileSwitcher = false
                RoverSessionRepository.pullActiveCsvFromRover()
              }
            )
            roverSdFiles.forEach { fname ->
              val isActive = dataset.fromRoverSd &&
                dataset.name.substringAfterLast('/').equals(fname, ignoreCase = true)
              DropdownMenuItem(
                text = {
                  Text(
                    text = "[SD] $fname${if (isActive) " *" else ""}",
                    color = if (isActive) Color(0xFF00FF7F) else Color(0xFFF8FAFC),
                    fontFamily = FontFamily.Monospace
                  )
                },
                onClick = {
                  showFileSwitcher = false
                  RoverSessionRepository.switchRoverWaypointFile(fname)
                }
              )
            }
          }
          localFiles.forEach { fname ->
            val isActive = !dataset.fromRoverSd &&
              dataset.name.substringAfterLast('/').equals(fname, ignoreCase = true)
            DropdownMenuItem(
              text = {
                Text(
                  text = "[PH] $fname${if (isActive) " *" else ""}",
                  color = if (isActive) Color(0xFF00FF7F) else Color(0xFFF8FAFC),
                  fontFamily = FontFamily.Monospace
                )
              },
              onClick = {
                showFileSwitcher = false
                RoverSessionRepository.loadLocalWaypointFile(fname)
              }
            )
          }
          if (roverSdFiles.isEmpty() && localFiles.isEmpty()) {
            DropdownMenuItem(
              text = { Text("No CSVs found yet", color = Color(0xFF94A3B8)) },
              onClick = { showFileSwitcher = false }
            )
          }
        }
      }

      // 6. Import GIS/MBT
      OutlinedButton(
        onClick = { importLauncher.launch(arrayOf("*/*")) },
        shape = RoverButtonShape,
        colors = outlinedColors,
        border = btnBorder,
        contentPadding = compactPadding
      ) { Text("Import GIS/MBT", maxLines = 1, softWrap = false) }

      // 7. Export Menu
      Box {
        OutlinedButton(
          onClick = { showExportMenu = true },
          shape = RoverButtonShape,
          colors = outlinedColors,
          border = btnBorder,
          contentPadding = compactPadding
        ) { Text("Export v", maxLines = 1, softWrap = false) }
        DropdownMenu(
          expanded = showExportMenu,
          onDismissRequest = { showExportMenu = false },
          modifier = Modifier.background(Color(0xFF1E293B))
        ) {
          for (fmt in SharedExportFormat.entries) {
            DropdownMenuItem(
              text = {
                Text(
                  text = fmt.name,
                  color = Color(0xFFF8FAFC),
                  fontWeight = FontWeight.SemiBold
                )
              },
              onClick = {
                showExportMenu = false
                pendingExport = fmt
                exportLauncher.launch(fmt.defaultFilename)
              }
            )
          }
        }
      }
    }
  }
}

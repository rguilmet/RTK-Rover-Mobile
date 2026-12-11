package com.rtkrover.mobile.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.core.content.ContextCompat
import com.fic.ble.sdk.FicConnectionPhase
import com.fic.ble.sdk.FicControlMode
import com.rtkrover.mobile.ntrip.NtripPhase
import com.rtkrover.mobile.service.RoverCompanionService
import com.rtkrover.mobile.service.RoverSessionRepository
import com.rtkrover.mobile.service.locationRequiredPermissions
import com.rtkrover.mobile.ui.theme.RoverButtonShape
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun settingsRequiredPerms(): Array<String> = buildList {
  if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
    add(Manifest.permission.BLUETOOTH_SCAN)
    add(Manifest.permission.BLUETOOTH_CONNECT)
  } else {
    add(Manifest.permission.ACCESS_FINE_LOCATION)
  }
  if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
    add(Manifest.permission.POST_NOTIFICATIONS)
  }
}.toTypedArray()

@Composable
private fun SettingsDropdownButton(
  label: String,
  valueText: String,
  enabled: Boolean = true,
  modifier: Modifier = Modifier,
  content: @Composable (dismiss: () -> Unit) -> Unit
) {
  var expanded by remember { mutableStateOf(false) }
  Box(modifier = modifier) {
    OutlinedButton(
      onClick = { expanded = true },
      enabled = enabled,
      shape = RoverButtonShape,
      colors = ButtonDefaults.outlinedButtonColors(
        contentColor = Color(0xFFF8FAFC),
        disabledContentColor = Color(0xFF94A3B8)
      ),
      border = BorderStroke(1.dp, Color(0xFF64748B)),
      contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
      modifier = Modifier.fillMaxWidth()
    ) {
      Text(
        text = "$label: $valueText v",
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
private fun CollapsibleSettingsCard(
  title: String,
  summary: String,
  expanded: Boolean,
  onToggle: () -> Unit,
  content: @Composable () -> Unit
) {
  Card(
    colors = CardDefaults.cardColors(containerColor = Color(0xFF151E29)),
    modifier = Modifier.fillMaxWidth()
  ) {
    Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .clickable { onToggle() },
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = title,
            color = Color(0xFFF8FAFC),
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
          )
          if (!expanded && summary.isNotBlank()) {
            Text(
              text = summary,
              color = Color(0xFF94A3B8),
              fontFamily = FontFamily.Monospace,
              style = MaterialTheme.typography.labelSmall,
              maxLines = 1,
              softWrap = false,
              overflow = TextOverflow.Ellipsis
            )
          }
        }
        Text(
          text = if (expanded) "[-]" else "[+]",
          color = Color(0xFF38BDF8),
          fontWeight = FontWeight.Bold,
          modifier = Modifier.padding(horizontal = 6.dp)
        )
      }
      if (expanded) {
        content()
      }
    }
  }
}

@Composable
fun SettingsScreen() {
  val context = LocalContext.current
  RoverSessionRepository.ensureInitialized(context)

  val conn by RoverSessionRepository.bleClient.connectionState.collectAsState()
  val inst by RoverSessionRepository.bleClient.instrumentState.collectAsState()
  val telem by RoverSessionRepository.telemetry.collectAsState()
  val ntrip by RoverSessionRepository.ntripClient.status.collectAsState()
  val ntripCfg by RoverSessionRepository.ntripConfig.collectAsState()
  val autoStartNtrip by RoverSessionRepository.autoStartNtrip.collectAsState()
  val wakeLockOn by RoverSessionRepository.wakeLockEnabled.collectAsState()
  val keepScreenOn by RoverSessionRepository.keepScreenOn.collectAsState()
  val useImperial by RoverSessionRepository.useImperialUnits.collectAsState()
  val phoneAudio by RoverSessionRepository.phoneAudioEnabled.collectAsState()
  val ttsOn by RoverSessionRepository.ttsEnabled.collectAsState()
  val geigerOn by RoverSessionRepository.geigerEnabled.collectAsState()
  val offlineGpsOn by RoverSessionRepository.offlinePhoneGpsEnabled.collectAsState()
  val hasLocPerm by RoverSessionRepository.locationPermissionGranted.collectAsState()
  val phoneDiag by RoverSessionRepository.phoneDiagnostics.collectAsState()
  val posSource by RoverSessionRepository.positionSource.collectAsState()
  val logs by RoverSessionRepository.logs.collectAsState()

  LaunchedEffect(Unit) {
    RoverSessionRepository.refreshLocationPermission(context)
  }

  val isConnected = conn.phase == FicConnectionPhase.CONNECTED
  val btnPad = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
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
  val fieldColors = OutlinedTextFieldDefaults.colors(
    focusedTextColor = Color.White,
    unfocusedTextColor = Color(0xFFF1F5F9),
    focusedLabelColor = Color(0xFF7DD3FC),
    unfocusedLabelColor = Color(0xFFCBD5E1),
    focusedBorderColor = Color(0xFF38BDF8),
    unfocusedBorderColor = Color(0xFF64748B),
    cursorColor = Color(0xFF38BDF8)
  )

  @Composable
  fun StateToggleButton(
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    enabled: Boolean = true,
    compact: Boolean = false,
    modifier: Modifier = Modifier
  ) {
    Button(
      onClick = onClick,
      enabled = enabled,
      shape = RoverButtonShape,
      colors = ButtonDefaults.buttonColors(
        containerColor = if (active) Color(0xFF107C41) else Color(0xFF1E3A5F),
        contentColor = Color.White,
        disabledContainerColor = Color(0xFF243447),
        disabledContentColor = Color(0xFFCBD5E1)
      ),
      contentPadding = if (compact) PaddingValues(horizontal = 4.dp, vertical = 6.dp) else btnPad,
      modifier = modifier
    ) {
      Text(
        text = "$label: ${if (active) "ON" else "OFF"}",
        style = if (compact) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelLarge,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Ellipsis
      )
    }
  }

  val perms = remember { settingsRequiredPerms() }
  var hasAllPerms by remember {
    mutableStateOf(
      perms.all {
        ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
      }
    )
  }
  val permLauncher = rememberLauncherForActivityResult(
    ActivityResultContracts.RequestMultiplePermissions()
  ) { result ->
    hasAllPerms = result.values.all { it }
    if (hasAllPerms) {
      RoverCompanionService.dispatchAction(context, RoverCompanionService.ACTION_START_CONNECT)
    }
  }
  val locPermLauncher = rememberLauncherForActivityResult(
    ActivityResultContracts.RequestMultiplePermissions()
  ) {
    RoverSessionRepository.refreshLocationPermission(context)
  }

  var bleExpanded by remember { mutableStateOf(true) }
  var offlineGpsExpanded by remember { mutableStateOf(!hasLocPerm) }
  var ntripExpanded by remember { mutableStateOf(true) }
  var radioExpanded by remember { mutableStateOf(false) }
  var loggingExpanded by remember { mutableStateOf(false) }
  var poleExpanded by remember { mutableStateOf(false) }
  var audioExpanded by remember { mutableStateOf(false) }
  var logsExpanded by remember { mutableStateOf(false) }

  var antHStr by remember { mutableStateOf("1.80") }
  var antSStr by remember { mutableStateOf("0.65") }
  var logMaxStr by remember { mutableStateOf("30.0") }
  var fadeStr by remember { mutableStateOf("10.0") }
  var applyLevArm by remember { mutableStateOf(true) }

  LaunchedEffect(inst.stateRev) {
    val s = inst.settings
    (s["antenna_height_m"] as? Number)?.toFloat()?.let { antHStr = String.format(Locale.US, "%.2f", it) }
    (s["antenna_spacing_m"] as? Number)?.toFloat()?.let { antSStr = String.format(Locale.US, "%.2f", it) }
    (s["line_log_max_m"] as? Number)?.toFloat()?.let { logMaxStr = String.format(Locale.US, "%.1f", it) }
    (s["line_audio_fade_m"] as? Number)?.toFloat()?.let { fadeStr = String.format(Locale.US, "%.1f", it) }
    (s["apply_lever_arm"] as? Boolean)?.let { applyLevArm = it }
  }

  val t = telem
  val activeRateBps = ((t?.airRateKbps ?: 19.2f) * 1000f).toInt()
  val rateLabel = when {
    kotlin.math.abs(activeRateBps - 4800) < 500 -> "4.8k"
    kotlin.math.abs(activeRateBps - 9600) < 500 -> "9.6k"
    else -> "19.2k"
  }
  val rtcmMode = (inst.settings["rtcm_source_mode"] as? String) ?: (t?.rtcmModeLabel ?: "AUTO")

  Column(
    modifier = Modifier
      .fillMaxSize()
      .background(Color(0xFF0B1016))
      .padding(8.dp)
      .verticalScroll(rememberScrollState()),
    verticalArrangement = Arrangement.spacedBy(8.dp)
  ) {
    if (!hasAllPerms) {
      Card(colors = CardDefaults.cardColors(containerColor = Color(0xFFFFF3CD))) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
          Text(
            "Bluetooth & Notification permissions are needed to scan/connect to RTK-Rover.",
            color = Color(0xFF4A3200),
            fontWeight = FontWeight.SemiBold
          )
          Button(
            onClick = { permLauncher.launch(perms) },
            shape = RoverButtonShape
          ) {
            Text("Grant Permissions & Connect")
          }
        }
      }
    }

    // 1. BLE Link & App Preferences
    CollapsibleSettingsCard(
      title = "BLE 5.0 FICP Link & App",
      summary = "${conn.phase.name} | MTU ${conn.mtu} | rev=${inst.stateRev}",
      expanded = bleExpanded,
      onToggle = { bleExpanded = !bleExpanded }
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
      ) {
        Column(Modifier.weight(1f)) {
          Text(
            text = "${conn.phase.name}: ${conn.statusMessage}",
            color = Color(0xFFE2E8F0),
            style = MaterialTheme.typography.bodySmall,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
          )
          Text(
            text = "MTU ${conn.mtu} | rev=${inst.stateRev} | rx=${conn.framesRx} crcErr=${conn.crcErrors}",
            color = Color(0xFF94A3B8),
            style = MaterialTheme.typography.labelSmall,
            fontFamily = FontFamily.Monospace
          )
        }
        Spacer(Modifier.width(8.dp))
        val isDisconnected = conn.phase == FicConnectionPhase.DISCONNECTED
        Button(
          onClick = {
            if (isDisconnected) {
              if (!hasAllPerms) {
                permLauncher.launch(perms)
              } else {
                RoverCompanionService.dispatchAction(context, RoverCompanionService.ACTION_START_CONNECT)
              }
            } else {
              RoverCompanionService.dispatchAction(context, RoverCompanionService.ACTION_DISCONNECT)
            }
          },
          shape = RoverButtonShape,
          colors = ButtonDefaults.buttonColors(
            containerColor = if (isDisconnected) Color(0xFF0E6E3E) else Color(0xFFB3261E),
            contentColor = Color.White
          ),
          contentPadding = btnPad
        ) { Text(if (isDisconnected) "Connect" else "Disconnect", maxLines = 1, softWrap = false) }
      }

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
      ) {
        StateToggleButton(
          label = "WakeLock",
          active = wakeLockOn,
          onClick = { RoverSessionRepository.setWakeLockEnabled(!wakeLockOn) },
          modifier = Modifier.weight(1f)
        )
        StateToggleButton(
          label = "Screen On",
          active = keepScreenOn,
          onClick = { RoverSessionRepository.setKeepScreenOn(!keepScreenOn) },
          modifier = Modifier.weight(1f)
        )
      }
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
      ) {
        Button(
          onClick = { RoverSessionRepository.setUseImperialUnits(!useImperial) },
          shape = RoverButtonShape,
          colors = ButtonDefaults.buttonColors(
            containerColor = if (useImperial) Color(0xFFD97706) else Color(0xFF0284C7),
            contentColor = Color.White
          ),
          contentPadding = btnPad,
          modifier = Modifier.weight(1f)
        ) {
          Text(
            text = if (useImperial) "IMP (ft / in)" else "SI (m / cm)",
            maxLines = 1,
            softWrap = false
          )
        }
        OutlinedButton(
          onClick = { RoverSessionRepository.requestSnapshotAndHealth() },
          enabled = isConnected,
          shape = RoverButtonShape,
          colors = outlinedColors,
          border = btnBorder,
          contentPadding = btnPad,
          modifier = Modifier.weight(1f)
        ) { Text("Snap + Health", maxLines = 1, softWrap = false) }
      }
    }

    // 1b. Offline Phone GPS & Compass (Plan 3)
    val offlineSummaryPrefix = when {
      phoneDiag.active -> "ACTIVE (${phoneDiag.provider})"
      offlineGpsOn -> "AUTO"
      else -> "OFF"
    }
    CollapsibleSettingsCard(
      title = "Offline Phone GPS & Compass",
      summary = "$offlineSummaryPrefix | Location: ${if (hasLocPerm) "GRANTED" else "NEEDED"}",
      expanded = offlineGpsExpanded,
      onToggle = { offlineGpsExpanded = !offlineGpsExpanded }
    ) {
      StateToggleButton(
        label = "Auto Offline GPS",
        active = offlineGpsOn,
        onClick = { RoverSessionRepository.setOfflinePhoneGpsEnabled(!offlineGpsOn) },
        modifier = Modifier.fillMaxWidth()
      )
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
      ) {
        Text(
          text = "Location Permission: ${if (hasLocPerm) "GRANTED" else "NOT GRANTED"}",
          color = if (hasLocPerm) Color(0xFF4ADE80) else Color(0xFFFBBF24),
          fontFamily = FontFamily.Monospace,
          style = MaterialTheme.typography.labelSmall,
          modifier = Modifier.weight(1f)
        )
        if (!hasLocPerm) {
          Spacer(Modifier.width(8.dp))
          Button(
            onClick = { locPermLauncher.launch(locationRequiredPermissions()) },
            shape = RoverButtonShape,
            colors = ButtonDefaults.buttonColors(
              containerColor = Color(0xFF0284C7),
              contentColor = Color.White
            ),
            contentPadding = btnPad
          ) { Text("Grant Location Permission", maxLines = 1, softWrap = false) }
        }
      }
      if (phoneDiag.active) {
        val magAccLabel = when (phoneDiag.magAccuracy) {
          3 -> "HIGH"
          2 -> "MED"
          1 -> "LOW"
          else -> "UNREL"
        }
        val declText = if (phoneDiag.declinationSeeded) {
          String.format(Locale.US, "%+.1f deg", phoneDiag.declinationDeg)
        } else {
          "--"
        }
        Text(
          text = "Src:${posSource.name} | Prov:${phoneDiag.provider} | SVs:${phoneDiag.usedSvs} | ${formatAccuracyHeader(phoneDiag.hAccM.toDouble(), useImperial)}",
          color = Color(0xFF38BDF8),
          fontFamily = FontFamily.Monospace,
          style = MaterialTheme.typography.labelSmall
        )
        Text(
          text = "Hdg:[${phoneDiag.headingSourceTag}] | Decl:$declText | Mag:$magAccLabel",
          color = Color(0xFF7DD3FC),
          fontFamily = FontFamily.Monospace,
          style = MaterialTheme.typography.labelSmall
        )
      }
      Text(
        text = "Supports offline GIS, NAV, NAV Audio, CMP, and WP capture (PHONE_GPS) when BLE is disconnected. Pauses in background unless NAV Audio is active. PIN QC logging stays BLE Rover-only.",
        color = Color(0xFF94A3B8),
        style = MaterialTheme.typography.bodySmall
      )
    }

    // 2. Cellular NTRIP Client
    CollapsibleSettingsCard(
      title = "Cellular NTRIP -> BLE STREAM_RX",
      summary = "Auto:${if (autoStartNtrip) "ON" else "OFF"} | ${ntrip.phase.name} | Fwd:${ntrip.forwardedFrames} (${ntrip.bytesForwarded}B)",
      expanded = ntripExpanded,
      onToggle = { ntripExpanded = !ntripExpanded }
    ) {
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
          value = ntripCfg.host,
          onValueChange = { RoverSessionRepository.updateNtripConfig(ntripCfg.copy(host = it)) },
          label = { Text("Host") },
          colors = fieldColors,
          singleLine = true,
          modifier = Modifier.weight(2f)
        )
        OutlinedTextField(
          value = ntripCfg.port.toString(),
          onValueChange = { txt ->
            val p = txt.toIntOrNull() ?: 2101
            RoverSessionRepository.updateNtripConfig(ntripCfg.copy(port = p))
          },
          label = { Text("Port") },
          colors = fieldColors,
          singleLine = true,
          modifier = Modifier.weight(1f)
        )
      }
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
          value = ntripCfg.mountpoint,
          onValueChange = { RoverSessionRepository.updateNtripConfig(ntripCfg.copy(mountpoint = it)) },
          label = { Text("Mountpoint") },
          colors = fieldColors,
          singleLine = true,
          modifier = Modifier.weight(1f)
        )
        OutlinedTextField(
          value = ntripCfg.userEmail,
          onValueChange = { RoverSessionRepository.updateNtripConfig(ntripCfg.copy(userEmail = it)) },
          label = { Text("RTK2go Email") },
          colors = fieldColors,
          singleLine = true,
          modifier = Modifier.weight(1.4f)
        )
      }
      val ntripRunning = ntrip.phase == NtripPhase.CONNECTING ||
        ntrip.phase == NtripPhase.STREAMING ||
        ntrip.phase == NtripPhase.RETRY_WAIT
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
      ) {
        StateToggleButton(
          label = "Auto-Start",
          active = autoStartNtrip,
          onClick = { RoverSessionRepository.setAutoStartNtrip(!autoStartNtrip) },
          modifier = Modifier.weight(1f)
        )
        Button(
          onClick = {
            RoverSessionRepository.noteManualNtripAction()
            val act = if (ntripRunning) {
              RoverCompanionService.ACTION_STOP_NTRIP
            } else {
              RoverCompanionService.ACTION_START_NTRIP
            }
            RoverCompanionService.dispatchAction(context, act)
          },
          shape = RoverButtonShape,
          colors = ButtonDefaults.buttonColors(
            containerColor = if (ntripRunning) Color(0xFFB3261E) else Color(0xFF0284C7),
            contentColor = Color.White
          ),
          contentPadding = btnPad,
          modifier = Modifier.weight(1f)
        ) { Text(if (ntripRunning) "Stop NTRIP" else "Start NTRIP", maxLines = 1, softWrap = false) }
      }
      Text(
        text = "Fwd:${ntrip.forwardedFrames} (${ntrip.bytesForwarded}B) Err:${ntrip.crcErrors}",
        color = Color(0xFF93C5FD),
        fontFamily = FontFamily.Monospace,
        style = MaterialTheme.typography.labelSmall,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Ellipsis
      )
      Text(
        text = "Status: ${ntrip.phase.name} - ${ntrip.message}",
        color = Color(0xFFCBD5E1),
        style = MaterialTheme.typography.bodySmall
      )
    }

    // 3. Radio, RTCM Arbiter & Companion Control (Dropdowns)
    CollapsibleSettingsCard(
      title = "Radio, RTCM & Companion Display",
      summary = "LoRa $rateLabel | RTCM:$rtcmMode | Mode:${inst.controlMode.wireValue}",
      expanded = radioExpanded,
      onToggle = { radioExpanded = !radioExpanded }
    ) {
      if (t != null) {
        Text(
          text = String.format(
            Locale.US,
            "LoRa %.1fk (%ddBm / noise %ddBm) | Active RTCM: %s",
            t.airRateKbps, t.rssiDbm, t.noiseDbm, t.rtcmSourceLabel
          ),
          color = Color(0xFFBAE6FD),
          fontFamily = FontFamily.Monospace,
          style = MaterialTheme.typography.labelSmall
        )
      }

      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SettingsDropdownButton(
          label = "LoRa",
          valueText = rateLabel,
          enabled = isConnected,
          modifier = Modifier.weight(1f)
        ) { dismiss ->
          listOf(4800 to "4.8k", 9600 to "9.6k", 19200 to "19.2k").forEach { (bps, lbl) ->
            DropdownMenuItem(
              text = { Text(lbl, color = Color(0xFFF8FAFC)) },
              onClick = {
                dismiss()
                RoverSessionRepository.setLoraAirRate(bps)
              }
            )
          }
        }

        SettingsDropdownButton(
          label = "RTCM",
          valueText = rtcmMode.removeSuffix("_ONLY"),
          enabled = isConnected,
          modifier = Modifier.weight(1f)
        ) { dismiss ->
          listOf("AUTO", "LORA_ONLY", "NTRIP_ONLY").forEach { mode ->
            DropdownMenuItem(
              text = { Text(mode, color = Color(0xFFF8FAFC)) },
              onClick = {
                dismiss()
                RoverSessionRepository.setRtcmMode(mode)
              }
            )
          }
        }
      }

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
      ) {
        SettingsDropdownButton(
          label = "Display",
          valueText = inst.controlMode.wireValue,
          enabled = isConnected,
          modifier = Modifier.weight(1f)
        ) { dismiss ->
          listOf(
            FicControlMode.STANDALONE to "Standalone",
            FicControlMode.COMPANION_MIRROR to "Mirror",
            FicControlMode.SLAVE_DIMMED to "Dimmed (15%)"
          ).forEach { (mode, lbl) ->
            DropdownMenuItem(
              text = { Text(lbl, color = Color(0xFFF8FAFC)) },
              onClick = {
                dismiss()
                RoverSessionRepository.setControlMode(mode)
              }
            )
          }
        }

        FilledTonalButton(
          onClick = { RoverSessionRepository.requestScreenshot() },
          enabled = isConnected,
          shape = RoverButtonShape,
          colors = tonalColors,
          contentPadding = btnPad
        ) { Text("Screenshot", maxLines = 1, softWrap = false) }
      }
    }

    // 3b. Rover Logging & Auto Power-Off
    val serialOn = (inst.settings["enable_serial_logging"] as? Boolean) ?: false
    val nmeaOn = (inst.settings["enable_nmea_logging"] as? Boolean) ?: false
    val rtcmLogOn = (inst.settings["enable_rtcm_logging"] as? Boolean) ?: false
    val telemOn = (inst.settings["enable_telemetry_logging"] as? Boolean) ?: false
    val imuOn = (inst.settings["enable_imu_logging"] as? Boolean) ?: false
    val touchOn = (inst.settings["enable_touch_logging"] as? Boolean) ?: false
    val autoOffMin = (inst.settings["auto_shutdown_battery_min"] as? Number)?.toInt() ?: 0
    val autoOffText = if (autoOffMin == 0) "OFF" else "${autoOffMin}m"
    CollapsibleSettingsCard(
      title = "Rover Logging & Power",
      summary = "SER:${if (serialOn) "ON" else "OFF"} NMEA:${if (nmeaOn) "ON" else "OFF"} RTCM:${if (rtcmLogOn) "ON" else "OFF"} AUTO:$autoOffText",
      expanded = loggingExpanded,
      onToggle = { loggingExpanded = !loggingExpanded }
    ) {
      Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        StateToggleButton(
          label = "SERIAL",
          active = serialOn,
          enabled = isConnected,
          compact = true,
          onClick = { RoverSessionRepository.updateRoverConfigSetting("enable_serial_logging", !serialOn) },
          modifier = Modifier.weight(1f)
        )
        StateToggleButton(
          label = "NMEA",
          active = nmeaOn,
          enabled = isConnected,
          compact = true,
          onClick = { RoverSessionRepository.updateRoverConfigSetting("enable_nmea_logging", !nmeaOn) },
          modifier = Modifier.weight(1f)
        )
        StateToggleButton(
          label = "RTCM",
          active = rtcmLogOn,
          enabled = isConnected,
          compact = true,
          onClick = { RoverSessionRepository.updateRoverConfigSetting("enable_rtcm_logging", !rtcmLogOn) },
          modifier = Modifier.weight(1f)
        )
      }
      Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        StateToggleButton(
          label = "TELEM",
          active = telemOn,
          enabled = isConnected,
          compact = true,
          onClick = { RoverSessionRepository.updateRoverConfigSetting("enable_telemetry_logging", !telemOn) },
          modifier = Modifier.weight(1f)
        )
        StateToggleButton(
          label = "IMU",
          active = imuOn,
          enabled = isConnected,
          compact = true,
          onClick = { RoverSessionRepository.updateRoverConfigSetting("enable_imu_logging", !imuOn) },
          modifier = Modifier.weight(1f)
        )
        StateToggleButton(
          label = "TOUCH",
          active = touchOn,
          enabled = isConnected,
          compact = true,
          onClick = { RoverSessionRepository.updateRoverConfigSetting("enable_touch_logging", !touchOn) },
          modifier = Modifier.weight(1f)
        )
      }
      SettingsDropdownButton(
        label = "AUTO Power-Off",
        valueText = autoOffText,
        enabled = isConnected,
        modifier = Modifier.fillMaxWidth()
      ) { dismiss ->
        listOf(0 to "OFF", 5 to "5 min", 15 to "15 min", 30 to "30 min").forEach { (mins, lbl) ->
          DropdownMenuItem(
            text = { Text(lbl, color = Color(0xFFF8FAFC)) },
            onClick = {
              dismiss()
              RoverSessionRepository.updateRoverConfigSetting("auto_shutdown_battery_min", mins)
            }
          )
        }
      }
    }

    // 4. Pole Geometry & Guidance Scale (0x8A)
    CollapsibleSettingsCard(
      title = "Pole Geometry & Line Scale (0x8A)",
      summary = "H:${antHStr}m Space:${antSStr}m Log:${logMaxStr}m",
      expanded = poleExpanded,
      onToggle = { poleExpanded = !poleExpanded }
    ) {
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
          value = antHStr,
          onValueChange = { antHStr = it },
          label = { Text("Pole Hgt (m)") },
          colors = fieldColors,
          singleLine = true,
          modifier = Modifier.weight(1f)
        )
        OutlinedTextField(
          value = antSStr,
          onValueChange = { antSStr = it },
          label = { Text("Ant Spacing (m)") },
          colors = fieldColors,
          singleLine = true,
          modifier = Modifier.weight(1f)
        )
      }
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
          value = logMaxStr,
          onValueChange = { logMaxStr = it },
          label = { Text("Log Max (m)") },
          colors = fieldColors,
          singleLine = true,
          modifier = Modifier.weight(1f)
        )
        OutlinedTextField(
          value = fadeStr,
          onValueChange = { fadeStr = it },
          label = { Text("Audio Fade (m)") },
          colors = fieldColors,
          singleLine = true,
          modifier = Modifier.weight(1f)
        )
      }
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
      ) {
        StateToggleButton(
          label = "Lever Arm",
          active = applyLevArm,
          onClick = { applyLevArm = !applyLevArm },
          modifier = Modifier.weight(1f)
        )
        Button(
          onClick = {
            RoverSessionRepository.updatePoleGeometry(
              antHeightM = antHStr.toFloatOrNull() ?: 1.80f,
              antSpacingM = antSStr.toFloatOrNull() ?: 0.65f,
              logMaxM = logMaxStr.toFloatOrNull() ?: 30.0f,
              audioFadeM = fadeStr.toFloatOrNull() ?: 10.0f,
              applyLeverArm = applyLevArm
            )
          },
          enabled = isConnected,
          shape = RoverButtonShape,
          colors = ButtonDefaults.buttonColors(
            containerColor = Color(0xFF0284C7),
            contentColor = Color.White,
            disabledContainerColor = Color(0xFF243447),
            disabledContentColor = Color(0xFFCBD5E1)
          ),
          contentPadding = btnPad,
          modifier = Modifier.weight(1f)
        ) { Text("Sync to Rover", maxLines = 1, softWrap = false) }
      }
    }

    // 5. Phone Stakeout Audio
    CollapsibleSettingsCard(
      title = "Phone Stakeout Audio",
      summary = "Audio:${if (phoneAudio) "ON" else "OFF"} | TTS:${if (ttsOn) "ON" else "OFF"} | Geiger:${if (geigerOn) "ON" else "OFF"}",
      expanded = audioExpanded,
      onToggle = { audioExpanded = !audioExpanded }
    ) {
      Button(
        onClick = { RoverSessionRepository.setPhoneAudioEnabled(!phoneAudio) },
        shape = RoverButtonShape,
        colors = ButtonDefaults.buttonColors(
          containerColor = if (phoneAudio) Color(0xFF107C41) else Color(0xFF1E3A5F),
          contentColor = Color.White
        ),
        contentPadding = btnPad,
        modifier = Modifier.fillMaxWidth()
      ) {
        Text(
          text = if (phoneAudio) "Phone Audio: ON (Rover Muted)" else "Phone Audio: OFF",
          maxLines = 1,
          softWrap = false,
          overflow = TextOverflow.Ellipsis
        )
      }
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
      ) {
        StateToggleButton(
          label = "TTS Voice",
          active = ttsOn,
          onClick = { RoverSessionRepository.setTtsEnabled(!ttsOn) },
          modifier = Modifier.weight(1f)
        )
        StateToggleButton(
          label = "Geiger L/R",
          active = geigerOn,
          onClick = { RoverSessionRepository.setGeigerEnabled(!geigerOn) },
          modifier = Modifier.weight(1f)
        )
      }
    }

    // 6. FICP Session Logs
    CollapsibleSettingsCard(
      title = "FICP Session Logs (${logs.size})",
      summary = logs.lastOrNull()?.let { "[${it.tag}] ${it.message}" } ?: "No events yet",
      expanded = logsExpanded,
      onToggle = { logsExpanded = !logsExpanded }
    ) {
      val fmt = remember { SimpleDateFormat("HH:mm:ss", Locale.US) }
      logs.asReversed().take(40).forEach { ev ->
        Text(
          text = "${fmt.format(Date(ev.timestampMs))} [${ev.tag}] ${ev.message}",
          color = Color(0xFFCBD5E1),
          style = MaterialTheme.typography.labelSmall,
          fontFamily = FontFamily.Monospace
        )
      }
    }
  }
}

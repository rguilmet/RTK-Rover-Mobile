package com.rtkrover.mobile.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.fic.ble.sdk.FicConnectionPhase
import com.fic.ble.sdk.FicControlMode
import com.rtkrover.mobile.MainActivity
import com.rtkrover.mobile.R
import com.rtkrover.mobile.ntrip.NtripPhase
import com.rtkrover.mobile.service.RoverCompanionService
import com.rtkrover.mobile.service.RoverSessionRepository
import com.rtkrover.mobile.ui.theme.RoverButtonShape
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun requiredRuntimePermissions(): Array<String> = buildList {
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RoverCompanionScreen(embedInShell: Boolean = false) {
  val context = LocalContext.current
  RoverSessionRepository.ensureInitialized(context)

  val conn by RoverSessionRepository.bleClient.connectionState.collectAsState()
  val inst by RoverSessionRepository.bleClient.instrumentState.collectAsState()
  val telem by RoverSessionRepository.telemetry.collectAsState()
  val ntrip by RoverSessionRepository.ntripClient.status.collectAsState()
  val ntripCfg by RoverSessionRepository.ntripConfig.collectAsState()
  val wakeLockOn by RoverSessionRepository.wakeLockEnabled.collectAsState()
  val keepScreenOn by RoverSessionRepository.keepScreenOn.collectAsState()
  val logs by RoverSessionRepository.logs.collectAsState()

  val perms = remember { requiredRuntimePermissions() }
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

  @Composable
  fun BodyContent(modifier: Modifier = Modifier) {
    Column(
      modifier = modifier
        .fillMaxSize()
        .padding(horizontal = 12.dp, vertical = 10.dp)
        .verticalScroll(rememberScrollState()),
      verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
      if (!hasAllPerms) {
        Card(colors = CardDefaults.cardColors(containerColor = Color(0xFFFFF3CD))) {
          Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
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

      // 1. BLE Connection Card
      Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
          ) {
            Column(Modifier.weight(1f)) {
              Text(
                "BLE 5.0 FICP Link: ${conn.phase.name}",
                fontWeight = FontWeight.Bold,
                style = MaterialTheme.typography.titleMedium
              )
              Text(
                conn.statusMessage,
                style = MaterialTheme.typography.bodySmall
              )
              Text(
                "MTU ${conn.mtu} | rev=${inst.stateRev} | rx=${conn.framesRx} crcErr=${conn.crcErrors}",
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace
              )
            }
            val isDisconnected = conn.phase == FicConnectionPhase.DISCONNECTED
            Button(
              onClick = {
                if (isDisconnected) {
                  if (!hasAllPerms) {
                    permLauncher.launch(perms)
                  } else {
                    RoverCompanionService.dispatchAction(
                      context,
                      RoverCompanionService.ACTION_START_CONNECT
                    )
                  }
                } else {
                  RoverCompanionService.dispatchAction(
                    context,
                    RoverCompanionService.ACTION_DISCONNECT
                  )
                }
              },
              shape = RoverButtonShape,
              colors = ButtonDefaults.buttonColors(
                containerColor = if (isDisconnected) Color(0xFF0E6E3E) else Color(0xFFB3261E)
              )
            ) {
              Text(if (isDisconnected) "Connect" else "Disconnect")
            }
          }
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
          ) {
            Text("Keep Foreground WakeLock", style = MaterialTheme.typography.bodySmall)
            Switch(
              checked = wakeLockOn,
              onCheckedChange = { RoverSessionRepository.setWakeLockEnabled(it) }
            )
          }
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
          ) {
            Text("Keep Screen On (While Active)", style = MaterialTheme.typography.bodySmall)
            Switch(
              checked = keepScreenOn,
              onCheckedChange = { RoverSessionRepository.setKeepScreenOn(it) }
            )
          }
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
          ) {
            Text("Home Screen Shortcut", style = MaterialTheme.typography.bodySmall)
            OutlinedButton(
              onClick = {
                val sm = context.getSystemService(ShortcutManager::class.java)
                if (sm != null && sm.isRequestPinShortcutSupported) {
                  val launchIntent = Intent(context, MainActivity::class.java).apply {
                    action = Intent.ACTION_MAIN
                  }
                  val pinInfo = ShortcutInfo.Builder(context, "rtk_rover_home")
                    .setShortLabel("RTK Rover")
                    .setLongLabel("RTK Rover Mobile")
                    .setIcon(Icon.createWithResource(context, R.mipmap.ic_launcher))
                    .setIntent(launchIntent)
                    .build()
                  sm.requestPinShortcut(pinInfo, null)
                  RoverSessionRepository.appendLog("APP", "Requested Home Screen shortcut pin")
                } else {
                  RoverSessionRepository.appendLog("APP", "Launcher does not support in-app pinning; find 'RTK Rover' in App Drawer")
                }
              },
              shape = RoverButtonShape
            ) {
              Text("Add Home Shortcut", color = Color(0xFFF8FAFC), maxLines = 1, softWrap = false)
            }
          }
        }
      }

      // 2. Live 0x81 Telemetry Card
      Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
          ) {
            Text("Live 0x81 Rover Telemetry", fontWeight = FontWeight.Bold)
            val badgeColor = when (telem?.fixType) {
              4 -> Color(0xFF0E6E3E)
              5 -> Color(0xFFB06D00)
              else -> Color(0xFF6B7280)
            }
            Surface(color = badgeColor, shape = MaterialTheme.shapes.small) {
              Text(
                text = telem?.fixLabel ?: "NO TELEM",
                color = Color.White,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                style = MaterialTheme.typography.labelMedium
              )
            }
          }
          if (telem != null) {
            val t = telem!!
            Text(
              String.format(
                Locale.US,
                "Tip: %.8f, %.8f  H=%.3fm",
                t.tipLat,
                t.tipLon,
                t.tipHeightM
              ),
              fontFamily = FontFamily.Monospace,
              fontWeight = FontWeight.SemiBold
            )
            Text(
              String.format(
                Locale.US,
                "SV:%d/%d | hAcc:%.3fm vAcc:%.3fm | Diff:%.1fs",
                t.sv1,
                t.sv2,
                t.hAccM,
                t.vAccM,
                t.diffAgeS
              ),
              fontFamily = FontFamily.Monospace,
              style = MaterialTheme.typography.bodySmall
            )
            Text(
              String.format(
                Locale.US,
                "Hdg:%.1f deg | P/R:%+.1f/%+.1f | BL:%.2fm",
                t.trueHdgDeg,
                t.beamPitchDeg,
                t.beamRollDeg,
                t.blLenM
              ),
              fontFamily = FontFamily.Monospace,
              style = MaterialTheme.typography.bodySmall
            )
            Text(
              String.format(
                Locale.US,
                "RTCM:%s (%s) | LoRa:%.1fk %ddBm/%ddBm | Bat:%d%% (%dmV)",
                t.rtcmSourceLabel,
                t.rtcmModeLabel,
                t.airRateKbps,
                t.rssiDbm,
                t.noiseDbm,
                t.battPct,
                t.vbatMv
              ),
              fontFamily = FontFamily.Monospace,
              style = MaterialTheme.typography.bodySmall
            )
          } else {
            Text(
              "Connect to RTK-Rover to stream 5 Hz 0x81 binary telemetry.",
              style = MaterialTheme.typography.bodySmall
            )
          }
        }
      }

      // 3. Cellular NTRIP Client Card
      Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text("Cellular NTRIP -> BLE STREAM_RX", fontWeight = FontWeight.Bold)
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
              value = ntripCfg.host,
              onValueChange = { RoverSessionRepository.updateNtripConfig(ntripCfg.copy(host = it)) },
              label = { Text("Host") },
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
              singleLine = true,
              modifier = Modifier.weight(1f)
            )
          }
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
              value = ntripCfg.mountpoint,
              onValueChange = { RoverSessionRepository.updateNtripConfig(ntripCfg.copy(mountpoint = it)) },
              label = { Text("Mountpoint") },
              singleLine = true,
              modifier = Modifier.weight(1f)
            )
            OutlinedTextField(
              value = ntripCfg.userEmail,
              onValueChange = { RoverSessionRepository.updateNtripConfig(ntripCfg.copy(userEmail = it)) },
              label = { Text("RTK2go Email") },
              singleLine = true,
              modifier = Modifier.weight(1.4f)
            )
          }
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
          ) {
            val ntripRunning = ntrip.phase == NtripPhase.CONNECTING ||
              ntrip.phase == NtripPhase.STREAMING ||
              ntrip.phase == NtripPhase.RETRY_WAIT
            Button(
              onClick = {
                val act = if (ntripRunning) {
                  RoverCompanionService.ACTION_STOP_NTRIP
                } else {
                  RoverCompanionService.ACTION_START_NTRIP
                }
                RoverCompanionService.dispatchAction(context, act)
              },
              shape = RoverButtonShape
            ) {
              Text(if (ntripRunning) "Stop NTRIP" else "Start NTRIP")
            }
            Spacer(Modifier.width(8.dp))
            Text(
              "Fwd:${ntrip.forwardedFrames} (${ntrip.bytesForwarded}B) CRC24Err:${ntrip.crcErrors}",
              fontFamily = FontFamily.Monospace,
              style = MaterialTheme.typography.labelSmall
            )
          }
          Text(
            "Status: ${ntrip.phase.name} - ${ntrip.message}",
            style = MaterialTheme.typography.bodySmall
          )
          Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilledTonalButton(
              onClick = { RoverSessionRepository.setRtcmMode("AUTO") },
              enabled = conn.phase == FicConnectionPhase.CONNECTED,
              shape = RoverButtonShape
            ) { Text("AUTO") }
            FilledTonalButton(
              onClick = { RoverSessionRepository.setRtcmMode("LORA_ONLY") },
              enabled = conn.phase == FicConnectionPhase.CONNECTED,
              shape = RoverButtonShape
            ) { Text("LORA") }
            FilledTonalButton(
              onClick = { RoverSessionRepository.setRtcmMode("NTRIP_ONLY") },
              enabled = conn.phase == FicConnectionPhase.CONNECTED,
              shape = RoverButtonShape
            ) { Text("NTRIP") }
          }
        }
      }

      // 4. Quick Hardware / Control Handoff Card
      Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text("FICP Controls (${inst.controlMode.wireValue})", fontWeight = FontWeight.Bold)
          Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedButton(
              onClick = { RoverSessionRepository.requestSnapshotAndHealth() },
              enabled = conn.phase == FicConnectionPhase.CONNECTED,
              shape = RoverButtonShape
            ) { Text("Snap + Health") }
            OutlinedButton(
              onClick = { RoverSessionRepository.requestScreenshot() },
              enabled = conn.phase == FicConnectionPhase.CONNECTED,
              shape = RoverButtonShape
            ) { Text("Screenshot") }
          }
          Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilledTonalButton(
              onClick = { RoverSessionRepository.setControlMode(FicControlMode.STANDALONE) },
              enabled = conn.phase == FicConnectionPhase.CONNECTED,
              shape = RoverButtonShape
            ) { Text("Standalone") }
            FilledTonalButton(
              onClick = { RoverSessionRepository.setControlMode(FicControlMode.COMPANION_MIRROR) },
              enabled = conn.phase == FicConnectionPhase.CONNECTED,
              shape = RoverButtonShape
            ) { Text("Mirror") }
            FilledTonalButton(
              onClick = { RoverSessionRepository.setControlMode(FicControlMode.SLAVE_DIMMED) },
              enabled = conn.phase == FicConnectionPhase.CONNECTED,
              shape = RoverButtonShape
            ) { Text("Dimmed") }
          }
        }
      }

      // 5. Event Log
      Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
          Text("Event Log (${logs.size})", fontWeight = FontWeight.Bold)
          val fmt = remember { SimpleDateFormat("HH:mm:ss", Locale.US) }
          val tail = logs.asReversed().take(12)
          if (tail.isEmpty()) {
            Text("No events yet.", style = MaterialTheme.typography.bodySmall)
          } else {
            for (ev in tail) {
              Text(
                "${fmt.format(Date(ev.timestampMs))} [${ev.tag}] ${ev.message}",
                fontFamily = FontFamily.Monospace,
                style = MaterialTheme.typography.labelSmall
              )
            }
          }
        }
      }

      Spacer(Modifier.height(12.dp))
    }
  }

  if (embedInShell) {
    BodyContent()
  } else {
    Scaffold(
      topBar = {
        TopAppBar(
          title = { Text("RTK-Rover Mobile  v0.2.0", fontWeight = FontWeight.Bold) }
        )
      }
    ) { innerPadding ->
      BodyContent(Modifier.padding(innerPadding))
    }
  }
}

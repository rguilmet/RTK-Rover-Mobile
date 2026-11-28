package com.rtkrover.mobile.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.fic.ble.sdk.FicBleClient
import com.fic.ble.sdk.FicConnectionPhase
import com.fic.ble.sdk.FicControlMode
import com.fic.ble.sdk.FicLogEvent
import com.rtkrover.mobile.MainActivity
import com.rtkrover.mobile.ntrip.NtripClient
import com.rtkrover.mobile.ntrip.NtripConfig
import com.rtkrover.mobile.ntrip.NtripStatus
import com.rtkrover.mobile.rover.RoverProtocol
import com.rtkrover.mobile.rover.RoverTelemetry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * Process-scoped companion repository connecting `FicBleClient`, `NtripClient`, and `RoverTelemetry`.
 */
object RoverSessionRepository {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

  @Volatile private var initialized = false
  lateinit var bleClient: FicBleClient
    private set
  lateinit var ntripClient: NtripClient
    private set

  private val _telemetry = MutableStateFlow<RoverTelemetry?>(null)
  val telemetry: StateFlow<RoverTelemetry?> = _telemetry.asStateFlow()

  private val _logs = MutableStateFlow<List<FicLogEvent>>(emptyList())
  val logs: StateFlow<List<FicLogEvent>> = _logs.asStateFlow()

  private val _ntripConfig = MutableStateFlow(NtripConfig())
  val ntripConfig: StateFlow<NtripConfig> = _ntripConfig.asStateFlow()

  private val _wakeLockEnabled = MutableStateFlow(true)
  val wakeLockEnabled: StateFlow<Boolean> = _wakeLockEnabled.asStateFlow()

  fun ensureInitialized(context: Context) {
    if (initialized) return
    synchronized(this) {
      if (initialized) return
      bleClient = FicBleClient(context.applicationContext)
      ntripClient = NtripClient(bleClient.streamChannel) { msg ->
        appendLog("NTRIP", msg)
      }
      initialized = true

      scope.launch {
        bleClient.logs.collect { ev -> appendLog(ev.tag, ev.message) }
      }
      scope.launch {
        bleClient.extFrames.collect { frame ->
          if (frame.msgId == RoverProtocol.MSG_ROVER_TELEM) {
            RoverTelemetry.decode(frame.payload)?.let { _telemetry.value = it }
          } else if (frame.msgId == RoverProtocol.MSG_EVT_ROVER_SURVEY_RESULT) {
            appendLog("SURVEY", frame.payloadAsString())
          }
        }
      }
      scope.launch {
        bleClient.instrumentState.collect { st ->
          val s = st.settings
          if (s.isNotEmpty()) {
            val host = (s["ntrip_host"] as? String)?.ifBlank { null }
            val fallback = (s["ntrip_host_ip"] as? String)?.ifBlank { null }
            val port = (s["ntrip_port"] as? Number)?.toInt()
            val mount = (s["ntrip_mountpoint"] as? String)
            val email = (s["ntrip_user_email"] as? String)
            val cur = _ntripConfig.value
            _ntripConfig.value = cur.copy(
              host = host ?: cur.host,
              hostIpFallback = fallback ?: cur.hostIpFallback,
              port = port ?: cur.port,
              mountpoint = mount ?: cur.mountpoint,
              userEmail = email ?: cur.userEmail
            )
          }
        }
      }
    }
  }

  fun updateNtripConfig(cfg: NtripConfig) {
    _ntripConfig.value = cfg
  }

  fun setWakeLockEnabled(enabled: Boolean) {
    _wakeLockEnabled.value = enabled
  }

  fun setRtcmMode(mode: String) {
    scope.launch {
      val req = JSONObject().put("mode", mode)
      bleClient.sendJsonCommand(RoverProtocol.MSG_ROVER_RTCM_SET_MODE, req)
        .onSuccess { appendLog("RPC", "RTCM mode -> $mode ACK") }
        .onFailure { appendLog("RPC", "RTCM mode failed: ${it.message}") }
    }
  }

  fun setRouteRecording(active: Boolean) {
    scope.launch {
      val req = JSONObject().put("active", active)
      bleClient.sendJsonCommand(RoverProtocol.MSG_ROVER_ROUTE_REC_SET, req)
        .onSuccess { appendLog("RPC", "REC=${if (active) "ON" else "OFF"} ACK") }
        .onFailure { appendLog("RPC", "REC toggle failed: ${it.message}") }
    }
  }

  fun setControlMode(mode: FicControlMode) {
    scope.launch {
      bleClient.setControlMode(mode)
        .onSuccess { appendLog("RPC", "ControlMode=${mode.wireValue} ACK") }
        .onFailure { appendLog("RPC", "ControlMode failed: ${it.message}") }
    }
  }

  fun requestSnapshotAndHealth() {
    scope.launch {
      bleClient.requestSnapshot("all")
        .onSuccess { appendLog("FICP", "Snapshot refreshed rev=${it.stateRev}") }
        .onFailure { appendLog("FICP", "Snapshot error: ${it.message}") }
      bleClient.requestHealth()
        .onSuccess { appendLog("HEALTH", "dram=${it.dramFree}B vbat=${it.vbatMv}mV sd=${it.sdOk}") }
        .onFailure { appendLog("HEALTH", "Health error: ${it.message}") }
    }
  }

  fun requestScreenshot() {
    scope.launch {
      bleClient.requestScreenshot()
        .onSuccess { appendLog("SCREENSHOT", it.dataJson ?: "Captured") }
        .onFailure { appendLog("SCREENSHOT", "Failed: ${it.message}") }
    }
  }

  fun appendLog(tag: String, message: String) {
    val next = (_logs.value + FicLogEvent(System.currentTimeMillis(), tag, message)).takeLast(80)
    _logs.value = next
  }
}

/**
 * Foreground Service keeping the BLE 5.0 FICP link and cellular NTRIP RTCM3 pipeline alive
 * while the screen is locked or the phone is pocketed during field surveys.
 */
class RoverCompanionService : Service() {
  companion object {
    const val CHANNEL_ID = "rtk_rover_companion_ch"
    const val NOTIF_ID = 101

    const val ACTION_START_CONNECT = "com.rtkrover.mobile.action.START_CONNECT"
    const val ACTION_DISCONNECT = "com.rtkrover.mobile.action.DISCONNECT"
    const val ACTION_START_NTRIP = "com.rtkrover.mobile.action.START_NTRIP"
    const val ACTION_STOP_NTRIP = "com.rtkrover.mobile.action.STOP_NTRIP"

    fun dispatchAction(context: Context, action: String) {
      val intent = Intent(context, RoverCompanionService::class.java).apply { this.action = action }
      if (action == ACTION_DISCONNECT || action == ACTION_STOP_NTRIP) {
        context.startService(intent)
      } else {
        context.startForegroundService(intent)
      }
    }
  }

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
  private var notifyJob: Job? = null
  private var wakeLock: PowerManager.WakeLock? = null

  override fun onCreate() {
    super.onCreate()
    RoverSessionRepository.ensureInitialized(this)
    createNotificationChannel()
    val notif = buildNotification("Initializing BLE companion...", "")
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE or
          ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
      } else {
        ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE or
          ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
      }
      startForeground(NOTIF_ID, notif, fgsType)
    } else {
      startForeground(NOTIF_ID, notif)
    }

    notifyJob = scope.launch {
      launch {
        RoverSessionRepository.bleClient.connectionState.collect { refreshNotification() }
      }
      launch {
        RoverSessionRepository.telemetry.collect { refreshNotification() }
      }
      launch {
        RoverSessionRepository.ntripClient.status.collect { refreshNotification() }
      }
    }
  }

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    when (intent?.action) {
      ACTION_START_CONNECT -> {
        syncWakeLock(RoverSessionRepository.wakeLockEnabled.value)
        RoverSessionRepository.bleClient.connect()
      }
      ACTION_DISCONNECT -> {
        RoverSessionRepository.ntripClient.stop()
        RoverSessionRepository.bleClient.disconnect()
        releaseWakeLock()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
      }
      ACTION_START_NTRIP -> {
        syncWakeLock(RoverSessionRepository.wakeLockEnabled.value)
        RoverSessionRepository.ntripClient.start(RoverSessionRepository.ntripConfig.value)
      }
      ACTION_STOP_NTRIP -> {
        RoverSessionRepository.ntripClient.stop()
      }
    }
    return START_STICKY
  }

  override fun onDestroy() {
    notifyJob?.cancel()
    releaseWakeLock()
    super.onDestroy()
  }

  override fun onBind(intent: Intent?): IBinder? = null

  private fun refreshNotification() {
    val ble = RoverSessionRepository.bleClient.connectionState.value
    val tel = RoverSessionRepository.telemetry.value
    val ntrip: NtripStatus = RoverSessionRepository.ntripClient.status.value

    val title = when (ble.phase) {
      FicConnectionPhase.CONNECTED -> "RTK-Rover Connected (MTU ${ble.mtu})"
      else -> ble.statusMessage
    }
    val sub = buildString {
      if (tel != null) {
        append("${tel.fixLabel} | hAcc ${(tel.hAccM * 100f).toInt()}cm | Bat ${tel.battPct}%")
      } else {
        append("Awaiting 0x81 telemetry")
      }
      if (ntrip.forwardedFrames > 0L) {
        append(" | NTRIP ${ntrip.forwardedFrames} frm")
      }
    }
    val nm = getSystemService(NotificationManager::class.java)
    nm.notify(NOTIF_ID, buildNotification(title, sub))
  }

  private fun syncWakeLock(enable: Boolean) {
    if (enable && wakeLock == null) {
      val pm = getSystemService(PowerManager::class.java)
      wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "RtkRoverMobile::BleNtripLock")
        .apply { acquire(4 * 60 * 60 * 1000L) }
    } else if (!enable) {
      releaseWakeLock()
    }
  }

  private fun releaseWakeLock() {
    val wl = wakeLock
    wakeLock = null
    if (wl != null && wl.isHeld) {
      runCatching { wl.release() }
    }
  }

  private fun createNotificationChannel() {
    val mgr = getSystemService(NotificationManager::class.java)
    val channel = NotificationChannel(
      CHANNEL_ID,
      "RTK Rover Companion Service",
      NotificationManager.IMPORTANCE_LOW
    ).apply {
      description = "Maintains BLE 5.0 FICP link and cellular NTRIP RTCM3 forwarding"
    }
    mgr.createNotificationChannel(channel)
  }

  private fun buildNotification(title: String, content: String): Notification {
    val openIntent = PendingIntent.getActivity(
      this,
      0,
      Intent(this, MainActivity::class.java),
      PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )
    val disconnectIntent = PendingIntent.getService(
      this,
      1,
      Intent(this, RoverCompanionService::class.java).apply { action = ACTION_DISCONNECT },
      PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )
    return NotificationCompat.Builder(this, CHANNEL_ID)
      .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
      .setContentTitle(title)
      .setContentText(content)
      .setOngoing(true)
      .setOnlyAlertOnce(true)
      .setContentIntent(openIntent)
      .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Disconnect", disconnectIntent)
      .build()
  }
}

package com.rtkrover.mobile.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.fic.ble.sdk.FicBleClient
import com.fic.ble.sdk.FicConnectionPhase
import com.fic.ble.sdk.FicControlMode
import com.fic.ble.sdk.FicLocalAudioMode
import com.fic.ble.sdk.FicLogEvent
import com.rtkrover.mobile.MainActivity
import com.rtkrover.mobile.audio.AudioGuidanceFrame
import com.rtkrover.mobile.audio.StakeoutAudioEngine
import com.rtkrover.mobile.fieldbook.FieldBookInterop
import com.rtkrover.mobile.fieldbook.FieldBookStore
import com.rtkrover.mobile.fieldbook.SurveyResultEvent
import com.rtkrover.mobile.fieldbook.SurveyedPinRecord
import com.rtkrover.mobile.gis.SurveyDataset
import com.rtkrover.mobile.gis.SurveyFileInterop
import com.rtkrover.mobile.gis.SurveyWaypoint
import com.rtkrover.mobile.location.PhoneLocationCompassProvider
import com.rtkrover.mobile.location.PhoneSensorDiagnostics
import com.rtkrover.mobile.map.BaseMapLayer
import com.rtkrover.mobile.map.MapTileManager
import com.rtkrover.mobile.nav.BullseyeHysteresis
import com.rtkrover.mobile.nav.GeodesicNavEngine
import com.rtkrover.mobile.nav.LineStakeoutResult
import com.rtkrover.mobile.nav.TargetGuidanceResult
import com.rtkrover.mobile.ntrip.NtripClient
import com.rtkrover.mobile.ntrip.NtripConfig
import com.rtkrover.mobile.ntrip.NtripPhase
import com.rtkrover.mobile.ntrip.NtripStatus
import com.rtkrover.mobile.rover.PositionSource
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
import java.io.File
import kotlin.math.abs

data class BreadcrumbPoint(
  val lat: Double,
  val lon: Double,
  val isPhoneSource: Boolean,
  val segmentBreak: Boolean = false
)

internal fun shouldRunPhoneSensors(
  blePhase: FicConnectionPhase,
  offlinePhoneGpsEnabled: Boolean,
  hasLocationPerm: Boolean,
  appInForeground: Boolean,
  phoneAudioEnabled: Boolean
): Boolean =
  blePhase != FicConnectionPhase.CONNECTED &&
    offlinePhoneGpsEnabled &&
    hasLocationPerm &&
    (appInForeground || phoneAudioEnabled)

internal fun shouldRunOfflineAudioForegroundService(
  blePhase: FicConnectionPhase,
  offlinePhoneGpsEnabled: Boolean,
  hasLocationPerm: Boolean,
  appInForeground: Boolean,
  phoneAudioEnabled: Boolean
): Boolean =
  blePhase != FicConnectionPhase.CONNECTED &&
    offlinePhoneGpsEnabled &&
    hasLocationPerm &&
    !appInForeground &&
    phoneAudioEnabled

internal fun appendBreadcrumbIfMoved(
  existing: List<BreadcrumbPoint>,
  lat: Double,
  lon: Double,
  isPhoneSource: Boolean,
  forceSegmentBreak: Boolean,
  maxPoints: Int = 1500
): Pair<List<BreadcrumbPoint>, Boolean> {
  if (!lat.isFinite() || !lon.isFinite()) return existing to false
  if (abs(lat) < 0.0001 && abs(lon) < 0.0001) return existing to false
  val minStepM = if (isPhoneSource) 1.5 else 0.25
  val last = existing.lastOrNull()
  val sourceChanged = last != null && last.isPhoneSource != isPhoneSource
  val needsBreak = forceSegmentBreak || sourceChanged || last == null
  if (!needsBreak) {
    val (de, dn) = GeodesicNavEngine.latLonToLocalEnuMeters(last.lat, last.lon, lat, lon)
    if (de * de + dn * dn < minStepM * minStepM) {
      return existing to false
    }
  }
  val appended = existing + BreadcrumbPoint(
    lat = lat,
    lon = lon,
    isPhoneSource = isPhoneSource,
    segmentBreak = needsBreak
  )
  return appended.takeLast(maxPoints) to true
}

internal fun buildDraftWaypointFromTelemetry(
  t: RoverTelemetry,
  nextIdx: Int,
  polyOrder: Int,
  label: String,
  note: String
): SurveyWaypoint {
  val cleanLbl = label.trim().ifBlank { String.format(java.util.Locale.US, "WP%02d", nextIdx + 1) }
  val trimmedNote = note.trim()
  val resolvedNote = if (t.isPhoneSource) {
    val precTag = String.format(java.util.Locale.US, "Phone GPS +/-%.1fm", t.hAccM)
    if (trimmedNote.isBlank()) precTag else "$trimmedNote ($precTag)"
  } else {
    trimmedNote
  }
  val tsFormat = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", java.util.Locale.US).apply {
    timeZone = java.util.TimeZone.getTimeZone("UTC")
  }
  return SurveyWaypoint(
    csvIndex = nextIdx,
    label = cleanLbl,
    latitude = t.tipLat,
    longitude = t.tipLon,
    elevationM = t.tipHeightM.toFloat(),
    notes = resolvedNote,
    polyOrder = polyOrder,
    isBoundary = polyOrder > 0,
    timestamp = tsFormat.format(java.util.Date()),
    posFix = if (t.isPhoneSource) "PHONE_GPS" else t.fixLabel,
    samples = 1,
    hAccM = t.hAccM,
    vAccM = t.vAccM,
    hdgFix = if (t.hdgValid) t.hdgSrcTag else "NONE",
    sats = t.sv1,
    trueHeadingDeg = if (t.hdgValid) t.trueHdgDeg else 0f
  )
}

enum class StakeoutKind {
  NONE,
  CSV_POINT,
  REMOTE_POINT,
  REMOTE_LINE
}

internal fun locationRequiredPermissions(): Array<String> = arrayOf(
  Manifest.permission.ACCESS_FINE_LOCATION,
  Manifest.permission.ACCESS_COARSE_LOCATION
)

internal fun hasLocationPermission(context: Context): Boolean =
  ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
    ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

internal fun hasBleConnectPermission(context: Context): Boolean =
  Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
    ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

internal fun resolveForegroundServiceTypeMask(
  sdkInt: Int,
  includeConnectedDevice: Boolean,
  includeDataSync: Boolean,
  includeLocation: Boolean,
  hasLocationPerm: Boolean
): Int {
  if (sdkInt < Build.VERSION_CODES.Q) return 0
  var mask = 0
  if (includeConnectedDevice) {
    mask = mask or ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
  }
  if (includeDataSync) {
    mask = mask or ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
  }
  if (includeLocation && hasLocationPerm) {
    mask = mask or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
  }
  return mask
}

internal fun shouldAutoStartNtrip(
  autoStartEnabled: Boolean,
  isBleConnected: Boolean,
  hasRoverSettings: Boolean,
  host: String,
  mountpoint: String,
  alreadyStartedForSession: Boolean,
  currentPhase: NtripPhase
): Boolean =
  autoStartEnabled &&
    isBleConnected &&
    hasRoverSettings &&
    host.isNotBlank() &&
    mountpoint.isNotBlank() &&
    !alreadyStartedForSession &&
    currentPhase != NtripPhase.CONNECTING &&
    currentPhase != NtripPhase.STREAMING &&
    currentPhase != NtripPhase.RETRY_WAIT

internal fun resolveNextWaypointIndex(currentIdx: Int, count: Int, delta: Int): Int {
  if (count <= 0) return -1
  if (currentIdx !in 0 until count) return if (delta >= 0) 0 else count - 1
  return ((currentIdx + delta) % count + count) % count
}

private fun isDistinctCoordinate(a: SurveyWaypoint, b: SurveyWaypoint): Boolean =
  abs(a.latitude - b.latitude) > 1e-8 || abs(a.longitude - b.longitude) > 1e-8

private fun locateWaypointInList(list: List<SurveyWaypoint>, target: SurveyWaypoint): Int {
  val byIdxAndLabel = list.indexOfFirst { it.csvIndex == target.csvIndex && it.label == target.label }
  if (byIdxAndLabel >= 0) return byIdxAndLabel
  val byLabelAndCoord = list.indexOfFirst {
    it.label == target.label &&
      abs(it.latitude - target.latitude) < 1e-7 &&
      abs(it.longitude - target.longitude) < 1e-7
  }
  if (byLabelAndCoord >= 0) return byLabelAndCoord
  return list.indexOfFirst { it.label == target.label }
}

/**
 * Resolves the `A: DEED` anchor point preceding [targetB] across closed boundary polygons,
 * radial witness ties (`tieToPolyOrder > 0`), duplicate closing vertices, and non-boundary
 * control/reference waypoints so `<` / `>` waypoint stepping preserves `A: DEED` across wrap-around.
 */
internal fun resolveDeedAnchorPoint(dataset: SurveyDataset, targetB: SurveyWaypoint): SurveyWaypoint? {
  val verts = dataset.boundaryVertices
  if (targetB.isBoundary && targetB.polyOrder > 0 && verts.size >= 2) {
    val idx = locateWaypointInList(verts, targetB)
    if (idx >= 0) {
      for (step in 1 until verts.size) {
        val cand = verts[(idx - step + verts.size) % verts.size]
        if (isDistinctCoordinate(cand, targetB)) return cand
      }
    }
  } else if (!targetB.isBoundary && targetB.tieToPolyOrder > 0) {
    val tieCorner = verts.firstOrNull { it.polyOrder == targetB.tieToPolyOrder }
    if (tieCorner != null && isDistinctCoordinate(tieCorner, targetB)) {
      return tieCorner
    }
  }

  val wps = dataset.waypoints
  if (wps.size < 2) return null
  val idx = locateWaypointInList(wps, targetB)
  if (idx < 0) return null
  for (step in 1 until wps.size) {
    val cand = wps[(idx - step + wps.size) % wps.size]
    if (isDistinctCoordinate(cand, targetB)) return cand
  }
  return null
}

data class ActiveStakeoutTarget(
  val kind: StakeoutKind = StakeoutKind.NONE,
  val pointA: SurveyWaypoint? = null,
  val pointB: SurveyWaypoint? = null,
  val fromHere: Boolean = false,
  val deedPointA: SurveyWaypoint? = null
) {
  val labelA: String get() = if (fromHere) "HERE" else (pointA?.label ?: "--")
  val labelB: String get() = pointB?.label ?: "--"
}

data class LiveGuidanceSnapshot(
  val activeTarget: ActiveStakeoutTarget = ActiveStakeoutTarget(),
  val targetGuidance: TargetGuidanceResult? = null,
  val lineStakeout: LineStakeoutResult? = null,
  val inBullseye: Boolean = false,
  val lineLogMaxM: Double = 30.0
)

data class SurveyProgressState(
  val active: Boolean = false,
  val pct: Int = 0,
  val statusMessage: String = "Idle",
  val lastOk: Boolean? = null
)

data class DraftWaypointFile(
  val filename: String = "field_parcel.csv",
  val points: List<SurveyWaypoint> = emptyList()
)

/**
 * Process-scoped companion repository connecting `FicBleClient`, `NtripClient`,
 * `RoverTelemetry`, Phase 2.7 GIS datasets, Geodesic stakeout, and `StakeoutAudioEngine`.
 */
object RoverSessionRepository {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

  @Volatile private var initialized = false
  lateinit var bleClient: FicBleClient
    private set
  lateinit var ntripClient: NtripClient
    private set
  lateinit var tileManager: MapTileManager
    private set
  lateinit var audioEngine: StakeoutAudioEngine
    private set
  lateinit var fieldBookStore: FieldBookStore
    private set
  lateinit var phoneLocationProvider: PhoneLocationCompassProvider
    private set
  private lateinit var appContext: Context
  private lateinit var datasetsDir: File
  private lateinit var prefs: SharedPreferences

  private val bullseyeHysteresis = BullseyeHysteresis()
  private val sourceSyncLock = Any()

  private val _telemetry = MutableStateFlow<RoverTelemetry?>(null)
  val telemetry: StateFlow<RoverTelemetry?> = _telemetry.asStateFlow()

  private val _positionSource = MutableStateFlow(PositionSource.NONE)
  val positionSource: StateFlow<PositionSource> = _positionSource.asStateFlow()

  val phoneDiagnostics: StateFlow<PhoneSensorDiagnostics>
    get() = phoneLocationProvider.diagnostics

  private val _appInForeground = MutableStateFlow(true)
  val appInForeground: StateFlow<Boolean> = _appInForeground.asStateFlow()

  private val _logs = MutableStateFlow<List<FicLogEvent>>(emptyList())
  val logs: StateFlow<List<FicLogEvent>> = _logs.asStateFlow()

  private val _ntripConfig = MutableStateFlow(NtripConfig())
  val ntripConfig: StateFlow<NtripConfig> = _ntripConfig.asStateFlow()

  private val _autoStartNtrip = MutableStateFlow(true)
  val autoStartNtrip: StateFlow<Boolean> = _autoStartNtrip.asStateFlow()

  private val _wakeLockEnabled = MutableStateFlow(true)
  val wakeLockEnabled: StateFlow<Boolean> = _wakeLockEnabled.asStateFlow()

  private val _keepScreenOn = MutableStateFlow(true)
  val keepScreenOn: StateFlow<Boolean> = _keepScreenOn.asStateFlow()

  private val _dataset = MutableStateFlow(SurveyFileInterop.demoSampleDataset())
  val dataset: StateFlow<SurveyDataset> = _dataset.asStateFlow()

  private val _activeGuidance = MutableStateFlow(LiveGuidanceSnapshot())
  val activeGuidance: StateFlow<LiveGuidanceSnapshot> = _activeGuidance.asStateFlow()

  private val _breadcrumbs = MutableStateFlow<List<BreadcrumbPoint>>(emptyList())
  val breadcrumbs: StateFlow<List<BreadcrumbPoint>> = _breadcrumbs.asStateFlow()

  private val _baseMapLayer = MutableStateFlow(BaseMapLayer.SATELLITE)
  val baseMapLayer: StateFlow<BaseMapLayer> = _baseMapLayer.asStateFlow()

  private val _navMapLayer = MutableStateFlow(BaseMapLayer.DARK_CAD)
  val navMapLayer: StateFlow<BaseMapLayer> = _navMapLayer.asStateFlow()

  private val _mbTilesName = MutableStateFlow<String?>(null)
  val mbTilesName: StateFlow<String?> = _mbTilesName.asStateFlow()

  private val _useImperialUnits = MutableStateFlow(false)
  val useImperialUnits: StateFlow<Boolean> = _useImperialUnits.asStateFlow()

  private val _phoneAudioEnabled = MutableStateFlow(false)
  val phoneAudioEnabled: StateFlow<Boolean> = _phoneAudioEnabled.asStateFlow()

  private val _ttsEnabled = MutableStateFlow(true)
  val ttsEnabled: StateFlow<Boolean> = _ttsEnabled.asStateFlow()

  private val _geigerEnabled = MutableStateFlow(true)
  val geigerEnabled: StateFlow<Boolean> = _geigerEnabled.asStateFlow()

  private val _offlinePhoneGpsEnabled = MutableStateFlow(true)
  val offlinePhoneGpsEnabled: StateFlow<Boolean> = _offlinePhoneGpsEnabled.asStateFlow()

  private val _locationPermissionGranted = MutableStateFlow(false)
  val locationPermissionGranted: StateFlow<Boolean> = _locationPermissionGranted.asStateFlow()

  private val _surveyedPins = MutableStateFlow<List<SurveyedPinRecord>>(emptyList())
  val surveyedPins: StateFlow<List<SurveyedPinRecord>> = _surveyedPins.asStateFlow()

  private val _surveyProgress = MutableStateFlow(SurveyProgressState())
  val surveyProgress: StateFlow<SurveyProgressState> = _surveyProgress.asStateFlow()

  private val _roverSdWaypointFiles = MutableStateFlow<List<String>>(emptyList())
  val roverSdWaypointFiles: StateFlow<List<String>> = _roverSdWaypointFiles.asStateFlow()

  private val _localWaypointFiles = MutableStateFlow<List<String>>(emptyList())
  val localWaypointFiles: StateFlow<List<String>> = _localWaypointFiles.asStateFlow()

  private val _draftWpFile = MutableStateFlow(DraftWaypointFile())
  val draftWpFile: StateFlow<DraftWaypointFile> = _draftWpFile.asStateFlow()

  @Volatile private var lastAutoPulledRoverFile: String? = null
  @Volatile private var pendingSurveyNote: String = ""
  @Volatile private var lineLogMaxM: Double = 30.0
  @Volatile private var lineAudioFadeM: Double = 10.0
  @Volatile private var autoNtripTriggeredForSession: Boolean = false
  @Volatile private var roverSettingsReceivedForSession: Boolean = false
  @Volatile private var roverTelemetryLatest: RoverTelemetry? = null
  @Volatile private var phoneTelemetryLatest: RoverTelemetry? = null
  @Volatile private var pendingBreadcrumbBreak: Boolean = false
  @Volatile private var offlineAudioFgsDispatched: Boolean = false

  fun ensureInitialized(context: Context) {
    if (initialized) return
    synchronized(this) {
      if (initialized) return
      val appCtx = context.applicationContext
      appContext = appCtx
      bleClient = FicBleClient(appCtx)
      ntripClient = NtripClient(bleClient.streamChannel) { msg ->
        appendLog("NTRIP", msg)
      }
      tileManager = MapTileManager(appCtx)
      audioEngine = StakeoutAudioEngine(appCtx)
      fieldBookStore = FieldBookStore(appCtx)
      phoneLocationProvider = PhoneLocationCompassProvider(
        context = appCtx,
        onTelemetry = { tel -> onPhoneTelemetryReceived(tel) },
        onLog = { tag, msg -> appendLog(tag, msg) }
      )
      datasetsDir = File(appCtx.filesDir, "datasets").apply { mkdirs() }
      prefs = appCtx.getSharedPreferences("rover_companion_prefs", Context.MODE_PRIVATE)
      _autoStartNtrip.value = prefs.getBoolean("auto_start_ntrip", true)
      _offlinePhoneGpsEnabled.value = prefs.getBoolean("offline_phone_gps_enabled", true)
      _locationPermissionGranted.value = hasLocationPermission(appCtx)
      _surveyedPins.value = fieldBookStore.loadAllDesc()
      refreshLocalWaypointFiles()
      prefs.getString("last_dataset_file", null)?.let { lastFile ->
        val cached = File(datasetsDir, lastFile)
        if (cached.exists() && cached.isFile) {
          runCatching {
            val ds = SurveyFileInterop.parseCsv(cached.readText(Charsets.UTF_8), lastFile, fromRoverSd = false)
            if (ds.waypoints.isNotEmpty()) {
              _dataset.value = ds
              setLocalStakePoint(ds.waypoints.first(), StakeoutKind.REMOTE_POINT)
            }
          }
        }
      }
      initialized = true

      scope.launch {
        bleClient.logs.collect { ev -> appendLog(ev.tag, ev.message) }
      }
      scope.launch {
        bleClient.connectionState.collect { connState ->
          if (connState.phase == FicConnectionPhase.DISCONNECTED) {
            lastAutoPulledRoverFile = null
            autoNtripTriggeredForSession = false
            roverSettingsReceivedForSession = false
            if (_autoStartNtrip.value) {
              ntripClient.stop()
            }
          }
          if (connState.phase != FicConnectionPhase.CONNECTED) {
            synchronized(sourceSyncLock) {
              val wasRover = (_positionSource.value == PositionSource.ROVER_RTK)
              roverTelemetryLatest = null
              if (wasRover) {
                pendingBreadcrumbBreak = true
                bullseyeHysteresis.reset()
                _telemetry.value = phoneTelemetryLatest
                _positionSource.value = if (phoneTelemetryLatest != null) {
                  PositionSource.PHONE_GPS
                } else {
                  PositionSource.NONE
                }
              }
            }
            syncPhoneSensorState()
          } else {
            syncPhoneSensorState()
            maybeAutoStartNtrip()
          }
        }
      }
      scope.launch {
        bleClient.extFrames.collect { frame ->
          if (frame.msgId == RoverProtocol.MSG_ROVER_TELEM) {
            RoverTelemetry.decode(frame.payload)?.let { tel ->
              onRoverTelemetryReceived(tel)
            }
          } else if (frame.msgId == RoverProtocol.MSG_EVT_ROVER_SURVEY_RESULT) {
            handleSurveyResultEvent(frame.payloadAsString())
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
            (s["use_imperial_units"] as? Boolean)?.let { _useImperialUnits.value = it }
            (s["line_log_max_m"] as? Number)?.toDouble()?.let { lineLogMaxM = maxOf(it, 1.0) }
            (s["line_audio_fade_m"] as? Number)?.toDouble()?.let { lineAudioFadeM = maxOf(it, 1.0) }
            roverSettingsReceivedForSession = true
            maybeAutoStartNtrip()
          }
          // Auto-load Rover's active waypoint CSV upon BLE connect or active file change
          val rt = st.runtime
          val rawWpFile = (rt["wp_file"] as? String)?.trim()?.ifBlank { null }
          if (bleClient.connectionState.value.phase == FicConnectionPhase.CONNECTED && rawWpFile != null) {
            val normalizedWpFile = "/" + rawWpFile.removePrefix("/")
            if (normalizedWpFile != lastAutoPulledRoverFile) {
              lastAutoPulledRoverFile = normalizedWpFile
              pullActiveCsvFromRover(normalizedWpFile, preserveActiveTarget = true)
              refreshRoverSdWaypointFiles()
            }
          }
          // Sync CSV target index when Rover broadcasts a runtime waypoint update
          val gMode = rt["guidance_mode"] as? String
          val wpIdx = (rt["wp_idx"] as? Number)?.toInt()
          if (gMode == "csv" && wpIdx != null) {
            val wps = _dataset.value.waypoints
            val curTarget = _activeGuidance.value.activeTarget
            if (wpIdx in wps.indices &&
              (curTarget.kind == StakeoutKind.NONE || curTarget.kind == StakeoutKind.CSV_POINT) &&
              curTarget.pointB?.csvIndex != wpIdx
            ) {
              setLocalStakePoint(wps[wpIdx], StakeoutKind.CSV_POINT)
            }
          }
        }
      }
    }
    syncPhoneSensorState()
  }

  private fun onRoverTelemetryReceived(tel: RoverTelemetry) {
    synchronized(sourceSyncLock) {
      if (this::phoneLocationProvider.isInitialized) {
        phoneLocationProvider.stop()
      }
      if (offlineAudioFgsDispatched && this::appContext.isInitialized) {
        offlineAudioFgsDispatched = false
        runCatching {
          RoverCompanionService.dispatchAction(appContext, RoverCompanionService.ACTION_STOP_OFFLINE_AUDIO)
        }
      }
      if (_positionSource.value == PositionSource.PHONE_GPS) {
        pendingBreadcrumbBreak = true
        bullseyeHysteresis.reset()
        appendLog("POS", "Handover PHONE_GPS -> ROVER_RTK")
      }
      phoneTelemetryLatest = null
      roverTelemetryLatest = tel
      _positionSource.value = PositionSource.ROVER_RTK
      _telemetry.value = tel
    }
    recordBreadcrumb(tel)
    recomputeGuidance(tel)
  }

  private fun onPhoneTelemetryReceived(tel: RoverTelemetry) {
    val accepted = synchronized(sourceSyncLock) {
      if (!initialized) return@synchronized false
      if (bleClient.connectionState.value.phase == FicConnectionPhase.CONNECTED || !_offlinePhoneGpsEnabled.value) {
        return@synchronized false
      }
      if (_positionSource.value == PositionSource.ROVER_RTK) {
        pendingBreadcrumbBreak = true
        bullseyeHysteresis.reset()
        appendLog("POS", "Handover ROVER_RTK -> PHONE_GPS")
      }
      phoneTelemetryLatest = tel
      _positionSource.value = PositionSource.PHONE_GPS
      _telemetry.value = tel
      true
    }
    if (!accepted) return
    if (tel.fixType == 1) {
      recordBreadcrumb(tel)
      recomputeGuidance(tel)
    }
  }

  fun setAppInForeground(inForeground: Boolean) {
    if (_appInForeground.value == inForeground) return
    _appInForeground.value = inForeground
    syncPhoneSensorState()
  }

  private fun syncPhoneSensorState() {
    if (!initialized) return
    val blePhase = bleClient.connectionState.value.phase
    val shouldRun = shouldRunPhoneSensors(
      blePhase = blePhase,
      offlinePhoneGpsEnabled = _offlinePhoneGpsEnabled.value,
      hasLocationPerm = _locationPermissionGranted.value,
      appInForeground = _appInForeground.value,
      phoneAudioEnabled = _phoneAudioEnabled.value
    )
    val shouldFgs = shouldRunOfflineAudioForegroundService(
      blePhase = blePhase,
      offlinePhoneGpsEnabled = _offlinePhoneGpsEnabled.value,
      hasLocationPerm = _locationPermissionGranted.value,
      appInForeground = _appInForeground.value,
      phoneAudioEnabled = _phoneAudioEnabled.value
    )

    synchronized(sourceSyncLock) {
      if (shouldRun) {
        phoneLocationProvider.start()
        if (_positionSource.value == PositionSource.NONE) {
          _positionSource.value = PositionSource.PHONE_GPS
        }
      } else {
        phoneLocationProvider.stop()
        phoneTelemetryLatest = null
        if (blePhase != FicConnectionPhase.CONNECTED) {
          if (_positionSource.value == PositionSource.PHONE_GPS) {
            pendingBreadcrumbBreak = true
          }
          if (_telemetry.value?.isPhoneSource == true) {
            _telemetry.value = null
          }
          if (_positionSource.value != PositionSource.ROVER_RTK) {
            _positionSource.value = PositionSource.NONE
          }
          if (!_phoneAudioEnabled.value) {
            audioEngine.updateFrame(null)
          }
        }
      }

      if (this::appContext.isInitialized) {
        if (shouldFgs && !offlineAudioFgsDispatched) {
          offlineAudioFgsDispatched = true
          runCatching {
            RoverCompanionService.dispatchAction(appContext, RoverCompanionService.ACTION_START_OFFLINE_AUDIO)
          }.onFailure {
            offlineAudioFgsDispatched = false
            appendLog("FGS", "Offline audio FGS start failed: ${it.message}")
          }
        } else if (!shouldFgs && offlineAudioFgsDispatched) {
          offlineAudioFgsDispatched = false
          runCatching {
            RoverCompanionService.dispatchAction(appContext, RoverCompanionService.ACTION_STOP_OFFLINE_AUDIO)
          }
        }
      }
    }
  }

  fun updateNtripConfig(cfg: NtripConfig) {
    _ntripConfig.value = cfg
  }

  private fun maybeAutoStartNtrip() {
    val cfg = _ntripConfig.value
    val isConnected = bleClient.connectionState.value.phase == FicConnectionPhase.CONNECTED
    if (shouldAutoStartNtrip(
        autoStartEnabled = _autoStartNtrip.value,
        isBleConnected = isConnected,
        hasRoverSettings = roverSettingsReceivedForSession,
        host = cfg.host,
        mountpoint = cfg.mountpoint,
        alreadyStartedForSession = autoNtripTriggeredForSession,
        currentPhase = ntripClient.status.value.phase
      )
    ) {
      autoNtripTriggeredForSession = true
      appendLog("NTRIP", "Auto-starting NTRIP (${cfg.host}:${cfg.port}/${cfg.mountpoint})")
      ntripClient.start(cfg)
    }
  }

  fun setAutoStartNtrip(enabled: Boolean) {
    _autoStartNtrip.value = enabled
    if (::prefs.isInitialized) {
      prefs.edit().putBoolean("auto_start_ntrip", enabled).apply()
    }
    if (enabled) {
      autoNtripTriggeredForSession = false
      maybeAutoStartNtrip()
    }
  }

  fun noteManualNtripAction() {
    autoNtripTriggeredForSession = true
  }

  fun setWakeLockEnabled(enabled: Boolean) {
    _wakeLockEnabled.value = enabled
  }

  fun setKeepScreenOn(enabled: Boolean) {
    _keepScreenOn.value = enabled
  }

  fun setBaseMapLayer(layer: BaseMapLayer) {
    _baseMapLayer.value = layer
  }

  fun cycleBaseMapLayer() {
    _baseMapLayer.value = _baseMapLayer.value.nextLayer()
  }

  fun setNavMapLayer(layer: BaseMapLayer) {
    _navMapLayer.value = layer
  }

  fun cycleNavMapLayer() {
    _navMapLayer.value = _navMapLayer.value.nextLayer()
  }

  fun setUseImperialUnits(imperial: Boolean) {
    _useImperialUnits.value = imperial
    if (bleClient.connectionState.value.phase == FicConnectionPhase.CONNECTED) {
      scope.launch {
        bleClient.sendConfigUpdate(JSONObject().put("use_imperial_units", imperial), persist = true)
          .onSuccess { appendLog("CFG", "Units -> ${if (imperial) "IMP" else "SI"} ACK") }
          .onFailure { appendLog("CFG", "Units sync failed: ${it.message}") }
      }
    }
  }

  fun updateRoverConfigSetting(key: String, value: Any) {
    if (bleClient.connectionState.value.phase != FicConnectionPhase.CONNECTED) return
    scope.launch {
      bleClient.sendConfigUpdate(JSONObject().put(key, value), persist = true)
        .onSuccess { appendLog("CFG", "$key=$value ACK") }
        .onFailure { appendLog("CFG", "$key update failed: ${it.message}") }
    }
  }

  fun loadMbTilesFile(file: File, displayName: String) {
    tileManager.openMbTiles(file)
      .onSuccess { maxZ ->
        _mbTilesName.value = displayName
        _baseMapLayer.value = BaseMapLayer.OFFLINE_MBTILES
        appendLog("MAP", "Loaded MBTiles '$displayName' (maxZ=$maxZ)")
      }
      .onFailure {
        appendLog("MAP", "MBTiles open error: ${it.message}")
      }
  }

  fun loadDataset(ds: SurveyDataset) {
    _dataset.value = ds
    val baseName = sanitizeCsvName(ds.name)
    runCatching {
      File(datasetsDir, baseName).writeText(SurveyFileInterop.exportRoverCsv(ds), Charsets.UTF_8)
      prefs.edit().putString("last_dataset_file", baseName).apply()
      refreshLocalWaypointFiles()
    }
    appendLog("GIS", "Loaded ${ds.name} (${ds.waypoints.size} pts)")
    if (ds.waypoints.isNotEmpty() && _activeGuidance.value.activeTarget.kind == StakeoutKind.NONE) {
      setLocalStakePoint(ds.waypoints.first(), if (ds.fromRoverSd) StakeoutKind.CSV_POINT else StakeoutKind.REMOTE_POINT)
    }
  }

  fun pullActiveCsvFromRover(
    explicitFile: String? = null,
    preserveActiveTarget: Boolean = false
  ) {
    val rt = bleClient.instrumentState.value.runtime
    val wpFile = explicitFile?.trim()?.ifBlank { null }
      ?: (rt["wp_file"] as? String)?.trim()?.ifBlank { null }
      ?: "/waypoints.csv"
    scope.launch {
      appendLog("GIS", "Downloading $wpFile from Rover SD...")
      bleClient.fileTransferClient.downloadFile("sd", wpFile)
        .onSuccess { bytes ->
          val text = bytes.toString(Charsets.UTF_8)
          val ds = SurveyFileInterop.parseCsv(text, wpFile, fromRoverSd = true)
          _dataset.value = ds
          val baseName = sanitizeCsvName(wpFile)
          runCatching {
            File(datasetsDir, baseName).writeText(text, Charsets.UTF_8)
            prefs.edit().putString("last_dataset_file", baseName).apply()
            refreshLocalWaypointFiles()
          }
          val curTarget = _activeGuidance.value.activeTarget
          val keepRemote = preserveActiveTarget &&
            (curTarget.kind == StakeoutKind.REMOTE_LINE || curTarget.kind == StakeoutKind.REMOTE_POINT)
          if (!keepRemote) {
            val activeIdx = (bleClient.instrumentState.value.runtime["wp_idx"] as? Number)?.toInt() ?: 0
            if (activeIdx in ds.waypoints.indices) {
              setLocalStakePoint(ds.waypoints[activeIdx], StakeoutKind.CSV_POINT)
            } else if (ds.waypoints.isNotEmpty()) {
              setLocalStakePoint(ds.waypoints.first(), StakeoutKind.CSV_POINT)
            }
          }
          appendLog("GIS", "Pulled $wpFile (${ds.waypoints.size} pts)")
        }
        .onFailure {
          appendLog("GIS", "Pull CSV failed: ${it.message}")
        }
    }
  }

  private fun sanitizeCsvName(raw: String): String {
    val stripped = raw.trim().substringAfterLast('/').replace(Regex("[^A-Za-z0-9._-]"), "_")
      .ifBlank { "waypoints.csv" }
    val stem = stripped.substringBeforeLast('.', stripped).ifBlank { "waypoints" }
    return "$stem.csv"
  }

  fun refreshLocalWaypointFiles() {
    if (!::datasetsDir.isInitialized) return
    val files = datasetsDir.listFiles()
      ?.filter { it.isFile && SurveyFileInterop.isSelectableWaypointCsv(it.name) }
      ?.map { it.name }
      ?.sorted()
      ?: emptyList()
    _localWaypointFiles.value = files
  }

  fun refreshRoverSdWaypointFiles() {
    if (bleClient.connectionState.value.phase != FicConnectionPhase.CONNECTED) return
    scope.launch {
      val collected = ArrayList<String>()
      var offset = 0
      var page = 0
      while (page < 10) {
        val res = bleClient.fileTransferClient.listFiles("sd", "/", offset, 16)
        val p = res.getOrNull() ?: break
        p.entries.forEach { entry ->
          if (!entry.isDir && SurveyFileInterop.isSelectableWaypointCsv(entry.name)) {
            collected += entry.name.removePrefix("/")
          }
        }
        if (!p.hasMore || p.entries.isEmpty()) break
        offset += p.entries.size
        page++
      }
      _roverSdWaypointFiles.value = collected.distinct().sorted()
      appendLog("GIS", "Listed ${_roverSdWaypointFiles.value.size} Rover SD waypoint CSVs")
    }
  }

  fun switchRoverWaypointFile(filename: String) {
    val normalized = "/" + filename.trim().removePrefix("/")
    lastAutoPulledRoverFile = normalized
    scope.launch {
      val req = JSONObject().put("clear_remote", true).put("wp_file", normalized)
      bleClient.sendJsonCommand(RoverProtocol.MSG_ROVER_SELECT_WAYPOINT, req)
        .onSuccess {
          appendLog("GIS", "0x84 switched Rover active file -> $normalized")
          pullActiveCsvFromRover(normalized)
        }
        .onFailure { appendLog("GIS", "Switch file failed: ${it.message}") }
    }
  }

  fun loadLocalWaypointFile(filename: String) {
    val f = File(datasetsDir, filename)
    if (!f.exists()) return
    runCatching {
      val ds = SurveyFileInterop.parseCsv(f.readText(Charsets.UTF_8), filename, fromRoverSd = false)
      _dataset.value = ds
      prefs.edit().putString("last_dataset_file", filename).apply()
      if (ds.waypoints.isNotEmpty()) {
        setLocalStakePoint(ds.waypoints.first(), StakeoutKind.REMOTE_POINT)
      }
      appendLog("GIS", "Loaded local $filename (${ds.waypoints.size} pts)")
    }.onFailure { appendLog("GIS", "Load local CSV failed: ${it.message}") }
  }

  fun pushDatasetToRoverAndActivate(ds: SurveyDataset, rawFilename: String) {
    val cleanName = sanitizeCsvName(rawFilename)
    val remotePath = "/$cleanName"
    val csvText = SurveyFileInterop.exportRoverCsv(ds)
    runCatching {
      File(datasetsDir, cleanName).writeText(csvText, Charsets.UTF_8)
      prefs.edit().putString("last_dataset_file", cleanName).apply()
      refreshLocalWaypointFiles()
    }
    if (bleClient.connectionState.value.phase != FicConnectionPhase.CONNECTED) {
      _dataset.value = ds.copy(name = cleanName, fromRoverSd = false)
      appendLog("GIS", "Saved $cleanName locally (offline)")
      return
    }
    scope.launch {
      appendLog("GIS", "Uploading $remotePath (${ds.waypoints.size} pts) to Rover SD...")
      bleClient.fileTransferClient.uploadFile("sd", remotePath, csvText.toByteArray(Charsets.UTF_8))
        .onSuccess {
          lastAutoPulledRoverFile = remotePath
          val selReq = JSONObject().put("clear_remote", true).put("wp_file", remotePath)
          bleClient.sendJsonCommand(RoverProtocol.MSG_ROVER_SELECT_WAYPOINT, selReq)
          _dataset.value = ds.copy(name = remotePath, fromRoverSd = true)
          if (ds.waypoints.isNotEmpty()) {
            setLocalStakePoint(ds.waypoints.first(), StakeoutKind.CSV_POINT)
          }
          refreshRoverSdWaypointFiles()
          appendLog("GIS", "Uploaded & activated $remotePath on Rover")
        }
        .onFailure { appendLog("GIS", "Upload $remotePath failed: ${it.message}") }
    }
  }

  fun setDraftFilename(name: String) {
    _draftWpFile.value = _draftWpFile.value.copy(filename = name)
  }

  fun addDraftPointFromLiveTip(label: String, isBoundary: Boolean, note: String): Boolean {
    val t = _telemetry.value ?: return false
    if (t.isPhoneSource && t.fixType != 1) return false
    if (abs(t.tipLat) < 0.0001 && abs(t.tipLon) < 0.0001) return false
    val cur = _draftWpFile.value
    val nextIdx = cur.points.size
    val maxPoly = cur.points.filter { it.polyOrder > 0 }.maxOfOrNull { it.polyOrder } ?: 0
    val poly = if (isBoundary) maxPoly + 1 else 0
    val wp = buildDraftWaypointFromTelemetry(
      t = t,
      nextIdx = nextIdx,
      polyOrder = poly,
      label = label,
      note = note
    )
    _draftWpFile.value = cur.copy(points = cur.points + wp)
    appendLog("GIS", "Draft +${wp.label} (${if (isBoundary) "B#$poly" else "CTRL"} | ${wp.posFix})")
    return true
  }

  fun removeDraftPoint(index: Int) {
    val cur = _draftWpFile.value
    if (index !in cur.points.indices) return
    val updated = cur.points.filterIndexed { i, _ -> i != index }
      .mapIndexed { i, wp -> wp.copy(csvIndex = i) }
    _draftWpFile.value = cur.copy(points = updated)
  }

  fun clearDraftWpFile() {
    _draftWpFile.value = DraftWaypointFile(filename = _draftWpFile.value.filename, points = emptyList())
  }

  fun saveDraftToLocalAndMap(): Boolean {
    val draft = _draftWpFile.value
    if (draft.points.isEmpty()) return false
    val cleanName = sanitizeCsvName(draft.filename)
    val ds = SurveyDataset(name = cleanName, waypoints = draft.points, fromRoverSd = false)
    loadDataset(ds)
    if (ds.waypoints.isNotEmpty()) {
      setLocalStakePoint(ds.waypoints.first(), StakeoutKind.REMOTE_POINT)
    }
    return true
  }

  fun pushDraftToRoverSd(): Boolean {
    val draft = _draftWpFile.value
    if (draft.points.isEmpty()) return false
    val ds = SurveyDataset(name = draft.filename, waypoints = draft.points, fromRoverSd = true)
    pushDatasetToRoverAndActivate(ds, draft.filename)
    return true
  }

  fun stakePoint(wp: SurveyWaypoint) {
    val fromRover = _dataset.value.fromRoverSd
    setLocalStakePoint(wp, if (fromRover) StakeoutKind.CSV_POINT else StakeoutKind.REMOTE_POINT)
    if (bleClient.connectionState.value.phase != FicConnectionPhase.CONNECTED) return
    scope.launch {
      if (fromRover) {
        val req = JSONObject().put("clear_remote", true).put("wp_idx", wp.csvIndex)
        bleClient.sendJsonCommand(RoverProtocol.MSG_ROVER_SELECT_WAYPOINT, req)
          .onSuccess { appendLog("STAKE", "0x84 wp_idx=${wp.csvIndex} (${wp.label}) ACK") }
          .onFailure { appendLog("STAKE", "0x84 failed: ${it.message}") }
      } else {
        val req = JSONObject()
          .put("lat", wp.latitude)
          .put("lon", wp.longitude)
          .put("label", wp.label.take(23))
        bleClient.sendJsonCommand(RoverProtocol.MSG_ROVER_SET_TARGET_POINT, req)
          .onSuccess { appendLog("STAKE", "0x82 target=${wp.label} ACK") }
          .onFailure { appendLog("STAKE", "0x82 failed: ${it.message}") }
      }
    }
  }

  /**
   * Steps forward/backward through the active dataset waypoints, preserving `A: DEED`
   * boundary segments when stepping while in DEED anchor mode.
   */
  fun stepWaypoint(delta: Int) {
    val wps = _dataset.value.waypoints
    if (wps.isEmpty()) return
    val cur = _activeGuidance.value.activeTarget
    val curB = cur.pointB
    val curIdx = if (curB == null) {
      -1
    } else {
      val exactMatch = wps.indexOfFirst { it.csvIndex == curB.csvIndex && it.label == curB.label }
      if (exactMatch >= 0) {
        exactMatch
      } else {
        val coordMatch = wps.indexOfFirst {
          it.label == curB.label &&
            abs(it.latitude - curB.latitude) < 1e-7 &&
            abs(it.longitude - curB.longitude) < 1e-7
        }
        if (coordMatch >= 0) coordMatch else wps.indexOfFirst { it.label == curB.label }
      }
    }
    val nextIdx = resolveNextWaypointIndex(curIdx, wps.size, delta)
    if (nextIdx !in wps.indices) return
    val nextWp = wps[nextIdx]
    if (!cur.fromHere && curB != null) {
      val deedA = findPreviousBoundaryVertex(nextWp)
      if (deedA != null && (deedA.latitude != nextWp.latitude || deedA.longitude != nextWp.longitude)) {
        stakeLine(deedA, nextWp)
        return
      }
    }
    stakePoint(nextWp)
  }

  fun stakeLine(pointA: SurveyWaypoint, pointB: SurveyWaypoint) {
    bullseyeHysteresis.reset()
    _activeGuidance.value = _activeGuidance.value.copy(
      activeTarget = ActiveStakeoutTarget(
        kind = StakeoutKind.REMOTE_LINE,
        pointA = pointA,
        pointB = pointB,
        fromHere = false,
        deedPointA = pointA
      )
    )
    _telemetry.value?.let { recomputeGuidance(it) }
    if (bleClient.connectionState.value.phase != FicConnectionPhase.CONNECTED) return
    scope.launch {
      val req = JSONObject()
        .put("lat_a", pointA.latitude)
        .put("lon_a", pointA.longitude)
        .put("label_a", pointA.label.take(23))
        .put("lat_b", pointB.latitude)
        .put("lon_b", pointB.longitude)
        .put("label_b", pointB.label.take(23))
      bleClient.sendJsonCommand(RoverProtocol.MSG_ROVER_SET_LINE_STAKEOUT, req)
        .onSuccess { appendLog("STAKE", "0x83 line ${pointA.label}->${pointB.label} ACK") }
        .onFailure { appendLog("STAKE", "0x83 failed: ${it.message}") }
    }
  }

  /**
   * Re-anchors Point `A` to the rover's live `HERE` ground-tip position (`A: HERE -> B`)
   * matching Rover `SET A` on Tile 0.
   */
  fun reanchorHereNow(preserveDeedA: SurveyWaypoint? = null) {
    val cur = _activeGuidance.value.activeTarget
    val b = cur.pointB ?: return
    val tel = _telemetry.value
    val hereWp = if (tel != null && abs(tel.tipLat) > 0.0001) {
      SurveyWaypoint(-1, "HERE", tel.tipLat, tel.tipLon, polyOrder = 0)
    } else cur.pointA
    val savedDeedA = preserveDeedA ?: cur.deedPointA ?: findPreviousBoundaryVertex(b)
    bullseyeHysteresis.reset()
    _activeGuidance.value = _activeGuidance.value.copy(
      activeTarget = ActiveStakeoutTarget(
        kind = if (cur.kind == StakeoutKind.CSV_POINT) StakeoutKind.CSV_POINT else StakeoutKind.REMOTE_POINT,
        pointA = hereWp ?: b,
        pointB = b,
        fromHere = true,
        deedPointA = savedDeedA
      )
    )
    tel?.let { recomputeGuidance(it) }
    if (bleClient.connectionState.value.phase != FicConnectionPhase.CONNECTED) return
    scope.launch {
      val req = JSONObject()
        .put("lat", b.latitude)
        .put("lon", b.longitude)
        .put("label", b.label.take(23))
      bleClient.sendJsonCommand(RoverProtocol.MSG_ROVER_SET_TARGET_POINT, req)
        .onSuccess { appendLog("STAKE", "0x82 A:HERE->${b.label} ACK") }
        .onFailure { appendLog("STAKE", "0x82 A:HERE failed: ${it.message}") }
    }
  }

  /**
   * Toggles between `A: HERE` (anchor at current rover tip) and `A: DEED` (anchor at
   * saved or preceding closed-boundary vertex) matching Rover `A: DEED / A: HERE`.
   */
  fun toggleAnchorMode() {
    val cur = _activeGuidance.value.activeTarget
    val b = cur.pointB ?: return
    if (cur.fromHere) {
      val deedA = cur.deedPointA ?: findPreviousBoundaryVertex(b)
      if (deedA != null && (deedA.latitude != b.latitude || deedA.longitude != b.longitude)) {
        stakeLine(deedA, b)
      } else {
        appendLog("STAKE", "No preceding deed vertex found for ${b.label}")
      }
    } else {
      reanchorHereNow(preserveDeedA = cur.pointA)
    }
  }

  private fun findPreviousBoundaryVertex(targetB: SurveyWaypoint): SurveyWaypoint? =
    resolveDeedAnchorPoint(_dataset.value, targetB)

  fun swapLineEnds() {
    val cur = _activeGuidance.value.activeTarget
    val a = cur.pointA ?: return
    val b = cur.pointB ?: return
    bullseyeHysteresis.reset()
    _activeGuidance.value = _activeGuidance.value.copy(
      activeTarget = cur.copy(pointA = b, pointB = a, fromHere = false, deedPointA = b)
    )
    _telemetry.value?.let { recomputeGuidance(it) }
    if (bleClient.connectionState.value.phase != FicConnectionPhase.CONNECTED) return
    scope.launch {
      bleClient.sendJsonCommand(RoverProtocol.MSG_ROVER_SET_LINE_STAKEOUT, JSONObject().put("swap", true))
        .onSuccess { appendLog("STAKE", "0x83 swap ACK") }
        .onFailure { appendLog("STAKE", "0x83 swap failed: ${it.message}") }
    }
  }

  fun clearRemoteGuidance() {
    val wps = _dataset.value.waypoints
    val fallback = wps.firstOrNull()
    if (fallback != null) {
      setLocalStakePoint(fallback, StakeoutKind.CSV_POINT)
    } else {
      _activeGuidance.value = LiveGuidanceSnapshot()
    }
    if (bleClient.connectionState.value.phase != FicConnectionPhase.CONNECTED) return
    scope.launch {
      val req = JSONObject().put("clear_remote", true).put("wp_idx", fallback?.csvIndex ?: 0)
      bleClient.sendJsonCommand(RoverProtocol.MSG_ROVER_SELECT_WAYPOINT, req)
        .onSuccess { appendLog("STAKE", "Restored CSV mode ACK") }
        .onFailure { appendLog("STAKE", "Restore CSV failed: ${it.message}") }
    }
  }

  fun clearBreadcrumbs() {
    pendingBreadcrumbBreak = false
    _breadcrumbs.value = emptyList()
  }

  fun setPhoneAudioEnabled(enabled: Boolean) {
    _phoneAudioEnabled.value = enabled
    audioEngine.setEnabled(enabled)
    if (!enabled) audioEngine.updateFrame(null)
    if (bleClient.connectionState.value.phase == FicConnectionPhase.CONNECTED) {
      scope.launch {
        val curMode = bleClient.instrumentState.value.controlMode
        val nextAudio = if (enabled) FicLocalAudioMode.MUTED else FicLocalAudioMode.ACTIVE
        bleClient.setControlMode(mode = curMode, localAudio = nextAudio)
          .onSuccess { appendLog("AUDIO", "Rover speaker -> ${nextAudio.wireValue}") }
      }
    }
    syncPhoneSensorState()
  }

  fun setTtsEnabled(enabled: Boolean) {
    _ttsEnabled.value = enabled
    audioEngine.ttsEnabled = enabled
  }

  fun setGeigerEnabled(enabled: Boolean) {
    _geigerEnabled.value = enabled
    audioEngine.geigerEnabled = enabled
  }

  fun setOfflinePhoneGpsEnabled(enabled: Boolean) {
    _offlinePhoneGpsEnabled.value = enabled
    if (::prefs.isInitialized) {
      prefs.edit().putBoolean("offline_phone_gps_enabled", enabled).apply()
    }
    appendLog("GPS", "Offline Phone GPS -> ${if (enabled) "ON" else "OFF"}")
    syncPhoneSensorState()
  }

  fun refreshLocationPermission(context: Context): Boolean {
    val granted = hasLocationPermission(context.applicationContext)
    _locationPermissionGranted.value = granted
    syncPhoneSensorState()
    return granted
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

  fun setSlaveDimmedMode(dimmed: Boolean) {
    val mode = if (dimmed) FicControlMode.SLAVE_DIMMED else FicControlMode.STANDALONE
    val localAudio = when {
      dimmed || _phoneAudioEnabled.value -> FicLocalAudioMode.MUTED
      else -> FicLocalAudioMode.ACTIVE
    }
    scope.launch {
      bleClient.setControlMode(mode = mode, localAudio = localAudio)
        .onSuccess { appendLog("RPC", "Display=${mode.wireValue} Audio=${localAudio.wireValue} ACK") }
        .onFailure { appendLog("RPC", "Display mode failed: ${it.message}") }
    }
  }

  fun startRemoteSurvey(durationS: Int, prefix: String, note: String) {
    pendingSurveyNote = note.trim()
    _surveyProgress.value = SurveyProgressState(
      active = true,
      pct = 0,
      statusMessage = "Starting ${durationS}s survey...",
      lastOk = null
    )
    scope.launch {
      val req = JSONObject()
        .put("action", "start")
        .put("duration_s", durationS.coerceIn(1, 60))
        .put("prefix", prefix.trim().ifBlank { "<DERIVED>" }.take(12))
        .put("note", pendingSurveyNote.take(46))
      bleClient.sendJsonCommand(RoverProtocol.MSG_ROVER_SURVEY_LOG, req)
        .onSuccess { appendLog("SURVEY", "0x85 start (${durationS}s) ACK") }
        .onFailure {
          _surveyProgress.value = SurveyProgressState(false, 0, "Start failed: ${it.message}", false)
          appendLog("SURVEY", "0x85 start failed: ${it.message}")
        }
    }
  }

  fun abortRemoteSurvey() {
    scope.launch {
      val req = JSONObject().put("action", "abort")
      bleClient.sendJsonCommand(RoverProtocol.MSG_ROVER_SURVEY_LOG, req)
        .onSuccess {
          _surveyProgress.value = SurveyProgressState(false, 0, "Aborted by operator", false)
          appendLog("SURVEY", "0x85 abort ACK")
        }
        .onFailure { appendLog("SURVEY", "0x85 abort failed: ${it.message}") }
    }
  }

  fun setLoraAirRate(bps: Int) {
    scope.launch {
      val req = JSONObject().put("lora_air_rate_bps", bps)
      bleClient.sendJsonCommand(RoverProtocol.MSG_ROVER_RADIO_SET_RATE, req)
        .onSuccess { appendLog("RPC", "0x87 LoRa=${bps}bps ACK") }
        .onFailure { appendLog("RPC", "0x87 rate failed: ${it.message}") }
    }
  }

  fun triggerSensorCal(action: String) {
    scope.launch {
      val req = JSONObject().put("action", action)
      bleClient.sendJsonCommand(RoverProtocol.MSG_ROVER_SENSOR_CAL, req)
        .onSuccess { appendLog("CAL", "0x89 action=$action ACK") }
        .onFailure { appendLog("CAL", "0x89 action=$action failed: ${it.message}") }
    }
  }

  fun updatePoleGeometry(
    antHeightM: Float,
    antSpacingM: Float,
    logMaxM: Float,
    audioFadeM: Float,
    applyLeverArm: Boolean
  ) {
    lineLogMaxM = maxOf(logMaxM.toDouble(), 2.0)
    lineAudioFadeM = maxOf(audioFadeM.toDouble(), 1.0)
    _telemetry.value?.let { recomputeGuidance(it) }
    scope.launch {
      val req = JSONObject()
        .put("antenna_height_m", antHeightM.coerceIn(0.0f, 5.0f).toDouble())
        .put("antenna_spacing_m", antSpacingM.coerceIn(0.2f, 5.0f).toDouble())
        .put("line_log_max_m", logMaxM.coerceIn(2.0f, 200.0f).toDouble())
        .put("line_audio_fade_m", audioFadeM.coerceIn(1.0f, 200.0f).toDouble())
        .put("apply_lever_arm", applyLeverArm)
      bleClient.sendJsonCommand(RoverProtocol.MSG_ROVER_POLE_GEOM_SET, req)
        .onSuccess { appendLog("RPC", "0x8A pole/nav geom ACK") }
        .onFailure { appendLog("RPC", "0x8A failed: ${it.message}") }
    }
  }

  fun pullSurveyPinsFromRover() {
    scope.launch {
      appendLog("FIELDBOOK", "Downloading /survey_logged_pins.csv from Rover SD...")
      bleClient.fileTransferClient.downloadFile("sd", "/survey_logged_pins.csv")
        .onSuccess { bytes ->
          val parsed = FieldBookInterop.parseRoverLoggedPinsCsv(bytes.toString(Charsets.UTF_8))
          val added = fieldBookStore.mergeImportedPins(parsed)
          _surveyedPins.value = fieldBookStore.loadAllDesc()
          appendLog("FIELDBOOK", "Synced ${parsed.size} pins ($added new) into SQLite")
        }
        .onFailure { appendLog("FIELDBOOK", "Pull pins failed: ${it.message}") }
    }
  }

  fun deleteFieldBookPin(id: Long) {
    scope.launch {
      fieldBookStore.deletePin(id)
      _surveyedPins.value = fieldBookStore.loadAllDesc()
    }
  }

  private fun handleSurveyResultEvent(jsonText: String) {
    appendLog("SURVEY", jsonText)
    when (val ev = FieldBookInterop.parseSurveyResultEventJson(jsonText)) {
      is SurveyResultEvent.InProgress -> {
        _surveyProgress.value = SurveyProgressState(
          active = true,
          pct = ev.pct,
          statusMessage = "Averaging (${ev.pct}%)...",
          lastOk = null
        )
      }
      is SurveyResultEvent.Logged -> {
        val tel = _telemetry.value
        val rec = SurveyedPinRecord(
          timestampMs = System.currentTimeMillis(),
          label = ev.label,
          note = pendingSurveyNote,
          latitude = ev.latitude,
          longitude = ev.longitude,
          heightM = tel?.tipHeightM ?: 0.0,
          hSigmaM = ev.hSigmaM,
          maxTiltDeg = ev.maxTiltDeg,
          samples = ev.samples,
          fixLabel = tel?.fixLabel ?: "UNKNOWN",
          rtcmSource = tel?.rtcmSourceLabel ?: "--",
          hdgDeg = tel?.trueHdgDeg ?: 0f,
          hdgSrc = tel?.hdgSrcTag ?: "---",
          origin = "PHONE_LOG"
        )
        pendingSurveyNote = ""
        fieldBookStore.insertPin(rec)
        _surveyedPins.value = fieldBookStore.loadAllDesc()
        _surveyProgress.value = SurveyProgressState(
          active = false,
          pct = 100,
          statusMessage = "Saved ${ev.label} (sig=${String.format(java.util.Locale.US, "%.3f", ev.hSigmaM)}m, n=${ev.samples})",
          lastOk = true
        )
      }
      is SurveyResultEvent.Aborted -> {
        pendingSurveyNote = ""
        _surveyProgress.value = SurveyProgressState(
          active = false,
          pct = 0,
          statusMessage = "Aborted: ${ev.reason}",
          lastOk = false
        )
      }
      null -> Unit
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

  private fun setLocalStakePoint(wp: SurveyWaypoint, kind: StakeoutKind) {
    bullseyeHysteresis.reset()
    val tel = _telemetry.value
    val hereWp = if (tel != null && abs(tel.tipLat) > 0.0001) {
      SurveyWaypoint(-1, "HERE", tel.tipLat, tel.tipLon, polyOrder = 0)
    } else null
    _activeGuidance.value = _activeGuidance.value.copy(
      activeTarget = ActiveStakeoutTarget(
        kind = kind,
        pointA = hereWp ?: wp,
        pointB = wp,
        fromHere = (hereWp != null),
        deedPointA = findPreviousBoundaryVertex(wp)
      ),
      lineLogMaxM = lineLogMaxM
    )
    tel?.let { recomputeGuidance(it) }
  }

  private fun recordBreadcrumb(tel: RoverTelemetry) {
    if (tel.isPhoneSource && tel.fixType != 1) return
    val (updated, added) = appendBreadcrumbIfMoved(
      existing = _breadcrumbs.value,
      lat = tel.tipLat,
      lon = tel.tipLon,
      isPhoneSource = tel.isPhoneSource,
      forceSegmentBreak = pendingBreadcrumbBreak
    )
    if (added) {
      pendingBreadcrumbBreak = false
      _breadcrumbs.value = updated
    }
  }

  private fun recomputeGuidance(tel: RoverTelemetry) {
    if (abs(tel.tipLat) < 0.0001 && abs(tel.tipLon) < 0.0001) return
    val target = _activeGuidance.value.activeTarget
    val ptB = target.pointB ?: return
    val tgtGuide = GeodesicNavEngine.computeTargetGuidance(
      tipLat = tel.tipLat,
      tipLon = tel.tipLon,
      roverHeadingDeg = tel.trueHdgDeg,
      targetLat = ptB.latitude,
      targetLon = ptB.longitude
    )
    val ptA = target.pointA
    val lineGuide = if (ptA != null && (ptA.latitude != ptB.latitude || ptA.longitude != ptB.longitude)) {
      GeodesicNavEngine.computeLineStakeout(
        tipLat = tel.tipLat,
        tipLon = tel.tipLon,
        latA = ptA.latitude,
        lonA = ptA.longitude,
        latB = ptB.latitude,
        lonB = ptB.longitude
      )
    } else null

    val inBulls = bullseyeHysteresis.update(tgtGuide.distanceM)
    _activeGuidance.value = LiveGuidanceSnapshot(
      activeTarget = target,
      targetGuidance = tgtGuide,
      lineStakeout = lineGuide,
      inBullseye = inBulls,
      lineLogMaxM = lineLogMaxM
    )
    if (_phoneAudioEnabled.value) {
      audioEngine.updateFrame(
        AudioGuidanceFrame(
          distanceM = tgtGuide.distanceM,
          offsetM = lineGuide?.offsetM ?: 0.0,
          inBullseye = inBulls,
          lineAudioFadeM = lineAudioFadeM,
          useImperial = _useImperialUnits.value
        )
      )
    }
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
    const val ACTION_START_OFFLINE_AUDIO = "com.rtkrover.mobile.action.START_OFFLINE_AUDIO"
    const val ACTION_STOP_OFFLINE_AUDIO = "com.rtkrover.mobile.action.STOP_OFFLINE_AUDIO"

    fun dispatchAction(context: Context, action: String) {
      val intent = Intent(context, RoverCompanionService::class.java).apply { this.action = action }
      if (action == ACTION_DISCONNECT ||
        action == ACTION_STOP_NTRIP ||
        action == ACTION_STOP_OFFLINE_AUDIO
      ) {
        context.startService(intent)
      } else {
        context.startForegroundService(intent)
      }
    }
  }

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
  private var notifyJob: Job? = null
  private var wakeLock: PowerManager.WakeLock? = null
  private var lastNotifMs: Long = 0L
  private var lastNotifTitle: String = ""
  private var offlineAudioActive: Boolean = false

  override fun onCreate() {
    super.onCreate()
    RoverSessionRepository.ensureInitialized(this)
    createNotificationChannel()
    val notif = buildNotification("Initializing BLE companion...", "")
    promoteForeground(
      notif = notif,
      includeConnectedDevice = hasBleConnectPermission(this),
      includeDataSync = true,
      includeLocation = false
    )

    notifyJob = scope.launch {
      launch { RoverSessionRepository.bleClient.connectionState.collect { refreshNotification() } }
      launch { RoverSessionRepository.telemetry.collect { refreshNotification() } }
      launch { RoverSessionRepository.ntripClient.status.collect { refreshNotification() } }
    }
  }

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    when (intent?.action) {
      ACTION_START_CONNECT -> {
        promoteForeground(
          notif = currentNotificationSnapshot(),
          includeConnectedDevice = hasBleConnectPermission(this),
          includeDataSync = true,
          includeLocation = offlineAudioActive
        )
        syncWakeLock(RoverSessionRepository.wakeLockEnabled.value)
        RoverSessionRepository.bleClient.connect()
      }
      ACTION_DISCONNECT -> {
        offlineAudioActive = false
        RoverSessionRepository.ntripClient.stop()
        RoverSessionRepository.setPhoneAudioEnabled(false)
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
      ACTION_START_OFFLINE_AUDIO -> {
        val hasLoc = RoverSessionRepository.refreshLocationPermission(this)
        val blePhase = RoverSessionRepository.bleClient.connectionState.value.phase
        if (!hasLoc) {
          RoverSessionRepository.appendLog("FGS", "Offline audio skipped (missing location permission)")
          if (blePhase == FicConnectionPhase.DISCONNECTED && !isNtripActive()) {
            releaseWakeLock()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
          }
        } else {
          offlineAudioActive = true
          syncWakeLock(RoverSessionRepository.wakeLockEnabled.value)
          promoteForeground(
            notif = buildNotification("RTK-Rover Offline Nav (Phone GPS)", "Audio guidance active"),
            includeConnectedDevice = (blePhase != FicConnectionPhase.DISCONNECTED && hasBleConnectPermission(this)),
            includeDataSync = true,
            includeLocation = true
          )
          refreshNotification()
        }
      }
      ACTION_STOP_OFFLINE_AUDIO -> {
        offlineAudioActive = false
        val blePhase = RoverSessionRepository.bleClient.connectionState.value.phase
        if (blePhase == FicConnectionPhase.DISCONNECTED && !isNtripActive()) {
          releaseWakeLock()
          stopForeground(STOP_FOREGROUND_REMOVE)
          stopSelf()
        } else {
          promoteForeground(
            notif = currentNotificationSnapshot(),
            includeConnectedDevice = hasBleConnectPermission(this),
            includeDataSync = true,
            includeLocation = false
          )
          refreshNotification()
        }
      }
    }
    return START_STICKY
  }

  private fun isNtripActive(): Boolean {
    val phase = RoverSessionRepository.ntripClient.status.value.phase
    return phase == NtripPhase.CONNECTING ||
      phase == NtripPhase.STREAMING ||
      phase == NtripPhase.RETRY_WAIT
  }

  private fun promoteForeground(
    notif: Notification,
    includeConnectedDevice: Boolean,
    includeDataSync: Boolean,
    includeLocation: Boolean
  ) {
    val fgsType = resolveForegroundServiceTypeMask(
      sdkInt = Build.VERSION.SDK_INT,
      includeConnectedDevice = includeConnectedDevice,
      includeDataSync = includeDataSync,
      includeLocation = includeLocation,
      hasLocationPerm = hasLocationPermission(this)
    )
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && fgsType != 0) {
      startForeground(NOTIF_ID, notif, fgsType)
    } else {
      startForeground(NOTIF_ID, notif)
    }
  }

  private fun currentNotificationSnapshot(): Notification {
    val ble = RoverSessionRepository.bleClient.connectionState.value
    val title = when {
      ble.phase == FicConnectionPhase.CONNECTED -> "RTK-Rover Connected (MTU ${ble.mtu})"
      ble.phase == FicConnectionPhase.DISCONNECTED && offlineAudioActive -> "RTK-Rover Offline Nav (Phone GPS)"
      else -> ble.statusMessage
    }
    return buildNotification(title, "")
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

    val title = when {
      ble.phase == FicConnectionPhase.CONNECTED -> "RTK-Rover Connected (MTU ${ble.mtu})"
      ble.phase == FicConnectionPhase.DISCONNECTED && offlineAudioActive -> "RTK-Rover Offline Nav (Phone GPS)"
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
    val nowMs = System.currentTimeMillis()
    if (title != lastNotifTitle || (nowMs - lastNotifMs) >= 1000L) {
      lastNotifTitle = title
      lastNotifMs = nowMs
      nm.notify(NOTIF_ID, buildNotification(title, sub))
    }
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

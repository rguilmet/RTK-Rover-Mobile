package com.rtkrover.mobile.location

import android.annotation.SuppressLint
import android.content.Context
import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.display.DisplayManager
import android.location.GnssStatus
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.Surface
import com.rtkrover.mobile.nav.GeodesicNavEngine
import com.rtkrover.mobile.rover.RoverTelemetry
import com.rtkrover.mobile.service.hasLocationPermission
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.hypot

data class PhoneSensorDiagnostics(
  val active: Boolean = false,
  val provider: String = "NONE",
  val usedSvs: Int = 0,
  val hAccM: Float = 0f,
  val headingSourceTag: String = "---",
  val magAccuracy: Int = 0,
  val declinationDeg: Float = 0f,
  val declinationSeeded: Boolean = false
)

/**
 * Pure Android SDK (`LocationManager` + `GnssStatus` + `SensorManager` + `GeomagneticField`)
 * location and compass fusion provider requiring zero Google Play Services dependencies.
 */
class PhoneLocationCompassProvider(
  context: Context,
  private val onTelemetry: (RoverTelemetry) -> Unit,
  private val onLog: (String, String) -> Unit = { _, _ -> }
) {
  companion object {
    private const val LOCATION_INTERVAL_MS = 1000L
    private const val SENSOR_EMIT_MIN_MS = 120L
    private const val DECLINATION_RECOMPUTE_DIST_M = 10_000.0
    private const val DECLINATION_RECOMPUTE_AGE_MS = 3_600_000L
    private const val LAST_KNOWN_DECL_MAX_AGE_MS = 24L * 3600L * 1000L
  }

  private val appCtx = context.applicationContext
  private val locationManager = appCtx.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
  private val sensorManager = appCtx.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
  private val displayManager = appCtx.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
  private val mainHandler = Handler(Looper.getMainLooper())

  private val _diagnostics = MutableStateFlow(PhoneSensorDiagnostics())
  val diagnostics: StateFlow<PhoneSensorDiagnostics> = _diagnostics.asStateFlow()

  private val headingSmoother = CircularHeadingSmoother(alpha = 0.25f)
  private val cogHysteresis = PhoneCogHysteresis()
  private val rotMatrix = FloatArray(9)
  private val accelValues = FloatArray(3)
  private val magValues = FloatArray(3)
  private var hasAccel = false
  private var hasMag = false

  @Volatile private var started = false
  @Volatile private var gnssRegistered = false
  @Volatile private var sensorsRegistered = false

  private var usedSvs = 0
  private var lastLocation: Location? = null
  private var lastAnyFixMs = 0L
  private var lastGpsFixMs = 0L
  private var lastGpsAccM = Float.MAX_VALUE
  private var activeProviderLabel = "NONE"

  private var declinationSeeded = false
  private var declinationDeg = 0f
  private var declSeedLat = 0.0
  private var declSeedLon = 0.0
  private var declSeedTimeMs = 0L

  private var smoothedMagHdgDeg = 0f
  private var pitchDeg = 0f
  private var rollDeg = 0f
  private var compassValid = false
  private var magAccuracy = SensorManager.SENSOR_STATUS_ACCURACY_MEDIUM
  private var lastEmitMs = 0L

  private val locationListener = object : LocationListener {
    override fun onLocationChanged(location: Location) {
      handleLocationUpdate(location)
    }

    @Deprecated("Deprecated in Android API 29")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit

    override fun onProviderEnabled(provider: String) {
      onLog("GPS", "Provider enabled: $provider")
    }

    override fun onProviderDisabled(provider: String) {
      onLog("GPS", "Provider disabled: $provider")
    }
  }

  private val gnssCallback = object : GnssStatus.Callback() {
    override fun onSatelliteStatusChanged(status: GnssStatus) {
      var count = 0
      for (i in 0 until status.satelliteCount) {
        if (status.usedInFix(i)) count++
      }
      usedSvs = count
    }
  }

  private val sensorListener = object : SensorEventListener {
    override fun onSensorChanged(event: SensorEvent) {
      when (event.sensor.type) {
        Sensor.TYPE_ROTATION_VECTOR -> {
          SensorManager.getRotationMatrixFromVector(rotMatrix, event.values)
          applyRotationMatrix(rotMatrix)
        }
        Sensor.TYPE_ACCELEROMETER -> {
          System.arraycopy(event.values, 0, accelValues, 0, minOf(3, event.values.size))
          hasAccel = true
          if (hasMag && SensorManager.getRotationMatrix(rotMatrix, null, accelValues, magValues)) {
            applyRotationMatrix(rotMatrix)
          }
        }
        Sensor.TYPE_MAGNETIC_FIELD -> {
          System.arraycopy(event.values, 0, magValues, 0, minOf(3, event.values.size))
          hasMag = true
          if (hasAccel && SensorManager.getRotationMatrix(rotMatrix, null, accelValues, magValues)) {
            applyRotationMatrix(rotMatrix)
          }
        }
      }
    }

    override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) {
      if (sensor.type == Sensor.TYPE_ROTATION_VECTOR || sensor.type == Sensor.TYPE_MAGNETIC_FIELD) {
        magAccuracy = accuracy
      }
    }
  }

  @Synchronized
  @SuppressLint("MissingPermission")
  fun start(): Boolean {
    if (started) return true
    if (!hasLocationPermission(appCtx)) {
      onLog("GPS", "PhoneLocationCompassProvider start skipped (no location permission)")
      return false
    }

    resetInternalState()
    started = true

    registerLocationSources()
    registerSensors()
    updateDiagnostics(headingSourceTag = "---")
    emitSnapshot(force = true)
    onLog("GPS", "Phone GPS & Compass started (sensors=${if (sensorsRegistered) "ON" else "OFF"})")
    return true
  }

  @Synchronized
  fun stop() {
    if (!started) return
    started = false

    locationManager?.let { lm ->
      runCatching { lm.removeUpdates(locationListener) }
      if (gnssRegistered) {
        runCatching { lm.unregisterGnssStatusCallback(gnssCallback) }
      }
    }
    gnssRegistered = false

    if (sensorsRegistered) {
      sensorManager?.let { sm ->
        runCatching { sm.unregisterListener(sensorListener) }
      }
    }
    sensorsRegistered = false

    resetInternalState()
    _diagnostics.value = PhoneSensorDiagnostics(active = false)
    onLog("GPS", "Phone GPS & Compass stopped")
  }

  @SuppressLint("MissingPermission")
  private fun registerLocationSources() {
    val lm = locationManager ?: run {
      onLog("GPS", "LocationManager unavailable")
      return
    }
    val allProviders = runCatching { lm.allProviders }.getOrDefault(emptyList())

    if (LocationManager.GPS_PROVIDER in allProviders) {
      runCatching {
        lm.requestLocationUpdates(
          LocationManager.GPS_PROVIDER,
          LOCATION_INTERVAL_MS,
          0f,
          locationListener,
          Looper.getMainLooper()
        )
      }.onFailure {
        onLog("GPS", "GPS_PROVIDER request failed: ${it.message}")
      }
    }

    val auxProvider = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
      LocationManager.FUSED_PROVIDER
    } else {
      @Suppress("DEPRECATION")
      LocationManager.NETWORK_PROVIDER
    }
    if (auxProvider in allProviders) {
      runCatching {
        lm.requestLocationUpdates(
          auxProvider,
          LOCATION_INTERVAL_MS * 2L,
          0f,
          locationListener,
          Looper.getMainLooper()
        )
      }
    }

    // Seed magnetic declination from recent last-known GPS without displaying stale fix coords.
    runCatching { lm.getLastKnownLocation(LocationManager.GPS_PROVIDER) }
      .getOrNull()
      ?.let { cached ->
        val ageMs = System.currentTimeMillis() - cached.time
        if (ageMs in 0L..LAST_KNOWN_DECL_MAX_AGE_MS &&
          (kotlin.math.abs(cached.latitude) > 0.0001 || kotlin.math.abs(cached.longitude) > 0.0001)
        ) {
          seedDeclination(cached.latitude, cached.longitude, cached.altitude)
        }
      }

    runCatching {
      val ok = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        lm.registerGnssStatusCallback(appCtx.mainExecutor, gnssCallback)
      } else {
        @Suppress("DEPRECATION")
        lm.registerGnssStatusCallback(gnssCallback, mainHandler)
      }
      gnssRegistered = ok
    }
  }

  private fun registerSensors() {
    val sm = sensorManager ?: return
    val rotSensor = sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
    if (rotSensor != null) {
      sensorsRegistered = sm.registerListener(sensorListener, rotSensor, SensorManager.SENSOR_DELAY_UI, mainHandler)
    } else {
      val acc = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
      val mag = sm.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)
      val okAcc = acc != null && sm.registerListener(sensorListener, acc, SensorManager.SENSOR_DELAY_UI, mainHandler)
      val okMag = mag != null && sm.registerListener(sensorListener, mag, SensorManager.SENSOR_DELAY_UI, mainHandler)
      sensorsRegistered = okAcc && okMag
    }
  }

  private fun currentDisplayRotation(): Int =
    displayManager?.getDisplay(Display.DEFAULT_DISPLAY)?.rotation ?: Surface.ROTATION_0

  private fun applyRotationMatrix(r: FloatArray) {
    if (!started) return
    val sample = computeOrientationFromRotationMatrix(r, currentDisplayRotation())
    compassValid = sample.headingValid
    if (sample.headingValid) {
      smoothedMagHdgDeg = headingSmoother.update(sample.magHeadingDeg)
    }
    pitchDeg = sample.pitchDeg
    rollDeg = sample.rollDeg
    emitSnapshot(force = false)
  }

  private fun handleLocationUpdate(location: Location) {
    if (!started) return
    val nowMs = System.currentTimeMillis()
    val provider = location.provider ?: "unknown"
    val accM = if (location.hasAccuracy()) location.accuracy else 999f

    if (!shouldAcceptLocationFix(
        provider = provider,
        lat = location.latitude,
        lon = location.longitude,
        accuracyM = accM,
        nowMs = nowMs,
        lastGpsFixMs = lastGpsFixMs,
        lastGpsAccM = lastGpsAccM,
        lastAnyFixMs = lastAnyFixMs
      )
    ) {
      return
    }

    lastLocation = location
    lastAnyFixMs = nowMs
    activeProviderLabel = provider.uppercase()
    if (provider == LocationManager.GPS_PROVIDER) {
      lastGpsFixMs = nowMs
      lastGpsAccM = accM
    }
    maybeRefreshDeclination(location.latitude, location.longitude, location.altitude, nowMs)
    emitSnapshot(force = true)
  }

  private fun maybeRefreshDeclination(lat: Double, lon: Double, altM: Double, nowMs: Long) {
    if (!declinationSeeded) {
      seedDeclination(lat, lon, altM, nowMs)
      return
    }
    val (de, dn) = GeodesicNavEngine.latLonToLocalEnuMeters(declSeedLat, declSeedLon, lat, lon)
    val distM = hypot(de, dn)
    if (distM > DECLINATION_RECOMPUTE_DIST_M || (nowMs - declSeedTimeMs) > DECLINATION_RECOMPUTE_AGE_MS) {
      seedDeclination(lat, lon, altM, nowMs)
    }
  }

  private fun seedDeclination(
    lat: Double,
    lon: Double,
    altM: Double,
    nowMs: Long = System.currentTimeMillis()
  ) {
    val field = GeomagneticField(lat.toFloat(), lon.toFloat(), altM.toFloat(), nowMs)
    declinationDeg = field.declination
    declinationSeeded = true
    declSeedLat = lat
    declSeedLon = lon
    declSeedTimeMs = nowMs
  }

  private fun emitSnapshot(force: Boolean) {
    if (!started) return
    val nowMs = System.currentTimeMillis()
    if (!force && (nowMs - lastEmitMs) < SENSOR_EMIT_MIN_MS) return
    lastEmitMs = nowMs

    val loc = lastLocation
    val hasFix = loc != null
    val trueCompDeg = applyMagneticDeclination(smoothedMagHdgDeg, declinationDeg)
    val fixAgeMs = if (loc != null) (nowMs - lastAnyFixMs).coerceAtLeast(0L) else Long.MAX_VALUE
    val bearingAccDeg = if (loc != null && loc.hasBearingAccuracy()) {
      loc.bearingAccuracyDegrees
    } else {
      null
    }

    val (resolvedHdgDeg, hdgSrc) = cogHysteresis.resolveHeading(
      compassDeg = trueCompDeg,
      compassValid = compassValid,
      magAccuracy = magAccuracy,
      speedMps = loc?.speed ?: 0f,
      hasSpeed = loc?.hasSpeed() == true,
      bearingDeg = loc?.bearing ?: 0f,
      hasBearing = loc?.hasBearing() == true,
      bearingAccDeg = bearingAccDeg,
      fixAgeMs = fixAgeMs
    )
    val hdgValid = hdgSrc != 0
    val magLow = magAccuracy <= SensorManager.SENSOR_STATUS_ACCURACY_LOW
    val flags = (if (magLow) (1 shl 0) else 0) or (if (hdgValid) (1 shl 4) else 0)
    val extFlags = if (declinationSeeded) (1 shl 0) else 0

    val telem = RoverTelemetry(
      uptimeMs = nowMs,
      tipLat = loc?.latitude ?: 0.0,
      tipLon = loc?.longitude ?: 0.0,
      baseLat = 0.0,
      baseLon = 0.0,
      baseId = 0,
      tipHeightM = if (loc != null && loc.hasAltitude()) loc.altitude else 0.0,
      baroRelM = 0f,
      fixType = if (hasFix) 1 else 0,
      slaveFixType = 0,
      hdgSrc = hdgSrc,
      sv1 = usedSvs,
      sv2 = 0,
      trueHdgDeg = resolvedHdgDeg,
      blLenM = 0f,
      blPitchDeg = 0f,
      beamPitchDeg = pitchDeg,
      beamRollDeg = rollDeg,
      flags = flags,
      hAccM = if (loc != null && loc.hasAccuracy()) loc.accuracy else 0f,
      vAccM = if (loc != null && loc.hasVerticalAccuracy()) loc.verticalAccuracyMeters else 0f,
      diffAgeS = 0f,
      rtcmActiveSrc = 0,
      rtcmMode = 0,
      airRateKbps = 0f,
      rssiDbm = 0,
      noiseDbm = 0,
      vbatMv = 0,
      battPct = 0,
      pwrFlags = 0,
      activeWpIdx = -1,
      surveyPct = 0,
      sdFlags = 0,
      extFlags = extFlags,
      isPhoneSource = true,
      phoneMagAccuracy = magAccuracy,
      phoneDeclinationDeg = declinationDeg,
      phoneProviderLabel = activeProviderLabel
    )

    updateDiagnostics(telem.hdgSrcTag)
    onTelemetry(telem)
  }

  private fun updateDiagnostics(headingSourceTag: String) {
    val loc = lastLocation
    _diagnostics.value = PhoneSensorDiagnostics(
      active = started,
      provider = activeProviderLabel,
      usedSvs = usedSvs,
      hAccM = if (loc != null && loc.hasAccuracy()) loc.accuracy else 0f,
      headingSourceTag = headingSourceTag,
      magAccuracy = magAccuracy,
      declinationDeg = declinationDeg,
      declinationSeeded = declinationSeeded
    )
  }

  private fun resetInternalState() {
    headingSmoother.reset()
    cogHysteresis.reset()
    hasAccel = false
    hasMag = false
    usedSvs = 0
    lastLocation = null
    lastAnyFixMs = 0L
    lastGpsFixMs = 0L
    lastGpsAccM = Float.MAX_VALUE
    activeProviderLabel = "NONE"
    declinationSeeded = false
    declinationDeg = 0f
    declSeedLat = 0.0
    declSeedLon = 0.0
    declSeedTimeMs = 0L
    smoothedMagHdgDeg = 0f
    pitchDeg = 0f
    rollDeg = 0f
    compassValid = false
    magAccuracy = SensorManager.SENSOR_STATUS_ACCURACY_MEDIUM
    lastEmitMs = 0L
  }
}

package com.fic.ble.sdk

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * Authoritative reactive store merging FICP `CAPS`, `SNAPSHOT_RSP`, `STATE_EVENT`,
 * `CONTROL_MODE_EVENT`, `HEALTH_RSP`, and `ACK` `state_rev` updates.
 */
class FicStateStore {
  private val _state = MutableStateFlow(FicInstrumentState())
  val state: StateFlow<FicInstrumentState> = _state.asStateFlow()

  private val lock = Any()

  fun reset() {
    synchronized(lock) {
      _state.value = FicInstrumentState()
    }
  }

  fun applyCaps(jsonStr: String): FicCaps {
    val doc = JSONObject(jsonStr)
    val feats = mutableSetOf<String>()
    val featArr: JSONArray? = doc.optJSONArray("features")
    if (featArr != null) {
      for (i in 0 until featArr.length()) {
        feats.add(featArr.optString(i))
      }
    }
    val caps = FicCaps(
      ficpVer = doc.optString("ficp_ver"),
      deviceType = doc.optString("device_type"),
      deviceName = doc.optString("device_name"),
      fwVer = doc.optString("fw_ver"),
      coreVer = doc.optString("core_ver"),
      board = doc.optString("board"),
      authMode = doc.optInt("auth_mode", 0),
      stateRev = doc.optLong("state_rev", 0L),
      controlMode = FicControlMode.fromWire(doc.optString("control_mode")),
      mtuMax = doc.optInt("mtu_max", 23),
      telemHzMax = doc.optInt("telem_hz_max", 5),
      features = feats
    )
    synchronized(lock) {
      val cur = _state.value
      _state.value = cur.copy(
        caps = caps,
        stateRev = maxOf(cur.stateRev, caps.stateRev),
        controlMode = caps.controlMode
      )
    }
    return caps
  }

  fun applySnapshot(jsonStr: String): FicInstrumentState {
    val doc = JSONObject(jsonStr)
    val rev = doc.optLong("state_rev", _state.value.stateRev)
    val schema = doc.optInt("schema_ver", _state.value.schemaVer)
    val newSettings = doc.optJSONObject("settings")?.toFlatMap().orEmpty()
    val newRuntime = doc.optJSONObject("runtime")?.toFlatMap().orEmpty()
    val mode = FicControlMode.fromWire(newRuntime["control_mode"] as? String)
    val bl = (newRuntime["backlight_pct"] as? Number)?.toInt() ?: _state.value.backlightPct
    val aud = FicLocalAudioMode.fromWire(newRuntime["local_audio"] as? String)

    return synchronized(lock) {
      val mergedSettings = _state.value.settings.toMutableMap().apply { putAll(newSettings) }
      val mergedRuntime = _state.value.runtime.toMutableMap().apply { putAll(newRuntime) }
      val next = _state.value.copy(
        stateRev = rev,
        schemaVer = schema,
        controlMode = mode,
        backlightPct = bl,
        localAudio = aud,
        lastOrigin = "snapshot",
        settings = mergedSettings,
        runtime = mergedRuntime
      )
      _state.value = next
      next
    }
  }

  /**
   * Merges an incremental `MSG_STATE_EVENT` (`0x13`).
   * Returns `true` if a `state_rev` gap (> +1) was detected and a fresh snapshot is recommended.
   */
  fun applyStateEvent(jsonStr: String): Boolean {
    val doc = JSONObject(jsonStr)
    val rev = doc.optLong("state_rev", _state.value.stateRev)
    val origin = doc.optString("origin", "local_ui")
    val sDelta = doc.optJSONObject("settings")?.toFlatMap().orEmpty()
    val rDelta = doc.optJSONObject("runtime")?.toFlatMap().orEmpty()

    var needsResync = false
    synchronized(lock) {
      val cur = _state.value
      if (cur.stateRev > 0L && rev > cur.stateRev + 1L) {
        needsResync = true
      }
      val mergedSettings = cur.settings.toMutableMap().apply { putAll(sDelta) }
      val mergedRuntime = cur.runtime.toMutableMap().apply { putAll(rDelta) }
      val mode = (rDelta["control_mode"] as? String)?.let { FicControlMode.fromWire(it) } ?: cur.controlMode
      val bl = (rDelta["backlight_pct"] as? Number)?.toInt() ?: cur.backlightPct
      val aud = (rDelta["local_audio"] as? String)?.let { FicLocalAudioMode.fromWire(it) } ?: cur.localAudio
      _state.value = cur.copy(
        stateRev = maxOf(cur.stateRev, rev),
        controlMode = mode,
        backlightPct = bl,
        localAudio = aud,
        lastOrigin = origin,
        settings = mergedSettings,
        runtime = mergedRuntime
      )
    }
    return needsResync
  }

  fun applyControlModeEvent(jsonStr: String) {
    val doc = JSONObject(jsonStr)
    val rev = doc.optLong("state_rev", _state.value.stateRev)
    val origin = doc.optString("origin", "remote")
    val mode = FicControlMode.fromWire(doc.optString("control_mode"))
    val bl = doc.optInt("backlight_pct", _state.value.backlightPct)
    val aud = FicLocalAudioMode.fromWire(doc.optString("local_audio"))
    synchronized(lock) {
      val cur = _state.value
      val rt = cur.runtime.toMutableMap().apply {
        this["control_mode"] = mode.wireValue
        this["backlight_pct"] = bl
        this["local_audio"] = aud.wireValue
      }
      _state.value = cur.copy(
        stateRev = maxOf(cur.stateRev, rev),
        controlMode = mode,
        backlightPct = bl,
        localAudio = aud,
        lastOrigin = origin,
        runtime = rt
      )
    }
  }

  fun applyHealth(jsonStr: String): FicHealth {
    val doc = JSONObject(jsonStr)
    val health = FicHealth(
      dramFree = doc.optLong("dram_free", 0L),
      dramLargest = doc.optLong("dram_largest", 0L),
      psramFree = doc.optLong("psram_free", 0L),
      vbatMv = doc.optInt("vbat_mv", 0),
      battPct = doc.optInt("batt_pct", 0),
      i2c0Errs = doc.optLong("i2c0_errs", 0L),
      i2c1Errs = doc.optLong("i2c1_errs", 0L),
      sdOk = doc.optBoolean("sd_ok", false),
      uptimeS = doc.optLong("uptime_s", 0L)
    )
    synchronized(lock) {
      _state.value = _state.value.copy(health = health)
    }
    return health
  }

  fun applyAck(ack: FicAck) {
    synchronized(lock) {
      val cur = _state.value
      val applied = ack.dataObject()?.toFlatMap()
      val mergedSettings = if (applied != null && ack.stateRev > cur.stateRev) {
        val next = cur.settings.toMutableMap()
        // Only merge keys that belong to settings or appeared in ACK applied map
        for ((k, v) in applied) {
          if (cur.settings.containsKey(k)) {
            next[k] = v
          }
        }
        next
      } else {
        cur.settings
      }
      _state.value = cur.copy(
        stateRev = maxOf(cur.stateRev, ack.stateRev),
        settings = mergedSettings
      )
    }
  }

  private fun JSONObject.toFlatMap(): Map<String, Any?> {
    val map = LinkedHashMap<String, Any?>(length())
    val keys = keys()
    while (keys.hasNext()) {
      val k = keys.next()
      val v = opt(k)
      map[k] = if (v == JSONObject.NULL) null else v
    }
    return map
  }
}

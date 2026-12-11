package com.rtkrover.mobile.rover

import java.nio.ByteBuffer
import java.nio.ByteOrder

object RoverProtocol {
  const val MSG_ROVER_TELEM: Int = 0x81
  const val MSG_ROVER_SET_TARGET_POINT: Int = 0x82
  const val MSG_ROVER_SET_LINE_STAKEOUT: Int = 0x83
  const val MSG_ROVER_SELECT_WAYPOINT: Int = 0x84
  const val MSG_ROVER_SURVEY_LOG: Int = 0x85
  const val MSG_ROVER_ROUTE_REC_SET: Int = 0x86
  const val MSG_ROVER_RADIO_SET_RATE: Int = 0x87
  const val MSG_ROVER_RTCM_SET_MODE: Int = 0x88
  const val MSG_ROVER_SENSOR_CAL: Int = 0x89
  const val MSG_ROVER_POLE_GEOM_SET: Int = 0x8A
  const val MSG_EVT_ROVER_SURVEY_RESULT: Int = 0xA1

  const val TELEM_MIN_PAYLOAD_LEN: Int = 83
  const val TELEM_PAYLOAD_LEN: Int = 89
}

enum class PositionSource {
  NONE,
  ROVER_RTK,
  PHONE_GPS
}

data class RoverTelemetry(
  val uptimeMs: Long,
  val tipLat: Double,
  val tipLon: Double,
  val baseLat: Double,
  val baseLon: Double,
  val baseId: Int,
  val tipHeightM: Double,
  val baroRelM: Float,
  val fixType: Int,
  val slaveFixType: Int,
  val hdgSrc: Int,
  val sv1: Int,
  val sv2: Int,
  val trueHdgDeg: Float,
  val blLenM: Float,
  val blPitchDeg: Float,
  val beamPitchDeg: Float,
  val beamRollDeg: Float,
  val flags: Int,
  val hAccM: Float,
  val vAccM: Float,
  val diffAgeS: Float,
  val rtcmActiveSrc: Int,
  val rtcmMode: Int,
  val airRateKbps: Float,
  val rssiDbm: Int,
  val noiseDbm: Int,
  val vbatMv: Int,
  val battPct: Int,
  val pwrFlags: Int,
  val activeWpIdx: Int,
  val surveyPct: Int,
  val sdFlags: Int,
  val magCalPct: Int = 0,
  val extFlags: Int = 0,
  val magTotalUt: Float = 0f,
  val magTareOffsetDeg: Float = 0f,
  val pressureHpa: Float = 0f,
  val isPhoneSource: Boolean = false,
  val phoneMagAccuracy: Int = 3,
  val phoneDeclinationDeg: Float = 0f,
  val phoneProviderLabel: String = ""
) {
  val magAnomaly: Boolean get() = (flags and (1 shl 0)) != 0
  val baseValid: Boolean get() = (flags and (1 shl 1)) != 0
  val slaveDimmed: Boolean get() = (flags and (1 shl 2)) != 0
  val leverArmApplied: Boolean get() = (flags and (1 shl 3)) != 0
  val hdgValid: Boolean get() = (flags and (1 shl 4)) != 0
  val levelTareActive: Boolean get() = (flags and (1 shl 5)) != 0
  val magCalCollecting: Boolean get() = (flags and (1 shl 6)) != 0
  val magCalValid: Boolean get() = (flags and (1 shl 7)) != 0
  val magTrueNorthValid: Boolean get() = (extFlags and (1 shl 0)) != 0
  val baroBiasValid: Boolean get() = (extFlags and (1 shl 1)) != 0
  val beam10DofValid: Boolean get() = (extFlags and (1 shl 2)) != 0
  val beam10DofBusI2c1: Boolean get() = (extFlags and (1 shl 3)) != 0
  val beamGyroFocLocked: Boolean get() = (extFlags and (1 shl 4)) != 0
  val magPresent: Boolean get() = (extFlags and (1 shl 5)) != 0

  val northReferenceLabel: String
    get() {
      if (!hdgValid || hdgSrc == 0) return "--"
      val isTrueNorth = (hdgSrc == 1 || hdgSrc == 2 || hdgSrc == 3 || hdgSrc == 5 || magTrueNorthValid)
      return if (isTrueNorth) "TN" else "MN"
    }

  val vbusGood: Boolean get() = (pwrFlags and (1 shl 0)) != 0
  val isCharging: Boolean get() = (pwrFlags and (1 shl 1)) != 0
  val lowBattery: Boolean get() = (pwrFlags and (1 shl 2)) != 0

  val sdMounted: Boolean get() = (sdFlags and (1 shl 0)) != 0
  val recActive: Boolean get() = (sdFlags and (1 shl 1)) != 0
  val surveyActive: Boolean get() = (sdFlags and (1 shl 2)) != 0

  val fixLabel: String
    get() = if (isPhoneSource) {
      if (fixType == 1) "PHONE GPS" else "PHONE NO FIX"
    } else {
      when (fixType) {
        4 -> "RTK FIX"
        5 -> "RTK FLOAT"
        2 -> "DGPS"
        1 -> "SINGLE"
        else -> "NO FIX"
      }
    }

  val slaveFixLabel: String
    get() = when (slaveFixType) {
      4 -> "SLV FIX"
      5 -> "SLV FLT"
      2 -> "SLV DGPS"
      1 -> "SLV 3D"
      else -> "SLV OFF"
    }

  val hdgSrcTag: String
    get() = if (isPhoneSource) {
      when (hdgSrc) {
        7 -> "P-CMP"
        5 -> "P-COG"
        else -> "---"
      }
    } else {
      when (hdgSrc) {
        1 -> "DUAL"
        2 -> "DFLT"
        3 -> "DISP"
        4 -> "GYRO"
        5 -> "COG"
        6 -> "HOLD"
        7 -> "CMP"
        else -> "---"
      }
    }

  val headingStatusLabel: String
    get() {
      if (!hdgValid) return if (isPhoneSource) "PHN HDG ---" else "HDG ---"
      if (isPhoneSource) {
        return when (hdgSrc) {
          7 -> "PHN CMP"
          5 -> "PHN COG"
          else -> "PHN HDG ---"
        }
      }
      return when (hdgSrc) {
        1 -> "SLV FIX"
        2 -> "SLV FLT"
        3 -> "HDG WALK"
        7 -> "HDG CMP"
        4 -> "HDG GYRO"
        5 -> "HDG COG"
        6 -> "HDG HLD"
        else -> "HDG ---"
      }
    }

  val phoneMagAccuracyLabel: String
    get() = when (phoneMagAccuracy) {
      3 -> "HIGH"
      2 -> "MED"
      1 -> "LOW"
      else -> "UNREL"
    }

  val rtcmSourceLabel: String
    get() = when (rtcmActiveSrc) {
      1 -> "LoRa"
      2 -> "BLE NTRIP"
      else -> "None"
    }

  val rtcmModeLabel: String
    get() = when (rtcmMode) {
      1 -> "LORA"
      2 -> "NTRIP"
      else -> "AUTO"
    }

  companion object {
    fun decode(payload: ByteArray): RoverTelemetry? {
      if (payload.size < RoverProtocol.TELEM_MIN_PAYLOAD_LEN) return null
      val b = ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN)
      val uptimeMs = b.int.toLong() and 0xFFFFFFFFL
      val tipLat = b.double
      val tipLon = b.double
      val baseLat = b.double
      val baseLon = b.double
      val baseId = b.short.toInt() and 0xFFFF
      val tipHeightMm = b.int
      val baroRelMm = b.int
      val magCalPct = (b.get().toInt() and 0xFF).coerceIn(0, 100)
      val extFlags = b.get().toInt() and 0xFF
      val fixType = b.get().toInt() and 0xFF
      val slaveFixType = b.get().toInt() and 0xFF
      val hdgSrc = b.get().toInt() and 0xFF
      val sv1 = b.get().toInt() and 0xFF
      val sv2 = b.get().toInt() and 0xFF
      val trueHdgX100 = b.short.toInt() and 0xFFFF
      val blLenMm = b.short.toInt() and 0xFFFF
      val blPitchX100 = b.short.toInt()
      val beamPitchX100 = b.short.toInt()
      val beamRollX100 = b.short.toInt()
      val flags = b.get().toInt() and 0xFF
      val hAccMm = b.short.toInt() and 0xFFFF
      val vAccMm = b.short.toInt() and 0xFFFF
      val diffAgeTenths = b.short.toInt() and 0xFFFF
      val rtcmActiveSrc = b.get().toInt() and 0xFF
      val rtcmMode = b.get().toInt() and 0xFF
      val rateCode = b.get().toInt() and 0xFF
      val rssiDbm = b.get().toInt()
      val noiseDbm = b.get().toInt()
      val vbatMv = b.short.toInt() and 0xFFFF
      val battPct = b.get().toInt() and 0xFF
      val pwrFlags = b.get().toInt() and 0xFF
      val rawWpIdx = b.short.toInt() and 0xFFFF
      val surveyPct = b.get().toInt() and 0xFF
      val sdFlags = b.get().toInt() and 0xFF
      var magTotalUt = 0f
      var magTareOffsetDeg = 0f
      var pressureHpa = 0f
      if (payload.size >= RoverProtocol.TELEM_PAYLOAD_LEN) {
        magTotalUt = (b.short.toInt() and 0xFFFF) / 10.0f
        magTareOffsetDeg = b.short.toInt() / 10.0f
        pressureHpa = (b.short.toInt() and 0xFFFF) / 10.0f
      }

      return RoverTelemetry(
        uptimeMs = uptimeMs,
        tipLat = tipLat,
        tipLon = tipLon,
        baseLat = baseLat,
        baseLon = baseLon,
        baseId = baseId,
        tipHeightM = tipHeightMm / 1000.0,
        baroRelM = baroRelMm / 1000.0f,
        fixType = fixType,
        slaveFixType = slaveFixType,
        hdgSrc = hdgSrc,
        sv1 = sv1,
        sv2 = sv2,
        trueHdgDeg = trueHdgX100 / 100.0f,
        blLenM = blLenMm / 1000.0f,
        blPitchDeg = blPitchX100 / 100.0f,
        beamPitchDeg = beamPitchX100 / 100.0f,
        beamRollDeg = beamRollX100 / 100.0f,
        flags = flags,
        hAccM = hAccMm / 1000.0f,
        vAccM = vAccMm / 1000.0f,
        diffAgeS = diffAgeTenths / 10.0f,
        rtcmActiveSrc = rtcmActiveSrc,
        rtcmMode = rtcmMode,
        airRateKbps = rateCode / 10.0f,
        rssiDbm = rssiDbm,
        noiseDbm = noiseDbm,
        vbatMv = vbatMv,
        battPct = battPct,
        pwrFlags = pwrFlags,
        activeWpIdx = if (rawWpIdx == 0xFFFF) -1 else rawWpIdx,
        surveyPct = surveyPct,
        sdFlags = sdFlags,
        magCalPct = magCalPct,
        extFlags = extFlags,
        magTotalUt = magTotalUt,
        magTareOffsetDeg = magTareOffsetDeg,
        pressureHpa = pressureHpa
      )
    }
  }
}

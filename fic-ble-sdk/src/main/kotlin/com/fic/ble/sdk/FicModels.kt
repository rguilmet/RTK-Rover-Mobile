package com.fic.ble.sdk

import org.json.JSONObject

data class FicFrame(
  val msgId: Int,
  val flags: Int,
  val seq: Int,
  val payload: ByteArray
) {
  val isJson: Boolean get() = (flags and FicpConstants.FLAG_IS_JSON) != 0
  val ackRequested: Boolean get() = (flags and FicpConstants.FLAG_ACK_REQ) != 0

  fun payloadAsString(): String = payload.toString(Charsets.UTF_8)
}

data class FicCaps(
  val ficpVer: String = "",
  val deviceType: String = "",
  val deviceName: String = "",
  val fwVer: String = "",
  val coreVer: String = "",
  val board: String = "",
  val authMode: Int = 0,
  val stateRev: Long = 0L,
  val controlMode: FicControlMode = FicControlMode.STANDALONE,
  val mtuMax: Int = 23,
  val telemHzMax: Int = 5,
  val features: Set<String> = emptySet()
)

data class FicHealth(
  val dramFree: Long = 0L,
  val dramLargest: Long = 0L,
  val psramFree: Long = 0L,
  val vbatMv: Int = 0,
  val battPct: Int = 0,
  val i2c0Errs: Long = 0L,
  val i2c1Errs: Long = 0L,
  val sdOk: Boolean = false,
  val uptimeS: Long = 0L
)

data class FicAck(
  val ackSeq: Int,
  val stateRev: Long,
  val rawJson: String,
  val dataJson: String? = null
) {
  fun dataObject(): JSONObject? = dataJson?.let { runCatching { JSONObject(it) }.getOrNull() }
}

data class FicNack(
  val ackSeq: Int,
  val errCode: FicpErrCode,
  val reason: String,
  val stateRev: Long
)

class FicNackException(val nack: FicNack) :
  Exception("FICP NACK seq=${nack.ackSeq} code=${nack.errCode.code}(${nack.errCode.name}): ${nack.reason}")

enum class FicConnectionPhase {
  DISCONNECTED,
  SCANNING,
  CONNECTING,
  HANDSHAKING,
  CONNECTED,
  RECONNECTING
}

data class FicConnectionState(
  val phase: FicConnectionPhase = FicConnectionPhase.DISCONNECTED,
  val deviceName: String? = null,
  val deviceAddress: String? = null,
  val mtu: Int = 23,
  val rssi: Int? = null,
  val statusMessage: String = "Disconnected",
  val hasStreamRx: Boolean = false,
  val hasStreamTx: Boolean = false,
  val framesRx: Long = 0L,
  val framesTx: Long = 0L,
  val crcErrors: Long = 0L,
  val streamBytesTx: Long = 0L
)

data class FicInstrumentState(
  val caps: FicCaps? = null,
  val health: FicHealth? = null,
  val stateRev: Long = 0L,
  val schemaVer: Int = 1,
  val controlMode: FicControlMode = FicControlMode.STANDALONE,
  val backlightPct: Int = 80,
  val localAudio: FicLocalAudioMode = FicLocalAudioMode.ACTIVE,
  val lastOrigin: String = "",
  val settings: Map<String, Any?> = emptyMap(),
  val runtime: Map<String, Any?> = emptyMap()
)

data class FicFileEntry(
  val name: String,
  val size: Long,
  val isDir: Boolean
)

data class FicFileListPage(
  val fs: String,
  val path: String,
  val hasMore: Boolean,
  val entries: List<FicFileEntry>
)

data class FicLogEvent(
  val timestampMs: Long,
  val tag: String,
  val message: String
)

package com.rtkrover.mobile.ntrip

import android.util.Base64
import com.fic.ble.sdk.FicStreamChannel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.BufferedInputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket

data class NtripConfig(
  val host: String = "rtk2go.com",
  val hostIpFallback: String = "3.14.70.106",
  val port: Int = 2101,
  val mountpoint: String = "",
  val userEmail: String = "",
  val password: String = ""
)

enum class NtripPhase {
  IDLE,
  CONNECTING,
  STREAMING,
  RETRY_WAIT,
  ERROR
}

data class NtripStatus(
  val phase: NtripPhase = NtripPhase.IDLE,
  val activeEndpoint: String = "",
  val validFrames: Long = 0L,
  val forwardedFrames: Long = 0L,
  val filteredFrames: Long = 0L,
  val crcErrors: Long = 0L,
  val bytesForwarded: Long = 0L,
  val lastMsgTypes: String = "",
  val message: String = "Idle"
)

/**
 * Cellular NTRIP v1.0 TCP client filtering strictly CRC-24Q valid RTCM3 frames
 * and forwarding them over FICP `STREAM_RX`.
 */
class NtripClient(
  private val streamChannel: FicStreamChannel,
  private val onLog: (String) -> Unit
) {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val _status = MutableStateFlow(NtripStatus())
  val status: StateFlow<NtripStatus> = _status.asStateFlow()

  private var runJob: Job? = null
  @Volatile private var activeSocket: Socket? = null

  fun start(config: NtripConfig) {
    if (config.mountpoint.isBlank()) {
      _status.value = NtripStatus(phase = NtripPhase.ERROR, message = "Mountpoint required")
      return
    }
    if (config.userEmail.isBlank() || !config.userEmail.contains('@')) {
      _status.value = NtripStatus(
        phase = NtripPhase.ERROR,
        message = "RTK2go requires a valid email address"
      )
      return
    }
    stop()
    runJob = scope.launch {
      runReconnectLoop(config)
    }
  }

  fun stop() {
    runJob?.cancel()
    runJob = null
    closeSocket()
    _status.value = NtripStatus(phase = NtripPhase.IDLE, message = "Stopped")
  }

  private suspend fun runReconnectLoop(config: NtripConfig) {
    val backoffSchedule = longArrayOf(1000L, 2000L, 4000L, 8000L, 15_000L)
    var attempt = 0
    val framer = Rtcm3Framer()

    while (scope.isActive) {
      val targetHost = if (attempt % 2 == 1 && config.hostIpFallback.isNotBlank()) {
        config.hostIpFallback.trim()
      } else {
        config.host.trim().ifBlank { config.hostIpFallback.trim() }
      }

      if (targetHost.isBlank()) {
        _status.value = NtripStatus(phase = NtripPhase.ERROR, message = "NTRIP host is empty")
        return
      }

      try {
        _status.value = _status.value.copy(
          phase = NtripPhase.CONNECTING,
          activeEndpoint = "$targetHost:${config.port}/${config.mountpoint.trimStart('/')}",
          message = "Connecting to $targetHost:${config.port}..."
        )
        onLog("NTRIP connecting to $targetHost:${config.port}/${config.mountpoint.trimStart('/')}")

        val socket = Socket()
        activeSocket = socket
        socket.soTimeout = 10_000
        socket.connect(InetSocketAddress(targetHost, config.port), 6000)

        val mount = config.mountpoint.trim().trimStart('/')
        val pass = config.password.trim().ifBlank { "none" }
        val authRaw = "${config.userEmail.trim()}:$pass"
        val authB64 = Base64.encodeToString(authRaw.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        val req = buildString {
          append("GET /").append(mount).append(" HTTP/1.0\r\n")
          append("Host: ").append(targetHost).append(":").append(config.port).append("\r\n")
          append("User-Agent: NTRIP RTK-Rover-Mobile/0.1\r\n")
          append("Authorization: Basic ").append(authB64).append("\r\n")
          append("Accept: */*\r\n")
          append("Connection: close\r\n\r\n")
        }
        val os: OutputStream = socket.getOutputStream()
        os.write(req.toByteArray(Charsets.US_ASCII))
        os.flush()

        val bis = BufferedInputStream(socket.getInputStream(), 4096)
        val headerLine = readAsciiLine(bis) ?: error("EOF waiting for NTRIP response")
        if (!headerLine.contains("200 OK", ignoreCase = true) &&
          !headerLine.startsWith("ICY 200", ignoreCase = true)
        ) {
          error("Caster rejected: $headerLine")
        }
        // Drain remaining HTTP headers if HTTP/1.x response
        if (headerLine.startsWith("HTTP/", ignoreCase = true)) {
          while (true) {
            val line = readAsciiLine(bis) ?: break
            if (line.isEmpty()) break
          }
        }

        attempt = 0
        framer.reset()
        onLog("NTRIP stream open ($headerLine)")
        _status.value = _status.value.copy(
          phase = NtripPhase.STREAMING,
          message = "Streaming RTCM3 ($headerLine)"
        )

        val rxBuf = ByteArray(2048)
        val recentTypes = ArrayDeque<Int>(8)
        var forwarded = _status.value.forwardedFrames
        var bytesOut = _status.value.bytesForwarded

        while (scope.isActive && !socket.isClosed) {
          val n = bis.read(rxBuf)
          if (n <= 0) break
          val frames = framer.feed(rxBuf, 0, n)
          for (vf in frames) {
            if (recentTypes.size >= 6) recentTypes.removeFirst()
            recentTypes.addLast(vf.msgType)
            if (streamChannel.isAvailable) {
              if (streamChannel.sendStreamBytes(vf.rawFrame)) {
                forwarded++
                bytesOut += vf.rawFrame.size
              }
            }
          }
          if (frames.isNotEmpty()) {
            _status.value = _status.value.copy(
              validFrames = framer.validFrames,
              forwardedFrames = forwarded,
              filteredFrames = framer.filteredFrames,
              crcErrors = framer.crcErrors,
              bytesForwarded = bytesOut,
              lastMsgTypes = recentTypes.distinct().joinToString(",")
            )
          }
        }
        error("NTRIP stream closed by server")
      } catch (t: Throwable) {
        closeSocket()
        if (!scope.isActive) break
        val waitMs = backoffSchedule[minOf(attempt, backoffSchedule.lastIndex)]
        attempt++
        onLog("NTRIP retry in ${waitMs / 1000}s: ${t.message}")
        _status.value = _status.value.copy(
          phase = NtripPhase.RETRY_WAIT,
          message = "${t.message ?: "Error"} (retry ${waitMs / 1000}s)"
        )
        delay(waitMs)
      }
    }
  }

  private fun readAsciiLine(bis: BufferedInputStream): String? {
    val sb = StringBuilder(128)
    while (true) {
      val b = bis.read()
      if (b < 0) return if (sb.isEmpty()) null else sb.toString()
      if (b == '\n'.code) {
        if (sb.isNotEmpty() && sb[sb.length - 1] == '\r') {
          sb.setLength(sb.length - 1)
        }
        return sb.toString()
      }
      if (sb.length < 512) sb.append(b.toChar())
    }
  }

  private fun closeSocket() {
    val s = activeSocket
    activeSocket = null
    if (s != null) {
      runCatching { s.close() }
    }
  }
}

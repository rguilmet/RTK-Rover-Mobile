package com.fic.ble.sdk

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32

/**
 * Pure Kotlin wire codec and stateful stream parser for FICP v1.0.0 frames.
 */
object FicFrameCodec {

  /** Computes CRC-16/CCITT-FALSE (poly 0x1021, init 0xFFFF, no final XOR). */
  fun crc16CcittFalse(data: ByteArray, offset: Int = 0, length: Int = data.size - offset): Int {
    var crc = 0xFFFF
    val end = offset + length
    for (i in offset until end) {
      crc = crc xor ((data[i].toInt() and 0xFF) shl 8)
      repeat(8) {
        crc = if ((crc and 0x8000) != 0) {
          ((crc shl 1) xor 0x1021) and 0xFFFF
        } else {
          (crc shl 1) and 0xFFFF
        }
      }
    }
    return crc
  }

  /** Standard IEEE 802.3 CRC-32 matching firmware `ficp_crc32_update` + `ficp_crc32_finish`. */
  fun crc32(data: ByteArray, offset: Int = 0, length: Int = data.size - offset): Long {
    val c = CRC32()
    c.update(data, offset, length)
    return c.value and 0xFFFFFFFFL
  }

  fun encodeFrame(msgId: Int, flags: Int, seq: Int, payload: ByteArray = ByteArray(0)): ByteArray {
    require(payload.size <= FicpConstants.MAX_PAYLOAD_LEN) {
      "FICP payload ${payload.size} exceeds ${FicpConstants.MAX_PAYLOAD_LEN}"
    }
    val total = FicpConstants.OVERHEAD_LEN + payload.size
    val out = ByteArray(total)
    out[0] = FicpConstants.SYNC_0.toByte()
    out[1] = FicpConstants.SYNC_1.toByte()
    out[2] = FicpConstants.WIRE_VER.toByte()
    out[3] = (msgId and 0xFF).toByte()
    out[4] = (flags and 0xFF).toByte()
    out[5] = (seq and 0xFF).toByte()
    out[6] = ((seq ushr 8) and 0xFF).toByte()
    out[7] = (payload.size and 0xFF).toByte()
    out[8] = ((payload.size ushr 8) and 0xFF).toByte()
    if (payload.isNotEmpty()) {
      System.arraycopy(payload, 0, out, FicpConstants.HEADER_LEN, payload.size)
    }
    val crc = crc16CcittFalse(out, 2, (FicpConstants.HEADER_LEN - 2) + payload.size)
    out[FicpConstants.HEADER_LEN + payload.size] = (crc and 0xFF).toByte()
    out[FicpConstants.HEADER_LEN + payload.size + 1] = ((crc ushr 8) and 0xFF).toByte()
    return out
  }

  fun encodeJsonFrame(msgId: Int, json: String, seq: Int, ackReq: Boolean = true): ByteArray {
    val flags = FicpConstants.FLAG_IS_JSON or (if (ackReq) FicpConstants.FLAG_ACK_REQ else 0)
    return encodeFrame(msgId, flags, seq, json.toByteArray(Charsets.UTF_8))
  }

  fun packHeartbeat(
    uptimeMs: Long,
    stateRev: Long,
    controlMode: FicControlMode,
    flags: Int = 0
  ): ByteArray {
    val buf = ByteBuffer.allocate(FicpConstants.HEARTBEAT_PAYLOAD_LEN).order(ByteOrder.LITTLE_ENDIAN)
    buf.putInt((uptimeMs and 0xFFFFFFFFL).toInt())
    buf.putShort((stateRev and 0xFFFFL).toInt().toShort())
    buf.put((controlMode.wireCode and 0xFF).toByte())
    buf.put((flags and 0xFF).toByte())
    return buf.array()
  }

  data class HeartbeatPayload(
    val uptimeMs: Long,
    val stateRevLo16: Int,
    val controlMode: Int,
    val flags: Int
  )

  fun unpackHeartbeat(payload: ByteArray): HeartbeatPayload? {
    if (payload.size < FicpConstants.HEARTBEAT_PAYLOAD_LEN) return null
    val buf = ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN)
    val uptimeMs = buf.int.toLong() and 0xFFFFFFFFL
    val rev = buf.short.toInt() and 0xFFFF
    val mode = buf.get().toInt() and 0xFF
    val flags = buf.get().toInt() and 0xFF
    return HeartbeatPayload(uptimeMs, rev, mode, flags)
  }

  fun packFileChunk(handle: Int, offset: Long, data: ByteArray, dataOffset: Int, dataLen: Int): ByteArray {
    val out = ByteArray(FicpConstants.FILE_CHUNK_HDR_LEN + dataLen)
    out[0] = (handle and 0xFF).toByte()
    out[1] = ((handle ushr 8) and 0xFF).toByte()
    out[2] = (offset and 0xFFL).toByte()
    out[3] = ((offset ushr 8) and 0xFFL).toByte()
    out[4] = ((offset ushr 16) and 0xFFL).toByte()
    out[5] = ((offset ushr 24) and 0xFFL).toByte()
    System.arraycopy(data, dataOffset, out, FicpConstants.FILE_CHUNK_HDR_LEN, dataLen)
    return out
  }

  data class FileChunkSlice(val handle: Int, val offset: Long, val data: ByteArray)

  fun unpackFileChunk(payload: ByteArray): FileChunkSlice? {
    if (payload.size < FicpConstants.FILE_CHUNK_HDR_LEN) return null
    val buf = ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN)
    val handle = buf.short.toInt() and 0xFFFF
    val offset = buf.int.toLong() and 0xFFFFFFFFL
    val data = payload.copyOfRange(FicpConstants.FILE_CHUNK_HDR_LEN, payload.size)
    return FileChunkSlice(handle, offset, data)
  }
}

/**
 * Incremental FICP stream reassembler across arbitrarily chunked BLE notifications.
 * Not thread-safe on its own; callers synchronize on the receiver thread/mutex.
 */
class FicStreamParser {
  private val buf = ArrayList<Byte>(FicpConstants.MAX_FRAME_LEN * 2)

  var framesOk: Long = 0L
    private set
  var crcErrors: Long = 0L
    private set
  var framingErrors: Long = 0L
    private set

  fun reset() {
    buf.clear()
  }

  fun bufferedBytes(): Int = buf.size

  fun feed(chunk: ByteArray): List<FicFrame> {
    if (chunk.isEmpty()) return emptyList()
    for (b in chunk) buf.add(b)
    val out = ArrayList<FicFrame>(2)

    while (buf.size >= 2) {
      val syncIdx = findSyncIndex()
      if (syncIdx < 0) {
        // Keep trailing 0xAA byte in case split across notification boundary
        val keepTrailing = buf.last() == FicpConstants.SYNC_0.toByte()
        buf.clear()
        if (keepTrailing) buf.add(FicpConstants.SYNC_0.toByte())
        break
      }
      if (syncIdx > 0) {
        discardFront(syncIdx)
      }
      if (buf.size < FicpConstants.OVERHEAD_LEN) break

      val ver = buf[2].toInt() and 0xFF
      val msgId = buf[3].toInt() and 0xFF
      val flags = buf[4].toInt() and 0xFF
      val seq = (buf[5].toInt() and 0xFF) or ((buf[6].toInt() and 0xFF) shl 8)
      val plen = (buf[7].toInt() and 0xFF) or ((buf[8].toInt() and 0xFF) shl 8)

      if (ver != FicpConstants.WIRE_VER || plen > FicpConstants.MAX_PAYLOAD_LEN) {
        framingErrors++
        discardFront(2)
        continue
      }

      val total = FicpConstants.OVERHEAD_LEN + plen
      if (buf.size < total) break

      val rawFrame = ByteArray(total)
      for (i in 0 until total) rawFrame[i] = buf[i]
      discardFront(total)

      val rxCrc = (rawFrame[FicpConstants.HEADER_LEN + plen].toInt() and 0xFF) or
        ((rawFrame[FicpConstants.HEADER_LEN + plen + 1].toInt() and 0xFF) shl 8)
      val calcCrc = FicFrameCodec.crc16CcittFalse(rawFrame, 2, (FicpConstants.HEADER_LEN - 2) + plen)
      if (rxCrc != calcCrc) {
        crcErrors++
        continue
      }

      framesOk++
      val payload = rawFrame.copyOfRange(FicpConstants.HEADER_LEN, FicpConstants.HEADER_LEN + plen)
      out.add(FicFrame(msgId = msgId, flags = flags, seq = seq, payload = payload))
    }
    return out
  }

  private fun findSyncIndex(): Int {
    val s0 = FicpConstants.SYNC_0.toByte()
    val s1 = FicpConstants.SYNC_1.toByte()
    for (i in 0 until buf.size - 1) {
      if (buf[i] == s0 && buf[i + 1] == s1) return i
    }
    return -1
  }

  private fun discardFront(count: Int) {
    if (count >= buf.size) {
      buf.clear()
    } else if (count > 0) {
      buf.subList(0, count).clear()
    }
  }
}

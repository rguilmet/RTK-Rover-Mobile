package com.rtkrover.mobile.ntrip

/**
 * Stateful RTCM 3.x frame extractor and strict CRC-24Q (`0x1864CFB`) validator.
 * Rejects truncated/corrupted frames before streaming over FICP `STREAM_RX`.
 */
class Rtcm3Framer(
  var allowedMessageTypes: Set<Int> = DEFAULT_WHITELIST
) {
  companion object {
    const val PREAMBLE: Int = 0xD3
    const val CRC24Q_POLY: Int = 0x1864CFB

    val DEFAULT_WHITELIST: Set<Int> = setOf(
      1005, 1006,
      1074, 1077,
      1084, 1087,
      1094, 1097,
      1124, 1127,
      1230
    )

    fun crc24q(data: ByteArray, offset: Int = 0, length: Int = data.size - offset): Int {
      var crc = 0
      val end = offset + length
      for (i in offset until end) {
        crc = crc xor ((data[i].toInt() and 0xFF) shl 16)
        repeat(8) {
          crc = crc shl 1
          if ((crc and 0x1000000) != 0) {
            crc = crc xor CRC24Q_POLY
          }
        }
      }
      return crc and 0xFFFFFF
    }

    fun extractMessageType(frame: ByteArray): Int {
      if (frame.size < 5) return -1
      val b3 = frame[3].toInt() and 0xFF
      val b4 = frame[4].toInt() and 0xFF
      return (b3 shl 4) or (b4 ushr 4)
    }
  }

  data class ValidFrame(val msgType: Int, val rawFrame: ByteArray)

  private val buf = ArrayList<Byte>(4096)

  var validFrames: Long = 0L
    private set
  var filteredFrames: Long = 0L
    private set
  var crcErrors: Long = 0L
    private set

  fun reset() {
    buf.clear()
  }

  fun feed(chunk: ByteArray, offset: Int = 0, length: Int = chunk.size - offset): List<ValidFrame> {
    for (i in offset until offset + length) {
      buf.add(chunk[i])
    }
    val accepted = ArrayList<ValidFrame>(4)

    while (buf.size >= 6) {
      val idx = buf.indexOf(PREAMBLE.toByte())
      if (idx < 0) {
        buf.clear()
        break
      }
      if (idx > 0) {
        buf.subList(0, idx).clear()
      }
      if (buf.size < 6) break

      val b1 = buf[1].toInt() and 0xFF
      val b2 = buf[2].toInt() and 0xFF
      // Upper 6 bits of byte 1 must be 0 in RTCM 3.x header
      if ((b1 and 0xFC) != 0) {
        buf.removeAt(0)
        continue
      }
      val payloadLen = ((b1 and 0x03) shl 8) or b2
      val totalLen = 3 + payloadLen + 3
      if (buf.size < totalLen) break

      val candidate = ByteArray(totalLen)
      for (i in 0 until totalLen) candidate[i] = buf[i]

      val expectedCrc = ((candidate[totalLen - 3].toInt() and 0xFF) shl 16) or
        ((candidate[totalLen - 2].toInt() and 0xFF) shl 8) or
        (candidate[totalLen - 1].toInt() and 0xFF)
      val actualCrc = crc24q(candidate, 0, 3 + payloadLen)
      if (actualCrc != expectedCrc) {
        crcErrors++
        buf.removeAt(0)
        continue
      }

      buf.subList(0, totalLen).clear()
      validFrames++
      val msgType = extractMessageType(candidate)
      if (allowedMessageTypes.isEmpty() || msgType in allowedMessageTypes) {
        accepted.add(ValidFrame(msgType, candidate))
      } else {
        filteredFrames++
      }
    }
    return accepted
  }
}

package com.fic.ble.sdk

/**
 * High-throughput unframed BLE pass-through channel (`STREAM_RX` / `STREAM_TX`).
 * Used by domain adapters (e.g., `RTK-Rover-Mobile` NTRIP RTCM3 bridge) to stream raw
 * binary bytes without sharing the `CTRL_RX` RPC channel.
 */
interface FicStreamChannel {
  val isAvailable: Boolean
  fun maxChunkBytes(): Int
  suspend fun sendStreamBytes(bytes: ByteArray): Boolean
}

internal class BleFicStreamChannel(
  private val availabilityProvider: () -> Boolean,
  private val mtuProvider: () -> Int,
  private val writeChunk: suspend (ByteArray) -> Boolean
) : FicStreamChannel {

  override val isAvailable: Boolean
    get() = availabilityProvider()

  override fun maxChunkBytes(): Int {
    val attPayload = (mtuProvider() - 3).coerceAtLeast(20)
    return minOf(attPayload, FicpConstants.SAFE_WRITE_CHUNK_MAX)
  }

  override suspend fun sendStreamBytes(bytes: ByteArray): Boolean {
    if (!isAvailable || bytes.isEmpty()) return false
    val chunkMax = maxChunkBytes()
    var offset = 0
    while (offset < bytes.size) {
      val end = minOf(offset + chunkMax, bytes.size)
      val slice = if (offset == 0 && end == bytes.size) bytes else bytes.copyOfRange(offset, end)
      if (!writeChunk(slice)) return false
      offset = end
    }
    return true
  }
}

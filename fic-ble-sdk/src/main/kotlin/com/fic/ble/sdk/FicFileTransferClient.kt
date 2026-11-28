package com.fic.ble.sdk

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream

/**
 * Implements FICP `0x30..0x34` directory listing, chunked downloads, and atomic CRC32 uploads.
 */
class FicFileTransferClient internal constructor(
  private val client: FicBleClient
) {

  suspend fun listFiles(
    fs: String = "sd",
    path: String = "/",
    offset: Int = 0,
    limit: Int = 16
  ): Result<FicFileListPage> = runCatching {
    val req = JSONObject()
      .put("fs", fs)
      .put("path", path)
      .put("offset", offset)
      .put("limit", limit)
    val rspFrame = client.sendJsonAndAwaitRsp(
      reqMsgId = FicpConstants.MSG_FILE_LIST_REQ,
      expectedRspMsgId = FicpConstants.MSG_FILE_LIST_RSP,
      payload = req,
      timeoutMs = 6000L
    )
    val doc = JSONObject(rspFrame.payloadAsString())
    val entriesArr: JSONArray? = doc.optJSONArray("entries")
    val entries = ArrayList<FicFileEntry>(entriesArr?.length() ?: 0)
    if (entriesArr != null) {
      for (i in 0 until entriesArr.length()) {
        val obj = entriesArr.getJSONObject(i)
        entries.add(
          FicFileEntry(
            name = obj.optString("name"),
            size = obj.optLong("size", 0L),
            isDir = obj.optBoolean("is_dir", false)
          )
        )
      }
    }
    FicFileListPage(
      fs = doc.optString("fs", fs),
      path = doc.optString("path", path),
      hasMore = doc.optBoolean("has_more", false),
      entries = entries
    )
  }

  suspend fun downloadFile(
    fs: String = "sd",
    path: String,
    timeoutMs: Long = 20_000L
  ): Result<ByteArray> = runCatching {
    val openReq = JSONObject()
      .put("op", "read")
      .put("fs", fs)
      .put("path", path)
    val openAck = client.sendJsonCommand(FicpConstants.MSG_FILE_OPEN_REQ, openReq).getOrThrow()
    val openData = openAck.dataObject() ?: error("Missing file open metadata")
    val handle = openData.getInt("handle")
    val totalBytes = openData.getLong("total_bytes")

    val baos = ByteArrayOutputStream(totalBytes.toInt().coerceAtLeast(0))
    val done = CompletableDeferred<ByteArray>()
    val sub = client.registerFileChunkConsumer(handle) { chunk ->
      if (chunk.offset == baos.size().toLong()) {
        baos.write(chunk.data)
        if (baos.size().toLong() >= totalBytes) {
          done.complete(baos.toByteArray())
        }
      }
    }

    try {
      if (totalBytes == 0L) {
        done.complete(ByteArray(0))
      }
      val bytes = withTimeout(timeoutMs) { done.await() }
      val closeReq = JSONObject().put("handle", handle).put("abort", false)
      client.sendJsonCommand(FicpConstants.MSG_FILE_CLOSE_REQ, closeReq).getOrThrow()
      bytes
    } catch (t: Throwable) {
      runCatching {
        val abortReq = JSONObject().put("handle", handle).put("abort", true)
        client.sendJsonCommand(FicpConstants.MSG_FILE_CLOSE_REQ, abortReq).getOrThrow()
      }
      throw t
    } finally {
      sub.cancel()
    }
  }

  suspend fun uploadFile(
    fs: String = "sd",
    path: String,
    data: ByteArray
  ): Result<FicAck> = runCatching {
    val crc32 = FicFrameCodec.crc32(data)
    val openReq = JSONObject()
      .put("op", "write")
      .put("fs", fs)
      .put("path", path)
      .put("total_bytes", data.size)
      .put("crc32", crc32)
    val openAck = client.sendJsonCommand(FicpConstants.MSG_FILE_OPEN_REQ, openReq).getOrThrow()
    val openData = openAck.dataObject() ?: error("Missing file open metadata")
    val handle = openData.getInt("handle")
    val chunkMax = openData.optInt("chunk_max", FicpConstants.FILE_CHUNK_MAX_DATA)
      .coerceIn(32, FicpConstants.FILE_CHUNK_MAX_DATA)

    try {
      var offset = 0
      while (offset < data.size) {
        val len = minOf(chunkMax, data.size - offset)
        val chunkPayload = FicFrameCodec.packFileChunk(handle, offset.toLong(), data, offset, len)
        client.sendBinaryCommand(FicpConstants.MSG_FILE_CHUNK, chunkPayload, ackReq = true).getOrThrow()
        offset += len
      }
      val closeReq = JSONObject().put("handle", handle).put("abort", false)
      client.sendJsonCommand(FicpConstants.MSG_FILE_CLOSE_REQ, closeReq).getOrThrow()
    } catch (t: Throwable) {
      runCatching {
        val abortReq = JSONObject().put("handle", handle).put("abort", true)
        client.sendJsonCommand(FicpConstants.MSG_FILE_CLOSE_REQ, abortReq).getOrThrow()
      }
      throw t
    }
  }
}

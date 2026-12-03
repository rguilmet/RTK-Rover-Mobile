package com.fic.ble.sdk

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Build
import android.os.ParcelUuid
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Reusable BLE 5.0 FICP Central client for Field_Instrument_Core peripherals.
 * Manages scanning, serialized GATT writes/descriptors, MTU 517 negotiation, startup
 * HELLO -> CAPS -> SNAPSHOT_REQ -> RTC_SET handshake, 1 Hz heartbeats, and auto-reconnect.
 */
@SuppressLint("MissingPermission")
class FicBleClient(
  context: Context,
  private val clientName: String = "RTK-Rover-Mobile",
  private val clientVer: String = "0.1.0",
  private val targetNamePrefix: String = "RTK-Rover"
) {
  private val appContext = context.applicationContext
  private val btManager = appContext.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
  private val btAdapter: BluetoothAdapter? get() = btManager.adapter
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

  val stateStore = FicStateStore()
  val instrumentState: StateFlow<FicInstrumentState> = stateStore.state

  private val _connectionState = MutableStateFlow(FicConnectionState())
  val connectionState: StateFlow<FicConnectionState> = _connectionState.asStateFlow()

  private val _extFrames = MutableSharedFlow<FicFrame>(extraBufferCapacity = 64)
  val extFrames: SharedFlow<FicFrame> = _extFrames.asSharedFlow()

  private val _logs = MutableSharedFlow<FicLogEvent>(extraBufferCapacity = 64)
  val logs: SharedFlow<FicLogEvent> = _logs.asSharedFlow()

  val streamChannel: FicStreamChannel = BleFicStreamChannel(
    availabilityProvider = {
      _connectionState.value.phase == FicConnectionPhase.CONNECTED && chStreamRx != null
    },
    mtuProvider = { _connectionState.value.mtu },
    writeChunk = { chunk ->
      val gatt = activeGatt
      val ch = chStreamRx
      if (gatt == null || ch == null) {
        false
      } else {
        val ok = writeCharSerialized(gatt, ch, chunk, BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE)
        if (ok) {
          updateConnState { copy(streamBytesTx = streamBytesTx + chunk.size) }
        }
        ok
      }
    }
  )

  val fileTransferClient: FicFileTransferClient = FicFileTransferClient(this)

  private val parser = FicStreamParser()
  private val parserLock = Any()
  private val gattOpMutex = Mutex()
  private val nextSeq = AtomicInteger(1)

  private var pendingMtu: CompletableDeferred<Int>? = null
  private var pendingServices: CompletableDeferred<Boolean>? = null
  private var pendingCharWrite: CompletableDeferred<Int>? = null
  private var pendingDescWrite: CompletableDeferred<Int>? = null

  private val pendingAckWaiters = ConcurrentHashMap<Int, CompletableDeferred<Result<FicAck>>>()
  private val pendingRspWaiters = ConcurrentHashMap<Int, CompletableDeferred<FicFrame>>()
  private val fileChunkConsumers = ConcurrentHashMap<Int, (FicFrameCodec.FileChunkSlice) -> Unit>()

  @Volatile private var activeGatt: BluetoothGatt? = null
  @Volatile private var chCtrlRx: BluetoothGattCharacteristic? = null
  @Volatile private var chCtrlTx: BluetoothGattCharacteristic? = null
  @Volatile private var chStreamRx: BluetoothGattCharacteristic? = null
  @Volatile private var ctrlRxWriteType: Int = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
  @Volatile private var userWantsConnection: Boolean = false
  @Volatile private var lastDeviceAddress: String? = null
  @Volatile private var lastDeviceName: String? = null

  private var activeScanCallback: ScanCallback? = null
  private var connectionJob: Job? = null
  private var heartbeatJob: Job? = null

  fun connect(preferredAddress: String? = null) {
    val adapter = btAdapter
    if (adapter == null || !adapter.isEnabled) {
      log("BLE", "Bluetooth adapter unavailable or disabled")
      updateConnState {
        copy(
          phase = FicConnectionPhase.DISCONNECTED,
          statusMessage = "Bluetooth is turned off"
        )
      }
      return
    }
    userWantsConnection = true
    if (preferredAddress != null) {
      lastDeviceAddress = preferredAddress
    }
    connectionJob?.cancel()
    connectionJob = scope.launch {
      runConnectionLoop(preferredAddress)
    }
  }

  fun disconnect() {
    userWantsConnection = false
    connectionJob?.cancel()
    connectionJob = null
    stopHeartbeat()
    stopBleScan()
    failAllPendingWaiters(IllegalStateException("Disconnected by user"))
    closeActiveGatt()
    stateStore.reset()
    updateConnState {
      FicConnectionState(
        phase = FicConnectionPhase.DISCONNECTED,
        statusMessage = "Disconnected"
      )
    }
    log("BLE", "Disconnected cleanly")
  }

  fun release() {
    disconnect()
  }

  suspend fun sendJsonCommand(
    msgId: Int,
    payload: JSONObject? = null,
    ackReq: Boolean = true,
    timeoutMs: Long = 5000L
  ): Result<FicAck> {
    val bytes = payload?.toString()?.toByteArray(Charsets.UTF_8) ?: ByteArray(0)
    val flags = FicpConstants.FLAG_IS_JSON or (if (ackReq) FicpConstants.FLAG_ACK_REQ else 0)
    return sendFrameInternal(msgId, flags, bytes, awaitAck = ackReq, timeoutMs = timeoutMs)
  }

  suspend fun sendBinaryCommand(
    msgId: Int,
    payload: ByteArray = ByteArray(0),
    ackReq: Boolean = true,
    timeoutMs: Long = 5000L
  ): Result<FicAck> {
    val flags = if (ackReq) FicpConstants.FLAG_ACK_REQ else 0
    return sendFrameInternal(msgId, flags, payload, awaitAck = ackReq, timeoutMs = timeoutMs)
  }

  suspend fun sendConfigUpdate(
    settingsPatch: JSONObject,
    persist: Boolean = true
  ): Result<FicAck> {
    val req = JSONObject()
      .put("base_rev", stateStore.state.value.stateRev)
      .put("persist", persist)
      .put("settings", settingsPatch)
    val res = sendJsonCommand(FicpConstants.MSG_CONFIG_UPDATE, req)
    res.onSuccess { ack -> stateStore.applyAck(ack) }
    res.onFailure { err ->
      if (err is FicNackException && err.nack.errCode == FicpErrCode.REV_CONFLICT) {
        scope.launch { requestSnapshot() }
      }
    }
    return res
  }

  suspend fun setControlMode(
    mode: FicControlMode,
    backlightPct: Int = if (mode == FicControlMode.SLAVE_DIMMED) 15 else 85,
    localAudio: FicLocalAudioMode = if (mode == FicControlMode.SLAVE_DIMMED) FicLocalAudioMode.MUTED else FicLocalAudioMode.ACTIVE,
    watchdogMs: Int = 5000
  ): Result<FicAck> {
    val req = JSONObject()
      .put("mode", mode.wireValue)
      .put("backlight_pct", backlightPct)
      .put("local_audio", localAudio.wireValue)
      .put("watchdog_ms", watchdogMs)
    return sendJsonCommand(FicpConstants.MSG_CONTROL_MODE_SET, req)
  }

  suspend fun requestHealth(): Result<FicHealth> = runCatching {
    val rsp = sendAndAwaitRsp(
      reqMsgId = FicpConstants.MSG_SYS_HEALTH_REQ,
      flags = FicpConstants.FLAG_ACK_REQ,
      payload = ByteArray(0),
      expectedRspMsgId = FicpConstants.MSG_SYS_HEALTH_RSP,
      timeoutMs = 5000L
    )
    stateStore.applyHealth(rsp.payloadAsString())
  }

  suspend fun requestSnapshot(section: String = "all"): Result<FicInstrumentState> = runCatching {
    if (section == "all") {
      fetchSnapshotSection("settings")
      fetchSnapshotSection("runtime")
    } else {
      fetchSnapshotSection(section)
    }
  }

  private suspend fun fetchSnapshotSection(section: String): FicInstrumentState {
    val req = JSONObject().put("section", section)
    val rsp = sendJsonAndAwaitRsp(
      reqMsgId = FicpConstants.MSG_STATE_SNAPSHOT_REQ,
      expectedRspMsgId = FicpConstants.MSG_STATE_SNAPSHOT_RSP,
      payload = req,
      timeoutMs = 6000L
    )
    return stateStore.applySnapshot(rsp.payloadAsString())
  }

  suspend fun syncRtc(utcMs: Long = System.currentTimeMillis()): Result<FicAck> {
    val buf = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(utcMs).array()
    return sendBinaryCommand(FicpConstants.MSG_SYS_RTC_SET, buf, ackReq = true)
  }

  suspend fun requestScreenshot(): Result<FicAck> =
    sendBinaryCommand(FicpConstants.MSG_SYS_SCREENSHOT_REQ, ByteArray(0), ackReq = true, timeoutMs = 8000L)

  internal suspend fun sendJsonAndAwaitRsp(
    reqMsgId: Int,
    expectedRspMsgId: Int,
    payload: JSONObject,
    timeoutMs: Long = 5000L
  ): FicFrame {
    val bytes = payload.toString().toByteArray(Charsets.UTF_8)
    return sendAndAwaitRsp(reqMsgId, FicpConstants.FLAG_IS_JSON or FicpConstants.FLAG_ACK_REQ, bytes, expectedRspMsgId, timeoutMs)
  }

  internal fun registerFileChunkConsumer(
    handle: Int,
    onChunk: (FicFrameCodec.FileChunkSlice) -> Unit
  ): Job {
    fileChunkConsumers[handle] = onChunk
    return Job().apply {
      invokeOnCompletion { fileChunkConsumers.remove(handle) }
    }
  }

  private suspend fun sendAndAwaitRsp(
    reqMsgId: Int,
    flags: Int,
    payload: ByteArray,
    expectedRspMsgId: Int,
    timeoutMs: Long
  ): FicFrame {
    val rspDeferred = CompletableDeferred<FicFrame>()
    pendingRspWaiters[expectedRspMsgId] = rspDeferred
    try {
      val ackRes = sendFrameInternal(reqMsgId, flags, payload, awaitAck = false, timeoutMs = timeoutMs)
      ackRes.getOrThrow()
      return withTimeout(timeoutMs) { rspDeferred.await() }
    } finally {
      pendingRspWaiters.remove(expectedRspMsgId, rspDeferred)
    }
  }

  private suspend fun sendFrameInternal(
    msgId: Int,
    flags: Int,
    payload: ByteArray,
    awaitAck: Boolean,
    timeoutMs: Long
  ): Result<FicAck> {
    val gatt = activeGatt ?: return Result.failure(IllegalStateException("Not connected"))
    val ch = chCtrlRx ?: return Result.failure(IllegalStateException("CTRL_RX missing"))

    val seq = nextSeq.getAndUpdate { cur ->
      val nxt = (cur + 1) and 0xFFFF
      if (nxt == 0) 1 else nxt
    }
    val frameBytes = FicFrameCodec.encodeFrame(msgId, flags, seq, payload)
    val waiter = if (awaitAck) CompletableDeferred<Result<FicAck>>() else null
    if (waiter != null) {
      pendingAckWaiters[seq] = waiter
    }

    val chunkMax = minOf((_connectionState.value.mtu - 3).coerceAtLeast(20), FicpConstants.SAFE_WRITE_CHUNK_MAX)
    var off = 0
    while (off < frameBytes.size) {
      val end = minOf(off + chunkMax, frameBytes.size)
      val slice = if (off == 0 && end == frameBytes.size) frameBytes else frameBytes.copyOfRange(off, end)
      val ok = writeCharSerialized(gatt, ch, slice, ctrlRxWriteType)
      if (!ok) {
        pendingAckWaiters.remove(seq)
        return Result.failure(IllegalStateException("BLE GATT write failed on CTRL_RX"))
      }
      off = end
    }
    updateConnState { copy(framesTx = framesTx + 1) }

    if (waiter == null) {
      return Result.success(FicAck(seq, stateStore.state.value.stateRev, "{}"))
    }
    return try {
      withTimeout(timeoutMs) { waiter.await() }
    } catch (t: Throwable) {
      pendingAckWaiters.remove(seq)
      Result.failure(t)
    }
  }

  private suspend fun runConnectionLoop(preferredAddress: String?) {
    var reconnectAttempts = 0
    while (scope.isActive && userWantsConnection) {
      try {
        val targetDevice = resolveOrScanDevice(preferredAddress ?: lastDeviceAddress)
        if (targetDevice == null) {
          reconnectAttempts++
          updateConnState {
            copy(
              phase = if (lastDeviceAddress != null) FicConnectionPhase.RECONNECTING else FicConnectionPhase.SCANNING,
              statusMessage = "Waiting for '$targetNamePrefix'..."
            )
          }
          delay(500L)
          continue
        }

        lastDeviceAddress = targetDevice.address
        lastDeviceName = targetDevice.name ?: targetNamePrefix
        connectAndRunSession(targetDevice)
        reconnectAttempts = 0
      } catch (t: Throwable) {
        if (!userWantsConnection) break
        log("BLE", "Session ended: ${t.message ?: t::class.simpleName}")
      }

      if (!userWantsConnection) break
      reconnectAttempts++
      val backoffMs = when (reconnectAttempts) {
        1 -> 500L
        2 -> 1000L
        else -> 1400L
      }
      updateConnState {
        copy(
          phase = FicConnectionPhase.RECONNECTING,
          statusMessage = "Reconnecting in ${backoffMs}ms..."
        )
      }
      delay(backoffMs)
    }
  }

  private suspend fun resolveOrScanDevice(knownAddress: String?): BluetoothDevice? {
    val adapter = btAdapter ?: return null
    if (!adapter.isEnabled) return null

    if (knownAddress != null) {
      // Quick passive scan first, fallback to direct MAC connect if cached
      scanForFicDevice(timeoutMs = 1500L, targetAddress = knownAddress)?.let { return it }
      return runCatching { adapter.getRemoteDevice(knownAddress) }.getOrNull()
    }
    return scanForFicDevice(timeoutMs = 8000L, targetAddress = null)
  }

  private suspend fun scanForFicDevice(timeoutMs: Long, targetAddress: String?): BluetoothDevice? {
    val scanner: BluetoothLeScanner = btAdapter?.bluetoothLeScanner ?: return null
    updateConnState {
      copy(
        phase = FicConnectionPhase.SCANNING,
        statusMessage = "Scanning for $targetNamePrefix..."
      )
    }
    val found = CompletableDeferred<BluetoothDevice?>()
    val callback = object : ScanCallback() {
      override fun onScanResult(callbackType: Int, result: ScanResult) {
        val dev = result.device ?: return
        val name = result.scanRecord?.deviceName ?: dev.name
        val matchesUuid = result.scanRecord?.serviceUuids?.contains(ParcelUuid(FicpConstants.SERVICE_UUID)) == true
        val matchesName = name != null && name.startsWith(targetNamePrefix)
        val matchesAddr = targetAddress != null && dev.address.equals(targetAddress, ignoreCase = true)
        if (matchesAddr || matchesUuid || matchesName) {
          if (!found.isCompleted) {
            log("BLE", "Found '${name ?: "unknown"}' (${dev.address}, RSSI=${result.rssi})")
            updateConnState { copy(rssi = result.rssi) }
            found.complete(dev)
          }
        }
      }

      override fun onScanFailed(errorCode: Int) {
        if (!found.isCompleted) {
          log("BLE", "Scan failed code=$errorCode")
          found.complete(null)
        }
      }
    }
    activeScanCallback = callback
    val filters = if (targetAddress != null) {
      listOf(ScanFilter.Builder().setDeviceAddress(targetAddress).build())
    } else {
      emptyList()
    }
    val settings = ScanSettings.Builder()
      .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
      .build()
    scanner.startScan(filters, settings, callback)
    return try {
      withTimeout(timeoutMs) { found.await() }
    } catch (_: Throwable) {
      null
    } finally {
      stopBleScan()
    }
  }

  private fun stopBleScan() {
    val cb = activeScanCallback ?: return
    activeScanCallback = null
    runCatching { btAdapter?.bluetoothLeScanner?.stopScan(cb) }
  }

  private suspend fun connectAndRunSession(device: BluetoothDevice) {
    synchronized(parserLock) { parser.reset() }
    chCtrlRx = null
    chCtrlTx = null
    chStreamRx = null

    val connectedDeferred = CompletableDeferred<Boolean>()
    val disconnectedDeferred = CompletableDeferred<Int>()

    updateConnState {
      copy(
        phase = FicConnectionPhase.CONNECTING,
        deviceName = device.name ?: lastDeviceName ?: targetNamePrefix,
        deviceAddress = device.address,
        statusMessage = "Connecting to ${device.name ?: device.address}..."
      )
    }

    val callback = object : BluetoothGattCallback() {
      override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
        if (status == BluetoothGatt.GATT_SUCCESS && newState == BluetoothProfile.STATE_CONNECTED) {
          log("BLE", "GATT connected (status=0)")
          if (!connectedDeferred.isCompleted) connectedDeferred.complete(true)
        } else if (newState == BluetoothProfile.STATE_DISCONNECTED || status != BluetoothGatt.GATT_SUCCESS) {
          log("BLE", "GATT disconnected status=$status newState=$newState")
          if (!connectedDeferred.isCompleted) connectedDeferred.complete(false)
          if (!disconnectedDeferred.isCompleted) disconnectedDeferred.complete(status)
        }
      }

      override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
        log("BLE", "Negotiated MTU=$mtu (status=$status)")
        updateConnState { copy(mtu = mtu) }
        pendingMtu?.complete(mtu)
      }

      override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
        pendingServices?.complete(status == BluetoothGatt.GATT_SUCCESS)
      }

      override fun onCharacteristicWrite(
        gatt: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic,
        status: Int
      ) {
        pendingCharWrite?.complete(status)
      }

      override fun onDescriptorWrite(
        gatt: BluetoothGatt,
        descriptor: BluetoothGattDescriptor,
        status: Int
      ) {
        pendingDescWrite?.complete(status)
      }

      @Deprecated("Deprecated in Android 13")
      @Suppress("DEPRECATION")
      override fun onCharacteristicChanged(
        gatt: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic
      ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
          val bytes = characteristic.value ?: return
          handleIncomingCharacteristic(characteristic.uuid.toString(), bytes)
        }
      }

      override fun onCharacteristicChanged(
        gatt: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic,
        value: ByteArray
      ) {
        handleIncomingCharacteristic(characteristic.uuid.toString(), value)
      }
    }

    val gatt = device.connectGatt(appContext, false, callback, BluetoothDevice.TRANSPORT_LE)
    activeGatt = gatt
    try {
      val linked = withTimeout(10_000L) { connectedDeferred.await() }
      if (!linked) error("GATT connect failed")

      updateConnState {
        copy(
          phase = FicConnectionPhase.HANDSHAKING,
          statusMessage = "Negotiating MTU & services..."
        )
      }

      // Request high connection priority & MTU 517
      runCatching { gatt.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH) }
      val mtuDef = CompletableDeferred<Int>()
      pendingMtu = mtuDef
      if (gatt.requestMtu(FicpConstants.ATT_MTU_PREFERRED)) {
        runCatching { withTimeout(3000L) { mtuDef.await() } }
      }
      pendingMtu = null
      delay(150L)

      val svcDef = CompletableDeferred<Boolean>()
      pendingServices = svcDef
      if (!gatt.discoverServices() || !withTimeout(6000L) { svcDef.await() }) {
        error("GATT service discovery failed")
      }
      pendingServices = null

      val ficService = gatt.getService(FicpConstants.SERVICE_UUID)
        ?: error("FICP service ${FicpConstants.SERVICE_UUID} not found")
      val rxChar = ficService.getCharacteristic(FicpConstants.CTRL_RX_UUID)
        ?: error("CTRL_RX missing")
      val txChar = ficService.getCharacteristic(FicpConstants.CTRL_TX_UUID)
        ?: error("CTRL_TX missing")
      val streamRxChar = ficService.getCharacteristic(FicpConstants.STREAM_RX_UUID)

      chCtrlRx = rxChar
      chCtrlTx = txChar
      chStreamRx = streamRxChar
      ctrlRxWriteType = if ((rxChar.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0) {
        BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
      } else {
        BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
      }

      if (!enableNotifications(gatt, txChar)) {
        error("Failed to subscribe to CTRL_TX")
      }
      delay(250L)

      // FICP Handshake: HELLO -> CAPS -> SNAPSHOT_REQ -> RTC_SET
      val helloJson = JSONObject()
        .put("client_name", clientName)
        .put("client_ver", clientVer)
        .put("ficp_ver", FicpConstants.FICP_VERSION_STR)
        .put("utc_ms", System.currentTimeMillis())

      val capsFrame = sendJsonAndAwaitRsp(
        reqMsgId = FicpConstants.MSG_SYS_HELLO,
        expectedRspMsgId = FicpConstants.MSG_SYS_CAPS,
        payload = helloJson,
        timeoutMs = 5000L
      )
      val caps = stateStore.applyCaps(capsFrame.payloadAsString())
      log("FICP", "CAPS fw=${caps.fwVer} core=${caps.coreVer} rev=${caps.stateRev}")

      val snapshot = requestSnapshot("all").getOrThrow()
      log("FICP", "Snapshot rev=${snapshot.stateRev} mode=${snapshot.controlMode.wireValue}")

      syncRtc(System.currentTimeMillis()).onFailure {
        log("FICP", "RTC sync warning: ${it.message}")
      }

      updateConnState {
        copy(
          phase = FicConnectionPhase.CONNECTED,
          hasStreamRx = streamRxChar != null,
          statusMessage = "Connected (${caps.fwVer}, rev ${snapshot.stateRev})"
        )
      }

      startHeartbeatLoop()
      disconnectedDeferred.await()
    } finally {
      stopHeartbeat()
      failAllPendingWaiters(IllegalStateException("BLE link lost"))
      closeActiveGatt()
    }
  }

  private suspend fun enableNotifications(gatt: BluetoothGatt, ch: BluetoothGattCharacteristic): Boolean {
    if (!gatt.setCharacteristicNotification(ch, true)) return false
    val cccd = ch.getDescriptor(FicpConstants.CCCD_UUID) ?: return true
    return gattOpMutex.withLock {
      val def = CompletableDeferred<Int>()
      pendingDescWrite = def
      val initiated = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        gatt.writeDescriptor(cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) == BluetoothGatt.GATT_SUCCESS
      } else {
        @Suppress("DEPRECATION")
        run {
          cccd.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
          gatt.writeDescriptor(cccd)
        }
      }
      if (!initiated) {
        pendingDescWrite = null
        return@withLock false
      }
      val status = runCatching { withTimeout(4000L) { def.await() } }.getOrDefault(-1)
      pendingDescWrite = null
      status == BluetoothGatt.GATT_SUCCESS
    }
  }

  private suspend fun writeCharSerialized(
    gatt: BluetoothGatt,
    ch: BluetoothGattCharacteristic,
    data: ByteArray,
    writeType: Int
  ): Boolean = gattOpMutex.withLock {
    val def = CompletableDeferred<Int>()
    pendingCharWrite = def
    val initiated = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      gatt.writeCharacteristic(ch, data, writeType) == BluetoothGatt.GATT_SUCCESS
    } else {
      @Suppress("DEPRECATION")
      run {
        ch.writeType = writeType
        ch.value = data
        gatt.writeCharacteristic(ch)
      }
    }
    if (!initiated) {
      pendingCharWrite = null
      return@withLock false
    }
    val status = runCatching { withTimeout(3000L) { def.await() } }.getOrDefault(-1)
    pendingCharWrite = null
    status == BluetoothGatt.GATT_SUCCESS
  }

  private fun handleIncomingCharacteristic(uuidStr: String, bytes: ByteArray) {
    if (!uuidStr.equals(FicpConstants.CTRL_TX_UUID.toString(), ignoreCase = true)) return
    val frames: List<FicFrame>
    val crcErrs: Long
    val rxCount: Long
    synchronized(parserLock) {
      frames = parser.feed(bytes)
      crcErrs = parser.crcErrors
      rxCount = parser.framesOk
    }
    updateConnState { copy(framesRx = rxCount, crcErrors = crcErrs) }
    for (frame in frames) {
      dispatchIncomingFrame(frame)
    }
  }

  private fun dispatchIncomingFrame(frame: FicFrame) {
    if (frame.msgId >= FicpConstants.MSG_EXT_BASE) {
      _extFrames.tryEmit(frame)
      return
    }
    pendingRspWaiters.remove(frame.msgId)?.complete(frame)

    when (frame.msgId) {
      FicpConstants.MSG_SYS_ACK -> {
        runCatching {
          val doc = JSONObject(frame.payloadAsString())
          val ackSeq = doc.optInt("ack_seq", 0)
          val rev = doc.optLong("state_rev", stateStore.state.value.stateRev)
          val dataObj = doc.optJSONObject("data")?.toString()
          val ack = FicAck(ackSeq, rev, frame.payloadAsString(), dataObj)
          stateStore.applyAck(ack)
          pendingAckWaiters.remove(ackSeq)?.complete(Result.success(ack))
        }
      }
      FicpConstants.MSG_SYS_NACK -> {
        runCatching {
          val doc = JSONObject(frame.payloadAsString())
          val ackSeq = doc.optInt("ack_seq", 0)
          val nack = FicNack(
            ackSeq = ackSeq,
            errCode = FicpErrCode.fromCode(doc.optInt("err_code", 3)),
            reason = doc.optString("reason", "Rejected"),
            stateRev = doc.optLong("state_rev", stateStore.state.value.stateRev)
          )
          pendingAckWaiters.remove(ackSeq)?.complete(Result.failure(FicNackException(nack)))
        }
      }
      FicpConstants.MSG_STATE_EVENT -> {
        runCatching {
          val raw = frame.payloadAsString()
          val needsResync = stateStore.applyStateEvent(raw)
          log("FICP", "StateEvent rev=${stateStore.state.value.stateRev}")
          if (needsResync) {
            scope.launch { requestSnapshot("all") }
          }
        }
      }
      FicpConstants.MSG_CONTROL_MODE_EVENT -> {
        runCatching {
          stateStore.applyControlModeEvent(frame.payloadAsString())
          log("FICP", "ControlMode -> ${stateStore.state.value.controlMode.wireValue}")
        }
      }
      FicpConstants.MSG_FILE_CHUNK -> {
        FicFrameCodec.unpackFileChunk(frame.payload)?.let { slice ->
          fileChunkConsumers[slice.handle]?.invoke(slice)
        }
      }
      else -> Unit
    }
  }

  private fun startHeartbeatLoop() {
    stopHeartbeat()
    heartbeatJob = scope.launch {
      while (isActive && _connectionState.value.phase == FicConnectionPhase.CONNECTED) {
        val st = stateStore.state.value
        val hb = FicFrameCodec.packHeartbeat(
          uptimeMs = System.currentTimeMillis() and 0xFFFFFFFFL,
          stateRev = st.stateRev,
          controlMode = st.controlMode
        )
        sendBinaryCommand(FicpConstants.MSG_SYS_HEARTBEAT, hb, ackReq = false)
        delay(FicpConstants.HEARTBEAT_INTERVAL_MS)
      }
    }
  }

  private fun stopHeartbeat() {
    heartbeatJob?.cancel()
    heartbeatJob = null
  }

  private fun closeActiveGatt() {
    val gatt = activeGatt
    activeGatt = null
    chCtrlRx = null
    chCtrlTx = null
    chStreamRx = null
    if (gatt != null) {
      runCatching { gatt.disconnect() }
      runCatching { gatt.close() }
    }
  }

  private fun failAllPendingWaiters(cause: Throwable) {
    pendingMtu?.cancel()
    pendingServices?.cancel()
    pendingCharWrite?.cancel()
    pendingDescWrite?.cancel()
    pendingMtu = null
    pendingServices = null
    pendingCharWrite = null
    pendingDescWrite = null
    for ((_, w) in pendingAckWaiters) w.complete(Result.failure(cause))
    pendingAckWaiters.clear()
    for ((_, w) in pendingRspWaiters) w.completeExceptionally(cause)
    pendingRspWaiters.clear()
  }

  private inline fun updateConnState(transform: FicConnectionState.() -> FicConnectionState) {
    _connectionState.value = _connectionState.value.transform()
  }

  private fun log(tag: String, msg: String) {
    _logs.tryEmit(FicLogEvent(System.currentTimeMillis(), tag, msg))
  }
}

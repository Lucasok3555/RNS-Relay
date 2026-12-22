package com.example.core.transport

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.BluetoothLeAdvertiser
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.ParcelUuid
import androidx.core.content.ContextCompat
import com.example.core.protocol.BleFraming
import com.example.core.protocol.BleIdentityUtil
import com.example.core.protocol.BleReassembler
import com.example.data.model.BleConfig
import com.example.data.model.LinkStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Dual-role Bluetooth LE transport compatible with Columba / ble-reticulum protocol.
 *
 * Implements:
 * - Peripheral GATT Server advertising the Reticulum BLE Service UUID
 * - Characteristics: RX (Write/WriteWithoutResponse), TX (Notify), Identity (16-byte Read handshake)
 * - Low-Power Central Scanner connecting to nearby Columba / ble-reticulum nodes
 * - MTU negotiation and compact fragment/reassembly layer
 * - Strict battery preservation (duty-cycled SCAN_MODE_LOW_POWER + ADVERTISE_MODE_LOW_POWER)
 */
class BleColumbaTransport(
    private val context: Context,
    private val scope: CoroutineScope,
    private val identityBytes: ByteArray,
    private val configProvider: () -> BleConfig,
    private val lowPowerMode: () -> Boolean,
    private val onPacketReceived: (sinkId: String, packet: ByteArray) -> Unit,
    private val onStateChanged: (status: LinkStatus, detail: String, peers: Int, mtu: Int) -> Unit,
    private val onLog: (String, Boolean) -> Unit
) {
    val sinkId: String = "ble_columba"

    private val bluetoothManager =
        context.applicationContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val adapter: BluetoothAdapter? get() = bluetoothManager?.adapter

    private var gattServer: BluetoothGattServer? = null
    private var advertiser: BluetoothLeAdvertiser? = null
    private var scanner: BluetoothLeScanner? = null
    private var txCharacteristic: BluetoothGattCharacteristic? = null
    private var scanCycleJob: Job? = null

    private val peripheralSubscribers = ConcurrentHashMap<String, BluetoothDevice>()
    private val peripheralMtus = ConcurrentHashMap<String, Int>()
    private val peripheralReassemblers = ConcurrentHashMap<String, BleReassembler>()

    private val centralGatts = ConcurrentHashMap<String, BluetoothGatt>()
    private val centralRxChars = ConcurrentHashMap<String, BluetoothGattCharacteristic>()
    private val centralMtus = ConcurrentHashMap<String, Int>()
    private val centralReassemblers = ConcurrentHashMap<String, BleReassembler>()
    private val connectingAddresses = ConcurrentHashMap.newKeySet<String>()

    @Volatile
    private var isAdvertising = false

    @Volatile
    private var isScanning = false

    @Volatile
    private var active = false

    fun hasBlePermissions(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_SCAN) ==
                PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) ==
                PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_ADVERTISE) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
        }
    }

    @SuppressLint("MissingPermission")
    fun start() {
        if (active) return
        val btAdapter = adapter
        if (btAdapter == null || !context.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE)) {
            onStateChanged(LinkStatus.ERROR, "Bluetooth LE indisponível", 0, BleFraming.MIN_MTU)
            return
        }
        if (!hasBlePermissions()) {
            onStateChanged(LinkStatus.WAITING_NETWORK, "Permissão Bluetooth pendente", 0, BleFraming.MIN_MTU)
            return
        }
        if (!btAdapter.isEnabled) {
            onStateChanged(LinkStatus.ERROR, "Bluetooth desligado", 0, BleFraming.MIN_MTU)
            return
        }

        active = true
        val config = configProvider()
        val serviceUuid = parseUuidOrDefault(config.serviceUuid, BleConfig.DEFAULT_SERVICE_UUID)
        val rxUuid = parseUuidOrDefault(config.rxCharUuid, BleConfig.DEFAULT_RX_CHAR_UUID)
        val txUuid = parseUuidOrDefault(config.txCharUuid, BleConfig.DEFAULT_TX_CHAR_UUID)
        val idUuid = parseUuidOrDefault(config.identityCharUuid, BleConfig.DEFAULT_IDENTITY_CHAR_UUID)

        startGattServer(serviceUuid, rxUuid, txUuid, idUuid)
        startAdvertising(serviceUuid)
        startDutyCycledScanning(serviceUuid)
        emitState()
    }

    @SuppressLint("MissingPermission")
    fun stop() {
        active = false
        scanCycleJob?.cancel()
        scanCycleJob = null
        stopScanning()
        stopAdvertising()

        for (gatt in centralGatts.values) {
            try {
                gatt.disconnect()
                gatt.close()
            } catch (_: Exception) {
            }
        }
        centralGatts.clear()
        centralRxChars.clear()
        centralMtus.clear()
        centralReassemblers.clear()
        connectingAddresses.clear()

        peripheralSubscribers.clear()
        peripheralMtus.clear()
        peripheralReassemblers.clear()

        try {
            gattServer?.close()
        } catch (_: Exception) {
        }
        gattServer = null
        txCharacteristic = null
        onStateChanged(LinkStatus.DISABLED, "Desativada", 0, BleFraming.MIN_MTU)
    }

    @SuppressLint("MissingPermission")
    fun sendPacket(packet: ByteArray) {
        if (!active || !hasBlePermissions()) return
        val server = gattServer
        val txChar = txCharacteristic

        // Notify all subscribed Columba / ble-reticulum centrals
        if (server != null && txChar != null && peripheralSubscribers.isNotEmpty()) {
            for ((addr, device) in peripheralSubscribers) {
                val mtu = peripheralMtus[addr] ?: BleFraming.MIN_MTU
                val fragments = BleFraming.fragment(packet, mtu)
                for (fragment in fragments) {
                    try {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            server.notifyCharacteristicChanged(device, txChar, false, fragment)
                        } else {
                            @Suppress("DEPRECATION")
                            txChar.value = fragment
                            @Suppress("DEPRECATION")
                            server.notifyCharacteristicChanged(device, txChar, false)
                        }
                    } catch (_: Exception) {
                        break
                    }
                }
            }
        }

        // Write to all connected Columba / ble-reticulum peripherals
        for ((addr, gatt) in centralGatts) {
            val rxChar = centralRxChars[addr] ?: continue
            val mtu = centralMtus[addr] ?: BleFraming.MIN_MTU
            val fragments = BleFraming.fragment(packet, mtu)
            for (fragment in fragments) {
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        gatt.writeCharacteristic(
                            rxChar,
                            fragment,
                            BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
                        )
                    } else {
                        @Suppress("DEPRECATION")
                        rxChar.value = fragment
                        rxChar.writeType = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
                        @Suppress("DEPRECATION")
                        gatt.writeCharacteristic(rxChar)
                    }
                } catch (_: Exception) {
                    break
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun startGattServer(serviceUuid: UUID, rxUuid: UUID, txUuid: UUID, idUuid: UUID) {
        try {
            val server = bluetoothManager?.openGattServer(context, gattServerCallback) ?: return
            gattServer = server

            val service = BluetoothGattService(serviceUuid, BluetoothGattService.SERVICE_TYPE_PRIMARY)

            val rxChar = BluetoothGattCharacteristic(
                rxUuid,
                BluetoothGattCharacteristic.PROPERTY_WRITE or
                    BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE,
                BluetoothGattCharacteristic.PERMISSION_WRITE
            )

            val txChar = BluetoothGattCharacteristic(
                txUuid,
                BluetoothGattCharacteristic.PROPERTY_NOTIFY or BluetoothGattCharacteristic.PROPERTY_READ,
                BluetoothGattCharacteristic.PERMISSION_READ
            )
            txChar.addDescriptor(
                BluetoothGattDescriptor(
                    UUID.fromString(BleConfig.CCCD_UUID),
                    BluetoothGattDescriptor.PERMISSION_READ or BluetoothGattDescriptor.PERMISSION_WRITE
                )
            )
            txCharacteristic = txChar

            val idChar = BluetoothGattCharacteristic(
                idUuid,
                BluetoothGattCharacteristic.PROPERTY_READ,
                BluetoothGattCharacteristic.PERMISSION_READ
            )

            service.addCharacteristic(rxChar)
            service.addCharacteristic(txChar)
            service.addCharacteristic(idChar)
            server.addService(service)
            onLog("GATT Server Columba iniciado (${BleIdentityUtil.toShortHex(identityBytes)})", false)
        } catch (e: Exception) {
            onLog("Erro GATT Server BLE: ${e.message}", true)
        }
    }

    @SuppressLint("MissingPermission")
    private fun startAdvertising(serviceUuid: UUID) {
        try {
            advertiser = adapter?.bluetoothLeAdvertiser
            val adv = advertiser ?: return
            val settings = AdvertiseSettings.Builder()
                .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_POWER)
                .setTxPowerLevel(
                    if (lowPowerMode()) AdvertiseSettings.ADVERTISE_TX_POWER_LOW
                    else AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM
                )
                .setConnectable(true)
                .build()
            val data = AdvertiseData.Builder()
                .setIncludeDeviceName(false)
                .addServiceUuid(ParcelUuid(serviceUuid))
                .build()
            adv.startAdvertising(settings, data, advertiseCallback)
        } catch (e: Exception) {
            onLog("BLE Advertise falhou: ${e.message}", true)
        }
    }

    @SuppressLint("MissingPermission")
    private fun stopAdvertising() {
        try {
            if (isAdvertising) {
                advertiser?.stopAdvertising(advertiseCallback)
            }
        } catch (_: Exception) {
        } finally {
            isAdvertising = false
        }
    }

    private fun startDutyCycledScanning(serviceUuid: UUID) {
        scanCycleJob?.cancel()
        scanCycleJob = scope.launch(Dispatchers.IO) {
            while (isActive && active) {
                if (adapter?.isEnabled == true && centralGatts.size < MAX_CENTRAL_PEERS) {
                    startScanWindow(serviceUuid)
                    val scanDuration = if (lowPowerMode()) 6_000L else 10_000L
                    delay(scanDuration)
                    stopScanning()
                }
                val pauseDuration = if (lowPowerMode()) 28_000L else 12_000L
                delay(pauseDuration)
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun startScanWindow(serviceUuid: UUID) {
        try {
            scanner = adapter?.bluetoothLeScanner
            val sc = scanner ?: return
            val filter = ScanFilter.Builder()
                .setServiceUuid(ParcelUuid(serviceUuid))
                .build()
            val settings = ScanSettings.Builder()
                .setScanMode(ScanSettings.SCAN_MODE_LOW_POWER)
                .setReportDelay(0L)
                .build()
            sc.startScan(listOf(filter), settings, scanCallback)
            isScanning = true
        } catch (_: Exception) {
            isScanning = false
        }
    }

    @SuppressLint("MissingPermission")
    private fun stopScanning() {
        try {
            if (isScanning) {
                scanner?.stopScan(scanCallback)
            }
        } catch (_: Exception) {
        } finally {
            isScanning = false
        }
    }

    private val advertiseCallback = object : AdvertiseCallback() {
        override fun onStartSuccess(settingsInEffect: AdvertiseSettings?) {
            isAdvertising = true
            onLog("Anunciando BLE ble-reticulum (Low Power)", false)
            emitState()
        }

        override fun onStartFailure(errorCode: Int) {
            isAdvertising = false
            onLog("Falha ao anunciar BLE (código $errorCode)", true)
            emitState()
        }
    }

    private val scanCallback = object : ScanCallback() {
        @SuppressLint("MissingPermission")
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            if (!active || !hasBlePermissions()) return
            val device = result.device ?: return
            val addr = device.address ?: return
            if (centralGatts.containsKey(addr) || !connectingAddresses.add(addr)) return
            if (centralGatts.size >= MAX_CENTRAL_PEERS) {
                connectingAddresses.remove(addr)
                return
            }

            try {
                val gatt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    device.connectGatt(context, false, centralGattCallback, BluetoothDevice.TRANSPORT_LE)
                } else {
                    device.connectGatt(context, false, centralGattCallback)
                }
                if (gatt == null) {
                    connectingAddresses.remove(addr)
                }
            } catch (_: Exception) {
                connectingAddresses.remove(addr)
            }
        }
    }

    private val gattServerCallback = object : BluetoothGattServerCallback() {
        override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) {
            val addr = device.address ?: return
            if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                peripheralSubscribers.remove(addr)
                peripheralMtus.remove(addr)
                peripheralReassemblers.remove(addr)
                emitState()
            }
        }

        override fun onMtuChanged(device: BluetoothDevice, mtu: Int) {
            peripheralMtus[device.address] = mtu.coerceAtLeast(BleFraming.MIN_MTU)
            emitState()
        }

        @SuppressLint("MissingPermission")
        override fun onCharacteristicReadRequest(
            device: BluetoothDevice,
            requestId: Int,
            offset: Int,
            characteristic: BluetoothGattCharacteristic
        ) {
            val idUuid = parseUuidOrDefault(configProvider().identityCharUuid, BleConfig.DEFAULT_IDENTITY_CHAR_UUID)
            val payload = if (characteristic.uuid == idUuid) {
                identityBytes
            } else {
                ByteArray(0)
            }
            val safeOffset = offset.coerceIn(0, payload.size)
            gattServer?.sendResponse(
                device,
                requestId,
                BluetoothGatt.GATT_SUCCESS,
                offset,
                payload.copyOfRange(safeOffset, payload.size)
            )
        }

        @SuppressLint("MissingPermission")
        override fun onCharacteristicWriteRequest(
            device: BluetoothDevice,
            requestId: Int,
            characteristic: BluetoothGattCharacteristic,
            preparedWrite: Boolean,
            responseNeeded: Boolean,
            offset: Int,
            value: ByteArray?
        ) {
            if (responseNeeded) {
                gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, value)
            }
            val rxUuid = parseUuidOrDefault(configProvider().rxCharUuid, BleConfig.DEFAULT_RX_CHAR_UUID)
            if (characteristic.uuid == rxUuid && value != null && value.isNotEmpty()) {
                val reassembler = peripheralReassemblers.getOrPut(device.address) { BleReassembler() }
                val complete = reassembler.feed(value)
                if (complete != null) {
                    onPacketReceived(sinkId, complete)
                }
            }
        }

        @SuppressLint("MissingPermission")
        override fun onDescriptorWriteRequest(
            device: BluetoothDevice,
            requestId: Int,
            descriptor: BluetoothGattDescriptor,
            preparedWrite: Boolean,
            responseNeeded: Boolean,
            offset: Int,
            value: ByteArray?
        ) {
            if (descriptor.uuid == UUID.fromString(BleConfig.CCCD_UUID)) {
                val enabled = value != null && value.contentEquals(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                if (enabled) {
                    peripheralSubscribers[device.address] = device
                    onLog("Peer Columba conectado (peripheral)", false)
                } else {
                    peripheralSubscribers.remove(device.address)
                }
                emitState()
            }
            if (responseNeeded) {
                gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, value)
            }
        }
    }

    private val centralGattCallback = object : BluetoothGattCallback() {
        @SuppressLint("MissingPermission")
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            val addr = gatt.device?.address ?: return
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                centralGatts[addr] = gatt
                connectingAddresses.remove(addr)
                gatt.requestMtu(BleFraming.TARGET_MTU)
                gatt.discoverServices()
                onLog("Peer BLE encontrado e conectado", false)
                emitState()
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                connectingAddresses.remove(addr)
                centralGatts.remove(addr)
                centralRxChars.remove(addr)
                centralMtus.remove(addr)
                centralReassemblers.remove(addr)
                try {
                    gatt.close()
                } catch (_: Exception) {
                }
                emitState()
            }
        }

        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS) {
                centralMtus[gatt.device.address] = mtu.coerceAtLeast(BleFraming.MIN_MTU)
                emitState()
            }
        }

        @SuppressLint("MissingPermission")
        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) return
            val cfg = configProvider()
            val service = gatt.getService(parseUuidOrDefault(cfg.serviceUuid, BleConfig.DEFAULT_SERVICE_UUID))
                ?: return
            val rxChar = service.getCharacteristic(parseUuidOrDefault(cfg.rxCharUuid, BleConfig.DEFAULT_RX_CHAR_UUID))
            val txChar = service.getCharacteristic(parseUuidOrDefault(cfg.txCharUuid, BleConfig.DEFAULT_TX_CHAR_UUID))
            val idChar = service.getCharacteristic(parseUuidOrDefault(cfg.identityCharUuid, BleConfig.DEFAULT_IDENTITY_CHAR_UUID))

            if (rxChar != null) {
                centralRxChars[gatt.device.address] = rxChar
            }
            if (idChar != null) {
                gatt.readCharacteristic(idChar)
            }
            if (txChar != null) {
                gatt.setCharacteristicNotification(txChar, true)
                val cccd = txChar.getDescriptor(UUID.fromString(BleConfig.CCCD_UUID))
                if (cccd != null) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        gatt.writeDescriptor(cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                    } else {
                        @Suppress("DEPRECATION")
                        cccd.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                        @Suppress("DEPRECATION")
                        gatt.writeDescriptor(cccd)
                    }
                }
            }
            emitState()
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray
        ) {
            handleIncomingFragment(gatt.device.address, characteristic.uuid, value)
        }

        @Deprecated("Deprecated on API 33+")
        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic
        ) {
            @Suppress("DEPRECATION")
            val bytes = characteristic.value ?: return
            handleIncomingFragment(gatt.device.address, characteristic.uuid, bytes)
        }
    }

    private fun handleIncomingFragment(address: String, uuid: UUID, value: ByteArray) {
        val txUuid = parseUuidOrDefault(configProvider().txCharUuid, BleConfig.DEFAULT_TX_CHAR_UUID)
        if (uuid != txUuid || value.isEmpty()) return
        val reassembler = centralReassemblers.getOrPut(address) { BleReassembler() }
        val complete = reassembler.feed(value)
        if (complete != null) {
            onPacketReceived(sinkId, complete)
        }
    }

    private fun emitState() {
        val totalPeers = (peripheralSubscribers.keys + centralGatts.keys).size
        val maxMtu = (peripheralMtus.values + centralMtus.values).maxOrNull() ?: BleFraming.MIN_MTU
        val (status, detail) = when {
            !active -> LinkStatus.DISABLED to "Desativada"
            totalPeers > 0 -> LinkStatus.CONNECTED to "$totalPeers peer(s) Columba ativo(s)"
            isAdvertising -> LinkStatus.ADVERTISING to "Anunciando ble-reticulum"
            else -> LinkStatus.LISTENING to "Aguardando peers BLE"
        }
        onStateChanged(status, detail, totalPeers, maxMtu)
    }

    private fun parseUuidOrDefault(raw: String, fallback: String): UUID {
        return try {
            UUID.fromString(raw.trim())
        } catch (_: Exception) {
            UUID.fromString(fallback)
        }
    }

    companion object {
        private const val MAX_CENTRAL_PEERS = 4
    }
}

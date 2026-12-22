package com.example.data.local

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import com.example.data.model.BleConfig
import com.example.data.model.RelaySettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.security.SecureRandom

class RelayPreferences(context: Context) {

    private val prefs: SharedPreferences = createSafePrefs(context.applicationContext)

    private val _settings = MutableStateFlow(readSettings())
    val settings: StateFlow<RelaySettings> = _settings.asStateFlow()

    init {
        if (_settings.value.nodeIdentityHex.isEmpty()) {
            val generated = generateIdentityHex()
            prefs.edit().putString(KEY_IDENTITY_HEX, generated).apply()
            _settings.value = _settings.value.copy(nodeIdentityHex = generated)
        }
    }

    private fun createSafePrefs(appContext: Context): SharedPreferences {
        // Use device-protected storage on API 24+ so BootReceiver can read settings even on locked boot
        val storageContext = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            val dp = appContext.createDeviceProtectedStorageContext()
            dp.moveSharedPreferencesFrom(appContext, PREFS_NAME)
            dp
        } else {
            appContext
        }
        return storageContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    private fun readSettings(): RelaySettings {
        val identity = prefs.getString(KEY_IDENTITY_HEX, "") ?: ""
        return RelaySettings(
            autoStartOnBoot = prefs.getBoolean(KEY_AUTO_START_BOOT, true),
            lowPowerMode = prefs.getBoolean(KEY_LOW_POWER, true),
            universalNetworkEnabled = prefs.getBoolean(KEY_UNIVERSAL_NET, true),
            bleEnabled = prefs.getBoolean(KEY_BLE_ENABLED, true),
            shareInstanceEnabled = prefs.getBoolean(KEY_SHARE_INSTANCE, true),
            sharedInstancePort = prefs.getInt(KEY_SHARED_PORT, RelaySettings.DEFAULT_SHARED_PORT),
            controlPort = prefs.getInt(KEY_CONTROL_PORT, RelaySettings.DEFAULT_CONTROL_PORT),
            nodeIdentityHex = identity,
            shouldRun = prefs.getBoolean(KEY_SHOULD_RUN, false),
            bleConfig = BleConfig(
                serviceUuid = prefs.getString(KEY_BLE_SERVICE_UUID, BleConfig.DEFAULT_SERVICE_UUID)
                    ?: BleConfig.DEFAULT_SERVICE_UUID,
                rxCharUuid = prefs.getString(KEY_BLE_RX_UUID, BleConfig.DEFAULT_RX_CHAR_UUID)
                    ?: BleConfig.DEFAULT_RX_CHAR_UUID,
                txCharUuid = prefs.getString(KEY_BLE_TX_UUID, BleConfig.DEFAULT_TX_CHAR_UUID)
                    ?: BleConfig.DEFAULT_TX_CHAR_UUID,
                identityCharUuid = prefs.getString(KEY_BLE_ID_UUID, BleConfig.DEFAULT_IDENTITY_CHAR_UUID)
                    ?: BleConfig.DEFAULT_IDENTITY_CHAR_UUID
            )
        )
    }

    fun getCurrent(): RelaySettings = readSettings().also { _settings.value = it }

    fun setAutoStartOnBoot(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_START_BOOT, enabled).apply()
        _settings.value = _settings.value.copy(autoStartOnBoot = enabled)
    }

    fun setLowPowerMode(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_LOW_POWER, enabled).apply()
        _settings.value = _settings.value.copy(lowPowerMode = enabled)
    }

    fun setUniversalNetworkEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_UNIVERSAL_NET, enabled).apply()
        _settings.value = _settings.value.copy(universalNetworkEnabled = enabled)
    }

    fun setBleEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_BLE_ENABLED, enabled).apply()
        _settings.value = _settings.value.copy(bleEnabled = enabled)
    }

    fun setShareInstanceEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_SHARE_INSTANCE, enabled).apply()
        _settings.value = _settings.value.copy(shareInstanceEnabled = enabled)
    }

    fun setShouldRun(shouldRun: Boolean) {
        prefs.edit().putBoolean(KEY_SHOULD_RUN, shouldRun).apply()
        _settings.value = _settings.value.copy(shouldRun = shouldRun)
    }

    fun updateBleConfig(config: BleConfig) {
        prefs.edit()
            .putString(KEY_BLE_SERVICE_UUID, config.serviceUuid.trim())
            .putString(KEY_BLE_RX_UUID, config.rxCharUuid.trim())
            .putString(KEY_BLE_TX_UUID, config.txCharUuid.trim())
            .putString(KEY_BLE_ID_UUID, config.identityCharUuid.trim())
            .apply()
        _settings.value = _settings.value.copy(bleConfig = config)
    }

    fun getIdentityBytes(): ByteArray {
        val hex = getCurrent().nodeIdentityHex
        return hexToBytes(hex, expectedLen = 16)
    }

    companion object {
        private const val PREFS_NAME = "rns_relay_prefs"
        private const val KEY_AUTO_START_BOOT = "auto_start_boot"
        private const val KEY_LOW_POWER = "low_power_mode"
        private const val KEY_UNIVERSAL_NET = "universal_network"
        private const val KEY_BLE_ENABLED = "ble_enabled"
        private const val KEY_SHARE_INSTANCE = "share_instance"
        private const val KEY_SHARED_PORT = "shared_port"
        private const val KEY_CONTROL_PORT = "control_port"
        private const val KEY_IDENTITY_HEX = "identity_hex"
        private const val KEY_SHOULD_RUN = "should_run"
        private const val KEY_BLE_SERVICE_UUID = "ble_service_uuid"
        private const val KEY_BLE_RX_UUID = "ble_rx_uuid"
        private const val KEY_BLE_TX_UUID = "ble_tx_uuid"
        private const val KEY_BLE_ID_UUID = "ble_id_uuid"

        private fun generateIdentityHex(): String {
            val bytes = ByteArray(16)
            SecureRandom().nextBytes(bytes)
            return bytes.joinToString("") { "%02x".format(it) }
        }

        private fun hexToBytes(hex: String, expectedLen: Int): ByteArray {
            val clean = hex.lowercase().filter { it in '0'..'9' || it in 'a'..'f' }
            val out = ByteArray(expectedLen)
            for (i in 0 until expectedLen) {
                val idx = i * 2
                if (idx + 1 < clean.length) {
                    out[i] = clean.substring(idx, idx + 2).toInt(16).toByte()
                }
            }
            return out
        }
    }
}

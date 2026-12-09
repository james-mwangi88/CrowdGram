package com.example.wifidirectdemo

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.wifi.WpsInfo
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pDevice
import android.net.wifi.p2p.WifiP2pInfo
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class WifiDirectUiState(
    val isWifiP2pEnabled: Boolean = false,
    val isConnecting: Boolean = false,
    val connectingDeviceName: String? = null,
    val peers: List<WifiP2pDevice> = emptyList(),
    val isConnected: Boolean = false,
    val isGroupOwner: Boolean = false,
    val groupOwnerAddress: String? = null,
    val statusMessage: String = "Ready to discover nearby devices."
)

class WifiDirectManager(context: Context) {
    private val appContext = context.applicationContext
    private val manager =
        appContext.getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager
    private val channel: WifiP2pManager.Channel? =
        manager?.initialize(appContext, appContext.mainLooper, null)

    private val _uiState = MutableStateFlow(WifiDirectUiState())
    val uiState: StateFlow<WifiDirectUiState> = _uiState.asStateFlow()

    private var receiverRegistered = false

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION -> {
                    val enabled = intent.getIntExtra(
                        WifiP2pManager.EXTRA_WIFI_STATE,
                        WifiP2pManager.WIFI_P2P_STATE_DISABLED
                    ) == WifiP2pManager.WIFI_P2P_STATE_ENABLED

                    _uiState.value = _uiState.value.copy(
                        isWifiP2pEnabled = enabled,
                        statusMessage = if (enabled) {
                            "Wi-Fi Direct is enabled. Discover nearby devices."
                        } else {
                            "Wi-Fi Direct is disabled. Turn on Wi-Fi."
                        }
                    )
                }

                WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION -> requestPeers()

                WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION -> {
                    if (hasRequiredPermission()) requestConnectionInfo()
                }

                WifiP2pManager.WIFI_P2P_THIS_DEVICE_CHANGED_ACTION -> Unit
            }
        }
    }

    fun registerReceiver() {
        if (receiverRegistered) return

        val filter = IntentFilter().apply {
            addAction(WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION)
            addAction(WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION)
            addAction(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION)
            addAction(WifiP2pManager.WIFI_P2P_THIS_DEVICE_CHANGED_ACTION)
        }

        ContextCompat.registerReceiver(
            appContext,
            receiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        receiverRegistered = true
    }

    fun unregisterReceiver() {
        if (!receiverRegistered) return
        try {
            appContext.unregisterReceiver(receiver)
        } catch (exception: IllegalArgumentException) {
            Log.w("CrowdGram", "Wi-Fi Direct receiver was already unregistered", exception)
        } finally {
            receiverRegistered = false
        }
    }

    @SuppressLint("MissingPermission")
    fun discoverPeers() {
        if (!hasRequiredPermission()) {
            onPermissionDenied()
            return
        }
        val wifiManager = manager
        val wifiChannel = channel
        if (wifiManager == null || wifiChannel == null) {
            updateStatus("Wi-Fi Direct is not available on this device.")
            return
        }

        _uiState.value = _uiState.value.copy(statusMessage = "Searching for nearby devices…")
        wifiManager.discoverPeers(wifiChannel, object : WifiP2pManager.ActionListener {
            override fun onSuccess() {
                updateStatus("Discovery started. Waiting for nearby devices…")
            }

            override fun onFailure(reason: Int) {
                updateStatus("Discovery failed: ${failureReason(reason)}")
            }
        })
    }

    @SuppressLint("MissingPermission")
    fun connect(device: WifiP2pDevice) {
        if (!hasRequiredPermission()) {
            onPermissionDenied()
            return
        }
        val wifiManager = manager
        val wifiChannel = channel
        if (wifiManager == null || wifiChannel == null) {
            updateStatus("Wi-Fi Direct is not available on this device.")
            return
        }

        _uiState.value = _uiState.value.copy(
            isConnecting = true,
            connectingDeviceName = device.deviceName.ifBlank { device.deviceAddress },
            statusMessage = "Connecting to ${device.deviceName.ifBlank { "device" }}…"
        )

        val config = WifiP2pConfig().apply {
            deviceAddress = device.deviceAddress
            wps.setup = WpsInfo.PBC
        }

        wifiManager.connect(wifiChannel, config, object : WifiP2pManager.ActionListener {
            override fun onSuccess() {
                updateStatus("Connection request sent.")
            }

            override fun onFailure(reason: Int) {
                _uiState.value = _uiState.value.copy(
                    isConnecting = false,
                    connectingDeviceName = null,
                    statusMessage = "Connection failed: ${failureReason(reason)}"
                )
            }
        })
    }

    @SuppressLint("MissingPermission")
    private fun requestPeers() {
        if (!hasRequiredPermission()) return
        val wifiManager = manager ?: return
        val wifiChannel = channel ?: return

        wifiManager.requestPeers(wifiChannel) { peerList ->
            val peers = peerList.deviceList.toList()
            _uiState.value = _uiState.value.copy(
                peers = peers,
                statusMessage = if (peers.isEmpty()) {
                    "No devices found yet. Keep discovery running and try again."
                } else {
                    "Found ${peers.size} nearby device(s)."
                }
            )
        }
    }

    @SuppressLint("MissingPermission")
    private fun requestConnectionInfo() {
        val wifiManager = manager ?: return
        val wifiChannel = channel ?: return

        wifiManager.requestConnectionInfo(wifiChannel) { info: WifiP2pInfo ->
            val connected = info.groupFormed
            _uiState.value = _uiState.value.copy(
                isConnected = connected,
                isConnecting = false,
                connectingDeviceName = null,
                isGroupOwner = connected && info.isGroupOwner,
                groupOwnerAddress = if (connected) {
                    info.groupOwnerAddress?.hostAddress
                } else {
                    null
                },
                statusMessage = if (connected) {
                    "Connected to a Wi-Fi Direct group."
                } else {
                    "Not connected. Discover nearby devices to connect."
                }
            )
        }
    }

    fun onPermissionDenied() {
        updateStatus("Nearby devices permission is required for Wi-Fi Direct discovery.")
    }

    private fun hasRequiredPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            appContext,
            requiredRuntimePermission()
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun updateStatus(message: String) {
        _uiState.value = _uiState.value.copy(statusMessage = message)
    }

    private fun failureReason(reason: Int): String = when (reason) {
        WifiP2pManager.P2P_UNSUPPORTED -> "Wi-Fi Direct is unsupported"
        WifiP2pManager.BUSY -> "Wi-Fi Direct is busy"
        WifiP2pManager.ERROR -> "internal error"
        else -> "error code $reason"
    }

    companion object {
        fun requiredRuntimePermission(): String =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                Manifest.permission.NEARBY_WIFI_DEVICES
            } else {
                Manifest.permission.ACCESS_FINE_LOCATION
            }
    }
}

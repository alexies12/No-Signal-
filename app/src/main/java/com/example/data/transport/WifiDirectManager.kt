package com.example.data.transport

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.wifi.WpsInfo
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pDevice
import android.net.wifi.p2p.WifiP2pGroup
import android.net.wifi.p2p.WifiP2pInfo
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import com.example.util.hasNearbyPermission
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class ConnectedWifiDevice(
    val deviceName: String,
    val deviceAddress: String
)

data class P2pConnectionState(
    val isConnected: Boolean = false,
    val isGroupOwner: Boolean = false,
    val groupOwnerAddress: String? = null,
    val networkName: String? = null,
    val connectedDevices: List<ConnectedWifiDevice> = emptyList()
) {
    /** True when actively hosting a local group (even before the first guest joins). */
    val isHostingGroup: Boolean get() = isConnected && isGroupOwner

    /** True when at least one other phone is linked at the Wi-Fi Direct layer. */
    val hasRemoteDevice: Boolean get() = isConnected && (!isGroupOwner || connectedDevices.isNotEmpty())

    val peerDeviceName: String?
        get() = when (connectedDevices.size) {
            0 -> null
            1 -> connectedDevices.first().deviceName.ifBlank { connectedDevices.first().deviceAddress }
            else -> "${connectedDevices.size} phones"
        }

    /**
     * Checks whether a discovered Wi-Fi Direct peer is currently connected in this group.
     * Android OEMs sometimes leave WifiP2pDevice.status stale or flip the first MAC octet
     * between discovery and group interfaces, so we match status, MAC, 5-octet tail, and name.
     */
    fun isDeviceConnected(device: WifiP2pDevice, soleDiscoveredGroupOwner: Boolean = false): Boolean {
        if (device.status == WifiP2pDevice.CONNECTED) return true
        if (!isConnected) return false
        val devAddr = device.deviceAddress.trim().lowercase()
        val devTail = devAddr.substringAfter(':', "")
        val devName = device.deviceName.trim()

        val matched = connectedDevices.any { linked ->
            val linkedAddr = linked.deviceAddress.trim().lowercase()
            val linkedTail = linkedAddr.substringAfter(':', "")
            val linkedName = linked.deviceName.trim()
            (devAddr.isNotBlank() && devAddr == linkedAddr) ||
                (devTail.length >= 14 && devTail == linkedTail) ||
                (devName.isNotBlank() && linkedName.isNotBlank() && devName.equals(linkedName, ignoreCase = true))
        }
        if (matched) return true
        return !isGroupOwner && connectedDevices.isEmpty() && device.isGroupOwner && soleDiscoveredGroupOwner
    }
}

class WifiDirectManager(context: Context) {

    companion object {
        private const val TAG = "WifiDirectManager"
    }

    private val appContext = context.applicationContext
    private val manager: WifiP2pManager? =
        appContext.getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager
    private var channel: WifiP2pManager.Channel? =
        manager?.initialize(appContext, appContext.mainLooper, null)

    private var receiver: BroadcastReceiver? = null

    private val _isSupported = MutableStateFlow(manager != null && channel != null)
    val isSupported: StateFlow<Boolean> = _isSupported.asStateFlow()

    private val _isWifiP2pEnabled = MutableStateFlow(false)
    val isWifiP2pEnabled: StateFlow<Boolean> = _isWifiP2pEnabled.asStateFlow()

    private val _isDiscovering = MutableStateFlow(false)
    val isDiscovering: StateFlow<Boolean> = _isDiscovering.asStateFlow()

    private val _peers = MutableStateFlow<List<WifiP2pDevice>>(emptyList())
    val peers: StateFlow<List<WifiP2pDevice>> = _peers.asStateFlow()

    private val _connectionState = MutableStateFlow(P2pConnectionState())
    val connectionState: StateFlow<P2pConnectionState> = _connectionState.asStateFlow()

    private val _thisDeviceName = MutableStateFlow<String?>(null)
    val thisDeviceName: StateFlow<String?> = _thisDeviceName.asStateFlow()

    private val _statusMessage = MutableStateFlow(
        if (manager == null) {
            "This device does not support Wi-Fi Direct."
        } else {
            "Tap Host group on one phone, and Scan nearby on the others."
        }
    )
    val statusMessage: StateFlow<String> = _statusMessage.asStateFlow()

    private val intentFilter = IntentFilter().apply {
        addAction(WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION)
        addAction(WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION)
        addAction(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION)
        addAction(WifiP2pManager.WIFI_P2P_THIS_DEVICE_CHANGED_ACTION)
        addAction(WifiP2pManager.WIFI_P2P_DISCOVERY_CHANGED_ACTION)
    }

    private val peerListListener = WifiP2pManager.PeerListListener { peerList ->
        val state = _connectionState.value
        val ownerCount = peerList.deviceList.count { it.isGroupOwner }
        val list = peerList.deviceList.sortedWith(
            compareByDescending<WifiP2pDevice> { state.isDeviceConnected(it, ownerCount == 1) }
                .thenByDescending { it.isGroupOwner }
                .thenBy { it.deviceName.lowercase() }
        )
        _peers.value = list
        if (_isDiscovering.value) {
            _statusMessage.value = if (list.isEmpty()) {
                "Scanning… no nearby phones found yet."
            } else {
                "Found ${list.size} nearby ${if (list.size == 1) "phone" else "phones"}."
            }
        }
    }

    private val connectionInfoListener = WifiP2pManager.ConnectionInfoListener { info: WifiP2pInfo? ->
        if (info != null && info.groupFormed) {
            val hostAddress = info.groupOwnerAddress?.hostAddress?.substringBefore('%')
            _connectionState.value = _connectionState.value.copy(
                isConnected = true,
                isGroupOwner = info.isGroupOwner,
                groupOwnerAddress = hostAddress
            )
            _statusMessage.value = if (info.isGroupOwner) {
                val count = _connectionState.value.connectedDevices.size
                if (count == 0) {
                    "Hosting local group. Ask others to scan and connect to this phone."
                } else {
                    "Hosting local group ($count ${if (count == 1) "phone" else "phones"} joined)."
                }
            } else {
                "Connected to local group."
            }
            requestGroupDetails()
            refreshPeersQuietly()
        } else {
            _connectionState.value = P2pConnectionState()
            refreshPeersQuietly()
        }
    }

    @SuppressLint("MissingPermission")
    private fun refreshPeersQuietly() {
        val mgr = manager ?: return
        val ch = channel ?: return
        if (!hasNearbyPermission(appContext)) return
        try {
            mgr.requestPeers(ch, peerListListener)
        } catch (_: SecurityException) {
        }
    }

    @SuppressLint("MissingPermission")
    private fun requestGroupDetails() {
        val mgr = manager ?: return
        val ch = channel ?: return
        if (!hasNearbyPermission(appContext)) return
        try {
            mgr.requestGroupInfo(ch) { group: WifiP2pGroup? ->
                if (group == null) return@requestGroupInfo
                val current = _connectionState.value
                val devices = if (group.isGroupOwner) {
                    group.clientList?.map { client ->
                        ConnectedWifiDevice(
                            deviceName = client.deviceName.ifBlank { client.deviceAddress },
                            deviceAddress = client.deviceAddress
                        )
                    }.orEmpty()
                } else {
                    val owner = group.owner
                    if (owner != null) {
                        listOf(
                            ConnectedWifiDevice(
                                deviceName = owner.deviceName.ifBlank { owner.deviceAddress },
                                deviceAddress = owner.deviceAddress
                            )
                        )
                    } else {
                        emptyList()
                    }
                }
                _connectionState.value = current.copy(
                    networkName = group.networkName,
                    connectedDevices = devices
                )
                _statusMessage.value = when {
                    group.isGroupOwner && devices.isEmpty() ->
                        "Hosting local group. Ask family phones to scan and tap this phone to join."
                    group.isGroupOwner ->
                        "Hosting local group (${devices.size} ${if (devices.size == 1) "phone" else "phones"} joined)."
                    devices.isNotEmpty() ->
                        "Connected to ${devices.first().deviceName}."
                    else -> "Connected to local group."
                }
                refreshPeersQuietly()
            }
        } catch (e: SecurityException) {
            Log.w(TAG, "Missing permission requesting group info: ${e.message}")
        }
    }

    fun registerReceiver() {
        if (receiver != null || manager == null || channel == null) return
        val newReceiver = object : BroadcastReceiver() {
            @SuppressLint("MissingPermission")
            override fun onReceive(context: Context, intent: Intent) {
                val ch = channel ?: return
                when (intent.action) {
                    WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION -> {
                        val state = intent.getIntExtra(WifiP2pManager.EXTRA_WIFI_STATE, -1)
                        val enabled = state == WifiP2pManager.WIFI_P2P_STATE_ENABLED
                        _isWifiP2pEnabled.value = enabled
                        if (!enabled) {
                            _isDiscovering.value = false
                            _peers.value = emptyList()
                            _connectionState.value = P2pConnectionState()
                            _statusMessage.value = "Wi-Fi is turned off. Turn on Wi-Fi to find nearby phones."
                        } else if (!_connectionState.value.isConnected && !_isDiscovering.value) {
                            _statusMessage.value = "Wi-Fi Direct ready. Host a group on one phone, scan on the others."
                        }
                    }

                    WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION -> {
                        if (hasNearbyPermission(appContext)) {
                            try {
                                manager.requestPeers(ch, peerListListener)
                                if (_connectionState.value.isConnected) {
                                    requestGroupDetails()
                                }
                            } catch (e: SecurityException) {
                                Log.w(TAG, "Cannot request peers without permission: ${e.message}")
                            }
                        }
                    }

                    WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION -> {
                        if (hasNearbyPermission(appContext)) {
                            try {
                                manager.requestConnectionInfo(ch, connectionInfoListener)
                            } catch (e: SecurityException) {
                                Log.w(TAG, "Cannot request connection info: ${e.message}")
                            }
                        }
                    }

                    WifiP2pManager.WIFI_P2P_THIS_DEVICE_CHANGED_ACTION -> {
                        val device = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            intent.getParcelableExtra(WifiP2pManager.EXTRA_WIFI_P2P_DEVICE, WifiP2pDevice::class.java)
                        } else {
                            @Suppress("DEPRECATION")
                            intent.getParcelableExtra(WifiP2pManager.EXTRA_WIFI_P2P_DEVICE)
                        }
                        if (device != null && device.deviceName.isNotBlank()) {
                            _thisDeviceName.value = device.deviceName
                        }
                    }

                    WifiP2pManager.WIFI_P2P_DISCOVERY_CHANGED_ACTION -> {
                        val state = intent.getIntExtra(WifiP2pManager.EXTRA_DISCOVERY_STATE, -1)
                        val started = state == WifiP2pManager.WIFI_P2P_DISCOVERY_STARTED
                        _isDiscovering.value = started
                        if (!started && !_connectionState.value.isConnected && _isWifiP2pEnabled.value) {
                            val count = _peers.value.size
                            _statusMessage.value = if (count == 0) {
                                "Scan stopped. No nearby phones found."
                            } else {
                                "Scan finished. Tap a phone to connect."
                            }
                        }
                    }
                }
            }
        }
        try {
            ContextCompat.registerReceiver(
                appContext,
                newReceiver,
                intentFilter,
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            receiver = newReceiver
            refreshConnectionAndPeers()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to register Wi-Fi Direct receiver: ${e.message}")
            _statusMessage.value = "Could not listen for nearby devices on this phone."
        }
    }

    @SuppressLint("MissingPermission")
    fun refreshConnectionAndPeers() {
        val mgr = manager ?: return
        val ch = channel ?: return
        if (!hasNearbyPermission(appContext)) return
        try {
            mgr.requestConnectionInfo(ch, connectionInfoListener)
            mgr.requestPeers(ch, peerListListener)
        } catch (e: SecurityException) {
            Log.w(TAG, "Refresh skipped due to missing permission: ${e.message}")
        }
    }

    /**
     * Starts a local Wi-Fi Direct group with this phone as the Group Owner (hub).
     * Recommended whenever 3 or more phones want to connect together offline.
     */
    @SuppressLint("MissingPermission")
    fun createGroup() {
        val mgr = manager
        val ch = channel
        if (mgr == null || ch == null) {
            _statusMessage.value = "Wi-Fi Direct is not supported on this device."
            return
        }
        if (!hasNearbyPermission(appContext)) {
            _statusMessage.value = "Allow nearby device permission first."
            return
        }
        _statusMessage.value = "Starting a local group on this phone…"
        try {
            mgr.createGroup(ch, object : WifiP2pManager.ActionListener {
                override fun onSuccess() {
                    _statusMessage.value = "Hosting local group. Ask others to scan and connect to this phone."
                    mgr.requestConnectionInfo(ch, connectionInfoListener)
                    // Also trigger discovery so older/OEM phones reliably see this group owner
                    try {
                        mgr.discoverPeers(ch, null)
                    } catch (_: Exception) {
                    }
                }

                override fun onFailure(reason: Int) {
                    _statusMessage.value = when (reason) {
                        WifiP2pManager.BUSY -> "Wi-Fi is busy. Wait a moment and tap Host group again."
                        WifiP2pManager.P2P_UNSUPPORTED -> "Wi-Fi Direct is not supported on this device."
                        else -> "Could not start group. Make sure Wi-Fi is turned on."
                    }
                    Log.w(TAG, "createGroup failed: $reason")
                }
            })
        } catch (e: SecurityException) {
            _statusMessage.value = "Allow nearby device permission first."
        }
    }

    @SuppressLint("MissingPermission")
    fun discoverPeers() {
        val mgr = manager
        val ch = channel
        if (mgr == null || ch == null) {
            _statusMessage.value = "Wi-Fi Direct is not supported on this device."
            return
        }
        if (!hasNearbyPermission(appContext)) {
            _statusMessage.value = "Allow nearby device permission first to scan."
            return
        }
        _statusMessage.value = "Starting scan for nearby phones…"
        try {
            mgr.discoverPeers(ch, object : WifiP2pManager.ActionListener {
                override fun onSuccess() {
                    _isDiscovering.value = true
                    _statusMessage.value = "Scanning for nearby phones… zero internet needed."
                    mgr.requestPeers(ch, peerListListener)
                }

                override fun onFailure(reasonCode: Int) {
                    _isDiscovering.value = false
                    _statusMessage.value = when (reasonCode) {
                        WifiP2pManager.P2P_UNSUPPORTED -> "Wi-Fi Direct is not supported on this device."
                        WifiP2pManager.BUSY -> "Wi-Fi is busy. Wait a moment and tap Scan again."
                        else -> "Could not start scan. Make sure Wi-Fi is turned on."
                    }
                    Log.w(TAG, "discoverPeers failed: $reasonCode")
                }
            })
        } catch (e: SecurityException) {
            _statusMessage.value = "Allow nearby device permission first to scan."
        }
    }

    fun stopDiscovery() {
        val mgr = manager ?: return
        val ch = channel ?: return
        try {
            mgr.stopPeerDiscovery(ch, object : WifiP2pManager.ActionListener {
                override fun onSuccess() {
                    _isDiscovering.value = false
                    _statusMessage.value = "Scan stopped."
                }

                override fun onFailure(reason: Int) {
                    _isDiscovering.value = false
                }
            })
        } catch (_: Exception) {
            _isDiscovering.value = false
        }
    }

    @SuppressLint("MissingPermission")
    fun connectToPeer(device: WifiP2pDevice) {
        val mgr = manager ?: return
        val ch = channel ?: return
        if (!hasNearbyPermission(appContext)) {
            _statusMessage.value = "Allow nearby device permission before connecting."
            return
        }
        val config = WifiP2pConfig().apply {
            deviceAddress = device.deviceAddress
            wps.setup = WpsInfo.PBC
            // Join existing group cleanly as a client without kicking other guests off
            groupOwnerIntent = if (device.isGroupOwner) 0 else 6
        }
        val label = device.deviceName.ifBlank { device.deviceAddress }
        _statusMessage.value = if (device.isGroupOwner) {
            "Joining $label's local group…"
        } else {
            "Sending connection request to $label…"
        }
        try {
            mgr.connect(ch, config, object : WifiP2pManager.ActionListener {
                override fun onSuccess() {
                    _statusMessage.value = "Waiting for $label to accept the connection prompt…"
                }

                override fun onFailure(reason: Int) {
                    _statusMessage.value = when (reason) {
                        WifiP2pManager.BUSY -> "Wi-Fi is busy. Try connecting to $label again."
                        WifiP2pManager.P2P_UNSUPPORTED -> "Wi-Fi Direct is not supported on this device."
                        else -> "Could not connect to $label. Try scanning again."
                    }
                    Log.w(TAG, "connect failed for $label: $reason")
                }
            })
        } catch (e: SecurityException) {
            _statusMessage.value = "Allow nearby device permission before connecting."
        }
    }

    fun disconnect() {
        val mgr = manager ?: return
        val ch = channel ?: return
        try {
            mgr.removeGroup(ch, object : WifiP2pManager.ActionListener {
                override fun onSuccess() {
                    _connectionState.value = P2pConnectionState()
                    _statusMessage.value = "Left local group."
                }

                override fun onFailure(reason: Int) {
                    mgr.cancelConnect(ch, null)
                    _connectionState.value = P2pConnectionState()
                    _statusMessage.value = "Ready — not linked to a group."
                }
            })
        } catch (_: Exception) {
            _connectionState.value = P2pConnectionState()
        }
    }

    fun unregisterReceiver() {
        receiver?.let { active ->
            try {
                appContext.unregisterReceiver(active)
            } catch (e: Exception) {
                Log.w(TAG, "Failed to unregister receiver: ${e.message}")
            }
            receiver = null
        }
    }
}

package com.example.data.transport

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStreamWriter
import java.io.PrintWriter
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket

class WifiDirectTransportService {

    companion object {
        private const val TAG = "WifiDirectTransport"
        const val PORT = 8888
        private const val CONNECT_TIMEOUT_MS = 4000
        private const val READ_TIMEOUT_MS = 5000
        private const val MAX_PACKET_BYTES = 262_144 // 256 KB guard against malformed peers
        private const val MAX_CONCURRENT_CLIENTS = 16
        private const val BIND_RETRY_ATTEMPTS = 3
        private const val P2P_SUBNET_PREFIX = "192.168.49."
    }

    @Volatile
    private var serverSocket: ServerSocket? = null
    private val clientSemaphore = Semaphore(MAX_CONCURRENT_CLIENTS)

    suspend fun startServer(onMessageReceived: (message: String, remoteIp: String) -> Unit) =
        withContext(Dispatchers.IO) {
            var socket: ServerSocket? = null
            for (attempt in 1..BIND_RETRY_ATTEMPTS) {
                try {
                    socket = ServerSocket().apply {
                        reuseAddress = true
                        bind(InetSocketAddress(PORT))
                    }
                    break
                } catch (e: Exception) {
                    Log.w(TAG, "Bind attempt $attempt failed on port $PORT: ${e.message}")
                    if (attempt < BIND_RETRY_ATTEMPTS) delay(1000)
                }
            }
            val activeSocket = socket ?: run {
                Log.e(TAG, "Could not bind TCP listener on port $PORT")
                return@withContext
            }

            serverSocket = activeSocket
            Log.d(TAG, "Local Wi-Fi Direct TCP listener started on port $PORT")

            try {
                coroutineScope {
                    while (isActive && !activeSocket.isClosed) {
                        val clientSocket = try {
                            activeSocket.accept()
                        } catch (e: Exception) {
                            if (activeSocket.isClosed) break
                            Log.w(TAG, "Accept error: ${e.message}")
                            continue
                        }

                        launch(Dispatchers.IO) {
                            clientSemaphore.withPermit {
                                handleClient(clientSocket, onMessageReceived)
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "TCP listener stopped: ${e.message}")
            } finally {
                stopServer()
            }
        }

    private fun handleClient(
        clientSocket: Socket,
        onMessageReceived: (message: String, remoteIp: String) -> Unit
    ) {
        try {
            clientSocket.soTimeout = READ_TIMEOUT_MS
            val remoteIp = clientSocket.inetAddress?.hostAddress?.substringBefore('%').orEmpty()
            val line = readBoundedLineUtf8(clientSocket.getInputStream())
            if (!line.isNullOrBlank()) {
                onMessageReceived(line, remoteIp)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Client read error: ${e.message}")
        } finally {
            try {
                clientSocket.close()
            } catch (_: Exception) {
            }
        }
    }

    private fun readBoundedLineUtf8(input: InputStream): String? {
        val buffer = ByteArrayOutputStream(512)
        var byteRead = input.read()
        while (byteRead != -1) {
            if (byteRead == '\n'.code) break
            if (byteRead != '\r'.code) {
                if (buffer.size() >= MAX_PACKET_BYTES) {
                    Log.w(TAG, "Dropped oversized incoming packet (> $MAX_PACKET_BYTES bytes)")
                    return null
                }
                buffer.write(byteRead)
            }
            byteRead = input.read()
        }
        return if (buffer.size() == 0) null else buffer.toString(Charsets.UTF_8.name())
    }

    fun stopServer() {
        try {
            serverSocket?.close()
        } catch (_: Exception) {
        }
        serverSocket = null
    }

    suspend fun sendMessageToPeer(hostIp: String, jsonLine: String): Boolean =
        withContext(Dispatchers.IO) {
            val cleanIp = hostIp.trim().substringBefore('%')
            if (cleanIp.isBlank()) return@withContext false

            if (trySend(cleanIp, jsonLine, localBindAddress = null)) return@withContext true

            // On phones with active cellular data or VPN, binding to the local p2p0 192.168.49.x
            // address routes the socket over Wi-Fi Direct instead of the default mobile interface.
            if (cleanIp.startsWith(P2P_SUBNET_PREFIX)) {
                val localP2p = findLocalP2pAddress()
                if (localP2p != null) {
                    return@withContext trySend(cleanIp, jsonLine, localBindAddress = localP2p)
                }
            }
            false
        }

    private fun trySend(hostIp: String, jsonLine: String, localBindAddress: InetAddress?): Boolean {
        var socket: Socket? = null
        return try {
            socket = Socket()
            if (localBindAddress != null) {
                socket.bind(InetSocketAddress(localBindAddress, 0))
            }
            socket.connect(InetSocketAddress(hostIp, PORT), CONNECT_TIMEOUT_MS)
            val writer = PrintWriter(OutputStreamWriter(socket.getOutputStream(), Charsets.UTF_8), true)
            writer.println(jsonLine)
            writer.flush()
            !writer.checkError()
        } catch (e: Exception) {
            Log.w(TAG, "Failed to send packet to $hostIp:$PORT: ${e.message}")
            false
        } finally {
            try {
                socket?.close()
            } catch (_: Exception) {
            }
        }
    }

    private fun findLocalP2pAddress(): InetAddress? {
        return try {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return null
            while (interfaces.hasMoreElements()) {
                val iface = interfaces.nextElement()
                if (!iface.isUp || iface.isLoopback) continue
                val addresses = iface.inetAddresses
                while (addresses.hasMoreElements()) {
                    val addr = addresses.nextElement()
                    if (addr is Inet4Address && addr.hostAddress?.startsWith(P2P_SUBNET_PREFIX) == true) {
                        return addr
                    }
                }
            }
            null
        } catch (_: Exception) {
            null
        }
    }
}

package com.example.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.NoSignalApp
import com.example.data.transport.P2pConnectionState
import com.example.ui.viewmodel.ConnectedPeerProfile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Keeps the local Wi-Fi Direct TCP listener and peer session alive while No Signal is minimized,
 * so encrypted messages and family invites arrive with local notifications and zero internet.
 */
class NoSignalBackgroundService : Service() {

    companion object {
        private const val TAG = "NoSignalBgService"
        const val ACTION_START = "com.example.action.START_BACKGROUND_LISTENING"
        const val ACTION_STOP = "com.example.action.STOP_BACKGROUND_LISTENING"

        fun start(context: Context): Boolean {
            val appContext = context.applicationContext
            val intent = Intent(appContext, NoSignalBackgroundService::class.java).apply {
                action = ACTION_START
            }
            return try {
                ContextCompat.startForegroundService(appContext, intent)
                true
            } catch (e: SecurityException) {
                Log.w(TAG, "Cannot start background service (missing permission): ${e.message}")
                false
            } catch (e: IllegalStateException) {
                // Covers Android 12+ ForegroundServiceStartNotAllowedException when started from background
                Log.w(TAG, "Cannot start background service right now: ${e.message}")
                false
            } catch (e: Exception) {
                Log.w(TAG, "Unexpected error starting background service: ${e.message}")
                false
            }
        }

        fun stop(context: Context) {
            val appContext = context.applicationContext
            try {
                appContext.stopService(Intent(appContext, NoSignalBackgroundService::class.java))
            } catch (e: Exception) {
                Log.w(TAG, "Could not stop background service: ${e.message}")
            }
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var statusObserverJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = application as? NoSignalApp
        if (intent?.action == ACTION_STOP) {
            app?.meshViewModel?.onBackgroundServiceStoppedByUser()
            stopSelfCleanly()
            return START_NOT_STICKY
        }

        val initialState = app?.meshViewModel?.connectionState?.value ?: P2pConnectionState()
        val initialPeers = app?.meshViewModel?.connectedPeers?.value ?: emptyList()
        val (title, body, tab) = formatStatus(initialState, initialPeers)
        val notification = NoSignalNotificationManager.buildServiceNotification(this, title, body, tab)

        val startedForeground = try {
            val serviceType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            } else {
                0
            }
            ServiceCompat.startForeground(
                this,
                NoSignalNotificationManager.NOTIF_ID_SERVICE,
                notification,
                serviceType
            )
            true
        } catch (e: SecurityException) {
            Log.w(TAG, "startForeground rejected (missing permission): ${e.message}")
            false
        } catch (e: IllegalStateException) {
            Log.w(TAG, "startForeground not allowed in current state: ${e.message}")
            false
        } catch (e: Exception) {
            Log.w(TAG, "startForeground failed: ${e.message}")
            false
        }

        if (!startedForeground) {
            stopSelfCleanly()
            return START_NOT_STICKY
        }

        val meshVm = app?.meshViewModel
        meshVm?.ensureListening()

        if (statusObserverJob?.isActive != true && meshVm != null) {
            statusObserverJob = serviceScope.launch {
                combine(meshVm.connectionState, meshVm.connectedPeers) { conn, peers ->
                    formatStatus(conn, peers)
                }.collect { (nextTitle, nextBody, nextTab) ->
                    NoSignalNotificationManager.updateServiceNotification(
                        this@NoSignalBackgroundService,
                        nextTitle,
                        nextBody,
                        nextTab
                    )
                }
            }
        }

        return START_NOT_STICKY
    }

    override fun onDestroy() {
        statusObserverJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun stopSelfCleanly() {
        statusObserverJob?.cancel()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun formatStatus(
        connectionState: P2pConnectionState,
        peers: List<ConnectedPeerProfile>
    ): Triple<String, String, String> {
        val count = peers.size
        return when {
            count == 1 -> Triple(
                "Active · 1 phone linked",
                "Zero internet needed · Ready for encrypted messages from ${peers.first().displayName}.",
                "family_chat"
            )
            count > 1 -> Triple(
                "Active · $count phones linked",
                "Zero internet needed · Ready to receive encrypted messages and invites.",
                "family_chat"
            )
            connectionState.isHostingGroup -> Triple(
                "Hosting group · Zero internet",
                "Waiting for nearby phones to join on Radar.",
                "radar"
            )
            connectionState.isConnected -> Triple(
                "Direct link active",
                "Completing encrypted handshake… zero internet needed.",
                "radar"
            )
            else -> Triple(
                "Ready · Zero internet",
                "Background receiving is on. Link phones on Radar to message live.",
                "home"
            )
        }
    }
}

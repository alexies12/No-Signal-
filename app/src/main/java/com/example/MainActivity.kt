package com.example

import android.Manifest
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.example.service.NoSignalBackgroundService
import com.example.service.NoSignalNotificationManager
import com.example.ui.screens.MainNavigator
import com.example.ui.theme.NoSignalTheme
import com.example.ui.viewmodel.NoSignalViewModel
import com.example.util.RequestRequiredPermissions
import com.example.util.hasNotificationPermission
import com.example.util.openAppSettings

class MainActivity : ComponentActivity() {

    private val meshViewModel: NoSignalViewModel by lazy {
        (application as NoSignalApp).meshViewModel
    }

    private val pendingOpenTab = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        )
        handleNotificationIntent(intent)

        setContent {
            NoSignalTheme {
                var hasNotifPermission by remember { mutableStateOf(hasNotificationPermission(this)) }
                var askedNotifOnce by rememberSaveable { mutableStateOf(false) }

                val notifLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestPermission()
                ) { granted ->
                    askedNotifOnce = true
                    hasNotifPermission = granted || hasNotificationPermission(this)
                    if (hasNotifPermission) {
                        meshViewModel.onNotificationPermissionGranted()
                    }
                }

                LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
                    val granted = hasNotificationPermission(this)
                    if (granted != hasNotifPermission) {
                        hasNotifPermission = granted
                        if (granted) meshViewModel.onNotificationPermissionGranted()
                    }
                }

                val requestNotifPermission: () -> Unit = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        val shouldShow = shouldShowRequestPermissionRationale(
                            Manifest.permission.POST_NOTIFICATIONS
                        )
                        if (askedNotifOnce && !hasNotifPermission && !shouldShow) {
                            openAppSettings(this)
                        } else {
                            notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    }
                }

                RequestRequiredPermissions(
                    onPermissionsChanged = { granted ->
                        meshViewModel.onPermissionStatusChanged(granted)
                    }
                ) { hasPermission, requestPermission ->
                    MainNavigator(
                        viewModel = meshViewModel,
                        hasNearbyPermission = hasPermission,
                        onRequestNearbyPermission = requestPermission,
                        hasNotificationPermission = hasNotifPermission,
                        onRequestNotificationPermission = requestNotifPermission,
                        openTabRequest = pendingOpenTab.value,
                        onOpenTabHandled = { pendingOpenTab.value = null }
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleNotificationIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        meshViewModel.setAppInForeground(true)
    }

    override fun onStop() {
        super.onStop()
        meshViewModel.setAppInForeground(false)
    }

    override fun onDestroy() {
        if (isFinishing && !meshViewModel.backgroundListeningEnabled.value) {
            NoSignalBackgroundService.stop(this)
            meshViewModel.stopListening()
        }
        super.onDestroy()
    }

    private fun handleNotificationIntent(intent: Intent?) {
        val tab = intent?.getStringExtra(NoSignalNotificationManager.EXTRA_OPEN_TAB)?.trim()
        if (!tab.isNullOrEmpty()) {
            pendingOpenTab.value = tab
            intent.removeExtra(NoSignalNotificationManager.EXTRA_OPEN_TAB)
        }
    }
}

package com.example

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.ui.screens.MainNavigator
import com.example.ui.theme.NoSignalTheme
import com.example.ui.viewmodel.NoSignalViewModel
import com.example.util.RequestRequiredPermissions

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        )
        setContent {
            NoSignalTheme {
                val viewModel: NoSignalViewModel = viewModel()
                RequestRequiredPermissions(
                    onPermissionsChanged = { granted ->
                        viewModel.onPermissionStatusChanged(granted)
                    }
                ) { hasPermission, requestPermission ->
                    MainNavigator(
                        viewModel = viewModel,
                        hasNearbyPermission = hasPermission,
                        onRequestNearbyPermission = requestPermission
                    )
                }
            }
        }
    }
}

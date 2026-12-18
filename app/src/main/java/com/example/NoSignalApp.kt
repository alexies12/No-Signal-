package com.example

import android.app.Application
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import com.example.data.transport.ApkTransferService
import com.example.service.NoSignalNotificationManager
import com.example.ui.viewmodel.NoSignalViewModel

/**
 * Holds a single application-scoped ViewModelStore so the Wi-Fi Direct listener, TCP server,
 * and peer session stay alive seamlessly between MainActivity and NoSignalBackgroundService.
 */
class NoSignalApp : Application(), ViewModelStoreOwner {

    override val viewModelStore: ViewModelStore = ViewModelStore()

    val meshViewModel: NoSignalViewModel by lazy {
        ViewModelProvider(
            this,
            ViewModelProvider.AndroidViewModelFactory.getInstance(this)
        )[NoSignalViewModel::class.java]
    }

    override fun onCreate() {
        super.onCreate()
        NoSignalNotificationManager.ensureChannels(this)
        Thread { ApkTransferService.clearStagedUpdates(this) }.start()
    }
}

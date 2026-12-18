package com.pocketlink.host

import android.app.Application
import com.pocketlink.host.service.HostDashboard
import com.pocketlink.host.activation.ActivationManager
import com.pocketlink.host.crypto.HostConfigStore

class PocketLinkApp : Application() {
    lateinit var configStore: HostConfigStore
        private set
    lateinit var activationManager: ActivationManager
        private set

    override fun onCreate() {
        super.onCreate()
        configStore = HostConfigStore(this)
        HostDashboard.initialize(this, configStore)
        activationManager = ActivationManager(this)
        activationManager.setPreferredMode(configStore.getPreferredBackend())
    }
}

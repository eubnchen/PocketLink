package com.pocketlink.host

import android.app.Application
import com.pocketlink.host.activation.ActivationManager
import com.pocketlink.host.controller.PairedRemoteStore
import com.pocketlink.host.crypto.AutoUnlockVault
import com.pocketlink.host.crypto.HostConfigStore
import com.pocketlink.host.service.HostDashboard

class PocketLinkApp : Application() {
    lateinit var configStore: HostConfigStore
        private set
    lateinit var activationManager: ActivationManager
        private set
    lateinit var autoUnlockVault: AutoUnlockVault
        private set
    lateinit var remoteStore: PairedRemoteStore
        private set

    override fun onCreate() {
        super.onCreate()
        configStore = HostConfigStore(this)
        autoUnlockVault = AutoUnlockVault(this)
        remoteStore = PairedRemoteStore(this)
        HostDashboard.initialize(this, configStore)
        activationManager = ActivationManager(this)
        activationManager.setPreferredMode(configStore.getPreferredBackend())
    }
}

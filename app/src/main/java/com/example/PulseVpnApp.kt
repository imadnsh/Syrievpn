package com.example

import android.app.Application
import com.example.data.ServerRepository
import com.example.data.VpnSettingsRepository
import com.example.vpn.SpeedTestEngine
import com.example.vpn.TunnelStateHolder

class AppContainer(application: Application) {
    val serverRepository = ServerRepository(application.applicationContext)
    val settingsRepository = VpnSettingsRepository(application.applicationContext)
    val speedTestEngine = SpeedTestEngine()
}

class PulseVpnApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        TunnelStateHolder.init(this)
        container = AppContainer(this)
    }
}

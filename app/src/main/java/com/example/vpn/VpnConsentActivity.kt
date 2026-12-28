package com.example.vpn

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts

/**
 * Invisible, zero-UI trampoline Activity used ONLY when Quick Settings tile or Widget needs:
 * 1) The system VPN permission dialog (`VpnService.prepare`), or
 * 2) A foreground-exempt context fallback if an OEM blocks background FGS start.
 *
 * Uses `Theme.Translucent.NoTitleBar` with `taskAffinity=""` and `excludeFromRecents="true"`
 * so PulseVPN's main UI NEVER opens or enters Recents.
 */
class VpnConsentActivity : ComponentActivity() {

    private var launched = false

    private val vpnPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            runCatching { PulseVpnService.startConnect(applicationContext) }
        }
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) return
        handleConsentAndStart()
    }

    private fun handleConsentAndStart() {
        if (launched) return
        launched = true
        val prepareIntent = VpnService.prepare(this)
        if (prepareIntent != null) {
            vpnPermissionLauncher.launch(prepareIntent)
        } else {
            runCatching { PulseVpnService.startConnect(applicationContext) }
            finish()
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }

    companion object {
        fun createLaunchIntent(context: Context): Intent =
            Intent(context, VpnConsentActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_NO_ANIMATION or
                    Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
            }
    }
}

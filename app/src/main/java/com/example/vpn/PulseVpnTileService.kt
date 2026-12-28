package com.example.vpn

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.VpnService
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.annotation.RequiresApi
import com.example.MainActivity
import com.example.R
import com.example.data.PsiphonConstants
import com.example.data.TunnelStatus
import com.example.widget.PulseVpnWidgetProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Native Android Quick Settings (notification shade) toggle tile for PulseVPN.
 * Lets the user connect/disconnect in one tap directly from the top panel on Android 7+.
 */
@RequiresApi(Build.VERSION_CODES.N)
class PulseVpnTileService : TileService() {

    private var scope: CoroutineScope? = null
    private var collectorJob: Job? = null

    override fun onStartListening() {
        super.onStartListening()
        refreshTile()
        val s = scope ?: CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate).also { scope = it }
        collectorJob?.cancel()
        collectorJob = s.launch {
            TunnelStateHolder.metrics.collectLatest { refreshTile() }
        }
    }

    override fun onStopListening() {
        collectorJob?.cancel()
        collectorJob = null
        scope?.cancel()
        scope = null
        super.onStopListening()
    }

    override fun onClick() {
        super.onClick()
        val status = TunnelStateHolder.metrics.value.status
        when (status) {
            TunnelStatus.CONNECTED,
            TunnelStatus.CONNECTING,
            TunnelStatus.RECONNECTING,
            -> {
                PulseVpnService.sendDisconnect(applicationContext)
                refreshTile(overrideStatus = TunnelStatus.STOPPING)
            }
            TunnelStatus.STOPPING -> Unit
            TunnelStatus.DISCONNECTED,
            TunnelStatus.ERROR,
            -> {
                val prepareIntent = VpnService.prepare(applicationContext)
                if (prepareIntent == null) {
                    PulseVpnService.startConnect(applicationContext)
                    refreshTile(overrideStatus = TunnelStatus.CONNECTING)
                } else {
                    openAppForConsent()
                }
            }
        }
    }

    private fun openAppForConsent() {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(PulseVpnWidgetProvider.EXTRA_AUTO_CONNECT, true)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val pending = PendingIntent.getActivity(
                this,
                4042,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            startActivityAndCollapse(pending)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    private fun refreshTile(overrideStatus: TunnelStatus? = null) {
        val tile = qsTile ?: return
        val m = TunnelStateHolder.metrics.value
        val status = overrideStatus ?: m.status
        val regionCode = m.activeRegion.ifBlank { "" }
        val regionLabel = if (regionCode.isNotBlank() && regionCode != "AUTO") {
            PsiphonConstants.regionName(regionCode)
        } else {
            "Protected"
        }

        tile.label = getString(R.string.qs_tile_label)
        when (status) {
            TunnelStatus.CONNECTED -> {
                tile.state = Tile.STATE_ACTIVE
                tile.icon = Icon.createWithResource(this, R.drawable.ic_qs_vpn_on)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.subtitle = regionLabel
                }
            }
            TunnelStatus.CONNECTING,
            TunnelStatus.RECONNECTING,
            -> {
                tile.state = Tile.STATE_UNAVAILABLE
                tile.icon = Icon.createWithResource(this, R.drawable.ic_qs_vpn_off)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.subtitle = getString(R.string.vpn_status_connecting)
                }
            }
            TunnelStatus.STOPPING -> {
                tile.state = Tile.STATE_UNAVAILABLE
                tile.icon = Icon.createWithResource(this, R.drawable.ic_qs_vpn_off)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.subtitle = getString(R.string.vpn_status_stopping)
                }
            }
            TunnelStatus.DISCONNECTED,
            TunnelStatus.ERROR,
            -> {
                tile.state = Tile.STATE_INACTIVE
                tile.icon = Icon.createWithResource(this, R.drawable.ic_qs_vpn_off)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.subtitle = getString(R.string.qs_tile_subtitle_off)
                }
            }
        }
        runCatching { tile.updateTile() }
    }

    companion object {
        fun requestUpdate(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                runCatching {
                    requestListeningState(
                        context,
                        ComponentName(context, PulseVpnTileService::class.java),
                    )
                }
            }
        }
    }
}

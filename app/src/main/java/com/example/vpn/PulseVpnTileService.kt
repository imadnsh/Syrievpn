package com.example.vpn

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.graphics.drawable.Icon
import android.net.VpnService
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.annotation.RequiresApi
import com.example.R
import com.example.data.PsiphonConstants
import com.example.data.TunnelStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

internal enum class QuickTileClickAction {
    CONNECT,
    DISCONNECT,
    IGNORE,
}

internal object QuickTilePolicy {
    fun actionForClick(status: TunnelStatus): QuickTileClickAction = when (status) {
        TunnelStatus.CONNECTED,
        TunnelStatus.CONNECTING,
        TunnelStatus.RECONNECTING,
        -> QuickTileClickAction.DISCONNECT
        TunnelStatus.STOPPING -> QuickTileClickAction.IGNORE
        TunnelStatus.DISCONNECTED,
        TunnelStatus.ERROR,
        -> QuickTileClickAction.CONNECT
    }

    /**
     * Never return Tile.STATE_UNAVAILABLE during CONNECTING/RECONNECTING because Android
     * disables clicks on STATE_UNAVAILABLE tiles, preventing one-tap cancel/disconnect.
     */
    fun tileStateFor(status: TunnelStatus): Int = when (status) {
        TunnelStatus.CONNECTED,
        TunnelStatus.CONNECTING,
        TunnelStatus.RECONNECTING,
        -> Tile.STATE_ACTIVE
        TunnelStatus.STOPPING,
        TunnelStatus.DISCONNECTED,
        TunnelStatus.ERROR,
        -> Tile.STATE_INACTIVE
    }
}

/**
 * Native Android Quick Settings (notification shade) instant toggle tile for PulseVPN.
 * Tapping connects or disconnects directly in the background without opening the app UI.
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
        when (QuickTilePolicy.actionForClick(status)) {
            QuickTileClickAction.DISCONNECT -> {
                PulseVpnService.sendDisconnect(applicationContext)
                refreshTile(overrideStatus = TunnelStatus.STOPPING)
            }
            QuickTileClickAction.IGNORE -> Unit
            QuickTileClickAction.CONNECT -> {
                val prepareIntent = VpnService.prepare(applicationContext)
                if (prepareIntent == null) {
                    val startedDirect = runCatching {
                        PulseVpnService.startConnect(applicationContext)
                    }.isSuccess
                    if (startedDirect) {
                        refreshTile(overrideStatus = TunnelStatus.CONNECTING)
                    } else {
                        launchConsentDialogAfterUnlockIfNeeded()
                    }
                } else {
                    launchConsentDialogAfterUnlockIfNeeded()
                }
            }
        }
    }

    private fun launchConsentDialogAfterUnlockIfNeeded() {
        if (isLocked) {
            unlockAndRun { launchTransparentConsent() }
        } else {
            launchTransparentConsent()
        }
    }

    private fun launchTransparentConsent() {
        val intent = VpnConsentActivity.createLaunchIntent(this)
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
            getString(R.string.vpn_status_connected)
        }

        val label = getString(R.string.qs_tile_label)
        tile.label = label
        tile.state = QuickTilePolicy.tileStateFor(status)

        when (status) {
            TunnelStatus.CONNECTED -> {
                tile.icon = Icon.createWithResource(this, R.drawable.ic_qs_vpn_on)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.subtitle = regionLabel
                }
                tile.contentDescription = "$label • $regionLabel"
            }
            TunnelStatus.CONNECTING,
            TunnelStatus.RECONNECTING,
            -> {
                tile.icon = Icon.createWithResource(this, R.drawable.ic_qs_vpn_on)
                val connectingText = getString(R.string.vpn_status_connecting)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.subtitle = connectingText
                }
                tile.contentDescription = "$label • $connectingText"
            }
            TunnelStatus.STOPPING -> {
                tile.icon = Icon.createWithResource(this, R.drawable.ic_qs_vpn_off)
                val stoppingText = getString(R.string.vpn_status_stopping)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.subtitle = stoppingText
                }
                tile.contentDescription = "$label • $stoppingText"
            }
            TunnelStatus.DISCONNECTED,
            TunnelStatus.ERROR,
            -> {
                tile.icon = Icon.createWithResource(this, R.drawable.ic_qs_vpn_off)
                val offText = getString(R.string.qs_tile_subtitle_off)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.subtitle = offText
                }
                tile.contentDescription = "$label • $offText"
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

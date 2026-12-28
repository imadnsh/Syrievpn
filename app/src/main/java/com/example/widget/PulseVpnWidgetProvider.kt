package com.example.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.view.View
import android.widget.RemoteViews
import com.example.MainActivity
import com.example.R
import com.example.data.PsiphonConstants
import com.example.data.TunnelStatus
import com.example.vpn.PulseVpnService
import com.example.vpn.TunnelStateHolder

class PulseVpnWidgetProvider : AppWidgetProvider() {

    companion object {
        const val ACTION_TOGGLE_VPN = "com.example.widget.ACTION_TOGGLE_VPN"
        const val EXTRA_AUTO_CONNECT = "com.example.extra.AUTO_CONNECT"

        fun updateAll(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val component = ComponentName(context, PulseVpnWidgetProvider::class.java)
            val ids = manager.getAppWidgetIds(component)
            if (ids.isEmpty()) return
            for (id in ids) {
                manager.updateAppWidget(id, buildRemoteViews(context))
            }
        }

        private fun buildRemoteViews(context: Context): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_pulse_vpn)
            val metrics = TunnelStateHolder.metrics.value

            when (metrics.status) {
                TunnelStatus.CONNECTED -> {
                    val regionCode = metrics.activeRegion.takeIf { it.isNotBlank() && it != "AUTO" }.orEmpty()
                    val serverSubtitle = metrics.activeServerLabel.ifBlank {
                        PsiphonConstants.regionName(regionCode)
                    }
                    views.setInt(R.id.widget_root, "setBackgroundResource", R.drawable.widget_bg_connected)
                    views.setImageViewResource(R.id.widget_lock_icon, R.drawable.ic_widget_lock_closed)
                    views.setTextViewText(R.id.widget_title, "Fastest server")
                    views.setTextViewText(R.id.widget_subtitle, serverSubtitle)
                    views.setViewVisibility(R.id.widget_subtitle, View.VISIBLE)
                    if (regionCode.isNotBlank()) {
                        views.setTextViewText(R.id.widget_flag_badge, PsiphonConstants.regionFlag(regionCode))
                        views.setViewVisibility(R.id.widget_flag_badge, View.VISIBLE)
                    } else {
                        views.setViewVisibility(R.id.widget_flag_badge, View.GONE)
                    }
                    views.setTextViewText(R.id.widget_action_button, context.getString(R.string.vpn_action_disconnect))
                    views.setInt(R.id.widget_action_button, "setBackgroundResource", R.drawable.widget_btn_disconnect)
                }

                TunnelStatus.CONNECTING, TunnelStatus.RECONNECTING, TunnelStatus.STOPPING -> {
                    views.setInt(R.id.widget_root, "setBackgroundResource", R.drawable.widget_bg_connecting)
                    views.setImageViewResource(R.id.widget_lock_icon, R.drawable.ic_widget_lock_connecting)
                    views.setTextViewText(R.id.widget_title, "Fastest server")
                    views.setTextViewText(
                        R.id.widget_subtitle,
                        if (metrics.status == TunnelStatus.STOPPING) "Disconnecting..." else "Connecting...",
                    )
                    views.setViewVisibility(R.id.widget_subtitle, View.VISIBLE)
                    views.setViewVisibility(R.id.widget_flag_badge, View.GONE)
                    views.setTextViewText(R.id.widget_action_button, "Cancel")
                    views.setInt(R.id.widget_action_button, "setBackgroundResource", R.drawable.widget_btn_connecting)
                }

                TunnelStatus.DISCONNECTED, TunnelStatus.ERROR -> {
                    views.setInt(R.id.widget_root, "setBackgroundResource", R.drawable.widget_bg_disconnected)
                    views.setImageViewResource(R.id.widget_lock_icon, R.drawable.ic_widget_lock_open)
                    views.setTextViewText(R.id.widget_title, "Fastest server")
                    if (metrics.status == TunnelStatus.ERROR) {
                        views.setTextViewText(R.id.widget_subtitle, "Tap to retry")
                        views.setViewVisibility(R.id.widget_subtitle, View.VISIBLE)
                    } else {
                        views.setViewVisibility(R.id.widget_subtitle, View.GONE)
                    }
                    views.setViewVisibility(R.id.widget_flag_badge, View.GONE)
                    views.setTextViewText(R.id.widget_action_button, "Connect")
                    views.setInt(R.id.widget_action_button, "setBackgroundResource", R.drawable.widget_btn_connect)
                }
            }

            // Tapping the card opens the app
            val openAppIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
            val openPending = PendingIntent.getActivity(
                context,
                10,
                openAppIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            views.setOnClickPendingIntent(R.id.widget_root, openPending)

            // Tapping the pill button toggles VPN directly
            val toggleIntent = Intent(context, PulseVpnWidgetProvider::class.java).apply {
                action = ACTION_TOGGLE_VPN
            }
            val togglePending = PendingIntent.getBroadcast(
                context,
                11,
                toggleIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            views.setOnClickPendingIntent(R.id.widget_action_button, togglePending)

            return views
        }
    }

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        for (id in appWidgetIds) {
            appWidgetManager.updateAppWidget(id, buildRemoteViews(context))
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_TOGGLE_VPN) {
            val status = TunnelStateHolder.metrics.value.status
            when (status) {
                TunnelStatus.CONNECTED, TunnelStatus.CONNECTING, TunnelStatus.RECONNECTING -> {
                    PulseVpnService.sendDisconnect(context)
                }
                TunnelStatus.STOPPING -> Unit
                TunnelStatus.DISCONNECTED, TunnelStatus.ERROR -> {
                    val prepareIntent = VpnService.prepare(context)
                    if (prepareIntent != null) {
                        // VPN consent needed — open app and auto-trigger consent flow
                        val launch = Intent(context, MainActivity::class.java).apply {
                            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                            putExtra(EXTRA_AUTO_CONNECT, true)
                        }
                        context.startActivity(launch)
                    } else {
                        PulseVpnService.startConnect(context)
                    }
                }
            }
            updateAll(context)
        }
    }
}

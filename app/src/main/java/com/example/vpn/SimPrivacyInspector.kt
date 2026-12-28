package com.example.vpn

import android.content.Context
import android.provider.Settings
import android.telephony.TelephonyManager

/**
 * Zero-permission inspector showing what SIM / carrier metadata other Android apps
 * can still read via TelephonyManager, plus an honest SIM Stealth Score.
 *
 * Non-root Android prohibits third-party apps from spoofing or encrypting TelephonyManager
 * values system-wide. This module audits real exposure and pairs with strict tunnel-side
 * carrier DNS/UDP blocking plus a one-tap shortcut to Airplane Mode settings.
 */
object SimPrivacyInspector {

    data class SimExposureReport(
        val simPresent: Boolean,
        val simCountryIso: String,
        val networkCountryIso: String,
        val carrierName: String,
        val airplaneModeOn: Boolean,
        val stealthScore: Int,
        val riskLabel: String,
        val exposedSummary: String,
    )

    fun inspect(
        context: Context,
        vpnConnected: Boolean,
        fullDeviceTunnel: Boolean,
        udpBypassDisabled: Boolean,
        simShieldEnabled: Boolean,
    ): SimExposureReport {
        val tm = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
        val airplaneModeOn = runCatching {
            Settings.Global.getInt(context.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) == 1
        }.getOrDefault(false)

        val simState = runCatching { tm?.simState ?: TelephonyManager.SIM_STATE_UNKNOWN }
            .getOrDefault(TelephonyManager.SIM_STATE_UNKNOWN)
        val simPresent = simState == TelephonyManager.SIM_STATE_READY ||
            simState == TelephonyManager.SIM_STATE_PIN_REQUIRED ||
            simState == TelephonyManager.SIM_STATE_PUK_REQUIRED ||
            simState == TelephonyManager.SIM_STATE_NETWORK_LOCKED

        val simCountry = runCatching { tm?.simCountryIso?.uppercase().orEmpty() }.getOrDefault("")
        val netCountry = runCatching { tm?.networkCountryIso?.uppercase().orEmpty() }.getOrDefault("")
        val carrier = runCatching { tm?.simOperatorName?.trim().orEmpty() }.getOrDefault("")

        val score = computeStealthScore(
            simPresent = simPresent,
            airplaneModeOn = airplaneModeOn,
            vpnConnected = vpnConnected,
            fullDeviceTunnel = fullDeviceTunnel,
            udpBypassDisabled = udpBypassDisabled,
            simShieldEnabled = simShieldEnabled,
        )

        val riskLabel = when {
            score >= 85 -> "LOW RISK"
            score >= 60 -> "MODERATE"
            else -> "EXPOSED"
        }

        val exposedSummary = buildString {
            if (airplaneModeOn) {
                append("Airplane ON • Cell radio hidden")
            } else if (netCountry.isNotBlank()) {
                append("Network: $netCountry")
            } else {
                append("Network: Unknown")
            }
            if (simPresent && simCountry.isNotBlank()) {
                append(" • SIM: $simCountry")
            } else if (!simPresent) {
                append(" • No active SIM")
            }
            if (carrier.isNotBlank()) {
                append(" ($carrier)")
            }
        }

        return SimExposureReport(
            simPresent = simPresent,
            simCountryIso = simCountry,
            networkCountryIso = netCountry,
            carrierName = carrier,
            airplaneModeOn = airplaneModeOn,
            stealthScore = score,
            riskLabel = riskLabel,
            exposedSummary = exposedSummary,
        )
    }

    /**
     * Honest stealth score (0..100). Never claims 100 while a physical SIM is present
     * on non-rooted Android because apps can still query getSimCountryIso().
     */
    fun computeStealthScore(
        simPresent: Boolean,
        airplaneModeOn: Boolean,
        vpnConnected: Boolean,
        fullDeviceTunnel: Boolean,
        udpBypassDisabled: Boolean,
        simShieldEnabled: Boolean,
    ): Int {
        var score = 0
        if (vpnConnected) score += 25
        if (fullDeviceTunnel) score += 15
        if (udpBypassDisabled) score += 15
        if (simShieldEnabled) score += 15
        if (airplaneModeOn) score += 20
        if (!simPresent) score += 10
        return score.coerceIn(0, 100)
    }
}

package com.example.data

object PsiphonConstants {
    // Exact values extracted from imadnsh/Psiphone_copy EmbeddedValues.java
    const val CLIENT_VERSION = "453"
    const val SPONSOR_ID = "1BC527D3D09985CF"
    const val PROPAGATION_CHANNEL_ID = "92AACC5BABE0944C"
    const val SERVER_ENTRY_SIGNATURE_PUBLIC_KEY = "sHuUVTWaRyh5pZwy4UguSgkwmBe0EHtJJkoF5WrxmvA="
    const val SERVER_ENTRY_EXCHANGE_OBFUSCATION_KEY = "DpXzloJk1Hw6aSzmKKky0xcahsEHubch81Mi6K0XMlU="

    data class RegionInfo(val name: String, val flag: String)

    val REGIONS: Map<String, RegionInfo> = mapOf(
        "US" to RegionInfo("United States", "🇺🇸"),
        "DE" to RegionInfo("Germany", "🇩🇪"),
        "GB" to RegionInfo("United Kingdom", "🇬🇧"),
        "CA" to RegionInfo("Canada", "🇨🇦"),
        "NL" to RegionInfo("Netherlands", "🇳🇱"),
        "PL" to RegionInfo("Poland", "🇵🇱"),
        "ES" to RegionInfo("Spain", "🇪🇸"),
        "IN" to RegionInfo("India", "🇮🇳"),
        "SE" to RegionInfo("Sweden", "🇸🇪"),
        "SG" to RegionInfo("Singapore", "🇸🇬"),
        "RS" to RegionInfo("Serbia", "🇷🇸"),
        "IT" to RegionInfo("Italy", "🇮🇹"),
        "JP" to RegionInfo("Japan", "🇯🇵"),
        "FR" to RegionInfo("France", "🇫🇷"),
        "AT" to RegionInfo("Austria", "🇦🇹"),
        "BE" to RegionInfo("Belgium", "🇧🇪"),
        "CH" to RegionInfo("Switzerland", "🇨🇭"),
        "NO" to RegionInfo("Norway", "🇳🇴"),
        "IE" to RegionInfo("Ireland", "🇮🇪"),
        "LT" to RegionInfo("Lithuania", "🇱🇹"),
        "AU" to RegionInfo("Australia", "🇦🇺"),
        "DK" to RegionInfo("Denmark", "🇩🇰"),
        "CZ" to RegionInfo("Czechia", "🇨🇿"),
        "RO" to RegionInfo("Romania", "🇷🇴"),
        "ID" to RegionInfo("Indonesia", "🇮🇩"),
        "FI" to RegionInfo("Finland", "🇫🇮"),
    )

    fun regionName(code: String): String =
        if (code.isBlank()) "Fastest Auto" else REGIONS[code.uppercase()]?.name ?: code.uppercase()

    fun regionFlag(code: String): String =
        if (code.isBlank()) "⚡" else REGIONS[code.uppercase()]?.flag ?: "🌐"
}

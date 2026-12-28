package com.example.data

import android.content.Context
import android.content.pm.PackageManager

data class GameProfile(
    val id: String,
    val name: String,
    val category: String,
    val packageNames: List<String>,
    val udpPorts: String,
    val recommendedRegion: String,
    val recommendedMtu: Int,
    val isFavorite: Boolean = false,
    val serverRegions: List<String> = listOf(recommendedRegion),
    val tuningNote: String = "",
    val installedPackage: String? = null,
) {
    val isInstalled: Boolean get() = installedPackage != null
}

object GameCatalog {
    val PRIORITY_IDS = setOf("pubgm", "wildrift")

    val ALL: List<GameProfile> = listOf(
        GameProfile(
            id = "pubgm",
            name = "PUBG Mobile",
            category = "Battle Royale",
            packageNames = listOf(
                "com.tencent.ig",
                "com.pubg.imobile",
                "com.pubg.krmobile",
                "com.rekoo.pubgm",
                "com.vng.pubgmobile",
                "com.tencent.igfit",
            ),
            udpPorts = "7086–7995, 10012–17500, 20000–20002",
            recommendedRegion = "BE",
            recommendedMtu = 1320,
            isFavorite = true,
            serverRegions = listOf("BE", "NL", "DE", "GB", "SG"),
            tuningNote = "Single-IP 1x lock • BE/AMS 124ms • Optional direct UDP toggle available",
        ),
        GameProfile(
            id = "wildrift",
            name = "Wild Rift",
            category = "MOBA",
            packageNames = listOf(
                "com.riotgames.league.wildrift",
                "com.riotgames.league.wildriftvn",
                "com.riotgames.league.wildrifttw",
            ),
            udpPorts = "2099, 5000–5500, 5222–5223, 8080",
            recommendedRegion = "BE",
            recommendedMtu = 1320,
            isFavorite = true,
            serverRegions = listOf("BE", "NL", "DE", "FR", "GB"),
            tuningNote = "Single-IP 1x lock + Zero-Leak UDP OFF (prevents SY leak & Riot 100013)",
        ),
        GameProfile(
            id = "codm",
            name = "Call of Duty Mobile",
            category = "FPS",
            packageNames = listOf("com.activision.callofduty.shooter", "com.garena.game.codm"),
            udpPorts = "3074, 7500–7599, 27014–27050",
            recommendedRegion = "DE",
            recommendedMtu = 1360,
        ),
        GameProfile(
            id = "freefire",
            name = "Free Fire / MAX",
            category = "Battle Royale",
            packageNames = listOf("com.dts.freefireth", "com.dts.freefiremax"),
            udpPorts = "7006–7999, 10001–10100",
            recommendedRegion = "DE",
            recommendedMtu = 1320,
        ),
        GameProfile(
            id = "mlbb",
            name = "Mobile Legends",
            category = "MOBA",
            packageNames = listOf("com.mobile.legends"),
            udpPorts = "5000–5221, 5500–5700, 30000–30500",
            recommendedRegion = "SG",
            recommendedMtu = 1360,
        ),
        GameProfile(
            id = "roblox",
            name = "Roblox",
            category = "Sandbox",
            packageNames = listOf("com.roblox.client"),
            udpPorts = "49152–65535",
            recommendedRegion = "NL",
            recommendedMtu = 1400,
        ),
        GameProfile(
            id = "brawlstars",
            name = "Brawl Stars",
            category = "Arena",
            packageNames = listOf("com.supercell.brawlstars"),
            udpPorts = "9339",
            recommendedRegion = "FI",
            recommendedMtu = 1360,
        ),
        GameProfile(
            id = "clashroyale",
            name = "Clash Royale",
            category = "Strategy",
            packageNames = listOf("com.supercell.clashroyale"),
            udpPorts = "9339",
            recommendedRegion = "FI",
            recommendedMtu = 1360,
        ),
        GameProfile(
            id = "genshin",
            name = "Genshin Impact",
            category = "Action RPG",
            packageNames = listOf("com.miHoYo.GenshinImpact"),
            udpPorts = "22101–22102",
            recommendedRegion = "DE",
            recommendedMtu = 1400,
        ),
        GameProfile(
            id = "fortnite",
            name = "Fortnite",
            category = "Battle Royale",
            packageNames = listOf("com.epicgames.fortnite"),
            udpPorts = "9000–9100",
            recommendedRegion = "GB",
            recommendedMtu = 1380,
        ),
        GameProfile(
            id = "efootball",
            name = "eFootball",
            category = "Sports",
            packageNames = listOf("jp.konami.pesam"),
            udpPorts = "5730–5739, 30000–31000",
            recommendedRegion = "DE",
            recommendedMtu = 1360,
        ),
        GameProfile(
            id = "fcmobile",
            name = "EA Sports FC Mobile",
            category = "Sports",
            packageNames = listOf("com.ea.gp.fifamobile"),
            udpPorts = "3659, 9000–9999",
            recommendedRegion = "GB",
            recommendedMtu = 1360,
        ),
        GameProfile(
            id = "hok",
            name = "Honor of Kings",
            category = "MOBA",
            packageNames = listOf("com.levelinfinite.sgameGlobal"),
            udpPorts = "10000–12000",
            recommendedRegion = "SG",
            recommendedMtu = 1360,
        ),
        GameProfile(
            id = "minecraft",
            name = "Minecraft",
            category = "Sandbox",
            packageNames = listOf("com.mojang.minecraftpe"),
            udpPorts = "19132–19133",
            recommendedRegion = "NL",
            recommendedMtu = 1400,
        ),
    )

    fun detectInstalled(context: Context): List<GameProfile> {
        val pm = context.packageManager
        return ALL.map { game ->
            val foundPkg = game.packageNames.firstOrNull { pkg ->
                runCatching {
                    pm.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(0))
                }.recoverCatching {
                    @Suppress("DEPRECATION")
                    pm.getPackageInfo(pkg, 0)
                }.isSuccess
            }
            game.copy(installedPackage = foundPkg)
        }.sortedWith(
            compareByDescending<GameProfile> { it.isFavorite }
                .thenByDescending { it.isInstalled }
                .thenBy { it.name },
        )
    }
}

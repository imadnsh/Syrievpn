package com.example.vpn

/**
 * Pure-Kotlin DNS wire-format parser, synthetic response builder, and conservative
 * stealth ad / carrier-leak domain filter.
 *
 * Design principles:
 * - Zero false positives: safe allowlist is checked FIRST so logins, CDNs, payments,
 *   YouTube streams, ChatGPT/OpenAI, and PUBG Mobile / Wild Rift never break.
 * - Anti-adblock friendly: omits core site scripts and common adblock-wall bait domains
 *   to reduce "please disable your ad blocker" warnings (note: no DNS blocker can
 *   guarantee 100% invisibility against every site's client-side JavaScript probes).
 * - Fast-fail synthetic DNS replies (0.0.0.0 for A, empty NODATA for AAAA/HTTPS/SVCB)
 *   prevent connection hangs and retry storms.
 */
object StealthAdBlocker {

    private const val DNS_HEADER_LEN = 12
    private const val TYPE_A = 1
    private const val TYPE_AAAA = 28
    private const val TYPE_SVCB = 64
    private const val TYPE_HTTPS = 65

    // Checked FIRST — never block these domains or any of their subdomains.
    private val SAFE_ALLOWLIST_SUFFIXES = setOf(
        // Games & auth (PUBG Mobile, Wild Rift, Riot, Tencent, Supercell, etc.)
        "tencent.com",
        "tencent-cloud.net",
        "pubgmobile.com",
        "krafton.com",
        "riotgames.com",
        "riotcdn.net",
        "riot.com",
        "pvp.net",
        "rgpub.io",
        "wildrift.leagueoflegends.com",
        "leagueoflegends.com",
        "levelinfinite.com",
        "proximabeta.com",
        "garena.com",
        "supercell.com",
        "steampowered.com",
        "epicgames.com",
        // AI & Productivity
        "openai.com",
        "chatgpt.com",
        "oaistatic.com",
        "oaiusercontent.com",
        "anthropic.com",
        "claude.ai",
        "github.com",
        "githubusercontent.com",
        // Core platforms, auth, payments, video streams, CDNs
        "googleapis.com",
        "gstatic.com",
        "googleusercontent.com",
        "googlevideo.com",
        "youtube.com",
        "ytimg.com",
        "accounts.google.com",
        "play.google.com",
        "apple.com",
        "icloud.com",
        "microsoft.com",
        "live.com",
        "cloudflare.com",
        "cloudflare-dns.com",
        "akamaihd.net",
        "fastly.net",
        "stripe.com",
        "paypal.com",
        "whatsapp.com",
        "whatsapp.net",
        "telegram.org",
        "discord.com",
        "discordapp.com",
        // Common anti-adblock / consent / font domains kept reachable to avoid walls
        "fonts.googleapis.com",
        "fonts.gstatic.com",
        "recaptcha.net",
        "hcaptcha.com",
        "challenges.cloudflare.com",
        "fundingchoicesmessages.google.com",
        "googlesyndication.com",
    )

    // Conservative high-confidence ad networks, popunders, interstitials & pure trackers.
    private val STEALTH_AD_BLOCK_SUFFIXES = setOf(
        "doubleclick.net",
        "googleadservices.com",
        "adservice.google.com",
        "adnxs.com",
        "popads.net",
        "popcash.net",
        "propellerads.com",
        "exoclick.com",
        "exosrv.com",
        "syndication.exoclick.com",
        "adsterra.com",
        "highperformanceformat.com",
        "highcpmgate.com",
        "profitableratecpm.com",
        "taboola.com",
        "outbrain.com",
        "mgid.com",
        "revcontent.com",
        "zergnet.com",
        "criteo.com",
        "criteo.net",
        "scorecardresearch.com",
        "quantserve.com",
        "moatads.com",
        "adsrvr.org",
        "rubiconproject.com",
        "pubmatic.com",
        "openx.net",
        "casalemedia.com",
        "contextweb.com",
        "bidswitch.net",
        "smartadserver.com",
        "sharethrough.com",
        "teads.tv",
        "spotxchange.com",
        "adroll.com",
        "adform.net",
        "demdex.net",
        "krxd.net",
        "bluekai.com",
        "rlcdn.com",
        "agkn.com",
        "mathtag.com",
        "turn.com",
        "zedo.com",
        "serving-sys.com",
        "advertising.com",
        "adcolony.com",
        "tapjoy.com",
        "vungle.com",
        "chartboost.com",
        "inmobi.com",
        "juicyads.com",
        "trafficjunky.net",
        "clickadu.com",
        "hilltopads.net",
        "monetag.com",
        "alwingulla.com",
        "onclkds.com",
        "an.yandex.ru",
        "yandexadexchange.net",
        "ad.mail.ru",
    )

    // Third-party carrier/MNO header-enrichment & silent cell-tower ad/location trackers.
    // Never blocks core OS GPS/maps or banking/telecom portals.
    private val CARRIER_LEAK_BLOCK_SUFFIXES = setOf(
        "opencellid.org",
        "unwiredlabs.com",
        "mylnikov.org",
        "skyhookwireless.com",
        "cellmapper.net",
        "deviceatlas.com",
        "ip-api.com",
        "ipinfo.io",
        "ipify.org",
        "geoplugin.net",
        "freegeoip.app",
        "extreme-ip-lookup.com",
        "ipgeolocation.io",
        "ipstack.com",
        "location-tracking.net",
        "mobikok.com",
        "enrich.mobile",
    )

    fun extractQueryDomain(query: ByteArray): String? {
        if (query.size <= DNS_HEADER_LEN + 4) return null
        val labels = ArrayList<String>(6)
        var offset = DNS_HEADER_LEN
        var steps = 0
        while (offset < query.size && steps < 64) {
            steps++
            val len = query[offset].toInt() and 0xFF
            if (len == 0) break
            // Reject compression pointers in the question section for safety
            if ((len and 0xC0) != 0) return null
            offset++
            if (offset + len > query.size) return null
            val label = String(query, offset, len, Charsets.US_ASCII)
            if (label.isEmpty()) return null
            labels.add(label)
            offset += len
        }
        return if (labels.isEmpty()) null else labels.joinToString(".").lowercase()
    }

    fun extractQueryType(query: ByteArray): Int {
        val endOffset = findQuestionEndOffset(query) ?: return -1
        if (endOffset + 2 > query.size) return -1
        return ((query[endOffset].toInt() and 0xFF) shl 8) or (query[endOffset + 1].toInt() and 0xFF)
    }

    fun isSafeAllowlisted(domain: String): Boolean {
        val normalized = normalizeDomain(domain) ?: return false
        return matchesAnySuffix(normalized, SAFE_ALLOWLIST_SUFFIXES)
    }

    fun shouldBlockAdDomain(domain: String): Boolean {
        val normalized = normalizeDomain(domain) ?: return false
        if (matchesAnySuffix(normalized, SAFE_ALLOWLIST_SUFFIXES)) return false
        return matchesAnySuffix(normalized, STEALTH_AD_BLOCK_SUFFIXES)
    }

    fun shouldBlockCarrierLeakDomain(domain: String): Boolean {
        val normalized = normalizeDomain(domain) ?: return false
        if (matchesAnySuffix(normalized, SAFE_ALLOWLIST_SUFFIXES)) return false
        return matchesAnySuffix(normalized, CARRIER_LEAK_BLOCK_SUFFIXES)
    }

    /**
     * Synthesizes a valid RFC 1035 DNS reply for a blocked domain:
     * - A query (1): NOERROR with single 0.0.0.0 answer (TTL 60s)
     * - AAAA (28) / SVCB (64) / HTTPS (65) / others: NOERROR with 0 answers (clean NODATA)
     */
    fun buildBlockedDnsResponse(query: ByteArray): ByteArray? {
        val questionEnd = findQuestionEndOffset(query) ?: return null
        val qEndTotal = questionEnd + 4 // QTYPE (2) + QCLASS (2)
        if (qEndTotal > query.size) return null

        val qType = ((query[questionEnd].toInt() and 0xFF) shl 8) or (query[questionEnd + 1].toInt() and 0xFF)
        val returnZeroA = qType == TYPE_A
        val answerLen = if (returnZeroA) 16 else 0
        val resp = ByteArray(qEndTotal + answerLen)

        // Transaction ID
        resp[0] = query[0]
        resp[1] = query[1]
        // Flags: QR=1, Opcode=0, AA=0, TC=0, RD=copied, RA=1, Z=0, RCODE=0 (NOERROR)
        val rd = query[2].toInt() and 0x01
        resp[2] = (0x80 or rd).toByte()
        resp[3] = 0x80.toByte()
        // QDCOUNT = 1
        resp[4] = 0x00
        resp[5] = 0x01
        // ANCOUNT = 1 for A, 0 for AAAA/HTTPS/SVCB
        resp[6] = 0x00
        resp[7] = if (returnZeroA) 0x01 else 0x00
        // NSCOUNT = 0, ARCOUNT = 0 (already 0)

        // Copy exact Question section verbatim
        System.arraycopy(query, DNS_HEADER_LEN, resp, DNS_HEADER_LEN, qEndTotal - DNS_HEADER_LEN)

        if (returnZeroA) {
            var p = qEndTotal
            // Pointer to QNAME at offset 12 (0xC00C)
            resp[p++] = 0xC0.toByte()
            resp[p++] = 0x0C.toByte()
            // TYPE A (0x0001)
            resp[p++] = 0x00
            resp[p++] = 0x01
            // CLASS IN (0x0001)
            resp[p++] = 0x00
            resp[p++] = 0x01
            // TTL 60 seconds
            resp[p++] = 0x00
            resp[p++] = 0x00
            resp[p++] = 0x00
            resp[p++] = 0x3C
            // RDLENGTH = 4
            resp[p++] = 0x00
            resp[p++] = 0x04
            // RDATA = 0.0.0.0
            resp[p++] = 0x00
            resp[p++] = 0x00
            resp[p++] = 0x00
            resp[p] = 0x00
        }
        // Explicitly silence unused-constant warnings for clarity
        if (qType == TYPE_AAAA || qType == TYPE_SVCB || qType == TYPE_HTTPS) {
            // NOERROR NODATA
        }
        return resp
    }

    private fun findQuestionEndOffset(query: ByteArray): Int? {
        if (query.size <= DNS_HEADER_LEN + 4) return null
        var offset = DNS_HEADER_LEN
        var steps = 0
        while (offset < query.size && steps < 64) {
            steps++
            val len = query[offset].toInt() and 0xFF
            if (len == 0) {
                val end = offset + 1
                return if (end + 4 <= query.size) end else null
            }
            if ((len and 0xC0) != 0) return null
            offset += 1 + len
        }
        return null
    }

    private fun normalizeDomain(domain: String): String? {
        val clean = domain.trim().trimEnd('.').lowercase()
        return clean.takeIf { it.isNotEmpty() && it.contains('.') }
    }

    private fun matchesAnySuffix(domain: String, suffixes: Set<String>): Boolean {
        for (suffix in suffixes) {
            if (domain == suffix || domain.endsWith(".$suffix")) {
                return true
            }
        }
        return false
    }
}
